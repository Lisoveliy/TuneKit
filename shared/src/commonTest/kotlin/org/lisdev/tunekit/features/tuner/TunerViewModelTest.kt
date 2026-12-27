package org.lisdev.tunekit.features.tuner

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.lisdev.tunekit.core.audio.AudioChannelPreference
import org.lisdev.tunekit.core.audio.AudioSourcePreference
import org.lisdev.tunekit.core.audio.HitSignal
import org.lisdev.tunekit.core.audio.MicrophonePermissionStatus
import org.lisdev.tunekit.core.dsp.PitchAlgorithm
import org.lisdev.tunekit.core.music.Note
import org.lisdev.tunekit.core.music.NoteName
import org.lisdev.tunekit.core.settings.AppSettings
import org.lisdev.tunekit.core.settings.AppSettingsLoadResult
import org.lisdev.tunekit.core.settings.AppSettingsRepository
import org.lisdev.tunekit.core.settings.FakeAppSettingsStore
import org.lisdev.tunekit.core.settings.TunerMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource

/**
 * Tests for [TunerViewModel] with a deterministic measurement source and a
 * virtual-time dispatcher; no microphone, Android runtime or
 * `Dispatchers.Main` is involved.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TunerViewModelTest {

    @Test
    fun appliesPitchFramesFromTheInjectedSource() = runTest {
        val viewModel = createViewModel(
            source = MockTunerSource(listOf(PitchFrame(440f))),
        )
        runCurrent()

        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()

        val measurement = viewModel.measurement.value
        assertEquals(TunerStatus.InTune, measurement.status)
        assertEquals(440f, measurement.currentFrequency)
        assertEquals(Note(NoteName.A, 4), measurement.targetNote)
        assertEquals(440f, measurement.targetFrequency)
        assertEquals(1, measurement.trail.size)
        assertEquals(measurement.centsOffset, measurement.trail.single().cents)
        assertTrue(measurement.trail.single().inTune)
    }

    @Test
    fun a4ReferenceFromSharedSettingsTunesTheTarget() = runTest {
        val appSettings = AppSettingsRepository(
            FakeAppSettingsStore().apply {
                loadResult = AppSettingsLoadResult.Loaded(AppSettings(a4Reference = 432f))
            },
            persistScope = backgroundScope,
        )
        val viewModel = createViewModel(
            source = MockTunerSource(listOf(PitchFrame(432f))),
            appSettings = appSettings,
        )
        runCurrent()

        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()

        val measurement = viewModel.measurement.value
        assertEquals(Note(NoteName.A, 4), measurement.targetNote)
        assertEquals(432f, measurement.targetFrequency)
        assertEquals(TunerStatus.InTune, measurement.status)
    }

    @Test
    fun automaticModeReportsTheTuningNoteIndex() = runTest {
        val viewModel = createViewModel(
            source = MockTunerSource(listOf(PitchFrame(110f))),
        )
        runCurrent()
        viewModel.setMode(TunerMode.AutoByTuning)

        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()

        val measurement = viewModel.measurement.value
        assertEquals(Note(NoteName.A, 2), measurement.targetNote)
        assertEquals(1, measurement.tuningNoteIndex)
        assertEquals(TunerStatus.InTune, measurement.status)
    }

    @Test
    fun silentFrameSwitchesToSilence() = runTest {
        val source = ControllableTunerSource()
        val viewModel = createViewModel(source = source)
        runCurrent()

        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()

        source.send(PitchFrame(440f))
        runCurrent()
        assertEquals(TunerStatus.InTune, viewModel.measurement.value.status)

        source.send(PitchFrame(null))
        runCurrent()

        val measurement = viewModel.measurement.value
        assertEquals(TunerStatus.Silence, measurement.status)
        assertEquals(1, measurement.trail.size)
        // The last reading was In-Tune: the green highlight stays latched
        // after the sound disappeared.
        assertTrue(measurement.isInTuneLit)
    }

    @Test
    fun silenceAfterTrackingDoesNotLatchInTune() = runTest {
        val source = ControllableTunerSource()
        val viewModel = createViewModel(source = source)
        runCurrent()
        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()

        source.send(PitchFrame(460f))
        runCurrent()
        assertEquals(TunerStatus.Tracking, viewModel.measurement.value.status)

        source.send(PitchFrame(null))
        runCurrent()
        assertEquals(TunerStatus.Silence, viewModel.measurement.value.status)
        assertTrue(!viewModel.measurement.value.isInTuneLit)
    }

    @Test
    fun trailIsCappedAtTheRetentionLimit() = runTest {
        val viewModel = createViewModel(
            source = MockTunerSource(List(150) { PitchFrame(440f) }),
        )
        runCurrent()

        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()

        assertEquals(TunerTrail.MAX_POINTS, viewModel.measurement.value.trail.size)
    }

    @Test
    fun trailDropsExpiredPointsBeforeAppending() = runTest {
        val clock = TestTimeSource()
        val source = ControllableTunerSource()
        val viewModel = createViewModel(source = source, timeSource = clock)
        runCurrent()

        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()

        source.send(PitchFrame(440f))
        runCurrent()
        assertEquals(1, viewModel.measurement.value.trail.size)

        clock += TunerTrail.MAX_AGE + 1.seconds
        source.send(PitchFrame(442f))
        runCurrent()

        val measurement = viewModel.measurement.value
        assertEquals(1, measurement.trail.size)
        assertEquals(measurement.centsOffset, measurement.trail.single().cents)
    }

    @Test
    fun leavingTheScreenStopsTheActiveCapture() = runTest {
        val source = ControllableTunerSource()
        val viewModel = createViewModel(source = source)
        runCurrent()

        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()
        source.send(PitchFrame(440f))
        runCurrent()
        assertEquals(TunerStatus.InTune, viewModel.measurement.value.status)

        viewModel.setScreenActive(false)
        runCurrent()

        assertTrue(source.stopped)
    }

    @Test
    fun retriesAfterDeviceStartupFailure() = runTest {
        var attempts = 0
        val viewModel = TunerViewModel(
            repository = TuningRepository(FakeTunerStore(), persistScope = backgroundScope),
            appSettings = AppSettingsRepository(FakeAppSettingsStore(), persistScope = backgroundScope),
            sourceFactory = {
                attempts += 1
                if (attempts == 1) {
                    object : TunerMeasurementSource {
                        override fun frames(): Flow<PitchFrame> = flow {
                            throw IllegalStateException("AudioRecord initialization failed")
                        }

                        override fun stop() = Unit
                    }
                } else {
                    MockTunerSource(listOf(PitchFrame(440f)))
                }
            },
            signal = RecordingSignal(),
            permissionGranted = { true },
            measurementDispatcher = StandardTestDispatcher(testScheduler),
            externalScope = backgroundScope,
        )
        runCurrent()

        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()
        assertEquals(1, attempts)

        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(2, attempts)
        assertEquals(TunerStatus.InTune, viewModel.measurement.value.status)
    }

    @Test
    fun changingPitchAlgorithmPersistsAndRestartsMeasurement() = runTest {
        val repository = TuningRepository(FakeTunerStore(), persistScope = backgroundScope)
        var attempts = 0
        val viewModel = TunerViewModel(
            repository = repository,
            appSettings = AppSettingsRepository(FakeAppSettingsStore(), persistScope = backgroundScope),
            sourceFactory = {
                attempts += 1
                MockTunerSource(listOf(PitchFrame(440f)))
            },
            signal = RecordingSignal(),
            permissionGranted = { true },
            measurementDispatcher = StandardTestDispatcher(testScheduler),
            externalScope = backgroundScope,
        )
        runCurrent()
        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()
        assertEquals(1, attempts)

        viewModel.setPitchAlgorithm(PitchAlgorithm.Fft)
        runCurrent()
        assertEquals(PitchAlgorithm.Fft, repository.state.value.settings.pitchAlgorithm)
        assertEquals(2, attempts)

        // Selecting the already active algorithm must not restart the capture.
        viewModel.setPitchAlgorithm(PitchAlgorithm.Fft)
        runCurrent()
        assertEquals(2, attempts)
    }

    @Test
    fun changingAudioSourceOrChannelRestartsMeasurement() = runTest {
        val repository = TuningRepository(FakeTunerStore(), persistScope = backgroundScope)
        var attempts = 0
        val viewModel = TunerViewModel(
            repository = repository,
            appSettings = AppSettingsRepository(FakeAppSettingsStore(), persistScope = backgroundScope),
            sourceFactory = {
                attempts += 1
                MockTunerSource(listOf(PitchFrame(440f)))
            },
            signal = RecordingSignal(),
            permissionGranted = { true },
            measurementDispatcher = StandardTestDispatcher(testScheduler),
            externalScope = backgroundScope,
        )
        runCurrent()
        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()
        assertEquals(1, attempts)

        repository.updateSettings { it.copy(audioSource = AudioSourcePreference.Mic) }
        runCurrent()
        assertEquals(2, attempts)

        repository.updateSettings { it.copy(audioChannel = AudioChannelPreference.Right) }
        runCurrent()
        assertEquals(3, attempts)

        // Unrelated settings updates must not restart the capture.
        repository.updateSettings { it.copy(soundOnHit = true) }
        runCurrent()
        assertEquals(3, attempts)
    }

    @Test
    fun beepPlaysOnceWhenEnteringInTune() = runTest {
        val signal = RecordingSignal()
        val viewModel = createViewModel(
            source = MockTunerSource(listOf(PitchFrame(440f), PitchFrame(440f))),
            signal = signal,
        )
        runCurrent()
        viewModel.setSoundOnHit(true)

        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()

        assertEquals(1, signal.beeps)
    }

    @Test
    fun inTuneHoldsThroughSmallOvershootThenLeaves() = runTest {
        val source = ControllableTunerSource()
        val viewModel = createViewModel(source = source)
        runCurrent()
        viewModel.setScreenActive(true)
        viewModel.setMicrophonePermission(MicrophonePermissionStatus.Granted)
        runCurrent()

        source.send(PitchFrame(440f))
        runCurrent()
        assertEquals(TunerStatus.InTune, viewModel.measurement.value.status)

        // +5.9 cents: just outside the default ±5c threshold, inside the
        // hysteresis margin, so the green state must stay lit.
        source.send(PitchFrame(441.5f))
        runCurrent()
        assertEquals(TunerStatus.InTune, viewModel.measurement.value.status)

        // +9.8 cents: beyond threshold + hysteresis, green must clear.
        source.send(PitchFrame(442.5f))
        runCurrent()
        assertEquals(TunerStatus.Tracking, viewModel.measurement.value.status)
    }

    private fun TestScope.createViewModel(
        source: TunerMeasurementSource,
        signal: HitSignal = RecordingSignal(),
        timeSource: TimeSource = TimeSource.Monotonic,
        appSettings: AppSettingsRepository = AppSettingsRepository(
            FakeAppSettingsStore(),
            persistScope = backgroundScope,
        ),
    ): TunerViewModel {
        val repository = TuningRepository(FakeTunerStore(), persistScope = backgroundScope)
        return TunerViewModel(
            repository = repository,
            appSettings = appSettings,
            sourceFactory = { source },
            signal = signal,
            permissionGranted = { true },
            measurementDispatcher = StandardTestDispatcher(testScheduler),
            externalScope = backgroundScope,
            timeSource = timeSource,
        )
    }

    /** Cold source whose frames are pushed by the test one by one. */
    private class ControllableTunerSource : TunerMeasurementSource {

        private val channel = Channel<PitchFrame>(Channel.UNLIMITED)

        var stopped = false
            private set

        override fun frames(): Flow<PitchFrame> = channel.receiveAsFlow()

        fun send(frame: PitchFrame) {
            check(!stopped && channel.trySend(frame).isSuccess) { "The source was stopped" }
        }

        override fun stop() {
            stopped = true
            channel.close()
        }
    }

    /** [HitSignal] double counting the requested beeps. */
    private class RecordingSignal : HitSignal {

        var beeps = 0
            private set

        override fun playHitBeep() {
            beeps += 1
        }

        override fun cancel() = Unit
    }
}
