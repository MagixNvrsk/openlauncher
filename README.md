# KidsHome — child-friendly Android launcher

This repository is being adapted into **KidsHome**, a child-focused Android home screen with parent-approved apps, a persistent five-slot dock, time limits, and parent-protected settings. The approved requirements are in [KIDSHOME_SPEC.md](KIDSHOME_SPEC.md); implementation rules and current stage are in [AGENT.md](AGENT.md).

## Current development status

- [x] Preparation branch and non-destructive SQLite migration.
- [x] CI baseline: debug APK, unit tests and lint task complete successfully (run [#26](https://github.com/MagixNvrsk/openlauncher/actions/runs/49001059858)).
- [x] First child HOME shell added on `kids-home/preparation`: HOME intent filter, Android 11+ launcher query visibility, allowlist-only app tiles, three horizontal pages and five-slot dock shell.
- [x] First parent PIN gate, default groups and app approval picker with per-group assignment.
- [x] Parent daily-limit editor for total device use, a group, or an approved app (CI #69 passed).
- [x] Local usage tracking and launch-time quota enforcement (CI #77 passed; still requires device verification).
- [x] Weekly day/time schedule editor and launch-time schedule enforcement (CI #81 passed; still requires device verification).
- [x] Parent statistics for today and rolling seven days (CI verified in run #82).
- [x] Active-app quota monitor (best-effort alert/return-to-home path; CI run #87 passed, device verification outstanding).
- [x] Dock actions open the system dialer, SMS composer, camera and image picker without direct-call/SMS permissions (CI run #89 passed; call/SMS dock path superseded by the internal screens below).
- [x] Parent PIN-protected local contact allowlist editor; child dialer/SMS dock actions first require selecting an approved contact (CI run #91 passed; launcher-level only; extended to allow/block lists in PR #25).
- [x] Internal child Calls/SMS screens with parent-PIN-configured allowlist/blocklist, dial pad off by default, optional `READ_CONTACTS` photos/device-contact import, `ACTION_CALL`/`SmsManager` checks only for permitted numbers, inbound SMS filtering into local conversations; best-effort `CallScreeningService`/`ROLE_CALL_SCREENING` on API 29+ (PR #25; CI run 50468316694 passed; device verification pending).
- [x] Screen Pinning guidance (security/notification settings shortcuts) and first-run Usage Access/notifications requirement with explicit finish-anyway warning (PR #25; CI run 50468316694 passed; device verification pending).
- [x] Optional default SMS/MMS handler role on API 21+ with parent-only quarantine and pass-through when SMS/inbound is disabled, incoming MMS through platform telephony APIs without `INTERNET`, strict `SENDTO`/`RESPOND_VIA_MESSAGE` policy, outgoing MMS unsupported message, and in-app Screen Pinning baseline with parent-PIN-confirmed unpin (PR #27 on `kids-home/default-sms-impl`; CI run #50605548369 passed; device verification pending; schema v5 additive).
- [ ] OS-wide SMS blocking and incoming-call filtering on API < 29; decorative wallpaper artwork and animations. Limitations are documented in `KIDSHOME_SPEC.md` §6.
- [x] Six offline gradient wallpaper palettes selectable from parent settings (CI run #93 passed).
- [x] Parent-selected gallery photo wallpaper copied to app-private storage, limited to 20 MiB, validated and decoded with downsampling (CI run #99 passed).
- [x] Change parent PIN from authenticated settings (CI run #97 passed).
- [x] Child requests +15/+30/+60 daily minutes; parent PIN-protected approval/denial; approved grants apply only to the selected scope and date, without bypassing schedules (CI run #104 passed).
- [x] First-run parent setup checklist after initial PIN creation: PIN, app/group approval, Usage Access and notifications (required for time limits, with warning + explicit finish-anyway confirmation when missing), optional contacts, wallpaper, Screen Pinning guidance and time limits (PR #14; CI run #108; updated in PR #25, CI run 50468316694).
- [ ] Configurable dock slots, target API 36 behavior migration, minSdk 13 feasibility, and real-device/API-matrix testing.
- [x] Parent-PIN-protected Android notification settings shortcut and `POST_NOTIFICATIONS` declaration (PR #21 merged; CI run [#49558460484](https://github.com/MagixNvrsk/openlauncher/actions/runs/49558460484) passed build, unit tests, Android Lint and artifact upload). Android 13+ prompt timing with targetSdk 29 still requires device verification. Current build: minSdk 17 / compileSdk 36 / targetSdk 29; Gradle wrapper 8.13 / Android Gradle Plugin 8.11.2 / Java 17. API 36 toolchain upgrade is merged in PR #18; CI run [#49359642630](https://github.com/MagixNvrsk/openlauncher/actions/runs/49359642630) and post-merge master run [#49362756965](https://github.com/MagixNvrsk/openlauncher/actions/runs/49362756965) passed. PR #19 added Android 14+ typed foreground-service declarations and passed CI run [#49363158044](https://github.com/MagixNvrsk/openlauncher/actions/runs/49363158044); target SDK and runtime behavior remain unchanged pending a separate compatibility audit.


- [x] Parent-PIN-protected shortcut to Android app notification settings added for notification/usage-alert setup; Android 13+ `POST_NOTIFICATIONS` is declared. With current targetSdk 29, Android controls the timing of the initial notification-permission prompt; real-device prompt timing still needs verification.

**Important:** The current branch is an early development build, not a finished parental-control launcher. Parent PIN/app approval, app search, group management, daily-limit editing, local usage collection and pre-launch quota checks are present in the preparation branch. Usage tracking, launch-time quota checks, weekly schedule enforcement, wallpaper size validation and PIN management have passed CI; real-device verification is still required. Continuous interruption is best-effort only: Android 10+ restricts background activity launches, so KidsHome posts a notification requiring a tap; older releases attempt to return to HOME. This is not a guaranteed force-stop or secure lock. The child dock now opens internal Calls/SMS screens rather than the system dialer/SMS composer: calls use `ACTION_CALL` only for permitted numbers, SMS use `SmsManager` only for permitted numbers, and inbound SMS are stored/shown only for permitted senders when enabled. The parent configures allowlist/blocklist mode, dial pad (off by default), lists and optional device-contact import behind PIN; runtime permissions are requested only after an explanation when the feature is enabled, and denied permissions leave the feature off. Data stays local; `INTERNET` remains absent and Android backup is disabled. This is best-effort only: KidsHome is not the default SMS app (other SMS apps/notifications can still show messages), the OS-owned in-call screen may expose dialer/call log, other dialer/messaging apps remain usable unless the OS environment is locked down separately, and incoming-call filtering works only on API 29+ after `ROLE_CALL_SCREENING` is granted (API 24–28 call screening is limited to the default dialer; pre-29 incoming calls are not blocked or logged). An optional parent-controlled default SMS/MMS handler mode exists on API 21+ (`kids-home/default-sms-impl` branch, CI-verified, not yet device-verified): it adds the default-role manifest components and `RECEIVE_MMS`/`RECEIVE_WAP_PUSH`, writes allowed messages additively to the Telephony provider, keeps blocked messages in a parent-only local quarantine, passes all incoming SMS/MMS through when SMS is disabled while the role is held, receives MMS through platform telephony APIs without `INTERNET`, shows a localized unsupported message for outgoing MMS, and never auto-sends from external intents; see `KIDSHOME_SPEC.md` §12 for the device-verification checklist. In-app Screen Pinning integration (API 21+) is also CI-verified and device-unverified. Screen Pinning guidance is informational, not a Device Owner/DPC lock. Gallery imports are capped at 20 MiB and rejected if empty or invalid; the active wallpaper is preserved when an import fails. OS-level lock-down is not complete. Do not treat the current APK as a secure child lock-down solution. The upstream OpenLauncher project was discontinued; the historical upstream description is retained below.

---

![graphic](https://raw.githubusercontent.com/OpenLauncherTeam/openlauncher/master/fastlane/metadata/android/en-US/images/featureGraphic.png)

### Project discontinued
The OpenLauncher project is discontinued. The original project author has left the project many years ago and didn't come back. Also the project has not seen active development for years, or at least no considerable interest by the community to contribute. Technology doesn't stop in time and the Android platforms regulary gets new things that are expected by launchers. As well active development is require to support newer Android versions. I ([@gsantner](https://github.com/gsantner)) have been taking the time to keeping the project alive for many years, from now on I stop doing that. Move on and don't consider this codebase as it's dated. You likely are better off starting something fresh or fork a other more recent launcher project.

The suggestion is to use a different, active maintained launcher. If you are happy still with OpenLauncher as it is, feel free to keep using it as long you like to. If the latest release does not work, feel free to try a older version. BUT don't expect any future project changes. The last release can be downloaded from [F-Droid](https://f-droid.org/repository/browse/?fdid=com.benny.openlauncher).

All the best, Gregor.

### Description

This is an open source launcher project for Android devices that has been built completely from scratch. The main goal of this launcher is to find a healthy medium between customization and simplicity. At this point in time it implements most features required in a typical launcher but could benefit greatly from some general polish. If you would like to help out feel free to submit issues or ask about submitting a pull request with a feature you want to see in the launcher.

<div style="display:flex;">
<a href="https://f-droid.org/repository/browse/?fdid=com.benny.openlauncher">
    <img height="80" alt="Get it on F-Droid" src="https://f-droid.org/badge/get-it-on.png">
</a>
<a href="https://play.google.com/store/apps/details?id=com.benny.openlauncher">
    <img height="80" alt="Get it on Google Play" src="https://play.google.com/intl/en_us/badges/images/generic/en_badge_web_generic.png" />
</a>
</div>

<div style="display:flex;">
    <img src="https://raw.githubusercontent.com/OpenLauncherTeam/openlauncher/master/assets/screenshots.png">
</div>

### Status

If your instance is crashing frequently please update the app and reset the data and settings before creating an issue. This project is not actively developed at the moment since all of the main contributors either started working on other projects or find the current state of the launcher sufficient for daily use. If you would like to see a change please realize that it may not get added at all unless someone decides to write the functionality. Pull requests are welcome from anyone! Please ask about large features first, we can help navigate the codebase and talk about where best to add the functionality.

### Features

  * Paged desktop
  * Dock
  * Drag and drop
  * Hide apps
  * Scrollable background
  * Search bar
  * Icon packs

### Contributions

The project is always open for contributions and accepts pull requests. Please use the _auto reformat feature_ in Android Studio before sending a pull request. Translations can be contributed on GitHub. You can use Stringlate to translate the project directly on your Android phone. It allows you to post the translations on GitHub with little effort.

### Resources

  * Team: [bennykok](https://github.com/BennyKok) | [dkanada](https://github.com/dkanada) | [gsantner](https://github.com/gsantner)
  * Project: [Changelog](/CHANGELOG.md) | [License](/LICENSE)
  * F-Droid: [Metadata](https://gitlab.com/fdroid/fdroiddata/blob/master/metadata/com.benny.openlauncher.txt) | [Page](https://f-droid.org/packages/com.benny.openlauncher/) | [Wiki](https://f-droid.org/wiki/page/com.benny.openlauncher) | [Build](https://f-droid.org/wiki/page/com.benny.openlauncher/lastbuild)
 
### License

The app is licensed with Apache 2.0.


## Запросы дополнительного времени

Реализовано и проверено CI в run #104 (`kidshome-baseline-104`, доступен до 27.12.2026).

- Ребёнок может запросить +15, +30 или +60 минут после исчерпания дневного лимита.
- Запрос хранится локально в SQLite; для одной даты и области ограничения одновременно допускается один ожидающий запрос.
- Родитель просматривает очередь только после успешного ввода PIN и может разрешить или отклонить запрос.
- Одобренные минуты добавляются только к дневному лимиту указанной области и даты; исходное расписание доступа не меняется.
- Это управление запуском приложений из KidsHome, а не системная блокировка: запуск приложения в обход лаунчера не блокируется.
- Схема базы повышена до версии 3 аддитивной миграцией; существующая таблица расположения рабочего стола не удаляется.
