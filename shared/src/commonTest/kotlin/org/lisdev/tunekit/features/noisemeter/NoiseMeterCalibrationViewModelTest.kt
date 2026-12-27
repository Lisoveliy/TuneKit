package org.lisdev.tunekit.features.noisemeter

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.audio.AppAudioSession
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.audio.StereoAudioChunk
import org.lisdev.tunekit.core.dsp.FrequencyWeighting
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for [NoiseMeterCalibrationViewModel]: capture gating, 3-second
 * measurement, stability rejection, applying the result, manual offset and
 * lifecycle cleanup.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NoiseMeterCalibrationViewModelTest {

    private val sampleRate = 44_100

    private fun TestScope.newRepository(
        store: FakeNoiseMeterStore = FakeNoiseMeterStore(),
    ): NoiseMeterSettingsRepository = NoiseMeterSettingsRepository(store, persistScope = backgroundScope)

    private fun TestScope.newViewModel(
        repository: NoiseMeterSettingsRepository = newRepository(),
        audioSession: AppAudioSession = AppAudioSession(initialForeground = true),
        captureFactory: () -> NoiseCapture,
        externalScope: CoroutineScope = backgroundScope,
    ): NoiseMeterCalibrationViewModel = NoiseMeterCalibrationViewModel(
        repository = repository,
        captureFactory = captureFactory,
        analysisDispatcher = StandardTestDispatcher(testScheduler),
        externalScope = externalScope,
        audioSession = audioSession,
    )

    private fun TestScope.activate(viewModel: NoiseMeterCalibrationViewModel, session: AppAudioSession) {
        viewModel.setScreenActive(true)
        session.updatePermission(MicrophonePermissionStatus.Granted)
        runCurrent()
    }

    private fun toneChunk(frames: Int = 512, amplitude: Float = 0.5f): StereoAudioChunk = StereoAudioChunk(
        left = FloatArray(frames) { index ->
            (amplitude * sin(2.0 * PI * 1_000.0 * index / sampleRate)).toFloat()
        },
        right = null,
        frameCount = frames,
    )

    private fun TestScope.sendSeconds(capture: FakeNoiseCapture, seconds: Float, amplitude: Float = 0.5f) {
        val chunks = ceil(seconds * sampleRate / 512.0).toInt()
        repeat(chunks) { capture.send(toneChunk(amplitude = amplitude)) }
        runCurrent()
    }

    @Test
    fun referenceMeasurementComputesAndAppliesOffset() = runTest {
        val store = FakeNoiseMeterStore()
        val repository = newRepository(store)
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()
        repository.update { it.copy(weighting = FrequencyWeighting.Z) }
        runCurrent()
        activate(viewModel, session)
        val capture = captures.single()
        // Let the live filter/time weighting settle before starting the window.
        sendSeconds(capture, 1.0f)
        assertNotNull(viewModel.uiState.value.liveDbfs)
        assertEquals(114f, viewModel.uiState.value.liveSpl!!, 0.5f)

        viewModel.startMeasurement(94f)
        runCurrent()
        assertEquals(CalibrationPhase.Measuring, viewModel.uiState.value.phase)

        sendSeconds(capture, 3.0f)
        val state = viewModel.uiState.value
        assertEquals(CalibrationPhase.Success, state.phase)
        assertEquals(1f, state.progress)
        val result = assertNotNull(state.result)
        assertEquals(94f, result.referenceDb)
        assertEquals(100.0f, result.offsetDb, 0.3f)

        viewModel.applyResult()
        runCurrent()
        val saved = repository.settings.value
        assertTrue(saved.calibrated)
        assertEquals(result.offsetDb, saved.calibrationOffsetDb)
        assertEquals(94f, saved.lastCalibrationReferenceDb)
        assertTrue(store.saves.isNotEmpty())
        assertTrue(store.saves.last().calibrated)
        assertEquals(CalibrationPhase.Idle, viewModel.uiState.value.phase)
        assertNull(viewModel.uiState.value.result)
    }

    @Test
    fun unstableLevelIsRejected() = runTest {
        val repository = newRepository()
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()
        repository.update { it.copy(weighting = FrequencyWeighting.Z) }
        runCurrent()
        activate(viewModel, session)
        val capture = captures.single()
        sendSeconds(capture, 1.0f)
        viewModel.startMeasurement(94f)
        runCurrent()

        sendSeconds(capture, 2.0f, amplitude = 0.5f)
        sendSeconds(capture, 1.0f, amplitude = 0.1f)
        val state = viewModel.uiState.value
        assertEquals(CalibrationPhase.Unstable, state.phase)
        assertNull(state.result)
        assertFalse(repository.settings.value.calibrated)
    }

    @Test
    fun outOfRangeOffsetIsReported() = runTest {
        val repository = newRepository()
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()
        repository.update { it.copy(weighting = FrequencyWeighting.Z) }
        runCurrent()
        activate(viewModel, session)
        val capture = captures.single()
        sendSeconds(capture, 1.0f, amplitude = 0.05f)
        viewModel.startMeasurement(140f)
        runCurrent()
        sendSeconds(capture, 3.0f, amplitude = 0.05f)
        val state = viewModel.uiState.value
        assertEquals(CalibrationPhase.OutOfRange, state.phase)
        assertNull(state.result)
    }

    @Test
    fun manualOffsetIsValidatedAndSavedImmediately() = runTest {
        val store = FakeNoiseMeterStore()
        val repository = newRepository(store)
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeNoiseCapture() },
        )
        runCurrent()

        assertFalse(viewModel.applyManualOffset(10f))
        assertFalse(repository.settings.value.calibrated)

        assertTrue(viewModel.applyManualOffset(124.56f))
        runCurrent()
        assertTrue(repository.settings.value.calibrated)
        assertEquals(124.6f, repository.settings.value.calibrationOffsetDb)
        assertTrue(store.saves.isNotEmpty())
        assertEquals(124.6f, store.saves.last().calibrationOffsetDb)
        assertTrue(store.saves.last().calibrated)
    }

    @Test
    fun captureRunsOnlyWhileOverlayActiveForegroundAndPermitted() = runTest {
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()

        viewModel.setScreenActive(true)
        runCurrent()
        assertTrue(captures.isEmpty())

        session.updatePermission(MicrophonePermissionStatus.Granted)
        runCurrent()
        assertEquals(1, captures.size)
        assertTrue(captures[0].started)
        assertTrue(viewModel.uiState.value.isCapturing)

        session.setForeground(false)
        runCurrent()
        assertTrue(captures[0].stopped)
        assertFalse(viewModel.uiState.value.isCapturing)

        session.setForeground(true)
        runCurrent()
        assertEquals(2, captures.size)

        viewModel.setScreenActive(false)
        runCurrent()
        assertTrue(captures[1].stopped)
        assertFalse(viewModel.uiState.value.isCapturing)
        assertNull(viewModel.uiState.value.liveDbfs)
        assertEquals(CalibrationPhase.Idle, viewModel.uiState.value.phase)
    }

    @Test
    fun foregroundLossDuringMeasurementCancelsAndAllowsRepeat() = runTest {
        val repository = newRepository()
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()
        repository.update { it.copy(weighting = FrequencyWeighting.Z) }
        runCurrent()
        activate(viewModel, session)
        val firstCapture = captures.single()
        sendSeconds(firstCapture, 1.0f)
        viewModel.startMeasurement(94f)
        runCurrent()
        assertEquals(CalibrationPhase.Measuring, viewModel.uiState.value.phase)
        sendSeconds(firstCapture, 0.5f)

        session.setForeground(false)
        runCurrent()
        val cancelled = viewModel.uiState.value
        assertFalse(cancelled.isCapturing)
        assertEquals(CalibrationPhase.Idle, cancelled.phase)
        assertEquals(0f, cancelled.progress)
        assertNull(cancelled.result)
        assertNull(cancelled.liveDbfs)
        assertNull(cancelled.liveSpl)
        assertTrue(firstCapture.stopped)

        session.setForeground(true)
        runCurrent()
        assertEquals(2, captures.size)
        assertTrue(captures[1].started)
        assertTrue(viewModel.uiState.value.isCapturing)

        sendSeconds(captures[1], 1.0f)
        viewModel.startMeasurement(94f)
        runCurrent()
        sendSeconds(captures[1], 3.0f)
        val state = viewModel.uiState.value
        assertEquals(CalibrationPhase.Success, state.phase)
        val result = assertNotNull(state.result)
        assertEquals(100.0f, result.offsetDb, 0.3f)
    }

    @Test
    fun cancelMeasurementClearsProgress() = runTest {
        val repository = newRepository()
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()
        repository.update { it.copy(weighting = FrequencyWeighting.Z) }
        runCurrent()
        activate(viewModel, session)
        val capture = captures.single()
        sendSeconds(capture, 1.0f)
        viewModel.startMeasurement(94f)
        runCurrent()
        sendSeconds(capture, 1.0f)
        assertNotEquals(CalibrationPhase.Idle, viewModel.uiState.value.phase)
        viewModel.cancelMeasurement()
        runCurrent()
        assertEquals(CalibrationPhase.Idle, viewModel.uiState.value.phase)
        assertEquals(0f, viewModel.uiState.value.progress)
        assertNull(viewModel.uiState.value.result)
    }
}
