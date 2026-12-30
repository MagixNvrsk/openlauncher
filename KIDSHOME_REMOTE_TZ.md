# KidsHome Remote — техническое задание

**Статус:** согласовано 2026-12-27; этапы 0–4 выполнены (этапы 2–4 — device-verified 2026-12-29 на Xiaomi 23129RN51X, Android 16); этап 5 (`kids-api`) реализован, CI-verified и развёрнут/проверен на VPS `api.nexserv.ru` 2026-12-30 (подробности — [ROADMAP.md](ROADMAP.md) §6.4, состав API — [server/kids-api/README.md](server/kids-api/README.md)); этап 6 (`kids-bot`) реализован, CI-verified (PR #53) и развёрнут на VPS 2026-12-30: бот запущен (`@id231504890045_2_bot`, long polling MAX API без ошибок), сайт `https://kidsbot.nexserv.ru/` с TLS; живой диалог в MAX проверен 2026-12-30: владелец отправил `/start` → бот ответил меню администратора; сценарий родителя (заявка → одобрение → меню родителя) проверен вживую 2026-12-30 со вторым не-админским MAX-аккаунтом 27477256 («Нина Глазкова»): заявка #1 → одобрение → семья #2 → «Кабинет родителя» (см. [server/kids-bot/README.md](server/kids-bot/README.md), [ROADMAP.md](ROADMAP.md) §7); этап 7 (админ-кабинет `admin.nexserv.ru`) реализован, CI-verified (PR #56) и развёрнут/проверен на VPS 2026-12-30 (подробности — [ROADMAP.md](ROADMAP.md) §8, [server/kids-admin/README.md](server/kids-admin/README.md)); этап 8 (sync-клиент KidsHome) реализован, CI-verified (PR #59) и device-verified 2026-12-30: привязка по 8-значному коду, HTTPS enroll/sync/unenroll, токен в Android Keystore, JobScheduler 15/30/60/120/240 мин, polling 30 с/10 мин после запроса времени, офлайн-очередь с `client_uuid`, схема SQLite v7 (подробности — [ROADMAP.md](ROADMAP.md) §9); этап 9 (KidsHome Remote) реализован, CI-verified (форк `MagixNvrsk/rustdesk`, ветка `kids-home/remote`, run 52716702953) и device-verified 2026-12-30: отдельный APK `com.benny.openlauncher.remote` «KidsHome Remote» на базе RustDesk Android с предзаданными сервером `magixnvrsk.duckdns.org` и ключом `BBv6…`; APK установлен на Xiaomi 23129RN51X (armv7) и проверены пакет/название/настройки сервера; живое подключение к RustDesk-серверу и видимый сеанс не проверены — у телефона нет сети (подробности — [ROADMAP.md](ROADMAP.md) §10); этап 10 не начат. Связанные документы: [KIDSHOME_SPEC.md](KIDSHOME_SPEC.md), [KIDSHOME_FEATURES.md](KIDSHOME_FEATURES.md), [KIDSHOME_DEVICE_OWNER_SPEC.md](KIDSHOME_DEVICE_OWNER_SPEC.md), [ARCHITECTURE.md](ARCHITECTURE.md), [ROADMAP.md](ROADMAP.md), [AGENT.md](AGENT.md).

## 1. Зафиксированные решения

- **Сборка:** один APK KidsHome, онлайн-функции выключены по умолчанию; `minSdk 29`, `compileSdk 36`, `targetSdk 29`; Java, без Kotlin/AndroidX и сторонних SDK.
- **Онлайн:** разрешается только родителем; `online_access_enabled=false` по умолчанию; per-app `internet_allowed=false` по умолчанию. Неразрешённые пользовательские приложения тоже блокируются VPN (кроме системных исключений).
- **Время по приложениям:** `not_configured` (плитка скрыта, запуск запрещён), `unlimited`, `limited N минут/день`. Новые и обновлённые приложения получают `not_configured` и `internet_allowed=false`. Групповые и общий лимиты сохраняются.
- **«Без ограничения»:** отменяет индивидуальный и групповой дневной лимит; общий лимит устройства и расписания продолжают действовать.
- **VPN:** вариант A — always-on VPN без lockdown (`lockdownEnabled=false`), DO-запрет изменения VPN, автоперезапуск; при неактивном/отозванном/конфликтном VPN запуск офлайн-приложений блокируется. Вариант B (`lockdownEnabled=true` + forwarding/NAT) — будущая опция.
- **Device Owner:** активация только через ADB на чистом/сброшенном устройстве; Lock Task + always-on VPN; PIN-пауза/деактивация. QR/NFC provisioning — будущая опция.
- **Синхронизация:** по умолчанию 15–30 мин; родитель выбирает 15/30/60/120/240 мин (минимум 15); после запроса времени — polling 30 с в течение 10 мин. Сервер — источник истины; локальные изменения без сети уходят как новая версия, при конфликте побеждает сервер.
- **Аккаунты:** несколько семей, несколько родителей в семье (общие дети/устройства), несколько детей; строгая изоляция тенантов; действия в аудите 90 дней.
- **Сервер:** `api.nexserv.ru`, отдельный TLS-сертификат; лёгкий `kids-api` за nginx, 127.0.0.1:8094 (8093 на VPS занят `game-fetch`), Python + SQLite (WAL), systemd, 1 vCPU / 1 ГБ RAM. Бэкап БД через систему VDS.
- **Бот:** отдельный MAX-бот `kids-bot` с отдельным токеном/процессом. Неизвестный MAX ID создаёт заявку; бот отвечает «Заявка отправлена администратору»; админ активирует или отклоняет в кабинете (этап 6: реализация `server/kids-bot/`; админ-активация доступна и в самом боте по `KIDS_BOT_ADMIN_IDS`, а также в админ-кабинете `admin.nexserv.ru` — этап 7).
- **Админ-кабинет:** `admin.nexserv.ru`, отдельный сертификат; логин + пароль + TOTP; роли `superadmin`, `support`; видит учётные записи, статусы, аудит; политики только для поддержки; без SMS, экрана, PIN, контактов и звонков. Реализация этапа 7: `server/kids-admin/` (README), 127.0.0.1:8097, `kids-admin.service`, состояние сессий `/opt/kids-admin/data/admin.sqlite3`, HTTPS `https://admin.nexserv.ru` с отдельным сертификатом; политики приложений — только просмотр, управление остаётся в MAX-боте.
- **Код привязки:** 10 минут, одноразовый.
- **KidsHome Remote:** отдельное приложение на базе RustDesk Android (AGPL-3.0), сервер RustDesk OSS на VDS; не встраивается в KidsHome; сеанс видим, требует `MediaProjection` и Accessibility для управления.

**Вне первой версии:** веб-кабинет родителя и APK родителя (интерфейс — MAX-бот), скрытое наблюдение/keylogging, root, Google Play, iOS, RuDesktop-сервер.

## 2. Функциональные требования

### 2.1. Интернет и время

Для каждого одобренного приложения хранятся `package_name`, `activity_name`, `internet_allowed`, `time_mode`, `daily_minutes`, группы/расписания/лимиты.

- Запуск разрешён только для allowlist-приложения с `time_mode != not_configured`.
- При `online_access_enabled=false` интернет запрещён всем пользовательским приложениям; при `true` — только приложениям с `internet_allowed=true`.
- При `not_configured` плитка скрыта; после настройки родителем `unlimited`/`limited` действует семантика выше.
- При изменении политики/установке приложений список блокировок VPN пересобирается; новое приложение не получает интернет и скрыто до одобрения и настройки времени.

### 2.2. Локальный VPN-фильтр

- `KidsNetworkGuardService extends VpnService`; foreground-сервис с видимым уведомлением и системным значком VPN.
- В туннель через `VpnService.Builder.addAllowedApplication()` включаются заблокированные пакеты; пакеты отбрасываются без пересылки, расшифровки, проксирования и логирования. Разрешённые приложения и системные исключения используют обычную сеть (split tunneling).
- Системные исключения: SystemUI, телефон/SMS/MMS, Play Services (если есть), системные обновления, KidsHome, KidsHome Remote; список — константа с тестами; экстренные вызовы не ломать.
- Ограничение варианта A: при временной остановке VPN-сервиса запрещённые приложения могут получить сеть до перезапуска; DO-запреты и автоперезапуск уменьшают окно. Вариант B — будущая опция.

### 2.3. Device Owner, Lock Task, always-on VPN

- Реальный `DeviceAdminReceiver` вместо legacy-заглушки. В PIN-настройках — предупреждение о factory reset и копируемая ADB-команда (`adb shell dpm set-device-owner com.benny.openlauncher/.receivers.KidsDeviceAdminReceiver`; имя уточняется).
- Lock Task: allowlist KidsHome + разрешённые приложения (`KidsHome Remote` — только с разрешения родителя); `setLockTaskFeatures` (minSdk 29): Home/Keyguard включены, Overview/уведомления/глобальные действия отключены; экстренные вызовы доступны; флаги проверяются на устройствах.
- Always-on VPN: `setAlwaysOnVpnPackage(admin, packageName, false)`; `DISALLOW_CONFIG_VPN`; автоперезапуск после перезагрузки/сбоя; обработка `onRevoke()` и конфликта.
- Ограничения: `DISALLOW_APPS_CONTROL`, `DISALLOW_CONFIG_VPN`, `DISALLOW_CONFIG_DEFAULT_APPS` (API 34+); не ломать звонки/SMS/экстренные вызовы/KidsHome.
- PIN-пауза/деактивация: остановить Lock Task/VPN, снять ограничения, очистить allowlist, `clearDeviceOwnerApp`; резерв — factory reset. После перезагрузки восстанавливать состояние; при внешнем отзыве DO не падать.

### 2.4. Синхронизация, MAX-бот, админ, аккаунты

- Код привязки создаёт родитель в боте; вводится в PIN-разделе KidsHome. Устройство получает `device_id` и токен; токен хранится в Android Keystore (minSdk 29, fallback не требуется).
- `JobScheduler`: интервал 15/30/60/120/240 мин; синхронизация при открытии KidsHome; polling 30 с/10 мин после запроса времени. Политика применяется транзакционно; PIN, SMS, контакты, история, layout не затрагиваются. Запросы времени с `client_uuid`, решения идемпотентны; без сети работают локально.
- Бот: заявка нового MAX ID → админ активирует/отклоняет; при активации создаётся семья или привязка к существующей. Родитель управляет только своей семьёй: дети, устройства, интернет, время, запросы, интервал, отзыв устройства, уведомления. Несколько родителей в семье имеют общих детей/устройств; действия в аудите. Реализация этапа 6: `server/kids-bot/` (README), внутренний API kids-api по localhost с `KIDS_BOT_TOKEN`, состояние в `/opt/kids-bot/data/state.sqlite3`; бот запущен на VPS 2026-12-30 (`kids-bot.service`, active), `MAX_TOKEN` в `/etc/kids-bot/env` (root 600), сайт `https://kidsbot.nexserv.ru/`; живой диалог в MAX проверен 2026-12-30: владелец `/start` → меню администратора (`Заявки (0)`, `Семьи`, `Обновить`); сценарий родителя проверен вживую 2026-12-30 со вторым не-админским MAX-аккаунтом 27477256 (заявка #1 → одобрение → семья #2 «Нина Глазкова» → «Кабинет родителя»).
- Админ-кабинет: заявки, семьи, родители, дети, устройства, роли/сессии админов, статусы устройств, аудит 90 дней; политики только в объёме поддержки; без SMS/экрана/PIN. Все запросы проверяют `family_id`; чужая семья → 403/404. Бот и админ-кабинет обращаются к `kids-api` по localhost с внутренними токенами (`KIDS_BOT_TOKEN`, `KIDS_ADMIN_TOKEN`); прямой доступ к SQLite `kids-api` запрещён. Реализация этапа 7: `server/kids-admin/` (README), состояние сессий в `/opt/kids-admin/data/admin.sqlite3`.

## 3. Сервер, данные, API

- **Инфраструктура:** `kids-api.service` (Python 3 + SQLite WAL, 1 процесс, `MemoryMax≈128M`, localhost:8094; порт 8093 на VPS занят `game-fetch`), `kids-bot.service` (MAX-бот, active), `kids-admin.service` (админ-кабинет, 127.0.0.1:8097, active). nginx: `api.*`, `admin.*` и `kidsbot.nexserv.ru` (страница бота) на HTTPS 443 с отдельными сертификатами Let's Encrypt, rate limit, лимит тела, security headers; новых портов нет. БД `/opt/kids-api/data/kids.db` (фактически, чтобы попадала в SQLite-снимки бэкапов VDS); бэкап существующей системой VDS (`backup-service-kids-api`, `backup-service-kids-bot`, `backup-service-kids-admin`).
- **Таблицы SQLite:** `families`, `parents(max_user_id UNIQUE, family_id)`, `parent_requests`, `children`, `devices(token_hash, policy_version, online_access_enabled, last_sync_at, vpn_state, do_state, app_version, sync_interval_minutes)`, `pairing_codes`, `policies(device_id, version, payload_json)`, `time_requests(client_uuid UNIQUE, status, decided_by, decided_at)`, `admin_users(password_hash, totp_secret, role)`, `audit_log(actor_type, actor_id, action, entity, metadata_json, created_at)`.
- **Локальная KidsHome SQLite (аддитивно после v5):** сетевые правила, `time_mode`, `daily_minutes`, remote-настройки (`device_id`, токен, `policy_version`, `sync_interval`, `last_sync`, `online_access_enabled`), маппинг `client_uuid`; данные и layout сохраняются.
- **API (черновик):** `POST /v1/device/enroll` → `{device_id, token, policy_version, sync_interval_minutes}`; `POST /v1/device/sync` (Bearer) с `policy_version`, `vpn_state`, `do_state`, `pending_requests[]` → `policy`, `decisions[]`; `POST /v1/device/unenroll`. Внутренние эндпоинты бота/админа (localhost + токен): заявки, дети/устройства, коды привязки, политики, решения времени, роли, аудит. Политика: `online_access_enabled`, `sync_interval_minutes`, `apps[{package, activity, approved, internet_allowed, time_mode, daily_minutes, group_id, schedule_json}]`, `groups`, `limits`, `extra_time_grants`. Реализованные эндпоинты (публичные `/v1/…` и внутренние `/internal/v1/…`), схема БД и тесты — в [server/kids-api/README.md](server/kids-api/README.md) и `server/kids-api/kids_api/`.

## 4. Безопасность и приватность

- Только HTTPS/TLS; токены устройств 256 бит, в БД SHA-256, отзыв при деактивации; код привязки 10 мин, одноразовый, rate limit; валидация JSON; админ-пароли Argon2/bcrypt + TOTP; аудит.
- Изоляция семей тестами; никаких PIN, SMS/MMS, контактов, звонков, экрана и трафика в API/логах/аудите. VPN только отбрасывает пакеты, не анализирует и не пересылает трафик.
- 152-ФЗ: минимизация данных, российский VDS, ограничение доступа, бэкапы, аудит 90 дней. RustDesk-сеанс видим и требует согласия; скрытый мониторинг запрещён.

## 5. Критерии приёмки

- APK: `minSdk 29`, `compileSdk 36`, `targetSdk 29`; онлайн-функции выключены по умолчанию. Новое приложение `not_configured`/`internet_allowed=false`, скрыто, не запускается; `unlimited`/`limited N` работают по семантике.
- VPN: все запрещённые и неразрешённые пользовательские приложения без сети; разрешённые и системные исключения работают; при неактивном/отозванном/конфликтном VPN запуск офлайн-приложений блокируется; проверены Wi-Fi/LTE/IPv6/reboot.
- Device Owner: ADB provisioning, Lock Task, always-on VPN A, PIN-пауза/деактивация, перезагрузка, экстренные вызовы; matrix API 29/33/34/35+ и OEM.
- Сервер: отдельные сертификаты `api.*`/`admin.*`; заявка в боте → активация/отклонение; изоляция семей; код привязки; интервал 15/30/60/120/240; идемпотентные решения времени; аудит 90 дней; бэкап; проверки токенов/валидации/тенантов.
- KidsHome Remote: отдельный APK, RustDesk OSS на VDS, видимый сеанс, MediaProjection/Accessibility, AGPL-3.0.
- Существующие 75 unit-тестов и новые тесты зелёные; миграция v5 сохраняет данные.

## 6. Будущие опции (не реализуются сейчас)

1. VPN-вариант B: `lockdownEnabled=true` + полноценная пересылка/NAT трафика разрешённых приложений.
2. QR/NFC Device Owner provisioning вместо ADB.
3. Повышение `targetSdk` до 35/36 отдельным этапом.
4. Отдельные flavor-сборки (полностью офлайн).
5. Веб-кабинет родителя и отдельный APK родителя.
6. Несколько устройств на одного ребёнка.
