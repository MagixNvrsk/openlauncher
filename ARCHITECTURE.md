# ARCHITECTURE.md — KidsHome

> **Статус:** базовая архитектура + архитектура remote scope 2026-12-27 (реализовано 2026-12-30: этапы 2–9; статусы проверок — [ROADMAP.md](ROADMAP.md)). Для remote scope авторитетно [KIDSHOME_REMOTE_TZ.md](KIDSHOME_REMOTE_TZ.md); этот файл — краткая карта компонентов.

## 1. Текущий baseline (2026-12-20)

- Java-only Android-приложение `com.benny.openlauncher`, Support Libraries 28.0.0, Gradle 8.13/AGP 8.11.2, `compileSdk 36`, `targetSdk 29`, `minSdk 29` (этап 0). `INTERNET` на baseline отсутствует; remote scope добавит его для разрешённых родителем функций в едином APK; рекламы/аналитики/телеметрии нет.
- Основные activity: `KidsHomeActivity` (HOME, allowlist, страницы 3×4×5, док, запросы времени, unpin), `KidsParentActivity` (PIN-настройки, группы, лимиты/расписания, обои, контакты, SMS/MMS-панель, Screen Pinning), `KidsCallsActivity`/`KidsSmsActivity`/`KidsConversationActivity`, `KidsSendToActivity`.
- Сервисы/приёмники: `KidsUsageTrackingService` (UsageStatsManager, foreground specialUse, квоты/возврат), `KidsCallScreeningService` (API 29+ после ROLE_CALL_SCREENING), `KidsRespondViaMessageService`, `KidsSmsReceiver`, `KidsSmsDeliverReceiver`/`KidsWapPushDeliverReceiver`, MMS download/status receivers; `NotificationListener` — legacy.
- Утилиты: `DatabaseHelper` (SQLite schema v5, аддитивные миграции), `KidsTimeLimitPolicy`, `KidsQuotaScopeResolver`, `KidsCommunicationPolicy`, `KidsDefaultSmsRole`, `KidsSmsDeliveryPolicy`, `KidsSmsUriParser`, `KidsMmsPdu`/`KidsMmsQuarantinePolicy`, `KidsTelephonyStore`, `KidsScreenPinning`, `KidsParentPin`.
- Манифест: PIN-защищённые настройки; SMS/CallScreening/SMS-deliver компоненты и default SMS role; Screen Pinning; runtime permissions по включению функции; Android backup выключен; `<queries>` MAIN/LAUNCHER; `QUERY_ALL_PACKAGES` запрещён.
- CI: `.github/workflows/kidshome-baseline.yml`, debug APK + unit tests + lint; 8 test classes / 75 tests; device verification большинства функций открыта.

## 2. Архитектура remote scope (реализовано 2026-12-30)

### 2.1. Локальная политика и БД

Аддитивная миграция после v5 добавляет:

- сетевые правила: `internet_allowed` для каждого package/activity;
- `time_mode` (`not_configured`/`unlimited`/`limited`) и `daily_minutes`;
- remote-настройки: `device_id`, токен, `policy_version`, `sync_interval`, `last_sync`, `online_access_enabled`;
- маппинг локальных запросов времени на `client_uuid`.

Новые и обновлённые приложения получают `not_configured` + `internet_allowed=false` и скрыты. Запуск разрешён только allowlist-приложениям с настроенным временем; при неактивном VPN приложения с запрещённым интернетом не запускаются. `unlimited` отменяет индивидуальный и групповой дневной лимит; общий лимит и расписания сохраняются.

### 2.2. VPN-фильтр

`KidsNetworkGuardService` (VpnService, foreground + видимое уведомление/значок) направляет в локальный tun все заблокированные приложения (approved с `internet_allowed=false` + все неразрешённые пользовательские) через `addAllowedApplication`; пакеты отбрасываются без пересылки/логирования. Разрешённые приложения и системные исключения (SystemUI, телефон/SMS/MMS, Play Services, системные обновления, KidsHome, KidsHome Remote) обходят VPN. Список пересобирается при изменении политики/пакетов. Вариант A: always-on VPN без lockdown, автоперезапуск, DO-запрет изменения VPN; вариант B (`lockdown=true` + forwarding/NAT) — future. При неактивном/отозванном/конфликтном VPN запуск офлайн-приложений блокируется, статус показывается родителю.

### 2.3. Device Owner / Lock Task

- Реальный `DeviceAdminReceiver` вместо legacy-заглушки; ADB provisioning только на чистом/сброшенном устройстве.
- Lock Task: allowlist KidsHome + approved apps (`KidsHome Remote` — с разрешения родителя); `setLockTaskFeatures` (minSdk 29): Home/Keyguard on, Overview/Notifications/Global Actions off; экстренные вызовы доступны.
- `setAlwaysOnVpnPackage(admin, pkg, false)`, `DISALLOW_APPS_CONTROL`, `DISALLOW_CONFIG_VPN`, `DISALLOW_CONFIG_DEFAULT_APPS` (API 34+); PIN-пауза/деактивация; восстановление после перезагрузки.
- QR/NFC provisioning — future.

### 2.4. Синхронизация и сервер

- Клиент: pairing-код 10 мин одноразовый → `device_id` + токен (Android Keystore); HTTPS `HttpURLConnection` + `org.json`; `JobScheduler` 15/30/60/120/240 мин (родитель выбирает); после запроса времени polling 30 с/10 мин; транзакционное применение; сервер authoritative; локальные изменения без сети отправляются как новая версия; конфликт → серверная версия; `client_uuid`/идемпотентные решения. Реализовано 2026-12-30 (`KidsSyncPolicy`, `KidsTokenCrypto`, `KidsSyncApi`, `KidsSyncManager`, `KidsSyncScheduler`, `KidsSyncJobService`; схема SQLite v7; PR #59, device-verified 2026-12-30).
- VDS: `kids-api` (Python 3 stdlib + SQLite WAL, localhost:8094, systemd `kids-api.service`, `MemoryMax≈128M`, код в `server/kids-api/`) за nginx на `api.nexserv.ru` с отдельным сертификатом (реализовано и развёрнуто 2026-12-30); `kids-bot` (отдельный MAX-бот `@id231504890045_2_bot`, `server/kids-bot/`, `kids-bot.service`, long polling MAX API, админ-активация по `KIDS_BOT_ADMIN_IDS`; этап 6 — развёрнут и запущен 2026-12-30, long polling без ошибок, живой диалог в MAX проверен 2026-12-30 (владелец `/start` → меню администратора; сценарий родителя проверен 2026-12-30 со вторым не-админским MAX-аккаунтом 27477256); сайт `https://kidsbot.nexserv.ru/` с отдельным сертификатом); админ-кабинет `kids-admin` (Python 3 stdlib, `server/kids-admin/`, `kids-admin.service`, 127.0.0.1:8097, `https://admin.nexserv.ru` с отдельным сертификатом, login+TOTP, роли `superadmin`/`support`; этап 7 — развёрнут и проверен 2026-12-30); аудит 90 дней; бэкап SQLite через VDS (`backup-service-kids-api`, `backup-service-kids-bot`, `backup-service-kids-admin`).
- Таблицы: families, parents, parent_requests, children, devices, pairing_codes, policies, time_requests, admin_users, audit_log. Все запросы tenant-scoped по `family_id`.
- Приватность: на сервер не уходят PIN, SMS/MMS, контакты, звонки, экран, трафик; аудит и логи без чувствительных данных.

### 2.5. KidsHome Remote

Отдельное Android-приложение на RustDesk (AGPL-3.0), настроенное на RustDesk Server OSS VDS; не встраивается в KidsHome. В allowlist — только по решению родителя; сеанс видим, требует `MediaProjection` и Accessibility для управления. Реализовано 2026-12-30: форк `MagixNvrsk/rustdesk` (ветка `kids-home/remote`), APK `com.benny.openlauncher.remote` «KidsHome Remote» с предзаданными сервером `magixnvrsk.duckdns.org` и ключом RustDesk; собран в CI форка (run 52716702953), установлен на телефон (живое подключение не проверено — нет сети).

## 3. Ключевые файлы и правила изменений

- Activity: `app/src/main/java/com/benny/openlauncher/activity/`; сервисы/приёмники: `service/`, `receivers/`; утилиты: `util/`; манифест: `app/src/main/AndroidManifest.xml`; Gradle: `app/build.gradle`, корневой `build.gradle`; CI: `.github/workflows/kidshome-baseline.yml`.
- Сервер `kids-api`: `server/kids-api/` (`kids_api/app.py`, `db.py`, `policy.py`, `tests/test_api.py`, `deploy/`); на VPS — `/opt/kids-api` (127.0.0.1:8094), БД `/opt/kids-api/data/kids.db`.
- Бот `kids-bot`: `server/kids-bot/` (`kids_bot/bot.py`, `max_api.py`, `kids_api_client.py`, `state.py`, `tests/test_bot.py`, `deploy/`); на VPS — `/opt/kids-bot` (systemd `kids-bot.service`, active), `/etc/kids-bot/env`, состояние `/opt/kids-bot/data/state.sqlite3`; сайт `/var/www/kidsbot` + nginx `conf.d/kidsbot.nexserv.ru.conf` (TLS Let's Encrypt).
- Админ-кабинет `kids-admin`: `server/kids-admin/` (`kids_admin/web.py`, `templates.py`, `api_client.py`, `state.py`, `passwords.py`, `totp.py`, `tests/test_admin.py`, `deploy/`); на VPS — `/opt/kids-admin` (systemd `kids-admin.service`, active), `/etc/kids-admin/env`, состояние `/opt/kids-admin/data/admin.sqlite3`; nginx `conf.d/kids-admin.conf` (TLS Let's Encrypt `admin.nexserv.ru`).
- Изменения — небольшими ветками `kids-home/*` с PR; обновлять `KIDSHOME_SPEC.md`, `KIDSHOME_REMOTE_TZ.md`/`FEATURES`, `ROADMAP.md`, `AGENT.md`, `ARCHITECTURE.md`, `README.md`.
- Не смешивать реализованное с запланированным; каждой функции — unit-тесты для чистой логики/миграций и запись в device-матрицу.
