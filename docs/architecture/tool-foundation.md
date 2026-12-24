# Handoff: фундамент для Spectrum и Generator

Документ для следующего агента/разработчика, который будет реализовывать анализатор спектра и генератор частоты в TuneKit. Описывает, что уже готово в ветке `feature/tool-foundation`, какие архитектурные правила соблюдать и в каком порядке делать фичи.

Спецификации инструментов:
- `docs/tools/spectrum.md` (подтверждена)
- `docs/tools/generator.md` (draft)
- `docs/ROADMAP.md`

## Что уже готово в фундаменте

### 1. Общая аудио-сессия и жизненный цикл экранов

- `shared/src/commonMain/kotlin/org/lisdev/tunekit/core/audio/AppAudioSession.kt`
  - `class AppAudioSession(initialPermission, initialForeground)`:
    - `permission: StateFlow<MicrophonePermissionStatus>`
    - `foreground: StateFlow<Boolean>`
    - `updatePermission(status)`, `setForeground(active)`
  - `val appAudioSession: AppAudioSession` — process-wide экземпляр, который слушает платформенный entry point.
- `androidApp/.../MainActivity.kt` теперь **не знает про `TunerViewModel`**: результат запроса разрешения, `onResume` и lifecycle (`repeatOnLifecycle(STARTED)`) пишутся в `appAudioSession`. Это единственное место, которое сообщает разрешение и foreground для всех инструментов.
- `shared/.../core/app/ScreenActivationAware.kt` — интерфейс `setScreenActive(active: Boolean)` для ViewModel инструмента.
- `shared/.../ui/components/ScreenActivityEffect.kt` — `@Composable fun ScreenActivityEffect(target: ScreenActivationAware?)`: вызывает `setScreenActive(true)` при входе экрана в композицию и `false` при уходе с вкладки. `TunerViewModel` уже реализует интерфейс, `TunerScreen` вызывает эффект. Это важно, потому что `viewModel()` в Compose activity-scoped: без эффекта ViewModel живёт после перехода на другую вкладку, и микрофон/звук не останавливаются.
- `shared/.../ui/components/MicrophonePermissionDialog.kt` — общий permission-попап (использует строки `mic_permission_*` в `values*/strings.xml`); тюнер уже переведён на него.
- Тюнер после рефакторинга: захват разрешён только при `screenActive && audioSession.foreground && permissionGranted`; при уходе с вкладки/в фон захват останавливается, при возврате возобновляется. Permission-статус обновляется через коллектор `audioSession.permission`, свежий грант перезапускает захват.

**Как это использовать в Spectrum (микрофонный инструмент):**

1. В `SpectrumViewModel` принять `audioSession: AppAudioSession = appAudioSession` (в тестах передавать свой `AppAudioSession(initialForeground = true)`); реализовать `ScreenActivationAware`.
2. В `SpectrumScreen` вызвать `ScreenActivityEffect(viewModel)`; показывать `MicrophonePermissionDialog` из общего компонента, статус брать из `audioSession.permission` (или из своего state, который его зеркалит).
3. Держать захват запущенным только при `screenActive && foreground && permission == Granted`; при снятии условия звать `AudioCapture.stop()` / отменять корутину. На возврат экрана/foreground захват возобновляется автоматически (как у тюнера).
4. Для тестов ViewModel использовать `internal` конструктор с инъекцией источника/сессии и `StandardTestDispatcher`/`TestScope.backgroundScope`, как в `TunerViewModelTest`.

**Как это использовать в Generator (вывод звука):**

1. `GeneratorViewModel` реализует `ScreenActivationAware`; экран вызывает `ScreenActivityEffect(viewModel)`.
2. Наблюдать `audioSession.foreground`: при `screenActive == false` или `foreground == false` вызывать `output.stop()` и **не** возобновлять воспроизведение автоматически при возврате (по спецификации генератора). Повторный `Play` запускает стрим заново с текущими параметрами.
3. `AudioOutput` не требует `RECORD_AUDIO`.

### 2. Настройки Spectrum, общий Settings и якоря

- `shared/.../core/settings/SpectrumSettings.kt` — доменная модель настроек:
  - enum'ы: `SpectrumViewMode` (`Spectrum`, `Map`, `Both`), `SpectrumFftSize` (`Fft1024`…`Fft8192`, свойство `samples`), `SpectrumOverlap` (`Percent50`, `Percent75`, `hopSamples(fftSize)`), `SpectrumAveraging` (`Off`, `Ms50`, `Ms100`, `Ms300`, `Ms1000`, `tauMs`), `SpectrumScale` (`Log`, `Linear`), `SpectrumPeakHold` (`Seconds1/5/10/30`, `Infinite`, `seconds: Int?`), `SpectrumMapHistory` (`Seconds5/10/30`), `SpectrumRecordFormat` (`Wav`, `Png`, `WavAndPng`).
  - `SpectrumSettings` со значениями по умолчанию из спецификации (FFT 4096, overlap 50%, averaging 100 ms, Log, floor −100 dBFS, hold 1 s, history 10 s, WAV+PNG).
  - `withFloorDb(value)` — clamp в `−120…−40` и snap к шагу 5 dB; конструктор кидает `IllegalArgumentException` вне диапазона. Пол шкалы хранится в настройках, хотя в UI это отдельный слайдер на экране спектрометра.
- `shared/.../core/settings/SpectrumStore.kt`, `SpectrumPersisted.kt`, `androidMain/.../SpectrumStore.android.kt`:
  - интерфейс `SpectrumStore`, `SpectrumLoadResult` (`Loaded` / `Empty` / `Error`), `createSpectrumStore()`.
  - Android: отдельный DataStore-файл `spectrum.preferences_pb`, ключ `spectrum_state`; JSON-документ `{"settings": {...}}`; неизвестные enum-значения и битые поля падают в дефолты, сломанный документ — `Error`; пол шкалы санитизируется.
  - Тесты: `SpectrumSettingsTest`, `SpectrumPersistedCodecTest`.
- `shared/.../features/spectrum/SpectrumSettingsRepository.kt`:
  - `internal class SpectrumSettingsRepository(store, persistScope)` с `StateFlow<SpectrumSettings>`, `load()` (идемпотентный), `update {}`, `resetToDefaults()`, `flush()`. Повторяет persistence-gate тюнера: правки до загрузки буферизуются, ошибка чтения навсегда запрещает запись, debounce 300 ms.
  - `SpectrumSettingsGraph.repository` — общий process-wide экземпляр для `SettingsViewModel` и будущего `SpectrumViewModel`. **Не создавать свой `SpectrumSettingsRepository(createSpectrumStore())` в фиче** — используйте `SpectrumSettingsGraph.repository`, иначе получите два источника правды.
  - Тесты: `SpectrumSettingsRepositoryTest`, `FakeSpectrumStore`.
- `shared/.../features/settings/`:
  - `SettingsSection` (`General`, `Spectrum`);
  - `SpectrumSettingsSection` — UI-секция настроек (FFT, overlap, averaging, scale, peak hold, history, record format); строки `spectrum_*` и `settings_section_spectrum` в `values*/strings.xml`;
  - `SettingsViewModel` получил `spectrumSettings: StateFlow`, `updateSpectrumSettings(transform)`, `resetSpectrumToDefaults()`, `flush()` в `onCleared()`;
  - `SettingsScreen(initialSection = SettingsSection.General)` — прокрутка к якорю через `BringIntoViewRequester`; `SettingsContent` содержит секцию `Spectrum` между языком и кнопкой сброса;
  - сброс настроек (`settings_reset_message`) теперь сбрасывает тюнер **и** спектр.
- `App.kt`: хранит `lastToolDestinationId` (не сбрасывается при смене языка) и передаёт `settingsInitialSection = settingsSectionFor(lastTool)` в `SettingsScreen`. Сейчас `settingsSectionFor` знает только `Tuner`/`Settings`; при добавлении `Destination.Spectrum` добавьте ветку `Destination.Spectrum -> SettingsSection.Spectrum`.

**Что осталось подключить клону в настройках:** при создании `SpectrumViewModel` взять `SpectrumSettingsGraph.repository` и вызвать `load()` (идемпотентен); писать `viewMode` и `floorDb` через `update`; в `SettingsScreen` уже есть секция; при добавлении `Destination.Spectrum` добавить маппинг якоря и обновить `DestinationTest`.

### 3. Streaming-выход для генератора

- `shared/.../core/audio/AudioOutput.kt`:
  - `interface AudioOutput { fun start(fill: (FloatArray) -> Unit); fun stop() }`
  - `expect fun createAudioOutput(): AudioOutput`
  - Формат фиксирован `AudioFormatSpec` (44.1 кГц, моно, 16-bit). Колбэк `fill` вызывается из фонового output-потока, буфер 512 сэмплов переиспользуется; колбэк обязан заполнить весь буфер значениями `-1f..1f`; выход сам клампит и конвертирует в PCM16. Один активный стрим на инстанс; `start` при активном стриме бросает `IllegalStateException`; после `stop` инстанс можно стартовать снова; исключение из `fill` завершает стрим и освобождает ресурсы.
- `shared/.../androidMain/.../AudioOutput.android.kt` — реализация на `AudioTrack` (`MODE_STREAM`, `USAGE_MEDIA`, `CONTENT_TYPE_MUSIC`), буфер `max(minBuffer, 4 × 512 frames)`, поток `TuneKitAudioOutput`, телеметрия категории `output` (`start`, `stats`, `stop`, `write_error`, `error`). `stop()` безопасен из любого потока, освобождает track и ждёт поток с таймаутом 500 ms.
- **Синтеза в фундаменте нет** — его пишет клон (см. ниже). `AudioSignal` остаётся только бипом тюнера, не трогать.

## Правила и инварианты проекта

- `commonMain` не импортирует Android/Compose-зависимости в `core/dsp`, `core/music`, `core/audio` (интерфейсы), `core/settings` (модели); платформенное — только `androidMain` через `expect/actual`.
- Новый UI-текст — только через `composeResources/values*/strings.xml` на **en и ru**; хардкод строк в коде запрещён.
- KDoc на английском для всех новых классов/методов.
- ViewModel: публичный no-arg конструктор для Compose-фабрики + `internal` конструктор с инъекцией для тестов; состояние — `StateFlow`; медленное состояние и покадровые измерения — отдельными flow, чтобы 43+ Гц не перерисовывали настройки. Для Compose Preview — хелпер, который при `LocalInspectionMode` возвращает сэмпл-стейт без `viewModel()` (в layoutlib нет рабочего `Dispatchers.Main`).
- `viewModel()` activity-scoped: любой инструмент с захватом/воспроизведением обязан гейтить работу через `ScreenActivationAware` + `ScreenActivityEffect` и `AppAudioSession.foreground`.
- DataStore: один process-wide инстанс на файл, у каждого инструмента свой файл и свой store; persistence-gate (ошибка чтения → запись запрещена навсегда); правки до загрузки буферизуются; debounce 300 мс; `flush()` в `onCleared()`.
- Мок-режима нет: без разрешения не показывать синтетические данные как измерение.
- Перед завершением задачи: `./gradlew :androidApp:assembleDebug` и `./gradlew :shared:allTests` (на этой машине нужен `ANDROID_HOME=D:\Android\sdk`, если он не задан в окружении).
- Ветки: каждая фича/фикс — отдельная ветка от актуального `master` (`feature/<name>` / `fix/<name>`), PR в Gitea.

## Spectrum — что делать клону

1. **Подключить вкладку и навигацию**
   - Добавить `Destination.Spectrum` (`id = "spectrum"`, строки `nav_spectrum` = `Spectrum` / `Спектр`), порядок `Destination.all`: `Tuner → Spectrum → Generator → Settings` (Generator добавит клон генератора; в спектральной ветке пока `Tuner → Spectrum → Settings`).
   - В `App.kt` добавить ветку `Destination.Spectrum -> SpectrumScreen()` и `settingsSectionFor(Destination.Spectrum) -> SettingsSection.Spectrum`.
   - Обновить `DestinationTest`.

2. **DSP в `core/dsp/`** (чистый Kotlin, тесты в `commonTest`):
   - radix-2 FFT (real input) + окно Hann; размеры 1024/2048/4096/8192;
   - нормализация к dBFS: `A = 2·|X[k]| / Σw`, `dB = 20·log10(A)`, внутренний пол −120 dBFS;
   - hop = `SpectrumOverlap.hopSamples(fftSize)` (при 44.1 кГц: 4096/50% → 2048 сэмплов ≈ 46 мс);
   - параболическая интерполяция частоты главного пика по лог-магнитуде 3 бинов; максимум без DC в 20 Гц – 20 кГц;
   - экспоненциальное усреднение по мощности: `α = 1 − exp(−Δt/τ)` по фактическому интервалу кадров (`SpectrumAveraging.tauMs`), уровень в dB;
   - пик-холд: максимум по бину, удержание `T` секунд после последнего превышения, затем спад 40 dB/s; `Infinite` — до ручного сброса; сброс при смене FFT;
   - карта (waterfall): кольцевой буфер кадров по бинам/уровням; история `mapHistory.seconds`; цвет: ниже пола чёрный → серый → белый;
   - латентность: `latencyMs = (sampleDelay + N + hop) / sampleRate * 1000 + averagingTauMs`; `sampleDelay` — фактически накопленные, но ещё не вошедшие в окно сэмплы; аппаратная задержка микрофона не входит; показывать в правом верхнем углу визуализации (`Latency ~382 ms`);
   - юнит-тесты: синус → пик на частоте/уровне, импульс/тишина, усреднение, пик-холд/спад, hop, нормализация.

3. **`features/spectrum/`**
   - `SpectrumViewModel` + state split: медленный стейт (settings/режим/курсор) и быстрый кадр (бина/уровни/главный пик/время), `ScreenActivationAware`; используйте `SpectrumSettingsGraph.repository`; `AudioCapture` + ограниченный канал + `recycle` чанков; анализ в фоне; при уходе с вкладки/в фон остановка, при возврате автозапуск; permission-статус из `appAudioSession`, общий `MicrophonePermissionDialog`.
   - Плавность: анализ приходит реже дисплея (например, 8192/50% ≈ 11 кадров/с). **Averaging сглаживает спектр, но не повышает fps.** На стороне отрисовки интерполируйте значения бинов, маркер главного пика и числа между последними кадрами по фактическому интервалу; карта прокручивается дробным смещением; Canvas перерисовывается на 60+ fps только при захвате/анимации (затухание пик-холда). Используйте `withFrameNanos`, `animateFloatAsState`/`tween` как в тюнере.
   - UI по `docs/tools/spectrum.md`:
     - верхний бар в 2 строки: строка 1 — слева переключатель `Spectrum | Map | Both` (компактные `UnderlinedTab`), справа `Hold`, `Reset`, `Record`/`Stop` (+ зелёная точка и `MM:SS`); строка 2 — частота главного пика + ближайшая нота по A4 тюнера, уровень dBFS, статус `Live`/`Silence`, строка курсора;
     - область визуализации занимает всё между верхним баром и нижним nav; в `Both` портрет — график сверху/карта снизу, ландшафт — слева/справа;
     - слева поверх визуализации — полупрозрачный вертикальный регулятор пола шкалы (`−120…−40 dBFS`, шаг 5, default −100; `SpectrumSettings.withFloorDb`), работает во всех режимах; верх всегда 0 dBFS; в `Map` цветовая шкала тоже следует полу;
     - сетка DarkGray/подписи Gray; главный пик AccentGreen; peak hold серый/полупрозрачный белый; в `Map` кнопки `Hold`/`Reset` скрыты;
     - курсор: тап/удержание на графике — вертикальный курсор; на карте — перекрестие частота+время и возраст строки; в `Both` синхронизирован по частоте;
     - настройки в `Settings → Spectrum` уже готовы; экран только читает/обновляет репозиторий; `viewMode` и `floorDb` сохраняются туда же.
   - Запись: кнопка `Record`/`Stop`; WAV — сырой поток `AudioFormatSpec` через MediaStore `Music/TuneKit/spectrum-YYYYMMDD-HHMMSS.wav`; PNG — карта за всё время записи (оси/подписи/цветовая шкала/длительность) в `Pictures/TuneKit`; на время записи FFT/overlap/averaging/scale/floor блокировать; MediaStore API 29+ без разрешения, API 24–28 `WRITE_EXTERNAL_STORAGE` + fallback в app-specific каталог; остановка/финализация при уходе с экрана/в фон; PNG-рендер в фоне; после — короткое подтверждение с путями.
   - Телеметрия `spectrum` (DebugTelemetry): fft, overlap, peakHz, peakDb, status, sampleDelay/fft/hop/avg/latencyMs, запись, ошибки.
   - Строки en/ru, `nav_spectrum`, добавьте тесты VM/lifecycle/латентности/настроек.

## Generator — что делать клону

1. **Подключить вкладку**: `Destination.Generator` (`id = "generator"`, `nav_generator` = `Generator` / `Генератор`), порядок вкладок `Tuner | Spectrum | Generator | Settings`; `GeneratorScreen` в `App.kt`; `DestinationTest`. Спека сейчас **draft** — уточнить у пользователя спорные места перед реализацией.
2. **DSP `core/dsp/`**: фазовый аккумулятор в double; Sine чистый; Square/Saw — polyBLEP; Triangle — интегрированный band-limited square; фиксированная амплитуда −6 dBFS (0.5) с запасом; смена частоты/формы на лету без щелчков (непрерывная фаза + рамп амплитуды ~10–20 мс; старт fade-in, стоп fade-out). Юнит-тесты на частоту, форму, отсутствие разрывов.
3. **`features/generator/`**:
   - `GeneratorSettings`/`GeneratorStore`/`GeneratorSettingsRepository` по образцу `Spectrum*` (частота, форма, шаг); отдельный DataStore-файл; persistence-gate/debounce; **без регулятора громкости** (системная громкость, фиксированный уровень −6 dBFS);
   - `GeneratorViewModel` + `GeneratorScreen`: шкала 20 Гц–20 кГц лог (тапы/драг меняют частоту, округление 0.1 Гц), крупная частота + ближайшая нота (A4 из настроек тюнера), тап по частоте — диалог ввода (20.0–20000.0, точка/запятая, валидация), кнопки ± по выбранному шагу, широкая `Play`/`Stop`, настройки (форма волны, шаг) на экране;
   - `Play` создаёт/стартует `AudioOutput` (один инстанс в VM, переиспользовать после `stop`); в колбэке `fill` — синтез в `FloatArray` 512 сэмплов; параметры из UI читать потокобезопасно (volatile snapshot/atomic); по `setScreenActive(false)` и при `foreground == false` — `output.stop()`, без автовозобновления; `Play` после остановки запускает заново; телеметрия `generator` + `output`;
   - UI по `docs/tools/generator.md`: чёрный фон, Fira Code, верхняя шкала-слайдер, значения, Play/Stop, ниже скролл-панель настроек; без пресетов/оверлея нот/громкости.
4. Строки en/ru (добавить `nav_generator`), тесты DSP/VM/настроек; проверить `assembleDebug` и `allTests`.

## Известные ловушки

- **ViewModel живёт после смены вкладки.** `viewModel()` привязан к Activity. Без `ScreenActivityEffect`/`setScreenActive(false)` захват (Spectrum) и `AudioTrack` (Generator) продолжат работать на другой вкладке. Тюнер уже исправлен как пример.
- **MainActivity больше не трогает `TunerViewModel`.** Не возвращайте туда логику конкретного инструмента; все разрешения/foreground — через `appAudioSession`.
- **Permission dialog** — общий `ui/components/MicrophonePermissionDialog`; строки `mic_permission_*`; локальный `permissionDialogDismissed` сбрасывайте при изменении статуса (`LaunchedEffect(status)`), как в `TunerScreen`.
- **AudioOutput колбэк на фоновом потоке.** Не вызывайте Compose state-сеттеры из `fill`; для параметров используйте thread-safe snapshot. `stop()` может вызываться из UI-потока, не забывайте рестарт через новый `start`.
- **Canvas и производительность.** 60 FPS интерполяция — в UI; FFT 8192 не должен считаться на main thread; буферы переиспользуйте; не перерисовывайте Canvas в статике.
- **DataStore.** Не создавайте второй DataStore на тот же файл; для спектра используйте `SpectrumSettingsGraph.repository`, для генератора сделайте аналогичный graph/репозиторий; `flush()` в `onCleared()`.
- **Локализация.** В `values*` уже добавлены `settings_section_spectrum`, `spectrum_*`, `mic_permission_*`; добавляйте новые строки сразу в обе локали. `settings_reset_message` обновлён под сброс всех инструментов.
- **Сборка на этой машине:** `ANDROID_HOME=D:\Android\sdk` (иначе `SDK location not found`).

## Проверки перед PR

```powershell
$env:ANDROID_HOME='D:\Android\sdk'
.\gradlew.bat :shared:allTests
.\gradlew.bat :androidApp:assembleDebug
```

Ветка от актуального `master`, PR — в Gitea (`https://git.lisdev.org/LD/TuneKit`).
