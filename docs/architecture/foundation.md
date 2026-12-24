# Архитектура: аудио, настройки и жизненный цикл экранов

Общие подсистемы, на которых работают все инструменты TuneKit (тюнер, анализатор спектра, генератор частоты).

## Аудио-сессия и разрешения

- `shared/src/commonMain/kotlin/org/lisdev/tunekit/core/audio/AppAudioSession.kt`
  - `class AppAudioSession(initialPermission, initialForeground)` с `StateFlow<MicrophonePermissionStatus> permission` и `StateFlow<Boolean> foreground`; методы `updatePermission(status)`, `setForeground(active)`.
  - `val appAudioSession: AppAudioSession` — process-wide экземпляр.
- `androidApp/src/main/kotlin/org/lisdev/tunekit/MainActivity.kt` — единственное место, которое сообщает состояние разрешения и foreground/background. Результат запроса `RECORD_AUDIO`, перепроверка гранта в `onResume` и `repeatOnLifecycle(STARTED)` пишут в `appAudioSession`; логики конкретных инструментов в Activity нет.
- `MicrophonePermissionBridge` запрашивает разрешение и открывает системные настройки; `LegacyStoragePermissionBridge` используется записью спектрометра на API 24–28.
- `ui/components/MicrophonePermissionDialog.kt` — общий permission-попап со строками `mic_permission_*`.
- Мок-режима нет: без разрешения инструменты не показывают синтетические данные как измерение. Грант, выданный в любой момент после старта, сразу включает захват.

## Жизненный цикл экранов

- `core/app/ScreenActivationAware.kt` — интерфейс `setScreenActive(active: Boolean)`; его реализуют ViewModel инструментов.
- `ui/components/ScreenActivityEffect.kt` — `@Composable fun ScreenActivityEffect(target: ScreenActivationAware?)`: вызывает `setScreenActive(true)` при входе экрана в композицию и `false` при уходе с вкладки.
- `viewModel()` в Compose activity-scoped: без `ScreenActivityEffect` ViewModel живёт после перехода на другую вкладку, и микрофон/вывод звука продолжают работать.
- Захват/вывод активен только при `screenActive && appAudioSession.foreground` и (для микрофонных инструментов) `permission == Granted`.
- Тюнер и спектрометр: при возврате на экран/в foreground захват возобновляется автоматически. Генератор: при уходе с экрана/в фон звук останавливается и не возобновляется автоматически — нужен повторный `Play` или нажатие клавиши.

## Настройки и хранение

- Общие настройки приложения (`AppSettings`: `AppLanguage`, `NoteNaming`) хранятся в `app.preferences_pb` под ключами `language` и `note_naming`. Язык применяется через `AppEnvironment` (`ui/locale/`), конвенция названий нот — через `LocalNoteNaming` (`ui/notes/`).
- У каждого инструмента свой DataStore-файл и JSON-документ под отдельным ключом:

| Инструмент | Файл DataStore | Ключ | Модель и codec | Репозиторий |
|---|---|---|---|---|
| Тюнер | `tuner.preferences_pb` | `tuner_state` | `TunerSettings`, `TunerPersisted.kt` | `TuningRepository` (`TunerSettingsGraph`) |
| Спектрометр | `spectrum.preferences_pb` | `spectrum_state` | `SpectrumSettings`, `SpectrumPersisted.kt` | `SpectrumSettingsRepository` (`SpectrumSettingsGraph`) |
| Генератор | `generator.preferences_pb` | `generator_state` | `GeneratorSettings`, `GeneratorPersisted.kt` | `GeneratorSettingsRepository` (`GeneratorSettingsGraph`) |

- Один process-wide репозиторий на инструмент через `*SettingsGraph.repository`; не создавать второй экземпляр стора в фиче. `TunerSettingsGraph.observeA4Reference()` отдаёт живую опорную A4 спектрометру и генератору.
- Общий контракт репозиториев: `StateFlow`, идемпотентный `load()`, правки до завершения загрузки буферизуются и применяются поверх загруженного состояния; ошибка чтения навсегда закрывает persistence gate (в памяти остаются дефолты, запись запрещена); trailing debounce 300 мс; `flush()` в `onCleared()`; `resetToDefaults()`.
- `SettingsScreen`: секции `Tuner` (алгоритм определения высоты), `Spectrum` (FFT, перекрытие, усреднение, шкалы частот и dBFS, удержание пиков, формат записи), затем язык, конвенция названий нот, сброс и «О программе». При переходе с вкладки инструмента `App.kt` передаёт `initialSection`, и экран прокручивается к якорю; у генератора все настройки на своём экране.
- Общий сброс сбрасывает настройки тюнера, спектрометра и генератора.

## Аудио-ввод и вывод

- `core/audio/AudioFormatSpec.kt` — единый формат: 44.1 кГц, моно, 16-bit PCM.
- `AudioCapture` (`expect/actual`, Android — `AudioRecord`): чанки по 512 сэмплов (~11.6 мс), ограниченный канал ёмкостью 4 с вытеснением старейшего чанка, пул буферов (`recycle`). Источник выбирается с fallback: `UNPROCESSED` (если поддерживается) → `VOICE_RECOGNITION` → `MIC`; выбор и причины пропуска пишутся в телеметрию `audio`.
- `AudioOutput` (`expect/actual`, Android — `AudioTrack`): `start(fill)` / `stop()`, `bufferDurationMs`. Колбэк `fill` вызывается из выделенного output-потока и обязан заполнить весь буфер значениями `-1f..1f`; выход клампит и конвертирует в PCM16. Один активный стрим на инстанс, `stop()` потокобезопасен; исключение из `fill` завершает стрим.
- Android-реализация `AudioOutput`: `MODE_STREAM`, `USAGE_MEDIA`, `CONTENT_TYPE_MUSIC`, чанк 256 сэмплов (~5.8 мс), попытка low-latency буфера с fallback на безопасный буфер платформы; телеметрия `output` (`start`, `stats`, `stop`, `write_error`, `error`).
- `DebugTelemetry` (`core/telemetry/`) активна только в debuggable-сборке; категории `audio`, `engine`, `vm`, `spectrum`, `generator`, `output`. В debug на Android `DebugAudioRecorder` пишет PCM-дампы сессий захвата в `files/telemetry/capture-*.pcm` (до 64 МБ на файл, хранятся 4 последних).

## Проверки

- `./gradlew ktlintCheck` — стиль (ktlint 2.0.0, `intellij_idea`, лимит строки 120).
- `./gradlew :shared:allTests` — юнит-тесты (`commonTest`, `androidHostTest`).
- `./gradlew :androidApp:assembleDebug` — сборка приложения.
