# ARCHITECTURE.md — KidsHome preparation

## Repository baseline

- Repository: `MagixNvrsk/openlauncher`
- Upstream project: OpenLauncher (fork of `OpenLauncherTeam/openlauncher`)
- Default branch at inspection: `master`
- Baseline commit inspected: `d86d23e14f8a045efad41fa5dd1de3c6250b4541`
- Application language: Java (Java 8 source/target)
- Module: `app`
- Application ID / manifest package: `com.benny.openlauncher`
- Root Java package: `com.benny.openlauncher`
- `compileSdkVersion`: 29 (baseline; KidsHome target requires upgrading compile SDK to 35)
- `targetSdkVersion`: 29 (module sets target to `version_compileSdk`; target 35 is a KidsHome requirement, not the current baseline)
- `minSdkVersion`: 17 (Android 4.2)
- Android Gradle Plugin: 3.6.3
- Gradle wrapper: 6.3
- Build tools: 29.0.3
- Version: 1.0.0 (versionCode 100)
- Dependencies use Android Support Libraries 28.0.0; Kotlin plugin is disabled.
- License: Apache License 2.0.

## Build and verification status

The preparation branch uses `.github/workflows/kidshome-baseline.yml` (Ubuntu 22.04, JDK 17 for SDK setup and JDK 8 for Gradle). It installs Android platform 29/build-tools 29.0.3, builds the `flavorAtestDebug` APK, runs default-flavor unit tests, and uploads APK/reports. Superseded runs are cancelled by a concurrency group. Baseline verification succeeded in run [#26](https://github.com/MagixNvrsk/openlauncher/actions/runs/49001059858): the nightly debug APK, unit tests and lint task completed; artifact `kidshome-baseline-26` was uploaded. The first KidsHome shell passed build, unit tests and lint in run [#33](https://github.com/MagixNvrsk/openlauncher/actions/runs/49001989569). The parent PIN/app picker passed build, unit tests and lint in [run #44](https://github.com/MagixNvrsk/openlauncher/actions/runs/49002796001). Grouped child desktop, app search and group CRUD are awaiting the current CI run.

## Main application flow

- `app/src/main/AndroidManifest.xml`
  - Declares `OnBoardActivity` as the launcher entry point.
  - `KidsHomeActivity` owns `MAIN` + `HOME` + `DEFAULT`; the original `HomeActivity` remains available internally as legacy OpenLauncher UI.
  - `KidsParentActivity` is non-exported and is launched by a long-press on the KidsHome title; it gates app approval behind the parent PIN.
  - Declares a narrow `<queries>` intent for `MAIN` + `LAUNCHER` to support app discovery on Android 11+ without `QUERY_ALL_PACKAGES`.
  - Declares legacy settings, app-hiding, onboarding, shortcut and notification components.
  - Manifest does not declare `INTERNET`; a narrow launcher `<queries>` declaration is present.
  - Existing permissions include wallpaper, external storage, vibration, status-bar expansion,
    package deletion and write-settings. These must be reviewed and reduced for KidsHome.
- `activity/HomeActivity.java`
  - Main launcher activity; owns the desktop, dock, drawer, search bar, minibar and view setup.
  - Initializes `Setup`, `DatabaseHelper`, `AppManager`, app update listeners and gesture handlers.
  - Keeps `CATEGORY_HOME` / `CATEGORY_DEFAULT` intent-filter behavior.
- `activity/homeparts/HpInitSetup.java`
  - Concrete setup wiring for settings, database, app manager and event callbacks.
- `manager/Setup.java`
  - Static access point for application context, settings, database, app loader and event handler.

## Desktop, dock and item rendering

- `widget/Desktop.java`
  - ViewPager-backed, multi-page desktop; handles cell pages, drag/drop and item placement.
- `widget/CellContainer.java`
  - Grid cell layout, occupancy, measurement and drag/drop support shared by desktop/dock.
- `widget/Dock.java`
  - Bottom dock implemented as a CellContainer; currently supports upward-swipe drawer opening.
- `model/Item.java`
  - Shared model for APP, SHORTCUT, GROUP, ACTION and WIDGET items; contains icon, label,
    intent, grid coordinates, spans and nested group items.
- `model/App.java`
  - Installed application model (label, package/class name, icon, shortcut metadata).
- `viewutil/ItemViewFactory.java`
  - Creates desktop/drawer item views and widget views from Item models.
- `widget/AppItemView.java`
  - Icon + label tile rendering and click/long-click handling.
- `viewutil/IconLabelItem.java`, `PopupIconLabelItem.java`,
  `PopupDynamicIconLabelItem.java`, `GroupDrawable.java`
  - Reusable icon/label and group presentation components.
- `util/DragHandler.java`, `util/DragAction.java`,
  `activity/homeparts/HpDragOption.java`, `viewutil/DesktopCallback.java`
  - Drag operation routing and desktop/dock callbacks.
- `widget/PagerIndicator.java`, `DesktopOptionView.java`,
  `ItemOptionView.java`, `GroupPopupView.java`
  - Page indicator and desktop/item edit overlays.

## Existing app drawer and search (to replace/remove)

- `widget/AppDrawerController.java` — animated drawer container and open/close state.
- `widget/AppDrawerGrid.java` — full installed-app grid with alphabetic fast-scroll.
- `widget/AppDrawerPage.java` — paginated installed-app drawer.
- `widget/AppDrawerGridAdapter.java` — grid adapter.
- `activity/homeparts/HpAppDrawer.java` — toggles visibility of desktop, dock and search bar.
- `activity/homeparts/HpSearchBar.java`, `widget/SearchBar.java` — app/web search surface.
- `viewutil/DrawerAppItem.java` — drawer-specific app item.
- `util/AppManager.java` — discovers and caches installed launcher activities; used by drawer
  and desktop item resolution. KidsHome should retain safe package discovery while limiting
  child-visible entries to the parental allowlist.

The primary layout is `res/layout/activity_home.xml`, which embeds `res/layout/view_home.xml`.
The home layout currently contains drawer/minibar structures and must be simplified when the
KidsHome app-group screen is introduced.

## App discovery and persistent storage

- `util/AppManager.java` — PackageManager/LauncherApps discovery, app cache and update listeners.
- `util/DatabaseHelper.java` — SQLiteOpenHelper for `home.db`.
  - Current database version: 4. Version 2 added KidsHome tables additively, version 3 added extra-time request/grant tables, and version 4 adds `kid_comm_settings` and `kid_sms_messages` additively while reusing existing `kid_contact_rules` and `kid_phone_log`; existing layout data is preserved.
  - Current table: `home`.
  - Columns: `time` (primary key), `type`, `label`, `x`, `y`, `data`, `page`,
    `desktop`, `state`.
  - Persists desktop/dock items, including app intents, groups, actions and widget metadata.
  - Version 2 adds KidsHome tables using additive `CREATE TABLE IF NOT EXISTS` migration; existing `home` layout data is preserved.
  - `getKidAllowedAppComponents()` exposes only explicitly approved package/activity pairs to the child launcher.\n  - `ensureKidDefaultGroups()` creates the four starter categories once. Group list/allowlist queries and `replaceKidAllowedAppsForGroup()` support parent app assignment without replacing other categories.
- `util/BackupHelper.java` — configuration backup/restore.
- `util/AppSettings.java` — SharedPreferences-backed launcher settings (preference file
  name `app`); includes desktop grid, drawer, search, dock, gestures, themes and appearance.

KidsHome persistence should add versioned tables for app-to-group assignment, allowlist state,
usage totals, time limits/schedules, contacts/number lists, dock configuration and pending
extra-time requests. Do not overload the current `home` item table with unrelated records.

## Usage collection and daily quotas

- `service/KidsUsageTrackingService.java` is a local foreground service started by `KidsHomeActivity`.
- API 21+ reads daily per-package foreground totals from `UsageStatsManager`. The parent must explicitly grant Usage Access through `Settings.ACTION_USAGE_ACCESS_SETTINGS`; cumulative snapshots and sub-second remainder are stored in private SharedPreferences, and deltas are added to `kid_usage_daily`.
- API 17–20 polls the top task through `ActivityManager.getRunningTasks(1)` every five seconds, with `GET_TASKS` declared and a screen-off receiver pausing the counter. This is a legacy best-effort path and must be tested on real devices/OEM builds.
- The service keeps a foreground notification while collecting. No network or analytics SDK is used.
- `DatabaseHelper` provides per-package daily totals, group totals (distinct packages assigned to the group), component-to-group lookup, approved-component lookup by package, and inclusive date-range summaries by package and current group.
- Parent settings display local usage totals for today and the rolling seven-day period. App labels are resolved from the package manager; missing/uninstalled packages fall back to their package name. Historical group totals use current assignments.
- `KidsHomeActivity` evaluates total, group and app daily quotas before launching a child tile. An app daily quota replaces its group daily quota; the total daily quota remains an independent ceiling. Schedules are evaluated independently of daily quotas: an app schedule overrides only the group schedule, a schedule-only app override does not disable the group daily quota, and an app daily quota does not disable the group schedule window. When blocked, a child-friendly dialog asks the child to contact a parent. The active-app monitor in `KidsUsageTrackingService` includes the same parent-approved extra minutes as the launch gate.
- The active-app monitor resolves the foreground activity through `KidsQuotaScopeResolver`: an exact approved package/activity match uses that component, while an inner activity (or missing foreground class) falls back to every approved component of the same package. If several approved components of one package are mapped to different groups/limits, all of them are evaluated and any blocking limit wins. Unapproved packages only receive the total-device limit.
- Current limitation: the gate runs before launch only. It does not yet force-stop or cover an app already in the foreground when a quota is reached; Android 10+ shows a best-effort notification instead. The parent UI stores weekly schedules as `v1|daysMask|startMinute|endMinute` alongside daily quotas. The policy evaluates weekday/time windows before launch; Monday is bit 0, Sunday bit 6, and overnight tails belong to the start day. App schedules override only group schedules while total-device schedules remain independent, and schedule windows do not replace daily quotas. Schedules can be saved without a daily quota. The schedule editor and enforcement passed CI run #81; usage tracking and quota accuracy still require real-device verification.

## Settings and parental-control entry points

- `activity/SettingsActivity.java` — current multi-fragment settings host.
- `fragment/SettingsMasterFragment.java` — settings root navigation.
- `fragment/SettingsDesktopFragment.java`, `SettingsDockFragment.java`,
  `SettingsAppDrawerFragment.java`, `SettingsAppearanceFragment.java`,
  `SettingsBehaviorFragment.java`, `SettingsMiscellaneousFragment.java`,
  `SettingsAboutFragment.java` — existing settings sections.
- `activity/HideAppsActivity.java`, `fragment/HideAppsFragment.java` — legacy hide-app flow.
- `activity/MinibarEditActivity.java` — legacy side minibar editor.
- `util/AppSettings.java` — shared preference access layer.
- `activity/ColorActivity.java` — shared activity/theme base.

KidsHome should introduce a PIN-gated `ParentalSettingsActivity` and child-safe screens;
existing adult preference screens should not remain reachable by the child.

## Widgets and other adult-oriented subsystems

- `viewutil/WidgetHost.java`, `widget/WidgetContainer.java`,
  `widget/WidgetView.java` — AppWidget host, binding and resize behavior.
- `util/IconPackHelper.java` — icon-pack integration.
- `util/LauncherAction.java`, `widget/MinibarView.java`,
  `viewutil/MinibarAdapter.java` — launcher actions and side minibar.
- `notifications/NotificationListener.java` — notification badge listener.
- `receivers/ShortcutReceiver.java`, `activity/AddShortcutActivity.java` — shortcut creation.
- `receivers/AppUpdateReceiver.java` — package install/remove/update broadcasts.
- `receivers/DeviceAdminReceiver.java` — device-admin integration.
- `util/Tool.java`, `viewutil/DialogHelper.java` — shared utilities/dialogs.
- `activity/OnBoardActivity.java`, `AutoFinishActivity.java`, `MoreInfoActivity.java`
  — onboarding, helper and information activities. Onboarding now uses platform views rather than the unavailable `material-intro-screen` artifact.
- `in/championswimmer/sfg/lib/` — Apache-2.0 gesture detector source is vendored into the app because the legacy JitPack binary is unavailable; its license is retained under `app/src/main/assets/licenses/`.

## KidsHome implementation notes

The complete, user-approved product requirements are recorded in `KIDSHOME_SPEC.md`.
That specification is the acceptance authority for product behavior, API compatibility,
privacy, staged implementation and testing. This architecture document is a technical map,
not a substitute for the full specification.



1. Preserve `HomeActivity` as the HOME activity until the child-safe replacement is proven;
   preserve its MAIN/HOME/DEFAULT filter.
2. Keep desktop paging, CellContainer grid, drag/drop and current item rendering as the
   starting point for large child tiles.
3. Replace drawer visibility/navigation with allowlisted app groups; do not expose the full
   PackageManager result set to the child.
4. Implement schema migrations before any new SQLite tables; never drop the existing home
   layout on upgrade.
5. API 30+ package discovery needs explicit `<queries>` for MAIN/LAUNCHER.
6. `UsageStatsManager` is available from API 21; API 13–20 require the specified legacy
   launch registration + `ActivityManager` polling tracker, with a 1-second service interval
   and screen-off pause handling.
7. Required target is minSdk 13 / targetSdk 35 in one Java build. The current baseline is
   minSdk 17 / compileSdk 29 / targetSdk 29. This is a substantial compatibility migration:
   upgrade compile SDK and target, audit every dependency and API reference, and hide or
   degrade unavailable features without crashes. API 29+ should request ROLE_HOME where
   supported; API 24+ may offer ROLE_CALL_SCREENING.
8. Runtime permissions for contacts, calls and SMS should be requested only when the parent
   enables the corresponding feature, with an explanatory pre-permission screen.
9. Keep `INTERNET` absent; check merged manifest and all product flavors during verification.
10. Keep Java. Prefer platform APIs and avoid third-party dependencies except those proven
    necessary for API 13 compatibility. No network dependencies, ads, analytics or telemetry.

## Calls/SMS and threat model (2026-12-19)

- `util/KidsCommunicationPolicy.java` — pure Java number normalization (digits, last 10-digit comparison), allowlist/blocklist mode normalization and `isAllowed`; covered by `KidsCommunicationPolicyTest` (8 tests).
- `util/KidsCommsUtils.java` — permission/telephony/SIM helpers, optional device-contact loading and contact-photo decoding (only with granted `READ_CONTACTS`; contact data stays local).
- `activity/KidsCallsActivity.java`, `KidsSmsActivity.java`, `KidsConversationActivity.java`, `KidsCommsUi.java` — non-exported internal child screens excluded from Recents. Calls check policy before `ACTION_CALL` + `CALL_PHONE`; SMS check policy before `SmsManager` + `SEND_SMS`; conversations read local message rows by conversation key. Dial pad is off by default; blocked/unknown numbers show child-friendly dialogs; no-SIM/unavailable-telephony/missing-permission cases show messages.
- `receivers/KidsSmsReceiver.java` — exported with `BROADCAST_SMS` permission; handles `SMS_RECEIVED` using `SmsManager`/PDU parsing with API guards, requires `RECEIVE_SMS` + `READ_SMS` and parent-enabled SMS/inbound settings, and stores only permitted senders' messages in `kid_sms_messages` (policy events in `kid_phone_log`).
- `service/KidsCallScreeningService.java` — API 24+ `CallScreeningService` gated by `values/bools.xml` (`false`) / `values-v24/bools.xml` (`true`); fails open on errors, forwards non-incoming calls on API 29+, and disallows/rejects/skips notifications for disallowed incoming callers. Effective only on API 29+ after `ROLE_CALL_SCREENING`; API 24–28 binds only the default dialer; pre-29 incoming calls are not blocked/logged.
- Parent-side wiring in `KidsParentActivity`: PIN-gated calls/SMS settings, allow/block list editors, device-contact import, permission explanation dialogs before each runtime request, `ROLE_CALL_SCREENING` flow, Screen Pinning guidance, first-run Usage Access/notifications warning and explicit “finish anyway”.
- `AndroidManifest.xml` declares `READ_CONTACTS`, `CALL_PHONE`, `SEND_SMS`, `RECEIVE_SMS`, `READ_SMS` with optional telephony hardware feature (`required="false"`), plus the new activities/receiver/service; `INTERNET` remains absent. All flavor merged manifests must be checked during verification.
- Threat-model decision and API-level limitations are authoritative in `KIDSHOME_SPEC.md` §6/§7: best-effort launcher without Device Owner/DPC; no claim of OS-wide SMS blocking, pre-29 incoming-call blocking, or blocking of other dialers/apps/notifications.

## Key resource locations

- Layouts: `app/src/main/res/layout/`
- Values/themes/strings: `app/src/main/res/values/` and localized `values-*/`
- Icons and drawables: `app/src/main/res/drawable*/`, `mipmap*/`
- Manifest: `app/src/main/AndroidManifest.xml`
- Gradle module: `app/build.gradle`
- Root Gradle versions: `build.gradle`
- Wrapper: `gradle/wrapper/gradle-wrapper.properties`
- CI: `.github/workflows/kidshome-baseline.yml`
- Build orchestration: `Makefile`

---
This document records the inspected upstream-derived baseline. Update it alongside each
architectural change; do not treat planned KidsHome components as already implemented.


## KidsHome implementation status (2026-12-12)

- `activity/KidsHomeActivity.java` is the new HOME entry point. It queries installed launcher activities and renders only exact package/activity pairs present in `kid_allowed_apps`.
- The first screen shell has three horizontal desktop pages, a 4×5 cell layout per page, a five-slot fixed dock placeholder, and an explicit “Назначить главным” action. Android 10+ uses `RoleManager.ROLE_HOME`; older supported versions open system Home settings where available.
- The empty state intentionally shows no installed apps until a parent approval flow exists. The dock is not functional yet.
- Current platform baseline remains `minSdk 17`, `compileSdk/targetSdk 29`; the required `minSdk 13` and `targetSdk 35` migration is not complete. Do not claim API 13–35 support.
- Security milestone still outstanding: parent PIN/settings and all configuration screens must be implemented before the launcher can be considered a child-safe restricted environment.
