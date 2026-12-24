<p align="center">
  <img src="tunekit-logo.png" alt="TuneKit logo" width="180">
</p>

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

## Лицензия

TuneKit распространяется под лицензией GNU Affero General Public License v3.0 или более поздней версии (`AGPL-3.0-or-later`) — полный текст в [LICENSE](./LICENSE).

Лицензия действует на все версии TuneKit в этом репозитории, включая все предыдущие коммиты.

Шрифт Fira Code распространяется по лицензии SIL Open Font License 1.1 — текст в [licenses/FiraCode-OFL.txt](./licenses/FiraCode-OFL.txt).
