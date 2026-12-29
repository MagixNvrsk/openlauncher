# KidsHome — Roadmap and risk register

**Статус:** обновлено 2026-12-29. Этап 0 смержен (PR #32): `minSdk 29`, ветки API < 29 удалены в коде KidsHome, bool-ресурсы ролей убраны; этап 1 — прототип VPN-фильтра (`KidsNetworkGuardService`, `KidsNetworkPolicy`) и Device Admin Receiver (`KidsDeviceAdminReceiver`) в коде, CI-verified, device verification не выполнена; этап 2 — реализован, CI-verified и **Device-verified (2026-12-29)** (схема SQLite v6, `KidsRemotePolicy`, скрытие `not_configured`); унаследованный код OpenLauncher/opoc — отдельной очисткой; remote scope (этапы 3–10) не реализован. Документы: [KIDSHOME_REMOTE_TZ.md](KIDSHOME_REMOTE_TZ.md), [KIDSHOME_FEATURES.md](KIDSHOME_FEATURES.md), [KIDSHOME_SPEC.md](KIDSHOME_SPEC.md), [KIDSHOME_DEVICE_OWNER_SPEC.md](KIDSHOME_DEVICE_OWNER_SPEC.md).

Легенда: **Implemented** — код/сборка; **CI-verified** — GitHub Actions; **Device-verified** — проверено на устройстве; **Open** — не сделано; **Future** — зафиксировано, не реализуется.

**Правило мержа (решение владельца, 2026-12-27):** все PR с зелёным CI мержатся сразу и все сразу — без ожидания отдельной команды; при красном CI PR не мержится, правки доводятся до зелёного.

## 1. Утверждённый remote scope (2026-12-27)

- Один APK; `minSdk 29`, `compileSdk 36`, `targetSdk 29`; онлайн-функции выключены по умолчанию; Java only.
- Интернет и время по приложениям: `internet_allowed=false` по умолчанию; `time_mode` = `not_configured` (скрыто/запуск запрещён), `unlimited`, `limited N`. Новые и обновлённые приложения — `not_configured`. «Без ограничения» отменяет индивидуальный и групповой дневной лимит; общий лимит устройства и расписания сохраняются.
- VPN-фильтр блокирует approved без интернета и все неразрешённые пользовательские приложения (кроме системных исключений); вариант A — always-on VPN без lockdown + DO-запрет изменения + автоперезапуск; вариант B — Future. При неактивном VPN запуск офлайн-приложений блокируется.
- Device Owner: ADB на чистом устройстве, Lock Task, always-on VPN, PIN-пауза/деактивация; QR/NFC — Future.
- Сервер: `api.nexserv.ru` + `admin.nexserv.ru` с отдельными сертификатами; `kids-api` (Python+SQLite, localhost:8093, systemd, nginx), `kids-bot`; мультисемейные аккаунты, роли `superadmin`/`support`, TOTP; заявка родителя из бота → активация/отклонение админом; аудит 90 дней; бэкапы VDS.
- Синхронизация: сервер — источник истины; пресеты 15/30/60/120/240 мин; polling 30 с/10 мин после запроса времени; код привязки 10 мин одноразовый.
- KidsHome Remote — отдельный AGPL-3.0 APK на RustDesk с VDS-сервером.
- Доступ к приватным данным: не передавать PIN, SMS, контакты, звонки, экран, трафик.

## 2. Этапы реализации (этап 0 — Implemented/CI-verified; этап 1 — прототип Implemented/CI-verified, device verification pending; этап 2 — Implemented/CI-verified/Device-verified (2026-12-29); этапы 3–10 — Open)

| Этап | Работы | Оценка |
|---|---|---:|
| 0 | **Выполнено (ветка `kids-home/stage0-minsdk29`):** `version_minSdk = 29`; удалены ветки API < 29 в коде KidsHome (сервис, утилиты, приёмники, UI); убраны bool-ресурсы ролей (манифест без `@bool`); унаследованный код OpenLauncher/opoc — отдельной очисткой; документация обновлена | 1–2 дня |
| 1 | **Прототип в коде (CI-verified, device verification не выполнена):** `KidsNetworkPolicy` (системные исключения + выбор блокируемых, unit-тесты), `KidsNetworkGuardService` (VpnService: tun с `addAllowedApplication`, split tunneling, уведомление, `onRevoke`), `KidsDeviceAdminReceiver`; манифест: `INTERNET`, VpnService, receiver. Device-verified на Xiaomi 23129RN51X (Android 16/API 36): APK CI установлен, `dpm set-device-owner` — Device Owner назначен (`KidsDeviceAdminReceiver`), приложение запускается (2026-12-29); VPN-сервис ждёт согласия VPN из UI (этап 3) | 3–5 дней |
| 2 | **Implemented/CI-verified/Device-verified (2026-12-29, Xiaomi 23129RN51X, Android 16/API 36):** схема SQLite v6 (аддитивно после v5): `kid_app_policy` (`internet_allowed`=0, `time_mode`=`not_configured`/`unlimited`/`limited`, `daily_minutes`), `kid_remote_settings` (`online_access_enabled`=0, `sync_interval_minutes` 15/30/60/120/240); `KidsRemotePolicy` + `KidsRemotePolicyTest`; скрытие `not_configured` в `KidsHomeActivity`. Device-проверка: после factory reset установлен APK мастер-рана #245 (`b948dd99`, стабильная подпись), `dpm set-device-owner` → Success, приложение запускается, БД `user_version=6` с новыми таблицами; разрешённое приложение без строки политики скрыто, с `time_mode='unlimited'` — отображается | 6–8 дней |
| 3 | Родительский UI (PIN): интернет/время, VPN-разрешение/статус, запрет запуска при неактивном VPN | 5–7 дней |
| 4 | Production VPN + Device Owner: Lock Task, always-on VPN, ограничения, пауза/деактивация, перезагрузка | 6–10 дней |
| 5 | `kids-api` на `api.*`: DNS/сертификат, nginx, systemd, SQLite-схема, привязка/синхронизация, запросы, аудит, бэкап | 6–9 дней |
| 6 | `kids-bot`: заявки и активация, дети/устройства, политики, время, интервал, уведомления | 5–7 дней |
| 7 | Админ-кабинет `admin.*`: TOTP, роли, заявки, аккаунты, статусы, аудит | 4–6 дней |
| 8 | Sync-клиент KidsHome: HTTPS, JobScheduler, конфликты, офлайн-очередь | 4–6 дней |
| 9 | KidsHome Remote (RustDesk Android) | 3–7 дней |
| 10 | Тестирование, безопасность, CI, документация, выпуск | 7–9 дней |

Итого ~7–10 недель для одного разработчика (6–9 без KidsHome Remote).

## 3. Базовая версия (2026-12-20, Implemented/CI-verified)

- Java-only, Gradle 8.13/AGP 8.11.2, `compileSdk 36`, `targetSdk 29`, `minSdk 29` (этап 0; ранее 17), Support Libraries 28.0.0.
- 75 unit-тестов в 8 классах; CI собирает debug APK и lint (`abortOnError false`, 33 старых lint error/139 warnings); device verification не выполнена.
- SQLite schema v5 (аддитивно): KidsHome-таблицы, доп. время, comm settings/SMS, quarantine. Android backup отключён.
- Реализовано: HOME-лаунчер/allowlist/группы/PIN; лимиты/расписания/доп.время/статистика; звонки/SMS/MMS, default SMS role, CallScreeningService; Screen Pinning baseline; обои.
- Известные долги: монолитные `KidsHomeActivity`/`KidsParentActivity`, hard-coded строки, legacy-компоненты, `jcenter()`, отсутствие release pipeline/подписи, device matrix, branch cleanup.

## 4. Проверка и будущие опции

**Матрица device verification для remote scope (заполнить):** API 29, 33/34, 35+ и OEM по VPN-фильтру (заблокированные/разрешённые/неразрешённые/системные исключения, Wi-Fi/LTE/IPv6/reboot, конфликт VPN, неактивный VPN), времени (`not_configured`/`unlimited`/`limited`, общий/групповой/расписание), DO (ADB provisioning, Lock Task, always-on VPN A, пауза/деактивация, экстренные вызовы), синхронизации (код, интервал, polling, конфликты, offline), бота/админки (заявка, изоляция семей, TOTP, аудит), KidsHome Remote (MediaProjection/Accessibility, видимый сеанс).

**Историческая матрица baseline (API 21/24/29/33/34/35, OEM):** HOME, Usage Access/FGS, лимиты/расписания/доп.время, монитор, PIN, звонки/SMS/MMS, Screen Pinning, обои — все строки пусты, device verification не выполнена.

**Future (не реализовывать без решения):** VPN B (`lockdownEnabled=true` + forwarding/NAT), QR/NFC provisioning, targetSdk 35/36, отдельный offline flavor, веб-кабинет/APK родителя, несколько устройств на ребёнка, release pipeline/подпись/публикация, очистка legacy/модуляризация UI, локализация hard-coded строк, branch cleanup.

## 5. Телефон и проверка на устройстве (2026-12-29)

- **Подключённый телефон (постоянно):** Xiaomi **23129RN51X**, Android 16 (API 36), сборка `16.V816.0.6.0.WGRRUXM` (HyperOS/MIUI V140); adb-серийник `7TJRHA9H5999LZM7`; adb — `C:\Users\Админ\PlatformTools\platform-tools\adb.exe` (platform-tools 37.0.3). Телефон остаётся подключённым к компьютеру.
- **Правило владельца (2026-12-29):** после каждого выполненного шага сразу, без вопросов и отдельной команды, проверять результат на телефоне (установка APK из CI, запуск, logcat, dpm и т.п.). Все важные факты, результаты проверок и решения автоматически записывать в `ROADMAP.md`. После успешной проверки каждого этапа на телефоне сразу приступать к реализации следующего этапа — без отдельной команды.
- **Проверка этапа 1 (2026-12-29):** установлен debug APK из CI (master run #234, package `com.benny.openlauncher.nightly.debug`); `dpm set-device-owner com.benny.openlauncher.nightly.debug/com.benny.openlauncher.receivers.KidsDeviceAdminReceiver` → Success; `dpm list-owners`: User 0 — DeviceOwner, Affiliated; приложение запускается (KidsHomeActivity), падений в logcat нет.
- **VPN-сервис:** прямой запуск из `adb shell` запрещён (требует `android.permission.BIND_VPN_SERVICE`) — нужно согласие VPN из UI приложения (`VpnService.prepare`), это этап 3. Проверка VPN на устройстве — после появления UI-кнопки.
- **Проверка этапа 2 (2026-12-29):** APK стадии 2 не установился поверх этапа 1 — `INSTALL_FAILED_UPDATE_INCOMPATIBLE` (каждый CI-ран генерировал свой debug-ключ). Старый пакет является Device Owner: `adb uninstall` → `DELETE_FAILED_DEVICE_POLICY_MANAGER`, `dpm remove-active-admin` → SecurityException (non-test admin), `MASTER_CLEAR` через adb не сработал. Требуется factory reset телефона (вручную), затем повторная установка и назначение Device Owner. Для будущих сборок добавлена стабильная debug-подпись: `kidshome-debug.p12` (alias `androiddebugkey`, пароль `android`) + `signingConfigs.debug` в `app/build.gradle` — CI-сборки теперь имеют одинаковую подпись.
- **Проверка этапа 2 — попытка без сброса (2026-12-29):** собрана временная сборка с отдельным `applicationId` (`com.benny.openlauncher.stage2check`, ветка `kids-home/tmp-stage2-check`, CI run #246 — success), APK скачан в `C:\Users\Админ\AppData\Local\Temp\gigatool\kidshome-apk-stage2check\outputs\apk\flavorAtest\debug\app-flavorAtest-debug.apk`; установка не выполнена — adb-соединение оборвалось (`error: closed` на `adb shell` и `adb install`, перезапуск adb-сервера и `adb reconnect` не помогли), затем телефон пропал из `adb devices` и USB-устройств Windows. Временная ветка удалена. Ожидается повторное подключение телефона (и factory reset).
- **Проверка этапа 2 — выполнена (2026-12-29):** телефон сброшен factory reset (аккаунтов нет, старый пакет и Device Owner удалены, `dpm list-owners` → `no owners`). Установлен APK мастер-рана #245 (`b948dd99`, стабильная debug-подпись, `versionName` 261229): `adb install -r` → Success; `dpm set-device-owner com.benny.openlauncher.nightly.debug/com.benny.openlauncher.receivers.KidsDeviceAdminReceiver` → Success; `dpm list-owners`: User 0 — DeviceOwner, Affiliated. Запуск: `topResumedActivity=KidsHomeActivity`, падений в logcat/crash buffer нет. БД на устройстве: `user_version=6`, таблицы `kid_app_policy` (package_name, activity_name, internet_allowed, time_mode, daily_minutes, updated_at) и `kid_remote_settings` (key, value) созданы, по умолчанию 0 строк (дефолты `online_access_enabled=0`, `sync_interval_minutes=15` — в коде). Проверка скрытия `not_configured`: в БД временно добавлена группа «Тест» с `com.android.camera/com.android.camera.Camera` без строки политики → экран пустой («Здесь появятся приложения…»), приложение скрыто; после добавления строки `kid_app_policy` с `time_mode='unlimited'` → группа «Тест» и плитка «Камера» отображаются. После теста исходная пустая БД восстановлена. Замечание: для пакета-Device Owner `am force-stop` игнорируется системой (`Ignoring request to force stop protected package`), перезапуск процесса — `adb shell run-as <pkg> kill -9 <pid>` (процесс поднимается заново).
