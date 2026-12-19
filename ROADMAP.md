# KidsHome — Roadmap and risk register

Status: working document based on the audit of `master` at `17ec7e22` (2026-12-15) and open PRs #22/#23.
This file maps findings from the code audit to priorities and verification criteria. It does not replace [KIDSHOME_SPEC.md](KIDSHOME_SPEC.md); when they disagree, the specification wins, and any scope reduction must be recorded there explicitly.

Legend:
- **Implemented** — code exists and passes local/CI build.
- **CI-verified** — unit tests/lint/assemble pass in GitHub Actions.
- **Device-verified** — checked manually on a stated Android version/OEM (not yet true for any feature below).
- **Open** — not implemented or not audited.

## Current baseline (as of audit)

- Java-only fork, package `com.benny.openlauncher`; no `INTERNET`, no third-party analytics SDKs.
- Toolchain: Gradle 8.13, AGP 8.11.2, Java 17, `compileSdk 36`, `targetSdk 29`, `minSdk 17`; Support Libraries 28.0.0; `jcenter()` still present.
- Build flavors/tasks: `assembleFlavorAtestDebug`, `testFlavorDefaultDebugUnitTest`, `lintFlavorDefaultDebug`; lint runs with `abortOnError false`.
- Unit tests: 2 classes / 19 tests (`AppManagerTest`, `KidsTimeLimitPolicyTest`). No migration, PIN, wallpaper, service or instrumented tests.
- No release build, signing config, git tag or GitHub release; CI APK artifacts expire in 14 days.
- Open docs PR #22; PR #23 contains the first audit fixes listed below. CI did not start for PR #23 and workflow dispatch returned HTTP 422 "Actions has been disabled for this repository" even though repository settings report Actions enabled.

## P0 — blockers before real child use

- [ ] **OS-enforced call/SMS handling or explicit scope reduction** (Open)
  - Current dock opens the system dialer/SMS composer with a number from the local contact allowlist; a child can change the number, use another dialer/messaging app, notification actions or settings.
  - Options: implement internal call/SMS screens plus `CALL_PHONE`/`SEND_SMS` with allowlist/blocklist and `CallScreeningService` where role/default-app support exists (API 24+), or remove call/SMS from the approved product spec and UI.
  - Acceptance: updated `KIDSHOME_SPEC.md`; behavior documented per API level; device tests on API 24/29/34/35.

- [ ] **Real-device verification** (Open)
  - No feature is device-verified yet. Verify at minimum on API 29, 33/34 and 35 devices (plus an OEM build): Usage Access grant, foreground service start/restart, `specialUse` notification, launch-gate blocks, approved extra minutes, weekly schedules, overnight tails, active-app monitor and return-home notification tap, wallpaper picker/downsampling, PIN change/lockout, HOME role flow.
  - Acceptance: filled device matrix in this file or a linked checklist, with device model/API/OEM and observed results.

- [ ] **Threat model / OS-level limits** (Partly documented in `AGENT.md`)
  - A launcher cannot block the notification shade, system Settings, other launchers/apps or notification actions. Decide: document as best-effort with Screen Pinning guidance, or move toward Device Owner/DPC for real lock-down.
  - Add explicit first-run setup requirement to enable notifications (and Usage Access) because quota alerts on Android 10+ rely on notifications; without them the child sees no interruption.
  - Acceptance: documented decision in `KIDSHOME_SPEC.md`/`AGENT.md`; setup checklist reflects it.

- [ ] **Active-app monitor component mismatch fallback** (Open)
  - `KidsUsageTrackingService` builds `package/class` from the foreground component and looks up the group only by that exact component. On API 29+ the foreground activity class may not equal the launcher component, so group/app limits may not resolve.
  - Fix: fall back to package-level lookup (and/or map package to approved components) with unit tests for policy resolution.
  - Acceptance: tests for package-only match, ambiguous multi-activity apps, unmapped packages.

## P1 — before public beta

- [ ] **targetSdk 35/36 migration** (Open; keep targetSdk 29 until stepwise audit)
  - Add explicit `android:exported` for every component with intent filters.
  - Audit and remove legacy permissions/components: `WRITE_SETTINGS`, `REQUEST_DELETE_PACKAGES`, `READ/WRITE_EXTERNAL_STORAGE`, `EXPAND_STATUS_BAR`, `GET_TASKS`, `requestLegacyExternalStorage`; review `specialUse` foreground-service type for Google Play policy (requires policy review).
  - Handle Android 13+ notification permission flow, edge-to-edge insets on Android 15, large-screen behavior on Android 16, storage access, package visibility `<queries>`.
  - Acceptance: separate PRs per step, CI green at each step, device verification on API 35/36, Play policy note for `specialUse`.

- [ ] **minSdk 13 vs 17 decision** (Open)
  - Specification targets minSdk 13, build is minSdk 17; API 13–16 paths do not exist. Either implement guarded fallbacks and tests, or formally raise the spec minimum to 17.
  - Acceptance: decision recorded in `KIDSHOME_SPEC.md` and `AGENT.md`; build matches.

- [ ] **Legacy code and attack-surface cleanup** (Open)
  - Remove unused upstream OpenLauncher code still present in the manifest/project: old `HomeActivity`, `SettingsActivity`, drawers, widgets, `NotificationListener`, `DeviceAdminReceiver`, `AddShortcutActivity`, `FilePickerActivity`, etc. Audit exported components (e.g. `OnBoardActivity` with MAIN/LAUNCHER currently leads into KidsHome).
  - Acceptance: manifest components are only those needed by KidsHome; lint warning set reduced; APK size measured before/after.

- [ ] **Modularize monolithic UI code** (Open)
  - Current: `KidsParentActivity` ~1308 lines and `KidsHomeActivity` ~542 lines, built programmatically in Java; hard to test and extend.
  - Solution: keep activities as thin coordinators and extract cohesive Java helpers/controllers: PIN gate/session (`KidPinController`), app/group editing (`KidAppPolicyEditor`), limit/schedule parsing+validation (`KidLimitEditor`, `KidScheduleCodec`), wallpapers/themes (`KidWallpaperManager`), contacts, statistics presenter, extra-time request queue, home pager/tile renderer, dock controller, first-run checklist. Move screen construction to XML layouts/custom views or dedicated view builders; no Kotlin/AndroidX/new dependencies.
  - Acceptance: controllers covered by unit tests, activities contain only lifecycle/wiring, each screen has a layout or view-builder class; existing 19 tests stay green and new logic tests are added.

- [ ] **Localization and branding** (Open)
  - Move >230 hard-coded Russian string literals out of Java (`KidsHomeActivity`, `KidsParentActivity`, `KidsUsageTrackingService`) into `res/values/strings.xml`; add `values-en`. This is also enabled by the modularization above (view builders/XML layouts take strings from resources).
  - Replace upstream app name (`OpenLauncher` / `OL Nightly`) and decide package/applicationId; note database migration implications if package changes.
  - Acceptance: no user-visible hard-coded strings in Java; both locales build; a test or lint check guards against new hard-coded UI strings.

- [ ] **UI specification gaps** (Open)
  - Icons 96dp, text 18sp, touch targets 72dp, animations; six drawn wallpaper themes (currently six gradients); configurable five dock slots (currently hard-coded call/SMS/camera/photos/home); drag/reposition tiles with persistent layout; group tabs/"all apps" view and child search over approved apps; friendly block dialog for already-running apps.
  - Acceptance: each item implemented or explicitly deferred in `KIDSHOME_SPEC.md`; UI verified on small/large screens.

- [ ] **Testing gaps** (Open)
  - Add SQLite migration tests (fresh install + upgrade from upstream versions, additive-only guarantees), PIN hashing/lockout tests, wallpaper validation tests, usage aggregation tests, monitor policy resolution tests.
  - Consider instrumented/emulator tests for manifest components and HOME flow; enable meaningful lint checks or remove `abortOnError false`; make CI trigger on all `kids-home/*` branches (current workflow lists only a fixed subset) and confirm Actions is enabled for the fork.
  - Acceptance: tests run in CI; new CI runs appear for each kids-home PR.

## P2 — release and maintenance

- [ ] **Release pipeline** (Open)
  - Add signing config (secrets outside repo), `minifyEnabled`/ProGuard review, versioning/tagging, release workflow, GitHub Release with APK (instead of 14-day CI artifacts).
  - Acceptance: tagged release APK built by CI and installable.

- [ ] **Store/distribution policy** (Open)
  - Prepare policy justification for `FOREGROUND_SERVICE_SPECIAL_USE` and any call/SMS permissions; decide Play vs F-Droid/self-distribution.
  - Acceptance: documented distribution decision and required policy texts.

- [ ] **Dependency and repo hygiene** (Open)
  - Remove `jcenter()`, update legacy Support Libraries/AndroidX decision, clean stale `kids-home/*` branches, merge PR #22/#23, enable issues or link external tracker.
  - Acceptance: clean build after repository refresh; branch list pruned.

- [ ] **Bus factor / ownership** (Risk)
  - All changes come from a single author; document maintainer/backup review process.

## Fixed in PR #23 (branch `kids-home/review-fixes`, open)

- [x] Daily quotas and schedule windows are evaluated independently: a schedule-only app override no longer disables the group daily quota, and an app daily quota no longer disables the group schedule window (unit tests added).
- [x] `KidsUsageTrackingService` includes parent-approved extra minutes, matching the launch gate.
- [x] Android backup and device-transfer extraction disabled (`android:allowBackup="false"` + `res/xml/data_extraction_rules.xml`).
- [x] Removed unused legacy `KidsTimePolicy` and its tests.
- [ ] Merge after CI and review; device verification still pending.

## Audit risk traceability

| # | Audit finding | Solution in this roadmap | Status |
|---|---|---|---|
| 1 | Monolithic `KidsHomeActivity`/`KidsParentActivity`, hard to test/evolve; hard-coded strings | Split into thin activities + Java controllers/view builders (P1), move strings to resources (P1) | Open |
| 2 | Monitor ignored approved extra minutes; foreground component may not match launcher component | Extra minutes synchronized in `KidsUsageTrackingService`; package-level fallback for group/app lookup with tests (P0) | Extra minutes fixed in PR #23; fallback open |
| 3 | Schedule-only app override disabled group daily limit | Policy evaluates schedule window and daily quota independently; regression tests added | Fixed in PR #23 |
| 4 | `allowBackup` enabled; legacy permissions/exported components; large legacy codebase | Backup/device-transfer disabled; permission + exported + legacy component audit/cleanup (P1) | Backup fixed in PR #23; cleanup open |
| 5 | Dead `KidsTimePolicy` used only by tests | Removed with its test class | Fixed in PR #23 |
| 6 | Weak test coverage, lint `abortOnError false`, CI triggers limited | Migration/PIN/wallpaper/service tests, instrumented checks, stricter lint, fix CI triggers (P1) | Open |
| 7 | No release process, `jcenter()`, old Support Libraries | Release workflow/signing/tags/GitHub Release + dependency refresh (P2) | Open |
| 8 | Repo hygiene: many branches, issues off, single author | Branch cleanup, tracker decision, maintainer/backup process (P2) | Open |

## Device/API verification matrix (to fill)

| Area | API 29 | API 33/34 | API 35 | OEM notes |
|---|---|---|---|---|
| HOME role / launcher replacement | | | | |
| Usage Access + foreground service | | | | |
| Launch gate quotas/schedules/extra time | | | | |
| Active-app monitor + return-home notification | | | | |
| PIN creation/change/lockout | | | | |
| Dock call/SMS/contacts/camera/photos | | | | |
| Wallpapers/themes/gallery import | | | | |
