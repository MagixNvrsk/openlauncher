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
- Unit tests: 8 classes / 75 tests (`AppManagerTest`, `KidsTimeLimitPolicyTest`, `KidsQuotaScopeResolverTest`, `KidsCommunicationPolicyTest`, plus the default-SMS/MMS additions `KidsMmsPduTest`, `KidsSmsUriParserTest`, `KidsSmsDeliveryPolicyTest`, `KidsMmsQuarantinePolicyTest`). No migration, PIN, wallpaper or instrumented tests.
- Lint baseline: 33 pre-existing errors and 139 warnings, run with `abortOnError false`; new default-SMS/Screen-Pinning files add no lint errors.
- No release build, signing config, git tag or GitHub release; CI APK artifacts expire in 14 days.
- Open docs PR #22 and audit-fix PRs #23/#24; Actions are enabled on the fork: manual `workflow_dispatch` runs 50466869878 (PR #23) and 50466876072 (PR #24) passed. PR #25 (internal calls/SMS + threat model) passed CI run 50468316694; its branch also expands workflow triggers to all `kids-home/**` branches. PR #26 recorded default-SMS role decisions and Screen Pinning plan; the `kids-home/default-sms-impl` PR #27 implements §12, passed CI run [#50605548369](https://github.com/MagixNvrsk/openlauncher/actions/runs/50605548369), and remains device-unverified.

## P0 — blockers before real child use

- [x] **Call/SMS internal screens and documented best-effort filtering** (Implemented in PR #25; CI run 50468316694 passed; device verification pending)
  - The old dock opened the system dialer/SMS composer with a number from the local contact allowlist, so a child could change the number or use another dialer/messaging app.
  - Now `KidsCallsActivity`, `KidsSmsActivity` and `KidsConversationActivity` replace that path (non-exported, excluded from Recents). Parent settings control calls/SMS toggles, allowlist/blocklist mode, allow/block lists, dial pad (off by default) and optional device-contact import via `READ_CONTACTS` after explanation.
  - Calls use `ACTION_CALL` + `CALL_PHONE` only after policy checks; SMS use `SmsManager` + `SEND_SMS` only for permitted numbers; inbound SMS are stored/displayed only when enabled with `RECEIVE_SMS` + `READ_SMS` for permitted senders; denied numbers get clear child-friendly dialogs; no-SIM/missing-permission/unavailable-telephony cases show messages.
  - `KidsCallScreeningService` declared for API 24+; effective incoming-call rejection on API 29+ after parent grants `ROLE_CALL_SCREENING`. API 24–28: Android only binds the default dialer; API < 24: unavailable. Pre-29 incoming calls are not blocked or logged; KidsHome is not the default SMS app, so other SMS apps/notifications remain possible; the system in-call UI is OS-owned. These scope limits are recorded in `KIDSHOME_SPEC.md` §6.
  - Acceptance: device verification on API 24/29/34/35 remains open (permissions, no SIM, allowlist/blocklist, incoming SMS, CallScreeningService role, system UI behavior). Unit tests for `KidsCommunicationPolicy` (8 tests) pass in CI.

- [ ] **Real-device verification** (Open)
  - No feature is device-verified yet. Verify at minimum on API 29, 33/34 and 35 devices (plus an OEM build): Usage Access grant, foreground service start/restart, `specialUse` notification, launch-gate blocks, approved extra minutes, weekly schedules, overnight tails, active-app monitor and return-home notification tap, wallpaper picker/downsampling, PIN change/lockout, HOME role flow.
  - Acceptance: filled device matrix in this file or a linked checklist, with device model/API/OEM and observed results.

- [x] **Threat model / OS-level limits** (Decision documented; setup checklist implemented in PR #25; CI run 50468316694 passed; UI device verification pending)
  - KidsHome stays a best-effort launcher without Device Owner/DPC; it cannot reliably block the notification shade, Android Settings, other apps/dialers/SMS apps, the system in-call UI or emergency calls. Decision recorded in `KIDSHOME_SPEC.md` §6/§7 and `AGENT.md`.
  - Parent settings include Screen Pinning guidance and shortcuts to security/notification settings. First-run checklist marks Usage Access (API 21+) and notifications as required for time limits and shows a warning with explicit “finish anyway” confirmation when either is missing.
  - Acceptance: decision documented; setup checklist reflects it; device-verify warning dialogs and settings intents on API 29/34/35.

- [x] **Active-app monitor component mismatch fallback** (Implemented in PR #24; CI run 50466876072 passed; merge/device verification pending)
  - `KidsUsageTrackingService` builds `package/class` from the foreground component and looked up the group only by that exact component. On API 29+ the foreground activity class may not equal the launcher component, so group/app limits could fail to resolve.
  - Fixed with `KidsQuotaScopeResolver` package-level fallback to all approved components of the package (any blocking limit wins; total-device limit applies to unapproved packages) and 7 unit tests covering package-only match, ambiguous multi-activity apps and unmapped packages.
  - Acceptance: unit tests pass; device verification remains open.

## P1 — before public beta

- [ ] **targetSdk 35/36 migration** (Open; keep targetSdk 29 until stepwise audit)
  - Add explicit `android:exported` for every component with intent filters.
  - Audit and remove legacy permissions/components: `WRITE_SETTINGS`, `REQUEST_DELETE_PACKAGES`, `READ/WRITE_EXTERNAL_STORAGE`, `EXPAND_STATUS_BAR`, `GET_TASKS`, `requestLegacyExternalStorage`; review `specialUse` foreground-service type for Google Play policy (requires policy review).
  - Handle Android 13+ notification permission flow, edge-to-edge insets on Android 15, large-screen behavior on Android 16, storage access, package visibility `<queries>`.
  - Acceptance: separate PRs per step, CI green at each step, device verification on API 35/36, Play policy note for `specialUse`.

- [ ] **minSdk 13 vs 17 decision** (Open)
  - Specification targets minSdk 13, build is minSdk 17; API 13–16 paths do not exist. Either implement guarded fallbacks and tests, or formally raise the spec minimum to 17.
  - Acceptance: decision recorded in `KIDSHOME_SPEC.md` and `AGENT.md`; build matches.

- [x] **Default SMS/MMS handler role and Screen Pinning baseline** (Implemented and CI-verified on `kids-home/default-sms-impl`; device verification open)
  - Implements `KIDSHOME_SPEC.md` §12 for API 21+ (manifest components gated by `@bool/kids_default_sms_available`; hidden below API 21): parent-approved role request with explanation (API 21–28 `ACTION_CHANGE_DEFAULT`, 29+ `ROLE_SMS`), role requested before runtime SMS permissions, status/permission warnings and Default-apps shortcut in parent settings, additive provider writes (`Telephony.Sms`/`Telephony.Mms`), privacy-respecting local notifications, parent-only quarantine of blocked SMS/MMS (schema v5 `kid_sms_quarantine`), pass-through delivery of all incoming SMS/MMS when SMS/inbound is disabled while the role is held, role-loss handling that stops provider writes/default delivery and preserves local conversations, defensive MMS PDU parsing plus platform `downloadMultimediaMessage` without `INTERNET` (private `files/mms` + own FileProvider), parent-requested quarantined MMS download, strict untrusted-input handling for exported `ACTION_SENDTO` activity (`KidsSendToActivity`, draft only, never auto-send) and signature-protected `ACTION_RESPOND_VIA_MESSAGE` service, localized “MMS send is not supported” for `mms:`/`mmsto:`, and the in-app Screen Pinning baseline (`startLockTask` after parent confirmation, unpin only after parent PIN, explicit auto-pin option, system-unpin detection without crash/loop).
  - Owner decisions recorded 2026-12-19: distribution sideload/F-Droid; Play out of scope; Device Owner/DPC not approved and not implemented (separate draft TZ in `KIDSHOME_DEVICE_OWNER_SPEC.md`).
  - Tests/CI: 41 new unit tests in 4 classes (75 total in 8 classes), assemble and lint pass locally with no new lint errors; merged flavor manifests contain no `INTERNET`/`QUERY_ALL_PACKAGES`. CI run [#50605548369](https://github.com/MagixNvrsk/openlauncher/actions/runs/50605548369) passed.
  - Device verification open (API 21/24/29/34/35 + OEM): role prompt and `isRoleHeld` on both role paths, provider rows/columns and AppOps on real OEM stacks, `SMS_DELIVER` behavior with a denied runtime permission, quarantine not appearing in provider/child screens and parent-requested MMS download, MMS download working without `INTERNET` including multi-SIM, pass-through when disabled, role loss mid-download, external intent edge cases, Screen Pinning start/unpin/system-unpin/auto-pin and secure lock-screen guidance. No feature above is device-verified until that matrix is filled in.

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
  - Consider instrumented/emulator tests for manifest components and HOME flow; enable meaningful lint checks or remove `abortOnError false`; CI triggers are now expanded to all `kids-home/**` branches in the internal-calls-sms branch (Actions enabled for the fork; earlier workflow_dispatch CI runs 50466869878/50466876072 passed).
  - Acceptance: tests run in CI; new CI runs appear for each kids-home PR.

## P2 — release and maintenance

- [ ] **Release pipeline** (Open)
  - Add signing config (secrets outside repo), `minifyEnabled`/ProGuard review, versioning/tagging, release workflow, GitHub Release with APK (instead of 14-day CI artifacts).
  - Acceptance: tagged release APK built by CI and installable.

- [ ] **Store/distribution policy** (Decision recorded: sideload/F-Droid; listing/policy texts pending)
  - Distribution chosen 2026-12-19 (`KIDSHOME_SPEC.md` §12.9): sideload/F-Droid; Google Play out of scope. Remaining: F-Droid metadata/listing descriptions and permission explanations (`FOREGROUND_SERVICE_SPECIAL_USE`, call/SMS permissions, privacy statement); revisit Play only if the owner changes the decision.
  - Acceptance: documented distribution decision (done) and listing/policy texts.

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

## Calls/SMS and threat model (PR #25, branch `kids-home/internal-calls-sms` → `kids-home/monitor-package-fallback`)

- Implemented internal child call/SMS/conversation screens, parent settings for on/off, allowlist/blocklist mode, allow/block lists, dial pad, device-contact import and CallScreeningService role flow, with permission explanation dialogs and denial fallbacks.
- Declared `READ_CONTACTS`, `CALL_PHONE`, `SEND_SMS`, `RECEIVE_SMS`, `READ_SMS` plus optional telephony hardware feature; `INTERNET` remains absent and both flavor merged manifests were checked.
- Added additive SQLite schema v4 (`kid_comm_settings`, `kid_sms_messages`), pure policy class + 8 unit tests, inbound SMS receiver, API 24+ CallScreeningService (directional check + fail-open), all with `excludeFromRecents` internal screens.
- Updated `KIDSHOME_SPEC.md`, `AGENT.md`, `README.md`, `ARCHITECTURE.md`; expanded CI triggers to `kids-home/**` (workflow run 50468316694 passed on push: debug APK, 34 unit tests, lint).
- Remaining: merge after review and real-device verification on API 24/29/34/35; limitations (pre-29 incoming-call blocking, non-default SMS app notifications, system call UI) documented in `KIDSHOME_SPEC.md` §6.

## Audit risk traceability

| # | Audit finding | Solution in this roadmap | Status |
|---|---|---|---|
| 1 | Monolithic `KidsHomeActivity`/`KidsParentActivity`, hard to test/evolve; hard-coded strings | Split into thin activities + Java controllers/view builders (P1), move strings to resources (P1) | Open |
| 2 | Monitor ignored approved extra minutes; foreground component may not match launcher component | Extra minutes synchronized in `KidsUsageTrackingService`; package-level fallback for group/app lookup with tests (P0) | Extra minutes fixed in PR #23; fallback implemented in PR #24 (CI passed, merge/device verification pending) |
| 3 | Schedule-only app override disabled group daily limit | Policy evaluates schedule window and daily quota independently; regression tests added | Fixed in PR #23 |
| 4 | `allowBackup` enabled; legacy permissions/exported components; large legacy codebase | Backup/device-transfer disabled; permission + exported + legacy component audit/cleanup (P1) | Backup fixed in PR #23; cleanup open |
| 5 | Dead `KidsTimePolicy` used only by tests | Removed with its test class | Fixed in PR #23 |
| 6 | Weak test coverage, lint `abortOnError false`, CI triggers limited | Migration/PIN/wallpaper/service tests, instrumented checks, stricter lint, fix CI triggers (P1) | Open |
| 7 | No release process, `jcenter()`, old Support Libraries | Release workflow/signing/tags/GitHub Release + dependency refresh (P2) | Open |
| 8 | Repo hygiene: many branches, issues off, single author | Branch cleanup, tracker decision, maintainer/backup process (P2) | Open |
| 9 | Dock call/SMS actions opened system dialer/composer; allowlist only filtered entry point | Internal child call/SMS/conversation screens, PIN-protected calls/SMS settings, allowlist/blocklist, permission explanations, `ACTION_CALL`/`SmsManager` checks, incoming SMS filtering, API 29+ `CallScreeningService` role (P0) | Implemented in PR #25; CI run 50468316694 passed; device verification pending; limitations documented in KIDSHOME_SPEC §6 |
| 10 | No explicit threat-model decision; setup checklist did not require notifications/Usage Access | Best-effort launcher decision with Screen Pinning guidance; first-run Usage Access/notifications warning and explicit finish-anyway confirmation | Decision + checklist in PR #25; CI run 50468316694 passed; device verification pending |

## Device/API verification matrix (to fill)

| Area | API 29 | API 33/34 | API 35 | OEM notes |
|---|---|---|---|---|
| HOME role / launcher replacement | | | | |
| Usage Access + foreground service | | | | |
| Launch gate quotas/schedules/extra time | | | | |
| Active-app monitor + return-home notification | | | | |
| PIN creation/change/lockout | | | | |
| Dock call/SMS/contacts/camera/photos | | | | |
| Internal calls/SMS permissions, no-SIM, CallScreeningService role, pre-29 limits, Screen Pinning guidance | | | | |
| Wallpapers/themes/gallery import | | | | |
