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
- `compileSdkVersion`: 29
- `targetSdkVersion`: 29 (module sets target to `version_compileSdk`)
- `minSdkVersion`: 17 (Android 4.2)
- Android Gradle Plugin: 3.6.3
- Gradle wrapper: 6.3
- Build tools: 29.0.3
- Version: 1.0.0 (versionCode 100)
- Dependencies use Android Support Libraries 28.0.0; Kotlin plugin is disabled.
- License: Apache License 2.0.

## Build and verification status

The repository contains a CI workflow at `.github/workflows/build-android-project.yml`.
It runs `make clean all` on pushes and pull requests using Java 8. The Makefile builds
lint, unit tests and APK variants, copies APKs to `dist/`, and inspects package
metadata with `aapt`.

At the time this file was written, the Actions API reported no workflow runs for
this repository. Therefore the pristine baseline APK build and installation have
**not yet been verified**. An architecture-only commit on the preparation branch
will trigger the existing push workflow; its result must be checked before code
changes begin.

## Main application flow

- `app/src/main/AndroidManifest.xml`
  - Declares `OnBoardActivity` as the launcher entry point.
  - Declares `HomeActivity` for `MAIN` + `HOME` + `DEFAULT` (the Android home-screen role).
  - Declares legacy settings, app-hiding, onboarding, shortcut and notification components.
  - Current manifest does not declare `INTERNET` and does not declare package-visibility `<queries>`.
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
  - Current database version: 1.
  - Current table: `home`.
  - Columns: `time` (primary key), `type`, `label`, `x`, `y`, `data`, `page`,
    `desktop`, `state`.
  - Persists desktop/dock items, including app intents, groups, actions and widget metadata.
  - Current `onUpgrade()` drops and recreates `home`; this destructive behavior must be
    replaced by versioned, non-destructive migrations before adding KidsHome tables.
- `util/BackupHelper.java` — configuration backup/restore.
- `util/AppSettings.java` — SharedPreferences-backed launcher settings (preference file
  name `app`); includes desktop grid, drawer, search, dock, gestures, themes and appearance.

KidsHome persistence should add versioned tables for app-to-group assignment, allowlist state,
usage totals, time limits/schedules, contacts/number lists, dock configuration and pending
extra-time requests. Do not overload the current `home` item table with unrelated records.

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
  — onboarding, helper and information activities.

## KidsHome implementation notes

1. Preserve `HomeActivity` as the HOME activity until the child-safe replacement is proven;
   preserve its MAIN/HOME/DEFAULT filter.
2. Keep desktop paging, CellContainer grid, drag/drop and current item rendering as the
   starting point for large child tiles.
3. Replace drawer visibility/navigation with allowlisted app groups; do not expose the full
   PackageManager result set to the child.
4. Implement schema migrations before any new SQLite tables; never drop the existing home
   layout on upgrade.
5. API 30+ package discovery needs explicit `<queries>` for MAIN/LAUNCHER.
6. `UsageStatsManager` is available from API 21; older supported APIs require a separate
   foreground-task tracker and must guard deprecated/unavailable APIs.
7. Requested API 13 compatibility conflicts with current `minSdkVersion 17` and must be
   resolved deliberately. Lowering minSdk alone is insufficient because current code and
   dependencies may reference APIs unavailable on API 13.
8. Runtime permissions for contacts, calls and SMS should be requested only when the parent
   enables the corresponding feature, with an explanatory pre-permission screen.
9. Keep `INTERNET` absent; check merged manifest and all product flavors during verification.
10. No Kotlin migration is planned; no new network dependencies are planned.

## Key resource locations

- Layouts: `app/src/main/res/layout/`
- Values/themes/strings: `app/src/main/res/values/` and localized `values-*/`
- Icons and drawables: `app/src/main/res/drawable*/`, `mipmap*/`
- Manifest: `app/src/main/AndroidManifest.xml`
- Gradle module: `app/build.gradle`
- Root Gradle versions: `build.gradle`
- Wrapper: `gradle/wrapper/gradle-wrapper.properties`
- CI: `.github/workflows/build-android-project.yml`
- Build orchestration: `Makefile`

---
This document records the inspected upstream-derived baseline. Update it alongside each
architectural change; do not treat planned KidsHome components as already implemented.
