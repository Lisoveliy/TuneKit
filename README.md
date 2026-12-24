# TuneKit

Набор инструментов для работы со звуком. Android (minSdk 24), Kotlin Multiplatform + Compose Multiplatform.

## Инструменты

1. Тюнер
2. Шумометр (с калибровкой)
3. Анализатор спектра
4. Генератор частоты
5. Метроном
6. Анализатор аккордов

## Сборка

- Android app: `./gradlew :androidApp:assembleDebug`
- Release APK: `./gradlew :androidApp:assembleRelease` — подписывается ключом из `local.properties` (`tunekit.release.storeFile`, `tunekit.release.storePassword`, `tunekit.release.keyAlias`, `tunekit.release.keyPassword`); без них собирается неподписанный APK
- Тесты: `./gradlew :shared:allTests`

## Структура

- [/shared](./shared/src) — общая логика и UI (`commonMain`), Android-специфика (`androidMain` через `expect/actual`).
  - `core/dsp/` — обработка сигнала;
  - `core/music/` — ноты, центы, строи;
  - `core/audio/` — захват и воспроизведение звука;
  - `core/settings/` — настройки инструментов;
  - `features/<tool>/` — экран + ViewModel одного инструмента;
  - `ui/navigation/`, `ui/theme/` — навигация и тема.
- [/androidApp](./androidApp) — точка входа Android.

## Документация

- [ROADMAP](./docs/ROADMAP.md) — план развития.
- Спецификации инструментов — в `docs/tools/`.
- Правила работы с кодом — в [AGENTS.md](./AGENTS.md).
