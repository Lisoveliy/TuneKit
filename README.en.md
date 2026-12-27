<p align="center">
  <img src="tunekit-logo.png" alt="TuneKit logo" width="180">
</p>

# TuneKit

A set of sound tools for Android.

[Русский](./README.md)

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/en/tuner-auto.png" width="260" alt="Tuner"><br><sub>Tuner</sub></td>
    <td align="center"><img src="docs/screenshots/en/spectrum.png" width="260" alt="Spectrum analyzer"><br><sub>Spectrum analyzer</sub></td>
    <td align="center"><img src="docs/screenshots/en/generator.png" width="260" alt="Frequency generator"><br><sub>Frequency generator</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/en/generator-synth.png" width="260" alt="Generator: synth"><br><sub>Generator: synth</sub></td>
    <td align="center"><img src="docs/screenshots/en/settings.png" width="260" alt="Settings"><br><sub>Settings</sub></td>
    <td align="center"><img src="docs/screenshots/en/noisemeter.png" width="260" alt="Sound level meter"><br><sub>Sound level meter</sub></td>
  </tr>
</table>

## Features

### Tuner

- Detects pitch from the microphone in real time and shows the deviation from the reference note in cents and hertz.
- ±50 cent scale: a smooth marker, a fading trail and a green highlight when the note is within the in-tune threshold.
- Two modes: chromatic (nearest note) and auto by tuning (nearest note of the selected tuning).
- Built-in tunings: guitar (E Standard, C# Standard, Drop D, Open G, Drop A, Drop B, 7-string E Standard), bass (E Standard), ukulele (G C E A).
- Custom tunings: create, edit and delete; notes are added by name and octave or by frequency in hertz.
- Adjustable in-tune threshold in cents (default ±5 cents) and an audible signal when in tune.
- Settings and custom tunings persist between app launches.

### Spectrum analyzer

- Shows the microphone spectrum in real time from 20 Hz to 20 kHz.
- Three display modes: the “Spectrum” graph, the “Map” spectrogram and the combined “S+M” mode; the interface adapts to portrait and landscape.
- Logarithmic (20 Hz – 20 kHz) or linear (0 – 20 kHz) frequency scale.
- Main peak: frequency, nearest note (using the shared A4 reference from settings) and level in dBFS.
- Peak hold with an adjustable hold time (1, 5, 10, 30 seconds or infinite) and smooth decay; “Peak”, “Hold” (freezes the graph and readings) and “Reset” buttons.
- Cursor: tap the graph or map to place it and drag to move it; it shows the frequency, level and, on the map, the row age.
- The lower bound of the level scale is adjusted by swiping up or down on the left side of the graph (−120 to −40 dBFS).
- The estimated measurement latency is shown right on the screen.
- Recording: a microphone WAV file and a PNG map of the entire recording; files are saved to `Music/TuneKit` and `Pictures/TuneKit`. Recording stops automatically when leaving the screen, and its parameters are locked while recording.
- Analysis details (FFT size), overlap, averaging, frequency and dBFS scales, peak hold time and recording format are configured in “Settings → Spectrum”; the scale floor and map history length are adjusted by sliders right on the screen.

### Frequency generator

- Generates a tone at the selected frequency from 20 Hz to 20 kHz: sine, square, saw and triangle.
- Logarithmic frequency scale with tap and drag, precise keyboard input and an adjustment step.
- Synth mode: a one-octave keyboard in portrait and two octaves in landscape, with smooth glissando.
- Keyboard notes follow the shared A4 reference from settings, and note names use the selected note naming convention.
- Parameters (frequency, waveform, step) persist between app launches.

### Sound level meter

- Measures the sound level from the microphone in real time in dB SPL with A/C/Z frequency weighting and Fast/Slow/Impulse time weighting (the time constants are shown on the tabs: 125 ms, 1 s and 35/1500 ms).
- Shows the current level, equivalent level (Leq), maximum, minimum and peak, plus a level history graph with an adjustable window (5–120 s) and scale floor (20–100 dB SPL) controlled by sliders along the graph edges.
- Two horizontal dB meters: left and right channel levels or the selected channel in dB SPL/dBFS; in stereo you can choose Sum, L or R.
- Calibration against an external reference in 3 seconds or manually with a single offset K; a warning when capturing from a processed MIC source.
- Audio source and channel settings (Sum / L / R) for the tuner, spectrum analyzer and sound level meter live in the shared General section; the noise meter channel is selected on its own screen.

### General settings

- App language: System, English or Русский.
- A4 reference frequency (415–466 Hz), shared by the tuner, spectrum analyzer and generator.
- Note naming convention: letter names (`C D E`) or solfège (`Do Re Mi` / `До Ре Ми`).
- Audio capture settings for the tuner, spectrum analyzer and sound level meter: audio source (Auto, UNPROCESSED, VOICE_RECOGNITION, MIC) and channel (Sum, Left, Right).
- Tuner, spectrum and sound level meter (calibration) settings sections, reset of all settings, plus the app version and information.

### Planned

- Metronome and chord analyzer; in the future — measurement of room impulse response, frequency and phase response using a sweep, and possibly a voice recorder. See [ROADMAP](./docs/ROADMAP.md) for details and [`docs/tools/`](./docs/tools/) for tool specifications.

## Build

- Android app: `./gradlew :androidApp:assembleDebug`
- Release APK: `./gradlew :androidApp:assembleRelease`
- Tests: `./gradlew :shared:allTests`
- Linter: `./gradlew ktlintCheck` (auto-format: `./gradlew ktlintFormat`)

## Structure

- [/shared](./shared/src) — shared logic and UI (`commonMain`), Android-specific code (`androidMain` via `expect/actual`).
  - `core/dsp/` — signal processing;
  - `core/music/` — notes, cents, tunings;
  - `core/audio/` — audio capture (mono and stereo) and playback;
  - `core/settings/` — tool settings;
  - `core/telemetry/` — debug telemetry and PCM dump recording;
  - `features/<tool>/` — screen and ViewModel of a single tool;
  - `features/settings/` — shared settings screen (language, note names, capture settings, Tuner/Spectrum/Noise sections, reset);
  - `ui/navigation/`, `ui/components/`, `ui/notes/`, `ui/locale/`, `ui/theme/` — navigation, shared components, note labels, localization and theme.
- [/androidApp](./androidApp) — Android entry point.

## Documentation

- [ROADMAP](./docs/ROADMAP.md) — development plan (in Russian).
- Tool specifications (in Russian): [Tuner](./docs/tools/tuner.md), [Spectrum analyzer](./docs/tools/spectrum.md), [Frequency generator](./docs/tools/generator.md), [Sound level meter](./docs/tools/noisemeter.md).
- Architecture (in Russian): [PitchDetector](./docs/architecture/pitch-detector.md), [audio, settings and screen lifecycle](./docs/architecture/foundation.md).
- Coding conventions — in [AGENTS.md](./AGENTS.md).

## License

TuneKit is distributed under the GNU Affero General Public License v3.0 or later (`AGPL-3.0-or-later`) — see [LICENSE](./LICENSE) for the full text.

The license applies to all versions of TuneKit in this repository, including all previous commits.

The Fira Code font is distributed under the SIL Open Font License 1.1 — see [licenses/FiraCode-OFL.txt](./licenses/FiraCode-OFL.txt).
