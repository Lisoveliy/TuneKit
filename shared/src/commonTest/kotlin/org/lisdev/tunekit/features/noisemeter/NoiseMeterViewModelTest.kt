package org.lisdev.tunekit.features.noisemeter

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.audio.AppAudioSession
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.audio.StereoAudioChunk
import org.lisdev.tunekit.core.dsp.FrequencyWeighting
import org.lisdev.tunekit.core.dsp.TimeWeighting
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for [NoiseMeterViewModel]: capture lifecycle gating, mono/stereo
 * processing, Hold/Reset, settings reactions, meter toggles and history.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NoiseMeterViewModelTest {

    private val sampleRate = 44_100

    private fun TestScope.newRepository(): NoiseMeterSettingsRepository =
        NoiseMeterSettingsRepository(FakeNoiseMeterStore(), persistScope = backgroundScope)

    private fun TestScope.newViewModel(
        repository: NoiseMeterSettingsRepository = newRepository(),
        audioSession: AppAudioSession = AppAudioSession(initialForeground = true),
        captureFactory: () -> NoiseCapture,
        externalScope: CoroutineScope = backgroundScope,
    ): NoiseMeterViewModel = NoiseMeterViewModel(
        repository = repository,
        captureFactory = captureFactory,
        analysisDispatcher = StandardTestDispatcher(testScheduler),
        externalScope = externalScope,
        audioSession = audioSession,
    )

    private fun TestScope.activate(viewModel: NoiseMeterViewModel, session: AppAudioSession) {
        viewModel.setScreenActive(true)
        session.updatePermission(MicrophonePermissionStatus.Granted)
        runCurrent()
    }

    private fun sine(frames: Int, amplitude: Float, frequencyHz: Double = 1_000.0): FloatArray =
        FloatArray(frames) { index -> (amplitude * sin(2.0 * PI * frequencyHz * index / sampleRate)).toFloat() }

    private fun monoChunk(frames: Int = 512, amplitude: Float = 0.5f): StereoAudioChunk =
        StereoAudioChunk(left = sine(frames, amplitude), right = null, frameCount = frames)

    private fun silenceChunk(frames: Int = 512): StereoAudioChunk =
        StereoAudioChunk(left = FloatArray(frames), right = null, frameCount = frames)

    private fun stereoChunk(
        frames: Int = 512,
        leftAmplitude: Float = 0.5f,
        rightAmplitude: Float = 0.25f,
    ): StereoAudioChunk = StereoAudioChunk(
        left = sine(frames, leftAmplitude),
        right = sine(frames, rightAmplitude),
        frameCount = frames,
    )

    private fun TestScope.sendChunks(capture: FakeNoiseCapture, count: Int, chunkFactory: () -> StereoAudioChunk) {
        repeat(count) { capture.send(chunkFactory()) }
        runCurrent()
    }

    private fun TestScope.sendSeconds(
        capture: FakeNoiseCapture,
        seconds: Float,
        chunkFactory: () -> StereoAudioChunk,
    ) {
        val chunks = kotlin.math.ceil(seconds * sampleRate / 512.0).toInt()
        sendChunks(capture, chunks, chunkFactory)
    }

    @Test
    fun audioSourceChangeRestartsCaptureWithNewSource() = runTest {
        val repository = newRepository()
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()
        activate(viewModel, session)
        assertEquals(1, captures.size)
        assertTrue(captures[0].started)

        repository.update { it.copy(audioSource = AudioSourcePreference.VoiceRecognition) }
        runCurrent()

        assertEquals(AudioSourcePreference.VoiceRecognition, repository.settings.value.audioSource)
        assertEquals(2, captures.size)
        assertTrue(captures[0].stopped)
        assertTrue(captures[1].started)
        assertTrue(viewModel.uiState.value.isCapturing)
    }

    @Test
    fun graphScaleSettersClampAndPersistThroughRepository() = runTest {
        val repository = newRepository()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeNoiseCapture() },
        )
        runCurrent()

        viewModel.setGraphWindowSeconds(1)
        assertEquals(5, repository.settings.value.graphWindowSeconds)
        viewModel.setGraphWindowSeconds(500)
        assertEquals(120, repository.settings.value.graphWindowSeconds)
        viewModel.setGraphWindowSeconds(42)
        assertEquals(42, repository.settings.value.graphWindowSeconds)

        viewModel.setGraphFloorDb(37.3f)
        assertEquals(35f, repository.settings.value.graphFloorDb)
        viewModel.setGraphFloorDb(999f)
        assertEquals(100f, repository.settings.value.graphFloorDb)
        viewModel.setGraphFloorDb(-10f)
        assertEquals(20f, repository.settings.value.graphFloorDb)
    }

    @Test
    fun captureRunsOnlyWhenScreenForegroundAndPermissionAllow() = runTest {
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()

        viewModel.setScreenActive(true)
        runCurrent()
        assertTrue(captures.isEmpty(), "No capture without permission")

        session.updatePermission(MicrophonePermissionStatus.Granted)
        runCurrent()
        assertEquals(1, captures.size)
        assertTrue(captures[0].started)
        assertTrue(viewModel.uiState.value.isCapturing)

        session.setForeground(false)
        runCurrent()
        assertTrue(captures[0].stopped)
        assertFalse(viewModel.uiState.value.isCapturing)
        assertFalse(viewModel.fastState.value.hasFrame)

        session.setForeground(true)
        runCurrent()
        assertEquals(2, captures.size)
        assertTrue(captures[1].started)
        assertTrue(viewModel.uiState.value.isCapturing)

        viewModel.setScreenActive(false)
        runCurrent()
        assertTrue(captures[1].stopped)
        assertFalse(viewModel.uiState.value.isCapturing)
        assertFalse(viewModel.uiState.value.isStereo)
    }

    @Test
    fun monoChunkProducesLevelsHistoryPeakAndRecyclesChunks() = runTest {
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

        sendSeconds(capture, 1.0f) { monoChunk() }
        val fast = viewModel.fastState.value
        assertTrue(fast.hasFrame)
        assertFalse(viewModel.uiState.value.isStereo)
        assertEquals(MeterChannel.Left, viewModel.uiState.value.selectedChannel)
        val expectedDbfs = log10(0.5) * 20.0
        assertEquals(expectedDbfs.toFloat(), fast.left.currentDbfs!!, 0.3f)
        assertEquals((expectedDbfs + 120.0).toFloat(), fast.left.currentSpl!!, 0.3f)
        assertEquals((expectedDbfs + 120.0).toFloat(), fast.left.leqSpl!!, 0.2f)
        val expectedPeak = log10(0.5) * 20.0 + 3.0103 + 120.0
        assertEquals(expectedPeak.toFloat(), fast.left.peakSpl!!, 0.5f)
        assertNull(fast.right)
        assertTrue(fast.leftHistory.isNotEmpty())
        assertTrue(fast.rightHistory.isEmpty())
        assertEquals(87, capture.recycled.size)
    }

    @Test
    fun frameTimestampAdvancesDuringSilenceWithoutNewHistoryPoints() = runTest {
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
        sendSeconds(capture, 1.0f) { monoChunk() }
        assertTrue(viewModel.fastState.value.leftHistory.isNotEmpty())

        // Long enough for the Fast-weighted level to fall below the -120 dBFS floor.
        sendSeconds(capture, 4.0f) { silenceChunk() }
        val silentState = viewModel.fastState.value
        assertNull(silentState.left.currentSpl)
        assertTrue(silentState.timestampSeconds > 4.9)
        val historySize = silentState.leftHistory.size
        val timestamp = silentState.timestampSeconds

        sendSeconds(capture, 1.0f) { silenceChunk() }
        val later = viewModel.fastState.value
        assertTrue(later.timestampSeconds > timestamp + 0.9)
        assertEquals(historySize, later.leftHistory.size)
    }

    @Test
    fun processedSourceStatusTracksChunkSource() = runTest {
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

        capture.send(
            StereoAudioChunk(
                left = sine(512, 0.5f),
                right = null,
                frameCount = 512,
                processedSource = true,
            ),
        )
        runCurrent()
        assertTrue(NoiseMeterCaptureStatus.processedSource.value)

        capture.send(
            StereoAudioChunk(
                left = sine(512, 0.5f),
                right = null,
                frameCount = 512,
                processedSource = false,
            ),
        )
        runCurrent()
        assertFalse(NoiseMeterCaptureStatus.processedSource.value)
    }

    @Test
    fun graphHistoryStoresFramePeakForShortSpike() = runTest {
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

        val spikeLeft = FloatArray(512)
        spikeLeft[100] = 0.9f
        capture.send(StereoAudioChunk(left = spikeLeft, right = null, frameCount = 512))
        repeat(4) { capture.send(silenceChunk()) }
        runCurrent()

        val history = viewModel.fastState.value.leftHistory
        assertTrue(history.isNotEmpty())
        val point = history.last()
        val peak = assertNotNull(point.peakDbfs)
        assertTrue(peak > point.levelDbfs + 15f, "Peak $peak vs smoothed ${point.levelDbfs}")
    }

    @Test
    fun stereoProcessesIndependentChannelsAndChannelToggleKeepsHistory() = runTest {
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

        sendSeconds(capture, 1.0f) { stereoChunk() }
        val fast = viewModel.fastState.value
        assertTrue(viewModel.uiState.value.isStereo)
        val right = assertNotNull(fast.right)
        val sum = assertNotNull(fast.sum)
        val leftSpl = fast.left.currentSpl!!
        val rightSpl = right.currentSpl!!
        val sumSpl = sum.currentSpl!!
        assertEquals(6.0206f, leftSpl - rightSpl, 0.3f)
        // Sum is the (L + R) / 2 mix: amplitude 0.375 vs 0.5 of the left channel.
        assertEquals(2.4988f, leftSpl - sumSpl, 0.3f)
        assertTrue(fast.leftHistory.isNotEmpty())
        assertTrue(fast.rightHistory.isNotEmpty())
        assertTrue(fast.sumHistory.isNotEmpty())
        val frameIndexBefore = fast.frameIndex

        assertEquals(MeterDisplayMode.LeftRight, viewModel.uiState.value.meterDisplayMode)
        assertEquals(MeterChannel.Sum, viewModel.uiState.value.selectedChannel)
        assertEquals(sumSpl, viewModel.fastState.value.levelsFor(MeterChannel.Sum).currentSpl)
        assertTrue(viewModel.fastState.value.historyFor(MeterChannel.Sum).isNotEmpty())

        viewModel.selectMeterChannel(MeterChannel.Right)
        assertEquals(MeterChannel.Right, viewModel.uiState.value.selectedChannel)
        assertEquals(rightSpl, viewModel.fastState.value.levelsFor(MeterChannel.Right).currentSpl)
        viewModel.selectMeterChannel(MeterChannel.Left)
        assertEquals(MeterChannel.Left, viewModel.uiState.value.selectedChannel)
        assertEquals(leftSpl, viewModel.fastState.value.levelsFor(MeterChannel.Left).currentSpl)
        viewModel.selectMeterChannel(MeterChannel.Sum)
        assertEquals(MeterChannel.Sum, viewModel.uiState.value.selectedChannel)

        viewModel.setMeterDisplayMode(MeterDisplayMode.SplDbfs)
        assertEquals(MeterDisplayMode.SplDbfs, viewModel.uiState.value.meterDisplayMode)
        viewModel.setMeterDisplayMode(MeterDisplayMode.LeftRight)
        assertEquals(MeterDisplayMode.LeftRight, viewModel.uiState.value.meterDisplayMode)
        assertEquals(frameIndexBefore, viewModel.fastState.value.frameIndex)
        assertEquals(leftSpl, viewModel.fastState.value.left.currentSpl!!, 0.001f)
    }

    @Test
    fun channelSelectionIsIgnoredInMono() = runTest {
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()
        activate(viewModel, session)
        sendChunks(captures.single(), 10) { monoChunk() }
        assertFalse(viewModel.uiState.value.isStereo)
        viewModel.selectMeterChannel(MeterChannel.Right)
        assertEquals(MeterChannel.Left, viewModel.uiState.value.selectedChannel)
    }

    @Test
    fun holdFreezesMeasurementAndDiscardsChunksUntilReleased() = runTest {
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
        sendSeconds(capture, 1.0f) { monoChunk() }
        val frozen = viewModel.fastState.value
        val recycledBefore = capture.recycled.size

        viewModel.setHold(true)
        assertTrue(viewModel.uiState.value.hold)
        sendChunks(capture, 20) { monoChunk() }
        assertEquals(frozen.frameIndex, viewModel.fastState.value.frameIndex)
        assertEquals(frozen.timestampSeconds, viewModel.fastState.value.timestampSeconds)
        assertEquals(frozen.left.leqSpl, viewModel.fastState.value.left.leqSpl)
        assertEquals(frozen.leftHistory.size, viewModel.fastState.value.leftHistory.size)
        assertEquals(recycledBefore + 20, capture.recycled.size)

        viewModel.setHold(false)
        sendChunks(capture, 10) { monoChunk() }
        assertTrue(viewModel.fastState.value.frameIndex > frozen.frameIndex)
        assertTrue(viewModel.fastState.value.timestampSeconds > frozen.timestampSeconds)

        viewModel.setHold(true)
        viewModel.reset()
        runCurrent()
        assertFalse(viewModel.uiState.value.hold)
        assertTrue(viewModel.fastState.value.leftHistory.isEmpty())
        assertNull(viewModel.fastState.value.left.leqSpl)
        assertNull(viewModel.fastState.value.left.peakSpl)
        assertNotNull(viewModel.fastState.value.left.currentSpl)
        sendChunks(capture, 10) { monoChunk() }
        assertTrue(viewModel.fastState.value.leftHistory.isNotEmpty())
        assertNotNull(viewModel.fastState.value.left.leqSpl)
    }

    @Test
    fun timeWeightingChangeClearsHistoryAndExtremaButKeepsLeqAndPeak() = runTest {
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
        sendSeconds(capture, 1.0f) { monoChunk() }
        val before = viewModel.fastState.value.left

        repository.update { it.copy(timeWeighting = TimeWeighting.Slow) }
        runCurrent()
        val after = viewModel.fastState.value
        assertTrue(after.leftHistory.isEmpty())
        assertTrue(after.rightHistory.isEmpty())
        assertEquals(before.leqSpl!!, after.left.leqSpl!!, 0.01f)
        assertEquals(before.peakSpl!!, after.left.peakSpl!!, 0.01f)
        assertNull(after.left.maxSpl)
        assertNull(after.left.minSpl)
        assertNotNull(after.left.currentSpl)
    }

    @Test
    fun frequencyWeightingChangeResetsEverythingAndRestartsEngine() = runTest {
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
        sendSeconds(capture, 1.0f) { monoChunk() }
        assertTrue(viewModel.fastState.value.hasFrame)

        repository.update { it.copy(weighting = FrequencyWeighting.C) }
        runCurrent()
        assertFalse(viewModel.fastState.value.hasFrame)
        assertTrue(viewModel.fastState.value.leftHistory.isEmpty())
        assertEquals(FrequencyWeighting.C, repository.settings.value.weighting)

        sendSeconds(capture, 1.0f) { monoChunk() }
        assertTrue(viewModel.fastState.value.hasFrame)
        assertEquals(113.98f, viewModel.fastState.value.left.currentSpl!!, 0.5f)
    }

    @Test
    fun calibrationOffsetChangeShiftsLevelsWithoutTouchingHistory() = runTest {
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
        sendSeconds(capture, 1.0f) { monoChunk() }
        val before = viewModel.fastState.value
        val historyBefore = before.leftHistory

        repository.update { it.copy(calibrationOffsetDb = 124f) }
        runCurrent()
        val after = viewModel.fastState.value
        assertEquals(before.left.currentDbfs!!, after.left.currentDbfs!!, 0.001f)
        assertEquals(before.left.currentSpl!! + 4f, after.left.currentSpl!!, 0.01f)
        assertEquals(before.left.leqSpl!! + 4f, after.left.leqSpl!!, 0.01f)
        assertEquals(historyBefore, after.leftHistory)
    }

    @Test
    fun calibrationOffsetChangeWhileInactiveDoesNotRepublishStaleLevels() = runTest {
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
        sendSeconds(captures[0], 1.0f) { monoChunk() }
        assertTrue(viewModel.fastState.value.left.currentSpl != null)

        viewModel.setScreenActive(false)
        runCurrent()
        assertFalse(viewModel.fastState.value.hasFrame)
        assertNull(viewModel.fastState.value.left.currentSpl)

        // Applying calibration or resetting it happens in Settings while the
        // noise screen (and its capture) is inactive.
        repository.update { it.copy(calibrationOffsetDb = 126f) }
        runCurrent()
        val afterOffsetChange = viewModel.fastState.value
        assertFalse(afterOffsetChange.hasFrame)
        assertNull(afterOffsetChange.left.currentSpl)
        assertNull(afterOffsetChange.left.leqSpl)
        assertTrue(afterOffsetChange.leftHistory.isEmpty())

        viewModel.setScreenActive(true)
        runCurrent()
        sendSeconds(captures[1], 1.0f) { monoChunk() }
        val live = viewModel.fastState.value.left
        val expectedDbfs = log10(0.5) * 20.0
        assertEquals((expectedDbfs + 126.0).toFloat(), live.currentSpl!!, 0.3f)
    }

    @Test
    fun monoSessionResetsSelectedChannelAfterStereoSession() = runTest {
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
        sendSeconds(captures[0], 0.5f) { stereoChunk() }
        viewModel.selectMeterChannel(MeterChannel.Right)
        assertEquals(MeterChannel.Right, viewModel.uiState.value.selectedChannel)

        viewModel.setScreenActive(false)
        runCurrent()
        viewModel.setScreenActive(true)
        runCurrent()
        sendChunks(captures[1], 5) { monoChunk() }
        assertFalse(viewModel.uiState.value.isStereo)
        assertEquals(MeterChannel.Left, viewModel.uiState.value.selectedChannel)
    }

    @Test
    fun stereoSessionRestoresDefaultSumAfterMonoSession() = runTest {
        val repository = newRepository()
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()
        activate(viewModel, session)
        sendSeconds(captures[0], 0.5f) { monoChunk() }
        assertFalse(viewModel.uiState.value.isStereo)
        assertEquals(MeterChannel.Left, viewModel.uiState.value.selectedChannel)

        viewModel.setScreenActive(false)
        runCurrent()
        viewModel.setScreenActive(true)
        runCurrent()
        sendChunks(captures[1], 5) { stereoChunk() }
        assertTrue(viewModel.uiState.value.isStereo)
        assertEquals(MeterChannel.Sum, viewModel.uiState.value.selectedChannel)
    }

    @Test
    fun stereoChannelPreferenceSurvivesMonoSession() = runTest {
        val repository = newRepository()
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeNoiseCapture>()
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeNoiseCapture().also { captures += it } },
        )
        runCurrent()
        activate(viewModel, session)
        sendChunks(captures[0], 5) { stereoChunk() }
        viewModel.selectMeterChannel(MeterChannel.Right)
        assertEquals(MeterChannel.Right, viewModel.uiState.value.selectedChannel)

        viewModel.setScreenActive(false)
        runCurrent()
        viewModel.setScreenActive(true)
        runCurrent()
        sendChunks(captures[1], 5) { monoChunk() }
        assertFalse(viewModel.uiState.value.isStereo)
        assertEquals(MeterChannel.Left, viewModel.uiState.value.selectedChannel)

        viewModel.setScreenActive(false)
        runCurrent()
        viewModel.setScreenActive(true)
        runCurrent()
        sendChunks(captures[2], 5) { stereoChunk() }
        assertTrue(viewModel.uiState.value.isStereo)
        assertEquals(MeterChannel.Right, viewModel.uiState.value.selectedChannel)
    }

    @Test
    fun leavingScreenClearsSessionAndReactivationStartsFresh() = runTest {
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
        sendSeconds(captures[0], 1.0f) { stereoChunk() }
        assertTrue(viewModel.uiState.value.isStereo)
        assertTrue(viewModel.fastState.value.hasFrame)

        viewModel.setScreenActive(false)
        runCurrent()
        assertTrue(captures[0].stopped)
        assertFalse(viewModel.uiState.value.isCapturing)
        assertFalse(viewModel.uiState.value.isStereo)
        assertFalse(viewModel.fastState.value.hasFrame)

        viewModel.setScreenActive(true)
        runCurrent()
        assertEquals(2, captures.size)
        assertTrue(captures[1].started)
        assertTrue(viewModel.uiState.value.isCapturing)
        // New session starts empty and detects mono again from its first chunk.
        sendChunks(captures[1], 10) { monoChunk() }
        assertFalse(viewModel.uiState.value.isStereo)
        assertTrue(viewModel.fastState.value.hasFrame)
        assertEquals(FrequencyWeighting.Z, repository.settings.value.weighting)
    }
}
