# Бэкенды определения высоты (PitchDetector)

Абстракция отделяет алгоритм оценки основной частоты (F0) от потокового движка тюнера и UI. Сейчас подключены два бэкенда — `YinPitchDetector` (по умолчанию) и `FftPitchDetector` — и добавление нового (например, ИИ-детектора нот) не требует переписывать `TunerMeasurementEngine`, `TunerViewModel` или экран.

## Контракт

`shared/src/commonMain/kotlin/org/lisdev/tunekit/core/dsp/PitchDetector.kt`:

- `enum class PitchAlgorithm { Yin, Fft }` — выбор алгоритма, сохраняется в `TunerSettings.pitchAlgorithm` и передаётся в `createPitchDetector`.
- `interface PitchDetector`:
  - `val windowSize: Int` — длина окна анализа в сэмплах; движок строит `CaptureWindow` по этому размеру (YIN — 4410, FFT — 8192).
  - `fun analyze(samples: FloatArray, sampleRate: Int, expectedFrequencyHz: Float? = null): PitchAnalysis` — анализ одного окна; `expectedFrequencyHz` — подсказка текущей трекаемой высоты (для narrow-band continuation и проверки присутствия фундаментала).
- `data class PitchCandidate(frequencyHz, quality)` — оценка и уверенность `0..1` (выше лучше; равна `1 − normalizedDifference`, общая шкала для YIN и FFT).
- `data class PitchAnalysis(primary, continuation, expectedPitchPresent)`:
  - `primary` — результат полного поиска;
  - `continuation` — результат поиска около подсказки (должен быть заполнен только при принятом continuation);
  - `expectedPitchPresent` — присутствует ли спектральная 1×-составляющая ожидаемой ноты.

Детектор владеет переиспользуемыми scratch-буферами и не потокобезопасен: один экземпляр на измерительный конвейер.

## Что остаётся общим (движок)

`TunerMeasurementEngine` отвечает за:

- скользящее окно (`CaptureWindow`, шаг `ANALYSIS_HOP = 1024`, ~43 кадра/с);
- RMS-гейты с гистерезисом (0.003 в покое / 0.0004 при трекинге);
- выбор между continuation и primary, отсев гармоник/субгармоник по отношению к трекаемой высоте;
- сглаживание (`FrequencySmoother` с octave guard), hold 0.15 с, сброс состояния в тишине.

UI и ViewModel знают только `PitchAlgorithm`: секция Settings → «Тюнер» (`TunerSettingsSection`) → `SettingsViewModel.updateTunerAlgorithm` → общий репозиторий настроек; `TunerViewModel` слушает изменения настроек и перезапускает `AudioTunerMeasurementSource` с новым детектором. `TunerMeasurementSource` отдаёт кадры `PitchFrame(frequencyHz)` и о бэкенде ничего не знает.

## Как добавить новый бэкенд (FFT/ИИ/…)

1. Реализовать `PitchDetector` в `core/dsp` (свой `windowSize`, буферы без аллокаций на кадр, `analyze` возвращает `PitchAnalysis`).
2. Добавить значение в `PitchAlgorithm` и ветку в `createPitchDetector`.
3. Это автоматически даст выбор в `AudioTunerMeasurementSource`; в секции Settings → «Тюнер» (`TunerSettingsSection`) сейчас явные опции YIN/FFT с динамическим описанием — для нового алгоритма добавить третью опцию, ветку описания и строки локализации `tuner_algorithm_*`.
4. Персистентность уже общая: `TunerSettingsDto.pitchAlgorithm` хранит имя enum; неизвестное значение читается как `Yin`.
5. Тесты: синтетические синусы на диапазоне 21 Гц – 4.1 кГц (`PITCH_MAX_FREQUENCY_HZ = 4100`, номинальный потолок 4 кГц), тишина/шум, continuation/гармоники (по образцу `FftPitchDetectorTest` и `YinTest`) + прогон реальных PCM из `commonTest/resources/pcm/` через `RealRecordingTunerTest` (детект всех нот и отсутствие октавных уходов). Общий контракт качества — медиана ошибки ≤ 15 центов, ≥ 12 кадров на ноту, допуск 30 центов.
6. Документацию инструмента (`docs/tools/tuner.md`) обновить характеристиками бэкенда (окно, алгоритм, ограничения); UI/движок не трогаются.

## Текущие бэкенды

- **YIN** (`YinPitchDetector` → `Yin`): окно 4410, time-domain CMNDF, порог 0.10, continuation ±100 центов/порог 0.30, Goertzel/Hann спектральный гейт 1×.
- **FFT** (`FftPitchDetector`): окно 8192, zero-pad до FFT 16384, автокорреляция через два `Radix2Fft` (спектр мощности → обратное преобразование), CMNDF и параболическая интерполяция, те же continuation/спектральный гейт. Требует больше времени на кадр и даёт задержку окна ~186 мс против ~100 мс у YIN.
