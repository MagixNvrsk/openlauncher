# KidsHome — Device Owner / DPC lock-down specification

**Статус:** согласовано владельцем 2026-12-27; этап 1 — прототип в коде (`KidsDeviceAdminReceiver`, `KidsNetworkGuardService`), CI-verified, device verification не выполнена; этап 4 (Lock Task / always-on VPN / ограничения / пауза-деактивация) — реализован, CI-verified и Device-verified 2026-12-29 на Xiaomi 23129RN51X (Android 16/API 36), подробности — в [ROADMAP.md](ROADMAP.md) §5; остальная матрица API/OEM не проверена. Заменяет черновик от 2026-12-19 в части открытых решений.  
**Связанные документы:** [KIDSHOME_REMOTE_TZ.md](KIDSHOME_REMOTE_TZ.md), [KIDSHOME_SPEC.md](KIDSHOME_SPEC.md), [KIDSHOME_FEATURES.md](KIDSHOME_FEATURES.md), [ARCHITECTURE.md](ARCHITECTURE.md), [ROADMAP.md](ROADMAP.md).

## 1. Цель

Опциональный режим для выделенного детского устройства, при котором KidsHome активируется как **Device Owner (DO)** и обеспечивает:

- Lock Task с allowlist приложений;
- always-on VPN для локального сетевого фильтра `KidsNetworkGuardService`;
- запрет изменения VPN и настроек приложений;
- защиту PIN-родителя и роли HOME;
- корректное выключение/паузу/деактивацию по PIN.

Режим включается только явным решением родителя на чистом/сброшенном устройстве. Обычный детский режим без Device Owner и Screen Pinning baseline продолжают работать.

## 2. Зафиксированные решения (2026-12-27)

- **minSdk:** 29 (Android 10+); `compileSdk 36`, `targetSdk 29`. Отдельный частичный режим для API 22–27 не нужен.
- **Provisioning:** только **ADB на чистом/сброшенном устройстве**. QR/NFC managed provisioning — будущая опция, не реализуется сейчас.
- **VPN:** вариант **A** — always-on VPN без lockdown (`lockdownEnabled=false`), запрет изменения VPN через Device Owner, автоперезапуск сервиса. Вариант **B** (`lockdownEnabled=true` + полноценная пересылка трафика разрешённых приложений) фиксируется как будущая опция.
- **Неактивный VPN:** запуск офлайн-приложений из KidsHome блокируется; родитель видит статус.
- **Сеть:** локальный VPN блокирует все приложения без разрешения (включая неразрешённые), кроме системных исключений; разрешённые приложения обходят VPN (split tunneling).
- **Пакет:** один APK KidsHome; Device Admin Receiver заменяет legacy-заглушку.
- **Активация:** только после factory reset; в родительском UI показывается предупреждение и копируемая ADB-команда.
- **Деактивация/пауза:** требуют PIN родителя; после деактивации ограничения снимаются.
- **Лицензия/распространение:** sideload/F-Droid; Google Play вне области.

## 3. Provisioning и деактивация

### 3.1. Активация через ADB

Первичный и единственный способ первой версии:

1. Устройство должно быть чистым/сброшенным (нет аккаунтов и предыдущего DO).
2. Включить отладку по USB; поставить APK KidsHome.
3. Выполнить команду (точное имя компонента уточняется при реализации; вместо legacy-заглушки должен быть реальный `DeviceAdminReceiver`):

```bash
adb shell dpm set-device-owner com.benny.openlauncher/.receivers.KidsDeviceAdminReceiver
```

4. Проверить `dpm list-owners` / `isDeviceOwnerApp`; в PIN-разделе KidsHome отображается статус «Device Owner активен».

Команда и предупреждение о factory reset показываются только в PIN-защищённых настройках. Приложение не пытается silently стать Device Owner.

### 3.2. Будущая опция: QR/NFC provisioning

Зафиксировано в документации как будущая возможность: `ACTION_PROVISION_MANAGED_DEVICE`, `EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME`, NFC-провижининг. В первой версии не реализуется; APK устанавливается вручную (sideload/ADB) до назначения Device Owner. Объявленный в едином APK `INTERNET` в provisioning не участвует: онлайн-функции выключены по умолчанию и разрешаются только родителем.

### 3.3. Пауза и деактивация

- **Пауза:** временно остановить Lock Task (и при необходимости VPN) после PIN для обслуживания; после завершения — вернуться в детский режим. Семантика паузы должна сохранять DO и ограничения, пока родитель явно не выберет иное; итоговое поведение фиксируется в UI и тестах.
- **Деактивация:** по PIN с явным подтверждением: остановить Lock Task, снять ограничения, остановить always-on VPN, очистить allowlist, вызвать `clearDeviceOwnerApp` (с учётом поведения API 29+). Если система не позволяет, документируется factory reset как резервный путь.
- Забытый PIN: backdoor отсутствует; документируется factory reset через recovery.

## 4. Enforcement policy

### 4.1. Lock Task

- `DevicePolicyManager.setLockTaskPackages(admin, packages)` — список пакетов: KidsHome + утверждённые детские приложения. `KidsHome Remote` включается только после явного разрешения родителя.
- `setLockTaskFeatures(admin, flags)` (API 28+, доступно на minSdk 29):
  - `LOCK_TASK_FEATURE_HOME` — включено, чтобы Home возвращал в KidsHome (проверить, что KidsHome является HOME);
  - `LOCK_TASK_FEATURE_KEYGUARD` — включено для сохранения device credential/экстренных вызовов;
  - `LOCK_TASK_FEATURE_OVERVIEW`, `LOCK_TASK_FEATURE_NOTIFICATIONS`, `LOCK_TASK_FEATURE_GLOBAL_ACTIONS` — отключены.
  - Итоговая комбинация флагов проверяется на реальных устройствах; экстренные вызовы не должны блокироваться.
- `startLockTask()` вызывается из foreground KidsHome после PIN/подтверждения; при активном DO входит в `LOCK_TASK_MODE_LOCKED`.
- Если KidsHome не является HOME, перед включением Lock Task родитель назначает его домашним приложением; при необходимости используется DO preferred-activity policy.

### 4.2. Always-on VPN и сетевой фильтр

- `DevicePolicyManager.setAlwaysOnVpnPackage(admin, packageName, false)` — always-on VPN для `KidsNetworkGuardService`, **lockdown=false** (вариант A).
- `DISALLOW_CONFIG_VPN` и связанные ограничения не дают ребёнку отключить/сменить VPN.
- VPN-сервис: foreground service с видимым уведомлением; `START_STICKY`; восстановление после перезагрузки; перезапуск при сбое/смене сети; обработка `onRevoke()`.
- В VPN-туннель через `addAllowedApplication` включаются все приложения, которым интернет запрещён (разрешённые с `internet_allowed=false` + неразрешённые пользовательские), кроме системных исключений: SystemUI, телефон/SMS/MMS, Play Services (если есть), системные обновления, KidsHome, KidsHome Remote.
- Если VPN не активен/разрешение отозвано/конфликт с другим VPN: запуск офлайн-приложений из KidsHome блокируется, родитель видит статус в KidsHome и MAX-боте.
- **Ограничение варианта A:** если VPN-сервис временно остановлен, запрещённые приложения могут получить сеть до перезапуска. DO-запреты и автоперезапуск уменьшают окно; полная гарантия требует варианта B (будущая опция).

### 4.3. Ограничения пользователя (минимальный набор)

- `DISALLOW_APPS_CONTROL` — защита от удаления/отключения/очистки приложений.
- `DISALLOW_CONFIG_VPN` — защита настроек VPN.
- `DISALLOW_CONFIG_DEFAULT_APPS` (API 34+) — защита приложений по умолчанию.
- Не добавлять ограничения, ломающие звонки, SMS/MMS, экстренные вызовы, обновление UI и работу самого KidsHome; любые дополнительные ограничения требуют явного решения и записи в ТЗ.

### 4.4. Восстановление после перезагрузки

- При старте/возврате в foreground проверять `isDeviceOwnerApp`, состояние Lock Task (`ActivityManager.getLockTaskModeState()`), состояние VPN; при необходимости перезапускать VPN/возвращать HOME без циклов и падений.
- Если DO отозван внешне, приложение не падает и показывает предупреждение родителю.

## 5. UI

### 5.1. Родительские настройки (PIN)

Раздел «Защищённый режим устройства»:

- статус Device Owner (не активен / активен / ограниченно доступно);
- предупреждение о dedicated-устройстве и factory reset;
- копируемая ADB-команда;
- кнопки: активировать/обновить политику, синхронизировать allowlist, включить Lock Task, пауза, деактивация;
- статус always-on VPN и VPN-фильтра;
- предупреждение о том, что QR/NFC provisioning и VPN lockdown пока не поддерживаются.

### 5.2. Детский экран

- Только KidsHome и разрешённые приложения; никаких DO-настроек и подсказок о provisioning.
- При заблокированном VPN-фильтре офлайн-приложения не запускаются и показывают понятное сообщение.

## 6. Тестирование и приёмка

- Provisioning через ADB на чистом устройстве Android 10, 11, 12, 13, 14, 15 (по доступности) + минимум один нестандартный OEM.
- Lock Task: Home/approved apps navigation, blocked Settings/unapproved apps, emergency call availability, reboot persistence, pause/resume, decommission/clear DO, uninstall attempt.
- VPN: блокировка офлайн-приложений и неразрешённых приложений, работа разрешённых приложений, системные исключения, Wi-Fi/LTE, IPv6, reboot, конфликт с другим VPN, отзыв разрешения.
- Проверить, что `KIDSHOME_SPEC.md`, `AGENT.md`, `ROADMAP.md`, `README.md` и `ARCHITECTURE.md` обновлены при изменении поведения.
- No claimed feature is device-verified until the device matrix is recorded.

## 7. Будущие опции (зафиксировано)

1. VPN-вариант B: `lockdownEnabled=true` + полноценная пересылка/NAT трафика разрешённых приложений (жёсткая блокировка при падении VPN).
2. QR/NFC Device Owner provisioning.
3. `targetSdk` 35/36 migration.
4. Отдельный build flavor для полностью офлайн-сборки, если понадобится.
5. Несколько устройств на одного ребёнка.
