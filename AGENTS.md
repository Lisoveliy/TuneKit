Проект TuneKit это набор инструментов для работы со звуком.

Основные правила работы с кодом
- Перепроверяй результат своей работы сборкой проекта и тестами.
- Изучай информацию используя интернет вместо руководствования своей памятью.
- Используй форматирование Intelij Idea по стандартным правилам (стиль задан `.editorconfig` в корне; проверка — ktlint со стилем `intellij_idea`).
- Пиши документацию внутри кода на методы и классы.

## Ветвление

- Каждая фича или фикс — отдельная ветка от `master` (именование: `feature/<name>` или `fix/<name>`, например `fix/issues-4-6-7-11`).
- Ветка создаётся строго от актуального `master`; перед началом — `git switch master && git pull`.

## Архитектура

- Kotlin Multiplatform + Compose Multiplatform. Общая логика и UI — в `shared/src/commonMain`; Android-специфика (запись/воспроизведение звука) — в `shared/src/androidMain` через `expect/actual`.
- Слои в `shared`:
  - `core/dsp/` — чистая математика обработки сигнала, без зависимостей от Compose и Android;
  - `core/music/` — ноты, центы, строи, единицы измерения;
  - `core/audio/` — интерфейсы захвата и воспроизведения звука (`expect`), реализация на Android (`AudioRecord`/`AudioTrack`);
  - `core/settings/` — настройки инструментов и настройки приложения (`expect`-хранилища, реализация на Android через DataStore);
  - `core/telemetry/` — debug-телеметрия (`DebugTelemetry`) и запись PCM-дампов на Android;
  - `features/<tool>/` — экран (Compose) + ViewModel одного инструмента; `features/settings/` — общий экран настроек: язык, конвенция названий нот, секции Tuner/Spectrum, сброс всех инструментов;
  - `ui/navigation/` — собственная bottom navigation (`Destination`, табы с иконками и подписями);
  - `ui/components/` — общие компоненты (`TuneKitButton`/`TuneKitSquareButton`, `UnderlinedTab`, permission-диалог, `ScreenActivityEffect`);
  - `ui/notes/` — конвенция названий нот (`NoteLabeler`, `LocalNoteNaming`);
  - `ui/locale/` — применение языка приложения (`AppEnvironment`, `expect/actual` + перезапуск композиции);
  - `ui/theme/` — тема, цвета, типографика.
- State: ViewModel + StateFlow, в Compose — `collectAsState`. Бизнес-логики в UI нет.
- Навигация: собственная нижняя панель (bottom navigation), без сторонних навигационных библиотек. Табы на всю ширину, с vector-иконками над подписью; активный — белое подчёркивание. Хаба нет — табы напрямую по инструментам.
- Compose Preview: экраны получают стейт через хелпер-функции (`rememberTunerUiState()` и т.п.). В режиме превью (`LocalInspectionMode`) хелпер возвращает сэмпл-стейт и не создаёт ViewModel: в layoutlib нет рабочего `Dispatchers.Main`, корутины падают.

## Интерфейс и локализация

- Фон экранов полностью чёрный. Активный элемент навигации выделяется белым (подчёркивание/индикатор).
- Шрифт — Fira Code (OFL, кладётся в `composeResources/font/`).
- Языки: готовая локализация en и ru через `composeResources/values*/strings.xml`, без захардкоженных строк в коде. Язык выбирается на экране настроек: System (по умолчанию, следует за системным) / English / Русский; выбор сохраняется в DataStore, при старте контент не рисуется, пока хранилище не отдало язык.
- Документация в коде (KDoc) — на английском.

## Зависимости

- Только open-source.
- Новые библиотеки обсуждаются заранее и добавляются в `gradle/libs.versions.toml`.
- Хранение настроек — AndroidX DataStore (multiplatform).

## Проверка

- Перед завершением задачи: `./gradlew ktlintCheck`, `./gradlew :androidApp:assembleDebug` и `./gradlew :shared:allTests`.
- Юнит-тесты (в том числе DSP и навигации) — в `shared/src/commonTest` (kotlin-test).
- Каждый инструмент описывается в `docs/tools/<name>.md`.

## Документация

- `docs/ROADMAP.md` — план развития проекта.
- `docs/tools/<name>.md` — спецификация инструмента.
- `docs/architecture/` — архитектурные заметки (pitch detector, аудио/настройки/жизненный цикл).
