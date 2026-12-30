# KidsHome — child-friendly Android launcher

KidsHome — детский Android-лаунчер с родительским контролем (форк OpenLauncher, Java, `com.benny.openlauncher`). Ребёнок видит только одобренные приложения, лимиты, расписания и разрешённые контакты; родитель защищает настройки PIN.

## Approved remote scope — 2026-12-27 (этапы 0–9 реализованы; этап 10 — в работе; статусы — [ROADMAP.md](ROADMAP.md))

Владелец утвердил следующий объём: один APK KidsHome с онлайн-функциями, выключенными по умолчанию; `minSdk 29`, `compileSdk 36`, `targetSdk 29`; интернет и время по приложениям (`not_configured` / `unlimited` / `limited`); локальный VPN-фильтр; Device Owner с Lock Task и always-on VPN (вариант A); синхронизация с лёгким `kids-api` на VDS; отдельный MAX-бот; админ-кабинет `admin.*`; мультиаккаунтность; отдельное приложение `KidsHome Remote` на RustDesk.

Документы:

- [KIDSHOME_REMOTE_TZ.md](KIDSHOME_REMOTE_TZ.md) — техническое задание;
- [KIDSHOME_FEATURES.md](KIDSHOME_FEATURES.md) — описание функций;
- [KIDSHOME_DEVICE_OWNER_SPEC.md](KIDSHOME_DEVICE_OWNER_SPEC.md) — Device Owner / VPN / Lock Task;
- [KIDSHOME_SPEC.md](KIDSHOME_SPEC.md) — продуктовая спецификация;
- [ARCHITECTURE.md](ARCHITECTURE.md), [ROADMAP.md](ROADMAP.md), [AGENT.md](AGENT.md).

Этапы 0–9 реализованы и смержены в `master` (VPN-фильтр, Device Owner, kids-api, kids-bot, админ-кабинет, sync-клиент, KidsHome Remote; статусы и проверки — [ROADMAP.md](ROADMAP.md) §2); этап 10 (финальное тестирование, безопасность, CI, документация, выпуск) — в работе. Открытые ограничения: живой сценарий родителя в MAX (нужен второй не-админский MAX-аккаунт), живое подключение KidsHome Remote (у тестового телефона нет сети), полная device-матрица API/OEM и release-подпись.

## Current baseline (2026-12-20)

- Java-only, Support Libraries 28.0.0, Gradle 8.13 / AGP 8.11.2, `compileSdk 36`, `targetSdk 29`, `minSdk 29` (этап 0).
- Реализовано и проверено CI: HOME-лаунчер с allowlist, 3 страницы, 4×5, док 5 слотов; PIN; группы; дневные лимиты и расписания; учёт использования; запросы +15/+30/+60; звонки/SMS/MMS с allowlist/blocklist и карантином; Screen Pinning baseline; обои; 75 unit-тестов. Большинство функций не проверено на реальных устройствах.
- На базовом `master` `INTERNET` отсутствует; утверждённый remote scope добавит его в единый APK только для разрешённых родителем функций.
- Дистрибуция: sideload/F-Droid; Google Play вне области. Android backup отключён.

## Upstream

Проект основан на OpenLauncher (Apache-2.0), развитие upstream прекращено; историческое описание и ссылки сохранены в истории репозитория.
