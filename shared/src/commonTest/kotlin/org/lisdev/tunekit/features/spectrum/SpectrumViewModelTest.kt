package org.lisdev.tunekit.features.spectrum

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.audio.AppAudioSession
import org.lisdev.tunekit.core.audio.MicrophonePermissionDeniedException
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.settings.SpectrumAveraging
import org.lisdev.tunekit.core.settings.SpectrumFftSize
import org.lisdev.tunekit.core.settings.SpectrumOverlap
import org.lisdev.tunekit.core.settings.SpectrumScale
import org.lisdev.tunekit.core.settings.SpectrumViewMode
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

/**
 * Tests for [SpectrumViewModel]: capture lifecycle gating, frame
 * application, settings reactions, cursor rules, hold/reset and A4 loading.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SpectrumViewModelTest {

    private val sampleRate = 44_100

    private fun TestScope.newRepository(): SpectrumSettingsRepository =
        SpectrumSettingsRepository(FakeSpectrumStore(), persistScope = backgroundScope)

    private fun TestScope.newViewModel(
        repository: SpectrumSettingsRepository = newRepository(),
        audioSession: AppAudioSession = AppAudioSession(initialForeground = true),
        a4Loader: suspend () -> Float = { 440f },
        timeSource: TimeSource = TestTimeSource(),
        captureFactory: () -> SpectrumCapture,
    ): SpectrumViewModel = SpectrumViewModel(
        repository = repository,
        captureFactory = captureFactory,
        a4Loader = a4Loader,
        analysisDispatcher = StandardTestDispatcher(testScheduler),
        externalScope = backgroundScope,
        timeSource = timeSource,
        audioSession = audioSession,
    )

    private fun sine(frequencyHz: Double, size: Int, amplitude: Double = 0.5): FloatArray =
        FloatArray(size) { n -> (amplitude * sin(2.0 * PI * frequencyHz * n / sampleRate)).toFloat() }

    private fun TestScope.activate(viewModel: SpectrumViewModel, session: AppAudioSession) {
        viewModel.setScreenActive(true)
        session.updatePermission(MicrophonePermissionStatus.Granted)
        runCurrent()
    }

    /** Capture runs only when screen, foreground and permission all allow it. */
    @Test
    fun captureRunsOnlyWhenScreenForegroundAndPermissionAllow() = runTest {
        val session = AppAudioSession(initialForeground = true)
        val captures = mutableListOf<FakeSpectrumCapture>()
        val viewModel = newViewModel(
            audioSession = session,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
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
        assertEquals(MicrophonePermissionStatus.Granted, viewModel.uiState.value.microphonePermission)

        session.setForeground(false)
        runCurrent()
        assertTrue(captures[0].stopped)
        assertFalse(viewModel.uiState.value.isCapturing)

        session.setForeground(true)
        runCurrent()
        assertEquals(2, captures.size)
        assertTrue(captures[1].started)
        assertTrue(viewModel.uiState.value.isCapturing)

        viewModel.setScreenActive(false)
        runCurrent()
        assertTrue(captures[1].stopped)
        assertFalse(viewModel.uiState.value.isCapturing)
    }

    /** A sine chunk produces a frame with the expected peak, map and recycle. */
    @Test
    fun sineChunkProducesExpectedFrame() = runTest {
        val repository = newRepository()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
        )
        runCurrent()
        repository.update {
            it.copy(
                fftSize = SpectrumFftSize.Fft1024,
                overlap = SpectrumOverlap.Percent50,
                averaging = SpectrumAveraging.Off,
            )
        }
        runCurrent()
        activate(viewModel, session)
        val capture = captures.single()

        val fftSize = 1024
        val bin = 47
        val frequency = bin.toDouble() * sampleRate / fftSize
        val chunk = sine(frequency, fftSize)
        capture.send(chunk)
        runCurrent()

        val fast = viewModel.fastState.value
        assertTrue(fast.hasFrame)
        assertEquals(0L, fast.frameIndex)
        assertEquals(frequency.toFloat(), fast.peakFrequencyHz, 0.3f)
        assertEquals(-6.0206f, fast.peakLevelDb, 0.15f)
        assertEquals(SpectrumStatus.Live, fast.status)
        assertEquals(1, fast.map.rows.size)
        assertEquals(fftSize, fast.fftSizeSamples)
        assertEquals(fftSize, fast.latency?.fftSamples)
        assertEquals(512, fast.latency?.hopSamples)
        assertEquals(0, fast.latency?.sampleDelaySamples)
        assertEquals(1, capture.recycled.size)
        assertSame(chunk, capture.recycled.single())
    }

    /** Silence produces the internal floor and the Silence status. */
    @Test
    fun silenceProducesFloorAndSilenceStatus() = runTest {
        val repository = newRepository()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
        )
        runCurrent()
        repository.update {
            it.copy(fftSize = SpectrumFftSize.Fft1024, averaging = SpectrumAveraging.Off)
        }
        runCurrent()
        activate(viewModel, session)

        captures.single().send(FloatArray(1024))
        runCurrent()

        val fast = viewModel.fastState.value
        assertEquals(SpectrumStatus.Silence, fast.status)
        assertEquals(SPECTRUM_FLOOR_DB, fast.peakLevelDb)
        assertNotNull(fast.peak)
        assertEquals(1, fast.map.rows.size)
        assertTrue(fast.levelsDb.all { it == SPECTRUM_FLOOR_DB })
    }

    /** Hold toggles accumulation and Reset clears held peaks. */
    @Test
    fun holdToggleAndReset() = runTest {
        val repository = newRepository()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
        )
        runCurrent()
        repository.update {
            it.copy(
                fftSize = SpectrumFftSize.Fft1024,
                overlap = SpectrumOverlap.Percent50,
                averaging = SpectrumAveraging.Off,
            )
        }
        runCurrent()
        activate(viewModel, session)
        val capture = captures.single()
        val fftSize = 1024
        val tone = sine(47.0 * sampleRate / fftSize, fftSize)

        capture.send(tone)
        runCurrent()
        assertNotNull(viewModel.fastState.value.peakHold)
        assertTrue(viewModel.uiState.value.holdEnabled)

        viewModel.setHoldEnabled(false)
        runCurrent()
        assertFalse(viewModel.uiState.value.holdEnabled)
        assertNull(viewModel.fastState.value.peakHold)
        capture.send(tone.copyOfRange(0, 512))
        runCurrent()
        assertTrue(viewModel.fastState.value.hasFrame)
        assertNull(viewModel.fastState.value.peakHold)

        viewModel.setHoldEnabled(true)
        runCurrent()
        capture.send(tone.copyOfRange(0, 512))
        runCurrent()
        assertNotNull(viewModel.fastState.value.peakHold)

        viewModel.resetPeakHold()
        runCurrent()
        assertNull(viewModel.fastState.value.peakHold)
        capture.send(tone.copyOfRange(0, 512))
        runCurrent()
        assertNotNull(viewModel.fastState.value.peakHold)
    }

    /** Cursor placement, toggling and reset rules across display modes. */
    @Test
    fun cursorRulesAcrossModes() = runTest {
        val repository = newRepository()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val clock = TestTimeSource()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
            timeSource = clock,
        )
        runCurrent()
        repository.update {
            it.copy(
                fftSize = SpectrumFftSize.Fft1024,
                overlap = SpectrumOverlap.Percent50,
                averaging = SpectrumAveraging.Off,
            )
        }
        runCurrent()
        clock += 1.seconds
        activate(viewModel, session)
        val capture = captures.single()
        val fftSize = 1024
        val tone = sine(47.0 * sampleRate / fftSize, fftSize)
        capture.send(tone)
        runCurrent()

        viewModel.onSpectrumTap(440f)
        val cursor = assertNotNull(viewModel.uiState.value.cursor)
        assertEquals(440f, cursor.frequencyHz, 0.01f)
        assertNull(cursor.mapTimeSeconds)
        assertNotNull(viewModel.fastState.value.cursorReadout?.frameLevelDb)
        assertNull(viewModel.fastState.value.cursorReadout?.mapLevelDb)

        viewModel.onSpectrumTap(440f)
        assertNull(viewModel.uiState.value.cursor)
        assertNull(viewModel.fastState.value.cursorReadout)

        viewModel.onSpectrumTap(440f)
        repository.update { it.copy(scale = SpectrumScale.Linear) }
        runCurrent()
        assertNull(viewModel.uiState.value.cursor)

        viewModel.onSpectrumTap(440f)
        viewModel.setViewMode(SpectrumViewMode.Map)
        assertNull(viewModel.uiState.value.cursor)
        runCurrent()
        assertEquals(SpectrumViewMode.Map, repository.settings.value.viewMode)
        viewModel.onSpectrumTap(440f)
        assertNull(viewModel.uiState.value.cursor)

        val rowTime = assertNotNull(viewModel.fastState.value.map.newestTimeSeconds)
        viewModel.onMapTap(500f, rowTime)
        val mapCursor = assertNotNull(viewModel.uiState.value.cursor)
        assertEquals(500f, mapCursor.frequencyHz, 0.01f)
        assertEquals(rowTime, mapCursor.mapTimeSeconds)
        val mapReadout = assertNotNull(viewModel.fastState.value.cursorReadout)
        assertNotNull(mapReadout.mapLevelDb)
        assertNull(mapReadout.frameLevelDb)
        assertEquals(0f, mapReadout.mapRowAgeSeconds ?: -1f, 1e-3f)

        viewModel.onMapTap(500f, rowTime)
        assertNull(viewModel.uiState.value.cursor)

        viewModel.setViewMode(SpectrumViewMode.Both)
        runCurrent()
        viewModel.onSpectrumTap(1000f)
        val bothCursor = assertNotNull(viewModel.uiState.value.cursor)
        assertNull(bothCursor.mapTimeSeconds)
        val bothReadout = assertNotNull(viewModel.fastState.value.cursorReadout)
        assertNotNull(bothReadout.frameLevelDb)
        assertNull(bothReadout.mapLevelDb)

        clock += 2.seconds
        capture.send(tone.copyOfRange(0, 512))
        runCurrent()
        viewModel.onMapTap(1000f, rowTime)
        val combinedCursor = assertNotNull(viewModel.uiState.value.cursor)
        assertEquals(rowTime, combinedCursor.mapTimeSeconds)
        val combined = assertNotNull(viewModel.fastState.value.cursorReadout)
        assertNotNull(combined.frameLevelDb)
        assertNotNull(combined.mapLevelDb)
        assertEquals(2f, combined.mapRowAgeSeconds ?: -1f, 0.05f)

        viewModel.setViewMode(SpectrumViewMode.Spectrum)
        assertNull(viewModel.uiState.value.cursor)
    }

    /** Changing the FFT size resets peaks, map and cursor and restarts capture. */
    @Test
    fun fftChangeResetsAnalysisAndRestartsCapture() = runTest {
        val repository = newRepository()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
        )
        runCurrent()
        repository.update {
            it.copy(
                fftSize = SpectrumFftSize.Fft1024,
                overlap = SpectrumOverlap.Percent50,
                averaging = SpectrumAveraging.Off,
            )
        }
        runCurrent()
        activate(viewModel, session)
        val fftSize = 1024
        captures[0].send(sine(47.0 * sampleRate / fftSize, fftSize))
        runCurrent()
        viewModel.onSpectrumTap(500f)
        assertNotNull(viewModel.fastState.value.peakHold)
        assertEquals(1, viewModel.fastState.value.map.rows.size)

        repository.update { it.copy(fftSize = SpectrumFftSize.Fft2048) }
        runCurrent()

        assertNull(viewModel.uiState.value.cursor)
        assertNull(viewModel.fastState.value.cursorReadout)
        assertFalse(viewModel.fastState.value.hasFrame)
        assertTrue(viewModel.fastState.value.map.rows.isEmpty())
        assertNull(viewModel.fastState.value.peakHold)
        assertTrue(captures[0].stopped)
        assertEquals(2, captures.size)
        assertTrue(captures[1].started)
    }

    /** A4 reference is loaded from the tuner and refreshed on screen entry. */
    @Test
    fun a4ReferenceLoadsAndRefreshesOnActivation() = runTest {
        var storedA4 = 432f
        val viewModel = newViewModel(
            a4Loader = { storedA4 },
            captureFactory = { FakeSpectrumCapture() },
        )
        runCurrent()
        assertEquals(432f, viewModel.uiState.value.a4ReferenceHz)

        storedA4 = 435f
        viewModel.setScreenActive(true)
        runCurrent()
        assertEquals(435f, viewModel.uiState.value.a4ReferenceHz)
    }

    /** A device failure is retried after a short pause. */
    @Test
    fun deviceFailureIsRetried() = runTest {
        var attempts = 0
        val captures = mutableListOf<FakeSpectrumCapture>()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            audioSession = session,
            captureFactory = {
                attempts += 1
                if (attempts == 1) {
                    object : SpectrumCapture {
                        override fun start(): Flow<FloatArray> = flow {
                            throw IllegalStateException("AudioRecord initialization failed")
                        }

                        override fun recycle(chunk: FloatArray) = Unit

                        override fun stop() = Unit
                    }
                } else {
                    FakeSpectrumCapture().also { captures += it }
                }
            },
        )
        runCurrent()
        activate(viewModel, session)
        assertEquals(1, attempts)

        advanceTimeBy(500)
        runCurrent()

        assertEquals(2, attempts)
        assertTrue(captures.single().started)
    }

    /** A permission denial reported by capture surfaces as Denied and stops. */
    @Test
    fun permissionDeniedDuringCaptureUpdatesSession() = runTest {
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            audioSession = session,
            captureFactory = {
                object : SpectrumCapture {
                    override fun start(): Flow<FloatArray> = flow {
                        throw MicrophonePermissionDeniedException()
                    }

                    override fun recycle(chunk: FloatArray) = Unit

                    override fun stop() = Unit
                }
            },
        )
        runCurrent()
        activate(viewModel, session)
        runCurrent()

        assertEquals(MicrophonePermissionStatus.Denied, viewModel.uiState.value.microphonePermission)
        assertFalse(viewModel.uiState.value.isCapturing)
    }

    /** Floor updates snap to 5 dB steps and persist through the repository. */
    @Test
    fun floorUpdatesSnapToStep() = runTest {
        val repository = newRepository()
        val viewModel = newViewModel(
            repository = repository,
            captureFactory = { FakeSpectrumCapture() },
        )
        runCurrent()

        viewModel.setFloorDb(-97f)
        runCurrent()
        assertEquals(-95f, repository.settings.value.floorDb)

        viewModel.setFloorDb(-30f)
        runCurrent()
        assertEquals(-40f, repository.settings.value.floorDb)

        viewModel.setFloorDb(-300f)
        runCurrent()
        assertEquals(-120f, repository.settings.value.floorDb)
    }

    /** A never-advancing test clock still drives frame timestamps and map rows. */
    @Test
    fun frameTimestampsUseMonotonicClock() = runTest {
        val repository = newRepository()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val clock = TestTimeSource()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
            timeSource = clock,
        )
        runCurrent()
        repository.update {
            it.copy(fftSize = SpectrumFftSize.Fft1024, averaging = SpectrumAveraging.Off)
        }
        runCurrent()
        activate(viewModel, session)
        val capture = captures.single()

        clock += 250.milliseconds
        capture.send(FloatArray(512))
        capture.send(FloatArray(512))
        runCurrent()

        val row = viewModel.fastState.value.map.rows.single()
        assertEquals(0.25, row.timestampSeconds, 1e-3)
    }
}
