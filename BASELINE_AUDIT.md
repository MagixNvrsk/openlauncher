# KidsHome — Baseline audit

**Branch:** `kids-home/preparation`  
**Audit scope:** repository metadata, Gradle configuration, manifest, launcher entry points, app registry and SQLite helper.  
**Build status:** not yet executed; see CI note below.

## Confirmed upstream baseline

- Java 8 source/target compatibility.
- Android Gradle Plugin 3.6.3, Gradle wrapper 6.3.
- `compileSdkVersion` 29, `targetSdkVersion` 29, `minSdkVersion` 17.
- One Gradle module, `:app`; application ID `com.benny.openlauncher`.
- Support Library 28.0.0 (not AndroidX).
- Manifest has no declared `INTERNET` permission at baseline.
- `HomeActivity` already declares MAIN + HOME + DEFAULT; onboarding activity is the regular LAUNCHER entry point.
- Existing app discovery uses `ACTION_MAIN` + `CATEGORY_LAUNCHER` on older versions and `LauncherApps` for newer work-profile support. API 30+ package visibility declarations are not yet present.

## High-risk findings before implementation

### 1. SQLite upgrade destroys user data

File: `app/src/main/java/com/benny/openlauncher/util/DatabaseHelper.java`

- Database name: `home.db`; schema version: 1.
- Existing table `home` stores item IDs, type, label, coordinates, serialized intent/group/widget data, page, desktop/dock placement and visibility state.
- `onUpgrade()` drops `home` and recreates it. `onDowngrade()` delegates to the same destructive path.
- This is unacceptable for KidsHome because the existing user's desktop/dock layout must survive upgrade.

**Required remediation:** introduce a versioned, non-destructive migration strategy. Keep the existing `home` table intact; add KidsHome tables in additive migrations. Never drop the legacy table during upgrade or downgrade. Add migration tests with representative desktop, dock, group and shortcut rows before changing the database version.

### 2. Existing app-removal detection misses multiple removals

File: `app/src/main/java/com/benny/openlauncher/util/AppManager.java`

- Existing `getRemovedApps(oldApps, newApps)` returns immediately after finding the first missing app.
- If multiple apps are removed between refreshes, only one is reported to listeners and only one app's associated launcher entries are cleaned during that refresh.

**Required remediation:** collect every missing app before returning; test zero, one and multiple removed apps. This behavior is relevant to the acceptance requirement that removed applications disappear from the child screen.

### 3. Existing launcher is a general-purpose launcher, not a child allowlist

- Current `AppSettings` stores a hidden-app list; this is the inverse of the KidsHome requirement.
- The current app drawer exposes the installed-app catalog and is not an approval-gated child registry.
- Existing widgets, shortcuts, gestures, settings and drawer functionality must be audited and removed from the child-facing experience or placed behind the parent PIN. Merely hiding a few preferences is not a sufficient child lock.

**Required remediation:** create a positive allowlist as the authoritative child-visible registry. Newly installed apps must default to not approved. Keep parent picker and all configuration screens behind PIN.

### 4. Build pipeline needs a deterministic baseline job

- The former CI workflow used deprecated `actions/cache@v2` and `actions/upload-artifact@v2.2.1`; GitHub runner logs confirmed automatic rejection before any project build step. That obsolete workflow has been removed from this preparation branch and replaced by the dedicated baseline workflow.
- The repository's Gradle wrapper and wrapper JAR are present. The wrapper distribution is Gradle 6.3; AGP 3.6.3 expects a compatible Java 8 toolchain.
- A dedicated workflow `.github/workflows/kidshome-baseline.yml` has been added on this branch. It pins Ubuntu 20.04, Temurin Java 8, Android platform 29/build-tools 29.0.3, builds `assembleFlavorAtest`, runs the actual unit-test task, and uploads APK/reports.
- GitHub Actions accepted the new workflow and created run #1 (run ID `48973678820`), currently queued at the last check. The legacy CI run failed before checkout/build because its cache and artifact actions were deprecated. Therefore the baseline build is still unverified until the new job completes.

## Manifest / platform gaps

- Current manifest has no `<queries>` block for API 30+ launcher package discovery.
- Existing permissions include wallpaper, external storage, vibration, status bar expansion, package deletion and write settings. KidsHome should remove permissions that are not required by its approved feature set.
- Required future permission set for calls/SMS must be justified and requested at point of use; do not add SMS/call permissions until those features and role behavior are implemented.
- Required targetSdk 35 / minSdk 13 is not currently supported by the baseline configuration. Do not lower minSdk or raise targetSdk as an isolated edit; audit dependencies, Java API references, permission behavior and manifest first.

## Local build environment check

The available working container has OpenJDK 21, but no installed Gradle and no Android SDK/ANDROID_SDK_ROOT. The project wrapper is Gradle 6.3 and the project uses AGP 3.6.3, so running this baseline with the available JDK 21 would not be a valid baseline verification. Use the dedicated Java 8 CI job.

## Gate before feature implementation

Do not claim the baseline is green until the new workflow produces a successful APK artifact and test result. Once green, implementation should start with additive SQLite migration and the positive allowlist/parent PIN foundation, then proceed through the seven approved stages in `KIDSHOME_SPEC.md`.
