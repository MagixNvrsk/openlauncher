# AGENT.md — KidsHome implementation instructions

## Source of truth
- Follow [KIDSHOME_SPEC.md](KIDSHOME_SPEC.md), the approved product specification.
- Java only. No Kotlin, AndroidX, internet access, advertising, analytics, telemetry, or unnecessary SDKs.
- Work on focused `kids-home/*` branches and open pull requests. Merge only after CI passes.
- Preserve the original OpenLauncher database and user data. SQLite migrations must be additive and tested.
- Distinguish implemented, CI-verified, and device-verified behavior. Never claim unsupported platform enforcement.

## Product safety and privacy
- The child desktop shows only exact package/activity components explicitly approved by a parent. Newly installed apps stay hidden until approval.
- Parent configuration, app approvals, groups, themes, wallpapers, time limits, contacts, and PIN management require the parent PIN.
- Do not expose unrestricted legacy launcher settings or app drawer from the child desktop.
- No `INTERNET` permission, network calls, ads, analytics, or third-party telemetry. Keep user data local.
- Threat model decision (2026-12-19): KidsHome is a best-effort launcher without Device Owner/DPC. The system status bar, notification shade, Android Settings, other apps/dialers/SMS apps, notification actions, the system in-call UI and emergency calls cannot be reliably locked. Document this and offer Android Screen Pinning guidance plus security/notification settings shortcuts. First-run setup must require Usage Access (API 21+) and notifications for time limits; missing either shows a warning and needs an explicit “finish anyway” confirmation.
- Communication allowlist/blocklist applies to KidsHome's internal call/SMS screens, outgoing `ACTION_CALL`/`SmsManager` checks, incoming SMS storage filtering and API 29+ `CallScreeningService`. It does not filter other dialers/messaging apps, their notifications, or incoming calls on API < 29. Never claim OS-wide call/SMS filtering.
- Usage monitoring and quota interruption are best-effort, not a force-stop or secure device lock.
- Never add broad package visibility or `QUERY_ALL_PACKAGES`; retain narrow MAIN/LAUNCHER queries.

## Platform requirements and known baseline
- Product target: Java, minSdk 13, targetSdk 35, one APK with runtime API branching.
- Current build after PR #18: **minSdk 17, compileSdk 36, targetSdk 29**; Gradle wrapper 8.13, Android Gradle Plugin 8.11.2, Java 17, legacy Support Libraries 28.0.0. The API 36 toolchain build, unit tests, Android Lint and APK/report upload passed in CI run [#49359642630](https://github.com/MagixNvrsk/openlauncher/actions/runs/49359642630); post-merge master CI also passed in run [#49362756965](https://github.com/MagixNvrsk/openlauncher/actions/runs/49362756965). ButterKnife and its JDK-incompatible annotation processor were removed from the touched activities; view binding there now uses `findViewById`. This is a build-toolchain milestone only: it does not establish target API 36 behavior or real-device compatibility.
- Do not change SDK numbers in isolation. Toolchain-only migration is complete through API 36: Gradle 8.13 / AGP 8.11.2 / compileSdk 36. Keep targetSdk 29 until a separate audit updates foreground-service types, notification permission, edge-to-edge insets, large-screen behavior, storage access, package visibility and dependencies with CI at each step. PR #19 merged the Android 14+ `specialUse` foreground-service declaration and passed CI run [#49363158044](https://github.com/MagixNvrsk/openlauncher/actions/runs/49363158044). The special-use subtype still requires separate Google Play policy review for Play distribution. Do not assume compileSdk 36 proves target API compatibility or Play policy approval.
- Parent settings include a PIN-gated shortcut to Android app notification settings and the manifest declares `POST_NOTIFICATIONS`. Because targetSdk remains 29, Android 13+ controls the initial permission-prompt timing after notification-channel creation; do not describe this as an app-controlled runtime request. Verify the prompt and denied-permission behavior on Android 13/14 devices before raising targetSdk.
- API 21+: UsageStatsManager and user-granted Usage Access. API 17–20: legacy task polling is best-effort. API 13–16 are not currently supported by the build.
- API 24+: `CallScreeningService` is declared (enabled API 24+ via `@bool/kids_call_screening_available`), but Android binds it for third-party apps only on API 29+ after the user grants `ROLE_CALL_SCREENING`; on API 24–28 only the default dialer can screen calls. API < 24: unavailable. Pre-29 incoming calls are not blocked or logged; the scope reduction is recorded in `KIDSHOME_SPEC.md` §6. Emergency calls are never blocked.
- API 30+: package visibility requires narrow `<queries>` declarations.

## Current implementation state (master)
- KidsHomeActivity is registered as HOME. It displays only explicitly approved package/activity components on up to three horizontal pages, with a 4×5 grid and five-slot dock shell. A HOME-role/settings action is available.
- Parent mode is PIN-protected. PIN is four digits, stored as salted SHA-256 digest in private SharedPreferences; five failed attempts cause a persisted 30-second lockout. Authenticated settings can change the PIN. A first-run checklist is implemented after initial PIN creation (PR #14 merged; CI run #108 passed); it guides app/group approval, appearance, time limits, Usage Access, notifications and optional contacts. Finishing while Usage Access (API 21+) or notifications are missing shows a warning and requires an explicit “finish anyway” confirmation.
- Parent app picker supports search, exact component approval, and assignment to four default groups: Игры, Программы, Обучение, Творчество. Parent can create, rename, delete, and reorder groups. Unapproved/new apps remain hidden.
- Parent can configure daily limits for total device use, groups, and apps, plus weekly day/time schedules. App schedules override group schedules; total-device schedules remain independent. Schedule windows and daily quotas are evaluated independently: a schedule-only app override does not disable its group's daily limit, and an app daily limit does not disable the group's schedule window. An app daily limit replaces the group daily limit; the total daily limit remains an independent ceiling. Overnight schedule tails belong to the previous selected day. All information stays on-device and Android backup/device-transfer extraction is disabled (`android:allowBackup="false"` plus `data_extraction_rules.xml`).
- Usage statistics show today and a rolling seven-day period by app and group. Group history is calculated using current app-to-group assignments, not historical assignments at the time of use.
- Usage tracking stores local daily totals. API 21+ reads UsageStatsManager and requires parent-granted Usage Access; API 17–20 uses legacy running-task polling. Active-app quota monitoring and quota interruption are best-effort. Android 10+ uses a notification tap to return to KidsHome because background activity launches are restricted.
- Internal child communication screens (`KidsCallsActivity`, `KidsSmsActivity`, `KidsConversationActivity`) are non-exported and excluded from Recents; the five-slot dock's Calls/SMS actions open them only after the parent enables the feature. Camera and Photos still open OS actions. Parent settings (behind PIN) manage enable toggles, allowlist/blocklist mode, allow/block lists, dial pad (off by default), device-contact import (`READ_CONTACTS` requested only after explanation) and the primitive `CallScreeningService` role flow (API 29+). Calls use `ACTION_CALL` + `CALL_PHONE` only after policy checks; SMS use `SmsManager` + `SEND_SMS`; inbound SMS are stored locally/displayed only when enabled and granted `RECEIVE_SMS` + `READ_SMS` for permitted senders. Disallowed attempts show clear child-friendly explanations; missing SIM/telephony/permissions are handled with messages. System in-call UI and other SMS apps remain outside KidsHome control; pre-29 incoming calls are not blocked/logged. Policy rules are pure Java (`KidsCommunicationPolicy`) with unit tests; schema v4 adds `kid_comm_settings` and `kid_sms_messages` additively (existing `kid_contact_rules`/`kid_phone_log` reused).
- Six offline gradient wallpaper themes are available. Parent can also select a gallery photo; it is copied to app-private storage, input is capped at 20 MiB, empty/invalid images are rejected, and the decoded display image is downsampled to a maximum 2048-pixel edge. Selecting a built-in theme disables the custom photo.
- Product-feature CI passed through run #104: debug APK, unit tests, Android lint and artifact upload. Run #104 artifact: `kidshome-baseline-104` (5,985,840 bytes; expires 2026-12-27). The upgraded API 35 toolchain also passed debug APK, unit tests, Android Lint and artifact upload in run [#49358258344](https://github.com/MagixNvrsk/openlauncher/actions/runs/49358258344).
- CI does not replace device testing. Real-device behavior, OEM differences, usage accounting accuracy, wallpaper picker behavior, and HOME/role flows remain unverified.

## Known gaps / next stages
1. Configurable five dock slots and child-safe tile rearrangement/persistent layout.
2. Device verification of communication behavior/model limits: internal call/SMS flows, permission prompts and denial fallbacks, no-SIM/unavailable telephony, allowlist/blocklist switches, incoming SMS filtering, system in-call UI behavior, and `CallScreeningService` with `ROLE_CALL_SCREENING` on API 29/33/34/35 (API 24–28 limitation is documented). OS-wide SMS filtering and pre-29 incoming-call blocking are not implemented.
3. Target API 36 behavior migration: finish PR #19's typed foreground-service setup, add parent-mediated Android 13+ notification permission handling, audit Android 15 edge-to-edge and Android 16 large-screen behavior, then raise targetSdk only after device/API testing. Assess minSdk 13 separately because current minSdk is 17 and several implemented APIs need guarded fallbacks.
4. Security review, migration tests, release APK, and real-device verification.

## Required workflow for every change
1. Read the relevant source, tests, and current branch version before editing.
2. Make a narrow change on a `kids-home/*` branch and open a PR.
3. Run GitHub Actions; inspect the actual job result and logs.
4. Fix compile, test, or lint regressions before dependent work.
5. Update README.md and ARCHITECTURE.md when implementation status or architecture changes.
6. Add tests for pure logic and migrations. Mark device-only behavior unverified until tested.
7. Report exact PR/commit/CI results and limitations.


## Запросы дополнительного времени

Реализовано в PR #12, объединённом в `master`; CI run #104 полностью прошёл (debug APK, unit tests, Android Lint, artifact upload). Артефакт `kidshome-baseline-104` доступен до 27.12.2026.

- Ребёнок может запросить +15, +30 или +60 минут после исчерпания дневного лимита.
- Запрос хранится локально в SQLite; для одной даты и области ограничения одновременно допускается один ожидающий запрос.
- Родитель просматривает очередь только после успешного ввода PIN и может разрешить или отклонить запрос.
- Одобренные минуты добавляются только к дневному лимиту указанной области и даты; исходное расписание доступа не меняется.
- Это управление запуском приложений из KidsHome, а не системная блокировка: запуск приложения в обход лаунчера не блокируется.
- Схема базы повышена до версии 3 аддитивной миграцией; существующая таблица расположения рабочего стола не удаляется.

## Звонки, SMS и модель угроз (2026-12-19)

- Решение по модели угроз: KidsHome остаётся best-effort лаунчером без Device Owner/DPC. Шторка уведомлений, системные настройки, другие приложения/звонилки/ SMS-приложения, системный экран звонка и экстренные вызовы не блокируются; в родительских настройках есть инструкция по Screen Pinning и переходы в настройки безопасности/уведомлений. Первичная настройка требует Usage Access (API 21+) и уведомления; при их отсутствии показывается предупреждение и нужно явное «Завершить всё равно».
- Внутренние экраны звонков/SMS (`KidsCallsActivity`, `KidsSmsActivity`, `KidsConversationActivity`) исключены из недавних и не открывают системную звонилку/SMS-композер. Родитель включает звонки/SMS, режим allowlist/blocklist, набор номера (по умолчанию выключен), списки контактов и импорт из телефонной книги (`READ_CONTACTS` только после объяснения).
- Исходящие вызовы — `ACTION_CALL` + `CALL_PHONE` только для разрешённого номера; запрещённый номер получает экран «Этот номер не разрешён». SMS — `SmsManager` + `SEND_SMS` только разрешённым; входящие сохраняются и показываются только при включённых SMS/входящих и разрешениях `RECEIVE_SMS` + `READ_SMS` и только от разрешённых отправителей. Ограничения: системный экран звонка может показать журнал звонков после вызова, другие SMS-приложения могут показывать уведомления, а на API < 29 входящие звонки не блокируются и не журналируются (на API 24–28 CallScreeningService доступен только телефону по умолчанию; на API 29+ — после выдачи `ROLE_CALL_SCREENING`).
- База данных обновлена до версии 4 аддитивно: добавлены `kid_comm_settings` и `kid_sms_messages`; существующие таблицы и данные не удаляются. Локальные данные не покидают устройство; `INTERNET` отсутствует.
