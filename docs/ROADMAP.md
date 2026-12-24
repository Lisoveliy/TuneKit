# TuneKit Roadmap

Набор инструментов для работы со звуком. Android (minSdk 24), Kotlin Multiplatform + Compose Multiplatform.

## Инструменты

1. Тюнер
2. Шумометр (с калибровкой)
3. Анализатор спектра
4. Генератор частоты
5. Метроном
6. Анализатор аккордов

Каждый инструмент: простой, интуитивный, но мощный. Описание каждой функции — в `docs/tools/`.

## Этапы

### Этап 0 — Каркас

- [x] Обновлённый AGENTS.md
- [x] Документация: roadmap, спецификация тюнера
- [x] Тема: чёрный фон, Fira Code, светлые акценты
- [x] Локализация ru/en (по умолчанию — язык системы)
- [x] Нижняя навигация (bottom navigation, чёрная, белый индикатор активного пункта; vector-иконки над подписями, табы на всю ширину)
- [x] Hub-экран — отменён: вместо хаба навигация напрямую по инструментам (табы Tuner, Spectrum, Generator, Settings)
- [x] Экран настроек приложения: выбор языка (System / English / Русский) и сброс настроек тюнера до стандартных

### Этап 1 — Тюнер (первый инструмент) (готово)

Спецификация: `docs/tools/tuner.md`.

1. UI тюнера на моковых данных (шкала, палка, след, текст) — готово
2. Настройки тюнера (UI + модель): Порог, звук, режим, строи, калибровка А4 — готово
3. Аудио-ядро: `expect/actual` запись (AudioRecord), обработка в фоне — готово
4. Алгоритм YIN (чистый Kotlin в `core/dsp/`), юнит-тесты — готово
5. Сшивка: живой сигнал → шкала — готово
6. Звуковой сигнал при попадании, кастомные строи, сохранение настроек (DataStore) — готово
7. `docs/tools/tuner.md` — финализация — готово

### Тюнер — стабилизация трекинга и тестовые записи (2026-12-24)

- [x] Гистерезисный RMS-гейт, continuation-поиск и спектральная проверка ожидаемой ноты
- [x] Исправлены переходы вниз, ложные субгармоники, мягкая F#2 и латч In-Tune
- [x] Добавлены реальные PCM-записи двух циклов (E Standard, C# Standard, бас) и FFT-эталон в `commonTest`
- [x] Устранён уход на октаву вверх на затухании (G3→G4, C#4→C#5)
- [x] [#31](https://git.lisdev.org/LD/TuneKit/issues/31): убрать дёрганность перед пропаданием ноты и проверить/спроектировать интерфейс бэкенда для FFT/ИИ-алгоритмов (фикс хвоста + абстракция `PitchDetector` с YIN/FFT)

### Конвенции нот и общий UI (2026-12-25)

- [x] Конвенция названий нот в общих настройках: буквенная (`C D E`) или сольфеджио (`До Ре Ми` / `Do Re Mi`) — применяется в тюнере, спектрометре и генераторе
- [x] Новые строи: C# Standard, Open G, Drop A, Drop B, 7-струнный E Standard, укулеле
- [x] Единый стиль кнопок `TuneKitButton` / `TuneKitSquareButton`, иконки-стрелки, обратная логика стрелок порога Min/Max, русские названия форм волны генератора
- [x] ktlint 2.0.0 подключён в Gradle (`ktlintCheck` / `ktlintFormat`, лимит строки 120, фильтр generated-исходников); вычищены неиспользуемые зависимости и дублирующие тесты

### Аудит кода (2026-09-24)

На момент аудита: ветка `audit/code-review` (от `acf6738`; `feature/tuner-stage-1` смержена в `master` fast-forward), сборка `:androidApp:assembleDebug` и `:shared:allTests` зелёные, найдено 15 проблем — зарегистрированы в Gitea: https://git.lisdev.org/LD/TuneKit/issues?q=is%3Aissue+is%3Aopen

| # | Приоритет | Проблема |
|---|---|---|
| [#2](https://git.lisdev.org/LD/TuneKit/issues/2) | critical | Позднее разрешение на микрофон → вечный мок-режим с фейковыми показаниями |
| [#3](https://git.lisdev.org/LD/TuneKit/issues/3) | critical | Ошибка/гонка загрузки DataStore затирает кастомные стройки |
| [#4](https://git.lisdev.org/LD/TuneKit/issues/4) | high | Не-синглтон DataStore убивает персистентность до конца процесса |
| [#5](https://git.lisdev.org/LD/TuneKit/issues/5) | high | Нестабильный `TunerUiState` → перерисовка ~21 раз/с (+ `kotlinx.collections.immutable`) |
| [#6](https://git.lisdev.org/LD/TuneKit/issues/6) | high | 60 FPS тикер Canvas работает всегда (тишина, оверлеи) |
| [#7](https://git.lisdev.org/LD/TuneKit/issues/7) | high | Octave-guard не сбрасывает streak после re-seed |
| [#8](https://git.lisdev.org/LD/TuneKit/issues/8) | high | `runCaptureWithRetries` никогда не возвращает `true` — мёртвая ветка |
| [#9](https://git.lisdev.org/LD/TuneKit/issues/9) | high | YIN: пол 20 Гц недостижим (факт 21.53 Гц @44.1 kHz) |
| [#10](https://git.lisdev.org/LD/TuneKit/issues/10) | medium | Харденинг аудио-жизненного цикла (фон, stop-гонка, blocking read, permission, context) |
| [#11](https://git.lisdev.org/LD/TuneKit/issues/11) | medium | Харденинг персистентности (corruption, cancellation, JSON, NaN) |
| [#12](https://git.lisdev.org/LD/TuneKit/issues/12) | medium | Перфоманс: аллокации YIN, textMeasurer, дубли SAMPLE_RATE, debounce, key |
| [#13](https://git.lisdev.org/LD/TuneKit/issues/13) | medium | UX/логика: запятая в вводе, точность, пресеты, инвариант, дубли nearest-note |
| [#14](https://git.lisdev.org/LD/TuneKit/issues/14) | refactor | Разбить `TunerViewModel` (770 строк) на тестируемых сотрудников |
| [#15](https://git.lisdev.org/LD/TuneKit/issues/15) | refactor | UI-очистка: колбэки вместо VM?, `UnderlinedTab`, a11y, глифы, KDoc |
| [#16](https://git.lisdev.org/LD/TuneKit/issues/16) | test | Закрыть пробелы тестового покрытия после аудита |

Принятые решения (аудит):
- Добавить `kotlinx.collections.immutable` для стабильного стейта (new deps — по согласованию, согласовано).
- Рефактор VM включён: `FrequencySmoother`, `CaptureWindow`, `MockTunerSource`, `TuningRepository`.
- Порядок исправления: 1) critical/high (#2–#9), 2) харденинг (#10–#11), 3) перфоманс (#12), 4) UX + рефактор (#13–#15), 5) тесты (#16) + `./gradlew :androidApp:assembleDebug :shared:allTests`.

### Этап 2 — Остальные инструменты (по очереди, порядок обсуждается)

Спецификации:
- [x] `docs/tools/spectrum.md` — анализатор спектра (подтверждено)
- [x] `docs/tools/generator.md` — генератор частоты (подтверждено)
- [ ] `docs/tools/noisemeter.md` — шумомер с калибровкой (черновик подготовлен, на согласовании)

Инфраструктурный фундамент для Spectrum и Generator:
- [x] `AppAudioSession` и общий permission-диалог для микрофонных инструментов
- [x] `ScreenActivationAware` / `ScreenActivityEffect` — остановка захвата при уходе с вкладки
- [x] настройки `Spectrum`: доменная модель, DataStore-стор, общий репозиторий с persistence-gate
- [x] секция `Spectrum` в общем `Settings` и переход к якорю секции из вкладки инструмента
- [x] `AudioOutput` — streaming-выход PCM для генератора (`AudioTrack`)
- [x] архитектурные заметки: `docs/architecture/pitch-detector.md`, `docs/architecture/foundation.md`

### Анализатор спектра (готово)

Спецификация: `docs/tools/spectrum.md` (линейная шкала — 0–20 кГц).

- [x] DSP: radix-2 FFT, Hann, нормализация dBFS, главный пик с параболической интерполяцией
- [x] DSP: усреднение по мощности, пик-холд с удержанием и спадом 40 dB/s, карта (waterfall), латентность
- [x] ViewModel: жизненный цикл захвата через `AppAudioSession`/`ScreenActivationAware`, раздельные slow/fast состояния, курсор, телеметрия `spectrum`
- [x] UI: вкладка `Spectrum`, верхний бар в две строки, график, карта, режим `Both`, регулятор пола шкалы, пик-холд, курсор
- [x] Плавность: интерполяция между кадрами анализа, дробная прокрутка карты, перерисовка только при захвате/анимации
- [x] Запись: WAV (44.1 кГц, моно, 16-bit PCM) и PNG (вся карта за запись) через MediaStore, фиксация параметров, авто-стоп, подтверждение с путями
- [x] Локализация en/ru, тесты DSP/ViewModel/записи/рендера, `:shared:allTests` и `:androidApp:assembleDebug` зелёные

### Генератор частоты (готово)

Спецификация: `docs/tools/generator.md`.

- [x] DSP: фазовый аккумулятор в double, Sine, Square/Saw (polyBLEP), Triangle, фиксированный уровень −6 dBFS, fade-in/out и crossfade формы
- [x] Хранение: частота, форма волны, шаг в отдельном DataStore, подключение к общему сбросу настроек
- [x] ViewModel: режимы Oscillator/Synth, остановка при уходе с экрана/фоне без автозапуска, ближайшая нота по опорной A4 из общих настроек, телеметрия `generator`/`output`
- [x] UI: лог-шкала 20 Гц–20 кГц с тапом/драгом, блок значений, ввод частоты, Play/Stop, панель настроек, синтезатор-клавиатура (1 октава в портрете, 2 в ландшафте)
- [x] Локализация en/ru, тесты DSP/VM/настроек/форматирования, `:shared:allTests` и `:androidApp:assembleDebug` зелёные

Шумометр (с калибровкой) — спецификация `docs/tools/noisemeter.md` (черновик на согласовании). Метроном и анализатор аккордов — позже; для каждого спецификация в `docs/tools/` до начала разработки (пользователь описывает функцию детально).

### Этап 3 — Полировка

- Тесты, сборка release, документация ru/en для всех инструментов

## Принятые решения

| Решение | Выбор |
|---|---|
| Навигация | Собственная bottom navigation, без сторонних библиотек |
| Compose Preview | State hoisting: в превью через `LocalInspectionMode` подставляется сэмпл-стейт, ViewModel не создаётся (в layoutlib нет рабочего `Dispatchers.Main`) |
| Настройки | AndroidX DataStore (multiplatform) |
| Язык | Локализация en/ru; селектор на экране настроек: System (по умолчанию, следует за системным) / English / Русский, хранится в DataStore, применяется до первого кадра |
| Шкала тюнера | Фиксированная ±50 центов (настраиваемая — возможно позже) |
| Алгоритм тюнера | YIN + параболическая интерполяция (обоснование — в `docs/tools/tuner.md`) |
| Диапазон детекции | 21 Гц – 4.1 кГц (`PITCH_MAX_FREQUENCY_HZ = 4100`, номинальный потолок 4 кГц) |
| Настройки инструментов | Часто используемые контролы — на экране инструмента; редконастраиваемое — в общем `Settings` отдельными секциями (первая — `Spectrum`: FFT, перекрытие, усреднение, шкала, удержание пиков, история карты, формат записи). При переходе в `Settings` с вкладки инструмента — прокрутка к якорю его секции. У тюнера пока панель настроек на своём экране |
| Порядок вкладок | Tuner → Spectrum → Generator → Settings |
| Генератор: громкость | Регулятора в приложении нет; системная громкость, фиксированный цифровой уровень −6 dBFS |
| Зависимости | Только open-source, новые — по согласованию |
