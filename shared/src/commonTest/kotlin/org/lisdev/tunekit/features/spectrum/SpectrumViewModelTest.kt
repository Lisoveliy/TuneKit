package org.lisdev.tunekit.features.spectrum

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.audio.AppAudioSession
import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.audio.MicrophonePermissionDeniedException
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.dsp.SPECTRUM_FLOOR_DB
import org.lisdev.tunekit.core.settings.A4Reference
import org.lisdev.tunekit.core.settings.SpectrumAveraging
import org.lisdev.tunekit.core.settings.SpectrumDbfsScale
import org.lisdev.tunekit.core.settings.SpectrumFftSize
import org.lisdev.tunekit.core.settings.SpectrumOverlap
import org.lisdev.tunekit.core.settings.SpectrumRecordFormat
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
        a4Source: Flow<Float> = flowOf(A4Reference.DEFAULT_HZ),
        timeSource: TimeSource = TestTimeSource(),
        captureFactory: () -> SpectrumCapture,
        recordingBackend: SpectrumRecordingBackend = FakeSpectrumRecordingBackend(),
        requestLegacyStoragePermission: () -> Unit = {},
        externalScope: CoroutineScope = backgroundScope,
    ): SpectrumViewModel = SpectrumViewModel(
        repository = repository,
        captureFactory = captureFactory,
        a4Source = a4Source,
        analysisDispatcher = StandardTestDispatcher(testScheduler),
        externalScope = externalScope,
        timeSource = timeSource,
        audioSession = audioSession,
        recordingBackend = recordingBackend,
        recordingDispatcher = StandardTestDispatcher(testScheduler),
        requestLegacyStoragePermission = requestLegacyStoragePermission,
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
        assertEquals(1, fast.map.rows.size)
        assertEquals(fftSize, fast.fftSizeSamples)
        assertEquals(fftSize, fast.latency?.fftSamples)
        assertEquals(512, fast.latency?.hopSamples)
        assertEquals(0, fast.latency?.sampleDelaySamples)
        assertEquals(1, capture.recycled.size)
        assertSame(chunk, capture.recycled.single())
    }

    /** Silence produces the internal floor levels without a separate status. */
    @Test
    fun silenceProducesFloorLevels() = runTest {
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
        assertEquals(SPECTRUM_FLOOR_DB, fast.peakLevelDb)
        assertNotNull(fast.peak)
        assertEquals(1, fast.map.rows.size)
        assertTrue(fast.levelsDb.all { it == SPECTRUM_FLOOR_DB })
    }

    /** Reset and Peak toggles clear stale peak curves from a frozen graph. */
    @Test
    fun frozenGraphClearsPeakHoldOnResetAndPeakToggle() = runTest {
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
        val tone = sine(47.0 * sampleRate / 1024, 1024)

        capture.send(tone)
        runCurrent()
        assertNotNull(viewModel.fastState.value.peakHold)
        viewModel.setSpectrumFrozen(true)
        val frozen = assertNotNull(viewModel.uiState.value.frozenSpectrum)
        assertNotNull(frozen.peakHold)
        val frozenLevels = frozen.levelsDb.copyOf()

        viewModel.resetPeakHold()
        runCurrent()
        assertNull(viewModel.fastState.value.peakHold)
        val frozenAfterReset = assertNotNull(viewModel.uiState.value.frozenSpectrum)
        assertNull(frozenAfterReset.peakHold)
        assertTrue(frozenLevels.contentEquals(frozenAfterReset.levelsDb))

        // The map keeps receiving rows and live peak hold accumulates while
        // the graph stays frozen; the frozen curve stays clear.
        val rowsBefore = viewModel.fastState.value.map.rows.size
        capture.send(tone.copyOfRange(0, 512))
        runCurrent()
        assertTrue(viewModel.fastState.value.map.rows.size > rowsBefore)
        assertNotNull(viewModel.fastState.value.peakHold)
        assertNull(viewModel.uiState.value.frozenSpectrum?.peakHold)

        viewModel.setSpectrumFrozen(false)
        capture.send(tone.copyOfRange(0, 512))
        runCurrent()
        viewModel.setSpectrumFrozen(true)
        assertNotNull(viewModel.uiState.value.frozenSpectrum?.peakHold)

        viewModel.setHoldEnabled(false)
        assertNull(viewModel.uiState.value.frozenSpectrum?.peakHold)
        viewModel.setHoldEnabled(true)
        assertNull(viewModel.uiState.value.frozenSpectrum?.peakHold)
        runCurrent()
        capture.send(tone.copyOfRange(0, 512))
        runCurrent()
        assertNotNull(viewModel.fastState.value.peakHold)
        assertNull(viewModel.uiState.value.frozenSpectrum?.peakHold)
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

    /** Dragging moves the cursor without toggling it; Reset also clears it. */
    @Test
    fun cursorDragsAndResetClearsCursor() = runTest {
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
        captures.single().send(FloatArray(1024))
        runCurrent()

        viewModel.onSpectrumTap(440f)
        viewModel.onSpectrumDrag(880f)
        val dragged = assertNotNull(viewModel.uiState.value.cursor)
        assertEquals(880f, dragged.frequencyHz, 0.01f)
        viewModel.onSpectrumDrag(1320f)
        assertEquals(1320f, viewModel.uiState.value.cursor?.frequencyHz ?: 0f, 0.01f)

        viewModel.resetPeakHold()
        assertNull(viewModel.uiState.value.cursor)
        assertNull(viewModel.fastState.value.cursorReadout)

        // Dragging never places a cursor; only a tap does.
        viewModel.onSpectrumDrag(700f)
        assertNull(viewModel.uiState.value.cursor)

        viewModel.setViewMode(SpectrumViewMode.Map)
        runCurrent()
        val rowTime = assertNotNull(viewModel.fastState.value.map.newestTimeSeconds)
        viewModel.onMapTap(500f, rowTime)
        viewModel.onMapDrag(700f, rowTime)
        val mapCursor = assertNotNull(viewModel.uiState.value.cursor)
        assertEquals(700f, mapCursor.frequencyHz, 0.01f)
        assertEquals(rowTime, mapCursor.mapTimeSeconds)
    }

    /** Freeze toggles the graph only and resets on FFT changes. */
    @Test
    fun spectrumFreezeTogglesAndClearsOnFftChange() = runTest {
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

        viewModel.setSpectrumFrozen(true)
        assertTrue(viewModel.uiState.value.spectrumFrozen)
        assertTrue(viewModel.uiState.value.isCapturing)
        viewModel.setSpectrumFrozen(false)
        assertFalse(viewModel.uiState.value.spectrumFrozen)

        viewModel.setSpectrumFrozen(true)
        repository.update { it.copy(fftSize = SpectrumFftSize.Fft2048) }
        runCurrent()
        assertFalse(viewModel.uiState.value.spectrumFrozen)
        assertNull(viewModel.uiState.value.frozenSpectrum)
    }

    /** Hold before the first frame captures the first frame when it arrives. */
    @Test
    fun freezeBeforeFirstFrameCapturesFirstFrame() = runTest {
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

        viewModel.setSpectrumFrozen(true)
        assertTrue(viewModel.uiState.value.spectrumFrozen)
        assertNull(viewModel.uiState.value.frozenSpectrum)

        val fftSize = 1024
        val frequency = 47.0 * sampleRate / fftSize
        val tone = sine(frequency, fftSize)
        captures.single().send(tone)
        runCurrent()

        val frozen = assertNotNull(viewModel.uiState.value.frozenSpectrum)
        assertEquals(frequency.toFloat(), frozen.peakFrequencyHz, 0.3f)
        val frozenLevels = frozen.levelsDb.copyOf()

        captures.single().send(FloatArray(512))
        runCurrent()
        assertSame(frozen, viewModel.uiState.value.frozenSpectrum)
        assertTrue(frozenLevels.contentEquals(frozen.levelsDb))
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

    /** Changing audio source or channel restarts capture without resetting analysis state. */
    @Test
    fun captureSourceChangeRestartsCaptureAndKeepsAnalysis() = runTest {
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
        assertEquals(1, viewModel.fastState.value.map.rows.size)

        repository.update { it.copy(audioSource = AudioSourcePreference.Mic) }
        runCurrent()
        assertTrue(captures[0].stopped)
        assertEquals(2, captures.size)
        assertTrue(captures[1].started)
        assertEquals(1, viewModel.fastState.value.map.rows.size)

        repository.update { it.copy(audioChannel = AudioChannelPreference.Right) }
        runCurrent()
        assertTrue(captures[1].stopped)
        assertEquals(3, captures.size)
        assertTrue(captures[2].started)
        assertEquals(1, viewModel.fastState.value.map.rows.size)
    }

    /** A4 reference follows live shared settings changes and ignores invalid values. */
    @Test
    fun a4ReferenceFollowsSharedSettingsChangesLive() = runTest {
        val a4 = MutableStateFlow(432f)
        val viewModel = newViewModel(
            a4Source = a4,
            captureFactory = { FakeSpectrumCapture() },
        )
        runCurrent()
        assertEquals(432f, viewModel.uiState.value.a4ReferenceHz)

        a4.value = 435f
        runCurrent()
        assertEquals(435f, viewModel.uiState.value.a4ReferenceHz)

        a4.value = Float.NaN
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

    /** Map-history updates clamp to the 2..60 s slider range and persist. */
    @Test
    fun mapHistoryUpdatesClampAndPersist() = runTest {
        val repository = newRepository()
        val viewModel = newViewModel(
            repository = repository,
            captureFactory = { FakeSpectrumCapture() },
        )
        runCurrent()

        viewModel.setMapHistorySeconds(37)
        runCurrent()
        assertEquals(37, repository.settings.value.mapHistorySeconds)

        viewModel.setMapHistorySeconds(1)
        runCurrent()
        assertEquals(2, repository.settings.value.mapHistorySeconds)

        viewModel.setMapHistorySeconds(999)
        runCurrent()
        assertEquals(60, repository.settings.value.mapHistorySeconds)
    }

    /** Starts a configured 1024-sample recording and feeds one frame. */
    private fun TestScope.prepareRecording(
        format: SpectrumRecordFormat,
        backend: FakeSpectrumRecordingBackend,
        captures: MutableList<FakeSpectrumCapture>,
        session: AppAudioSession = AppAudioSession(initialForeground = true),
    ): SpectrumViewModel {
        val repository = newRepository()
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
            recordingBackend = backend,
        )
        runCurrent()
        repository.update {
            it.copy(
                fftSize = SpectrumFftSize.Fft1024,
                overlap = SpectrumOverlap.Percent50,
                averaging = SpectrumAveraging.Off,
                recordFormat = format,
            )
        }
        runCurrent()
        activate(viewModel, session)
        viewModel.startRecording()
        runCurrent()
        captures.last().send(FloatArray(1024))
        runCurrent()
        return viewModel
    }

    /** Recording streams raw chunks to WAV and frames to the PNG model. */
    @Test
    fun recordingWritesWavAndPngWithLockedSettings() = runTest {
        val repository = newRepository()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val backend = FakeSpectrumRecordingBackend()
        val clock = TestTimeSource()
        val session = AppAudioSession(initialForeground = true)
        var permissionRequests = 0
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            timeSource = clock,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
            recordingBackend = backend,
            requestLegacyStoragePermission = { permissionRequests++ },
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

        viewModel.startRecording()
        runCurrent()
        assertTrue(viewModel.uiState.value.isRecording)
        assertEquals(1, permissionRequests)
        val recordingSession = backend.sessions.single()

        val fftSize = 1024
        val chunk = sine(47.0 * sampleRate / fftSize, fftSize)
        capture.send(chunk)
        runCurrent()
        clock += 2.seconds
        advanceTimeBy(300)
        runCurrent()
        assertEquals(2, viewModel.uiState.value.recordingElapsedSeconds)

        viewModel.stopRecording()
        runCurrent()

        assertFalse(viewModel.uiState.value.isRecording)
        val result = assertNotNull(viewModel.uiState.value.recordingResult)
        assertFalse(result.failed)
        assertEquals(
            listOf("Music/TuneKit/spectrum-fake.wav", "Pictures/TuneKit/spectrum-fake.png"),
            result.files,
        )
        assertEquals(1, recordingSession.wavChunks.size)
        assertTrue(recordingSession.wavChunks.single().contentEquals(chunk))
        assertEquals(1, recordingSession.pngModels.size)
        val model = recordingSession.pngModels.single()
        assertEquals(1, model.rows.rowCount)
        assertEquals(2f, model.durationSeconds, 0.1f)
        assertEquals(fftSize, model.fftSize)
        assertEquals(-100f, model.floorDb)
        assertEquals(SpectrumDbfsScale.Linear, model.dbfsScale)
        assertEquals(513, model.rows.row(0).levelsQ.size)
        assertTrue(recordingSession.cancelled)
        assertTrue(backend.mapBuffers.single().closed)

        viewModel.dismissRecordingResult()
        assertNull(viewModel.uiState.value.recordingResult)
    }

    /** Recording is unavailable without the microphone permission. */
    @Test
    fun recordingRequiresPermission() = runTest {
        val backend = FakeSpectrumRecordingBackend()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            audioSession = session,
            captureFactory = { FakeSpectrumCapture() },
            recordingBackend = backend,
        )
        runCurrent()
        viewModel.setScreenActive(true)
        runCurrent()

        viewModel.startRecording()
        runCurrent()

        assertFalse(viewModel.uiState.value.isRecording)
        assertTrue(backend.sessions.isEmpty())
    }

    /** Leaving the screen or backgrounding stops and finalizes recording. */
    @Test
    fun recordingStopsOnScreenLeaveAndBackground() = runTest {
        val backend = FakeSpectrumRecordingBackend()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = prepareRecording(
            format = SpectrumRecordFormat.WavAndPng,
            backend = backend,
            captures = captures,
            session = session,
        )
        assertTrue(viewModel.uiState.value.isRecording)

        viewModel.setScreenActive(false)
        runCurrent()

        assertFalse(viewModel.uiState.value.isRecording)
        assertEquals(1, backend.sessions.size)
        assertTrue(backend.sessions[0].cancelled)
        assertTrue(captures[0].stopped)
        assertNotNull(viewModel.uiState.value.recordingResult)

        viewModel.setScreenActive(true)
        runCurrent()
        assertEquals(2, captures.size)
        viewModel.startRecording()
        runCurrent()
        assertTrue(viewModel.uiState.value.isRecording)
        captures[1].send(FloatArray(512))
        runCurrent()

        session.setForeground(false)
        runCurrent()

        assertFalse(viewModel.uiState.value.isRecording)
        assertEquals(2, backend.sessions.size)
        assertTrue(backend.sessions[1].cancelled)
        assertTrue(captures[1].stopped)
        assertNotNull(viewModel.uiState.value.recordingResult)
    }

    /** FFT, overlap, averaging, scale and floor stay locked while recording. */
    @Test
    fun recordingLocksAnalysisParameters() = runTest {
        val repository = newRepository()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val backend = FakeSpectrumRecordingBackend()
        val session = AppAudioSession(initialForeground = true)
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
            recordingBackend = backend,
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
        viewModel.startRecording()
        runCurrent()

        viewModel.setFloorDb(-40f)
        viewModel.setMapHistorySeconds(45)
        runCurrent()
        assertEquals(-100f, repository.settings.value.floorDb)
        assertEquals(10, repository.settings.value.mapHistorySeconds)

        repository.update {
            it.copy(
                fftSize = SpectrumFftSize.Fft2048,
                overlap = SpectrumOverlap.Percent75,
                averaging = SpectrumAveraging.Ms1000,
                scale = SpectrumScale.Linear,
                dbfsScale = SpectrumDbfsScale.Logarithmic,
                mapHistorySeconds = 45,
            )
        }
        runCurrent()
        val locked = repository.settings.value
        assertEquals(SpectrumFftSize.Fft1024, locked.fftSize)
        assertEquals(SpectrumOverlap.Percent50, locked.overlap)
        assertEquals(SpectrumAveraging.Off, locked.averaging)
        assertEquals(SpectrumScale.Log, locked.scale)
        assertEquals(SpectrumDbfsScale.Linear, locked.dbfsScale)
        assertEquals(-100f, locked.floorDb)
        assertEquals(10, locked.mapHistorySeconds)
        assertEquals(1, captures.size)
        assertFalse(captures[0].stopped)

        viewModel.setViewMode(SpectrumViewMode.Both)
        runCurrent()
        assertEquals(SpectrumViewMode.Both, repository.settings.value.viewMode)
        assertTrue(viewModel.uiState.value.isRecording)

        viewModel.stopRecording()
        runCurrent()
        assertNotNull(viewModel.uiState.value.recordingResult)
    }

    /** WAV-only and PNG-only formats skip the other output. */
    @Test
    fun recordingFormatsSelectOutputs() = runTest {
        for (format in listOf(SpectrumRecordFormat.Wav, SpectrumRecordFormat.Png)) {
            val backend = FakeSpectrumRecordingBackend()
            val captures = mutableListOf<FakeSpectrumCapture>()
            val viewModel = prepareRecording(format, backend, captures)
            viewModel.stopRecording()
            runCurrent()
            val recordingSession = backend.sessions.single()
            val result = assertNotNull(viewModel.uiState.value.recordingResult)
            assertFalse(result.failed)
            when (format) {
                SpectrumRecordFormat.Wav -> {
                    assertEquals(1, recordingSession.wavChunks.size)
                    assertTrue(recordingSession.pngModels.isEmpty())
                    assertEquals(listOf("Music/TuneKit/spectrum-fake.wav"), result.files)
                }

                SpectrumRecordFormat.Png -> {
                    assertTrue(recordingSession.wavChunks.isEmpty())
                    assertEquals(1, recordingSession.pngModels.size)
                    assertEquals(listOf("Pictures/TuneKit/spectrum-fake.png"), result.files)
                }

                SpectrumRecordFormat.WavAndPng -> error("Unexpected format")
            }
        }
    }

    /** A new recording cannot start until the previous finalization ends. */
    @Test
    fun recordingCannotStartUntilFinalizationCompletes() = runTest {
        val backend = FakeSpectrumRecordingBackend()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val viewModel = prepareRecording(SpectrumRecordFormat.WavAndPng, backend, captures)

        viewModel.stopRecording()
        assertFalse(viewModel.uiState.value.isRecording)
        assertTrue(viewModel.uiState.value.isFinalizing)

        viewModel.startRecording()
        assertFalse(viewModel.uiState.value.isRecording)
        assertEquals(1, backend.sessions.size)

        runCurrent()
        assertFalse(viewModel.uiState.value.isFinalizing)
        assertNotNull(viewModel.uiState.value.recordingResult)

        viewModel.dismissRecordingResult()
        viewModel.startRecording()
        runCurrent()
        assertTrue(viewModel.uiState.value.isRecording)
        assertEquals(2, backend.sessions.size)
    }

    /** Finalization runs even after the ViewModel scope is cancelled. */
    @Test
    fun recordingFinalizationSurvivesCancelledViewModelScope() = runTest {
        val externalJob = Job()
        val externalScope = CoroutineScope(StandardTestDispatcher(testScheduler) + externalJob)
        val backend = FakeSpectrumRecordingBackend()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val session = AppAudioSession(initialForeground = true)
        val repository = newRepository()
        val viewModel = newViewModel(
            repository = repository,
            audioSession = session,
            captureFactory = { FakeSpectrumCapture().also { captures += it } },
            recordingBackend = backend,
            externalScope = externalScope,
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
        viewModel.startRecording()
        runCurrent()
        captures.single().send(FloatArray(1024))
        runCurrent()

        viewModel.stopRecording()
        externalJob.cancel()
        runCurrent()

        assertFalse(viewModel.uiState.value.isFinalizing)
        val result = assertNotNull(viewModel.uiState.value.recordingResult)
        assertFalse(result.failed)
        assertEquals(2, result.files.size)
        assertTrue(backend.sessions.single().cancelled)
    }

    /** A failing PNG save still reports the saved WAV and marks failure. */
    @Test
    fun recordingReportsPartialFailure() = runTest {
        val backend = FakeSpectrumRecordingBackend()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val viewModel = prepareRecording(SpectrumRecordFormat.WavAndPng, backend, captures)
        backend.sessions.single().savePngThrows = true

        viewModel.stopRecording()
        runCurrent()

        val result = assertNotNull(viewModel.uiState.value.recordingResult)
        assertTrue(result.failed)
        assertEquals(listOf("Music/TuneKit/spectrum-fake.wav"), result.files)
    }

    /** A WAV append failure is still reported even if final files save. */
    @Test
    fun recordingReportsWavAppendFailure() = runTest {
        val backend = FakeSpectrumRecordingBackend()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val viewModel = prepareRecording(SpectrumRecordFormat.WavAndPng, backend, captures)
        backend.sessions.single().appendWavThrows = true
        captures.last().send(FloatArray(1024))
        runCurrent()

        viewModel.stopRecording()
        runCurrent()

        val result = assertNotNull(viewModel.uiState.value.recordingResult)
        assertTrue(result.failed)
        assertEquals(2, result.files.size)
    }

    /** A PNG row write failure marks the recording failed without killing capture. */
    @Test
    fun recordingReportsMapRowWriteFailure() = runTest {
        val backend = FakeSpectrumRecordingBackend()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val viewModel = prepareRecording(SpectrumRecordFormat.WavAndPng, backend, captures)
        val buffer = backend.mapBuffers.single()
        buffer.addRowThrows = true
        captures.last().send(FloatArray(1024))
        runCurrent()

        assertTrue(viewModel.uiState.value.isCapturing)
        assertEquals(2, buffer.addRowCalls)

        viewModel.stopRecording()
        runCurrent()

        val result = assertNotNull(viewModel.uiState.value.recordingResult)
        assertTrue(result.failed)
        assertEquals(
            listOf("Music/TuneKit/spectrum-fake.wav", "Pictures/TuneKit/spectrum-fake.png"),
            result.files,
        )
    }

    /** Failure to open PNG rows still finalizes the WAV file. */
    @Test
    fun recordingPngRowsOpenFailureStillSavesWav() = runTest {
        val backend = FakeSpectrumRecordingBackend()
        val captures = mutableListOf<FakeSpectrumCapture>()
        val viewModel = prepareRecording(SpectrumRecordFormat.WavAndPng, backend, captures)
        backend.mapBuffers.single().openRowsThrows = true

        viewModel.stopRecording()
        runCurrent()

        val result = assertNotNull(viewModel.uiState.value.recordingResult)
        assertTrue(result.failed)
        assertEquals(listOf("Music/TuneKit/spectrum-fake.wav"), result.files)
        val session = backend.sessions.single()
        assertEquals(1, session.finishWavCalls)
        assertEquals(0, session.savePngCalls)
    }

    /** Failure to open the platform session surfaces as an error result. */
    @Test
    fun recordingOpenFailureReportsError() = runTest {
        val backend = FakeSpectrumRecordingBackend().apply { failOpen = true }
        val captures = mutableListOf<FakeSpectrumCapture>()
        val viewModel = prepareRecording(SpectrumRecordFormat.Wav, backend, captures)

        assertFalse(viewModel.uiState.value.isRecording)
        val result = assertNotNull(viewModel.uiState.value.recordingResult)
        assertTrue(result.failed)
        assertTrue(result.files.isEmpty())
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
