# AGENT.md — KidsHome implementation instructions

## Source of truth

- Продуктовая спецификация: [KIDSHOME_SPEC.md](KIDSHOME_SPEC.md).
- Утверждённый remote scope (2026-12-27): [KIDSHOME_REMOTE_TZ.md](KIDSHOME_REMOTE_TZ.md) — авторитетен для VPN/интернета/DO/API/бота/админки; [KIDSHOME_FEATURES.md](KIDSHOME_FEATURES.md), [KIDSHOME_DEVICE_OWNER_SPEC.md](KIDSHOME_DEVICE_OWNER_SPEC.md), [ARCHITECTURE.md](ARCHITECTURE.md), [ROADMAP.md](ROADMAP.md).
- При противоречии старых разделов с решениями 2026-12-27 действует TZ; обновляйте документы вместе с кодом.
- Работать в ветках `kids-home/*`, открывать PR. **Правило владельца (2026-12-27):** как только CI зелёный — сразу мержить все готовые PR (все открытые зелёные PR мержатся сразу, не дожидаясь отдельной команды), ветку после мержа удалять. Различать implemented / CI-verified / device-verified; не заявлять неподтверждённое.
- **Правило владельца (2026-12-29):** всё важное (статусы этапов, решения, результаты проверок, факты об устройстве) сразу записывать в [ROADMAP.md](ROADMAP.md) — автоматически, без напоминаний.
- **Телефон подключён постоянно:** Xiaomi 23129RN51X (Android 16 / API 36, сборка `16.V816.0.6.0.WGRRUXM`, adb-серийник `7TJRHA9H5999LZM7`; adb — `C:\Users\Админ\PlatformTools\platform-tools\adb.exe`). После каждого выполненного шага сразу проверять результат на телефоне (установка APK, запуск, logcat, dpm и т.п.) — без вопросов и отдельной команды. После успешной проверки каждого этапа на телефоне сразу приступать к реализации следующего этапа — без отдельной команды.

## Latest owner decisions (2026-12-27)

- **Сборка:** один APK KidsHome; `minSdk 29`, `compileSdk 36`, `targetSdk 29`; Java, без Kotlin/AndroidX в новом коде; для remote-контура — без сторонних сетевых библиотек и SDK, сеть только `HttpURLConnection` + `org.json`. Существующие сторонние UI-библиотеки baseline (Support Libraries 28.0.0, FastAdapter, Material Dialogs, ThreeTenABP и др.) сохраняются до отдельного решения об их замене. Старые цели minSdk 13/17 и targetSdk 35 заменены; удалить ветки API < 29.
- **Онлайн:** `INTERNET` объявляется в едином APK, но онлайн-функции выключены по умолчанию. Глобальный `online_access_enabled=false`; per-app `internet_allowed=false`; включается только PIN родителя и системным VPN-разрешением.
- **Блокировка сети:** локальный `KidsNetworkGuardService` (VpnService) блокирует все приложения без разрешения, включая неразрешённые (кроме системных исключений: SystemUI, телефон/SMS/MMS, Play Services, системные обновления, KidsHome, KidsHome Remote); пакеты отбрасываются без прокси/логирования. При неактивном/отозванном/конфликтном VPN запуск офлайн-приложений из KidsHome блокируется.
- **Время:** `time_mode` = `not_configured` (скрыто, запуск запрещён), `unlimited`, `limited N`; новое и обновлённое приложение стартует `not_configured` и `internet_allowed=false`. `unlimited` отменяет индивидуальный и групповой дневной лимит; общий лимит устройства и расписания действуют. Групповые и общий лимиты сохраняются.
- **VPN:** вариант A — always-on VPN без lockdown (`lockdownEnabled=false`), DO-запрет изменения VPN, автоперезапуск. Вариант B (`lockdown=true` + forwarding/NAT) — только будущая опция.
- **Device Owner:** только ADB на чистом/сброшенном устройстве; Lock Task + always-on VPN + PIN-пауза/деактивация; QR/NFC provisioning — будущая опция.
- **Синхронизация:** сервер — источник истины; локальные изменения без сети уходят как новая версия; интервал 15/30/60/120/240 мин (минимум 15, по умолчанию 15–30); после запроса времени polling 30 с в течение 10 мин; политика применяется транзакционно, PIN/SMS/контакты/история/layout не затрагиваются.
- **Сервер:** `api.nexserv.ru` (отдельный сертификат), лёгкий `kids-api` за nginx: Python + SQLite WAL, 127.0.0.1:8093, systemd, 1 vCPU/1 ГБ RAM; отдельный MAX-бот `kids-bot`; админ-кабинет `admin.nexserv.ru` (отдельный сертификат, логин+пароль+TOTP, роли `superadmin`/`support`).
- **Аккаунты:** несколько семей, несколько родителей в семье (общие дети/устройства), несколько детей; строгая изоляция тенантов; родитель создаёт заявку в боте, админ активирует/отклоняет. Админ видит учётные записи, статусы, аудит; политики только для поддержки; без SMS, экрана, PIN, контактов.
- **Код привязки:** 10 минут, одноразовый; аудит 90 дней; бэкап БД через систему VDS.
- **Приватность:** не передавать PIN, SMS/MMS, контакты, звонки, экран, трафик; никакой рекламы/аналитики/телеметрии; скрытый мониторинг запрещён.
- **KidsHome Remote:** отдельное AGPL-3.0 приложение на RustDesk Android, подключается к RustDesk Server OSS на VDS; не встраивать в KidsHome; сеанс видим, `MediaProjection` и Accessibility по согласию.
- **Будущие опции (не реализовывать без решения):** VPN B, QR/NFC provisioning, targetSdk 35/36, отдельный offline flavor, веб-кабинет/APK родителя, несколько устройств на ребёнка.

## Product safety and baseline

- Детский экран показывает только exact package/activity из allowlist; новые и `not_configured` приложения скрыты; родительские настройки/группы/время/интернет/контакты/PIN защищены PIN.
- Не открывать legacy-настройки/ящик приложений из детского экрана. Не добавлять `QUERY_ALL_PACKAGES`; `<queries>` — MAIN/LAUNCHER.
- Локальная БД: аддитивные миграции без потери данных/layout; Android backup отключён.
- Best-effort без Device Owner сохраняется; Device Owner усиливает контроль, но требует factory reset и ADB. Не обещать невозможное: `MediaProjection` и Accessibility требуют действий на устройстве; один VPN одновременно; системные приложения исключены из VPN.
- SMS/MMS: MMS через платформенные telephony API без app-level network; ограничения других SMS/звонковых приложений и экстренные вызовы не блокируются.
- Текущая кодовая база (master, после этапа 0 и прототипа этапа 1): `minSdk 29`; ветки API < 29 удалены в коде KidsHome (унаследованный OpenLauncher/opoc — отдельной очисткой); добавлен прототип этапа 1: `KidsNetworkPolicy`, `KidsNetworkGuardService` (VpnService, блокирующий туннель), `KidsDeviceAdminReceiver` вместо legacy-заглушки, `INTERNET` в манифесте; Support Libraries 28.0.0, 75 unit-тестов в 8 классах + `KidsNetworkPolicyTest`; этап 2 — схема SQLite v6 (`kid_app_policy`, `kid_remote_settings`, `KidsRemotePolicy` + `KidsRemotePolicyTest`), скрытие `not_configured`; CI debug APK; этап 2 device-verified 2026-12-29 (APK master run #245, Device Owner назначен, БД v6, скрытие `not_configured` проверено); этап 3 — родительский UI (PIN): «Интернет и время приложений» (глобальный онлайн-доступ, интервал синхронизации, политика по приложению), «Сетевой фильтр (VPN)» (статус, `VpnService.prepare`, запуск/остановка, `ACTION_STOP`), запрет запуска при неактивном VPN, применение `time_mode`/`internet_allowed` в `KidsHomeActivity` и VPN-сервисе; device-verified 2026-12-29; этап 4 — Device Owner: `KidsDeviceOwnerPolicy` + `KidsDeviceOwnerPolicyTest`, `KidsDeviceOwnerManager` (Lock Task, ограничения, always-on VPN A, пауза/возобновление, деактивация), раздел «Защищённый режим устройства» в родительских настройках, Lock Task при DO, always-on VPN (PR #45–#47; в `applyPolicy` always-on VPN ставится до `DISALLOW_CONFIG_VPN` и требуется выданное VPN-согласие); device-verified 2026-12-29 (always-on VPN, Lock Task, блокировка Settings, пауза/возобновление, перезагрузка). этап 5 — `kids-api` в `server/kids-api/` (Python 3 stdlib + SQLite WAL, 127.0.0.1:8094, 19 HTTP unit-тестов), развёрнут на VPS как `kids-api.service` за nginx `api.nexserv.ru` с отдельным сертификатом, БД `/opt/kids-api/data/kids.db`, бэкап `backup-service-kids-api`, VPS-verified 2026-12-30 (PR #50, #51; подробности — [ROADMAP.md](ROADMAP.md) §6.4). этап 6 — `kids-bot` в `server/kids-bot/` (Python 3 stdlib, long polling MAX Bot API, кабинет родителя, админ-активация по `KIDS_BOT_ADMIN_IDS`, уведомления о запросах времени; 13 интеграционных тестов с реальным kids-api и фейковым MAX API), развёрнут на VPS как `kids-bot.service` (`kidsbot`, `/opt/kids-bot`, `/etc/kids-bot/env`; enabled, ждёт `MAX_TOKEN`), интеграция с kids-api проверена 2026-12-30 (PR #53; подробности — [ROADMAP.md](ROADMAP.md) §7). Remote scope (этапы 7–10) не реализован.

## Required workflow

1. Прочитать исходники, тесты и актуальные документы; для remote scope — TZ.
2. Небольшое изменение в ветке `kids-home/*`, PR.
3. Прогнать CI, исправить compile/tests/lint.
4. Как только CI зелёный — сразу мержить PR (все открытые зелёные PR мержатся сразу, без ожидания отдельной команды) и удалять ветку; при красном CI — исправить и повторить.
5. После каждого выполненного шага сразу проверять результат на подключённом телефоне (adb install/am/logcat/dpm и т.п.) и записывать важные факты и результаты в `ROADMAP.md` — автоматически.
6. Обновлять `KIDSHOME_SPEC.md`, `KIDSHOME_REMOTE_TZ.md`/`FEATURES`, `ROADMAP.md`, `AGENT.md`, `ARCHITECTURE.md`, `README.md` при изменении поведения/статуса.
7. Добавлять unit-тесты для чистой логики и миграций; device-only помечать непроверенным до матрицы.
8. В отчёте указывать PR/commit/CI и ограничения; не заявлять о завершённости без доказательств.
