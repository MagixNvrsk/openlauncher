# AGENT.md — KidsHome implementation instructions

## Source of truth
- Follow KIDSHOME_SPEC.md. It is the product owner's approved specification.
- Keep Java only. Do not introduce Kotlin, AndroidX, internet access, advertising, analytics, telemetry, or unnecessary SDKs.
- Implement changes on focused `kids-home/*` feature branches and submit pull requests. Merge into master only after CI passes and the user has asked to continue/merge; never bypass failed checks.
- Preserve the original OpenLauncher database and user data. SQLite migrations must be additive and tested.
- Do not claim a feature, API level, security boundary, build, or test is complete unless it has been implemented and verified.

## Product safety
- The child desktop must show only exact package/activity components explicitly approved by a parent.
- Newly installed applications remain hidden until approval.
- Parent configuration, app approval, groups, themes, wallpapers, time limits, contacts, calls and SMS must be protected by the parent PIN.
- Do not expose a child-facing path into unrestricted launcher settings or the legacy app drawer.
- The system status bar and notification shade cannot be reliably locked by an ordinary launcher; document this limitation and recommend Android Screen Pinning.
- Dock buttons must not be presented as working until their actions exist. The call/SMS dock path must present only locally stored parent-approved contacts; document that this is a launcher-level convenience, not OS-enforced communication filtering.
- API limitations must degrade safely and be documented; never pretend older Android releases support newer platform roles/services.

## Platform requirements
- Final target: minSdk 13, targetSdk 35, Java.
- Current upstream baseline is minSdk 17 / compileSdk 29 / targetSdk 29. This is not yet compliant.
- Upgrade Gradle/Android Gradle Plugin/SDK in a controlled compatibility step. Keep a working CI build at each step.
- API 21+ UsageStatsManager; API 13–20 legacy tracking.
- API 24+ CallScreeningService; API 29+ RoleManager. A launcher-only contact picker cannot block calls/messages initiated from other apps; never describe it as system-wide filtering.
- API 30+ package visibility via narrow MAIN/LAUNCHER queries; never use QUERY_ALL_PACKAGES.
- Do not add INTERNET permission.

## Implementation stages
1. HOME/ROLE_HOME, 1–3 desktop pages, configurable grid, fixed five-slot dock.
2. App registry, parent approval picker, default/custom groups, icon caching and launch.
3. Usage tracking, schedules, daily limits, friendly blocking, active-app monitoring and statistics.
4. System-app dock actions (dialer, SMS composer, camera, image picker); parent-managed contact allowlists and communication restrictions remain separate work.
4. Parent-managed local contact allowlist; child dock opens dialer/SMS composer only after a parent-approved contact is selected. This does not prevent bypass through other apps.
5. Six built-in offline gradient wallpapers and parent-selected gallery photo wallpaper. Selected photos are copied into app-private storage with a 20 MB input-size cap, validated and downsampled for display, and fall back to a gradient if unavailable. Decorative illustrations and animations remain future work.
6. OS-level call/SMS screening only where Android roles, permissions and device defaults support it; document unsupported versions.
7. Device/API compatibility tests, migration tests, security review and release APK.
6. Parent PIN, first-run wizard, parent settings, rate limiting for failed PIN attempts.
7. Device/API compatibility tests, migration tests, security review and release APK.

## Current implementation state
- Preparation branch has non-destructive SQLite v2 migration and the original OpenLauncher layout is retained.
- CI baseline run #26 succeeded: debug APK, unit tests and lint task; artifact kidshome-baseline-26 is available from GitHub Actions.
- KidsHomeActivity is now the HOME entry point. It displays only explicitly allowlisted package/activity components, has three horizontal pages with a 4×5 grid, a five-slot dock shell and a HOME-role/settings action.
- `KidsParentActivity` is registered as a non-exported activity and opened by long-pressing the KidsHome title. First entry creates a four-digit PIN; later entries verify it. PIN storage uses a random salt + SHA-256 digest in private SharedPreferences; five failed attempts trigger a persisted 30-second lockout.
- Parent app picker creates the four default groups once (Игры, Программы, Обучение, Творчество), lists launchable apps with live text search, and saves exact package/activity approvals into `kid_allowed_apps` for the selected group. Switching categories saves pending checkboxes; saved app order follows the alphabetical picker order. Filtering only hides rows visually; all app checkboxes remain in the backing selection map, and unsaved checkbox choices survive live filter updates, so hidden approvals are preserved on save.
- Parent can create, rename, delete and reorder groups. Deleting a group also deletes its app approvals; group operations are persisted in SQLite. Saving one group preserves the others; a component assigned to another group is moved because the registry has a unique component key.
- Parent settings include a local usage report for today and the rolling seven-day period, grouped by app and parent-assigned group. Usage summaries are derived from locally stored package/day totals; group summaries use current app-to-group assignments. Statistics passed CI run #82; real-device accuracy remains unverified.
- Parent can choose an image through the system image picker; KidsHome copies it to a fixed private internal file, validates decoding and downsamples it to a maximum 2048-pixel edge before activating it. No broad gallery/storage permission is requested by this feature; selecting a built-in gradient disables the custom photo. The child home uses the photo as its background and falls back to the selected gradient if the file is absent or invalid. CI run #95 passed (debug APK, unit tests and lint); real-device behavior is not yet verified.
- Parent settings include daily quota and weekly schedule editors for the whole device, the selected group, and an approved app. Schedules store a versioned `v1|daysMask|startMinute|endMinute` value; Monday is bit 0 and Sunday bit 6. Overnight windows attribute the after-midnight tail to the previous selected day. A schedule can be used without a daily minute quota. App schedules override group schedules; total-device schedules remain independent. This schedule change passed CI run #81; real-device verification remains outstanding.
- `KidsUsageTrackingService` is a local foreground service. API 21+ queries `UsageStatsManager` daily totals and requires the parent to grant Usage Access in Android settings; API 17–20 uses `ActivityManager.getRunningTasks(1)` polling while the service runs and pauses on screen-off. Usage is persisted by local date and package in `kid_usage_daily`.
- `KidsHomeActivity` checks total, group and app daily quotas before launching an approved tile. Total quota is always enforced; an app-specific quota overrides its group quota.
- `KidsUsageTrackingService` also checks the foreground activity using `UsageEvents` on API 21+. If a quota/window is exceeded, Android 9 and earlier attempt to return to HOME; Android 10+ receives a high-importance notification with a tap action back to KidsHome because background activity launches are restricted. This is best-effort, not a force-stop, overlay, or guaranteed lock. The monitor is not yet CI/device verified.
- Usage tracking and launch-time enforcement are committed but require CI and real-device verification. API 17–20 task visibility varies by Android build and OEM; do not assume it works on every device. API 13–16 are not covered by the current minSdk and remain out of scope until the platform migration.
- KidsHome refreshes its allowlist when returning from parent settings. With an empty allowlist, the child desktop intentionally shows no apps.
- Parent PIN/app approval and grouped child desktop plus custom group management are implemented. PIN/app picker passed CI build/tests/lint in run #44; grouped desktop, app search and group CRUD are awaiting the current CI run. Device testing is still required. PIN recovery/change UI and custom group management are not implemented.
- Dock actions launch the system dialer (`ACTION_DIAL`), SMS composer (`ACTION_SENDTO`), camera (`IMAGE_CAPTURE`) and image picker (`GET_CONTENT`). Parent-managed local contact allowlisting is implemented for the launcher dock path only; it is not OS-level filtering. Dock actions passed CI run #89 and contact allowlisting passed CI run #91. Real-device verification remains outstanding.
- The first KidsHome shell was CI-verified in run #33. Parent PIN/app picker and grouped desktop passed CI run #44. The parent-managed contact allowlist passed CI run #91. The parent can change the four-digit PIN from authenticated settings; CI run #97 passed (debug APK, unit tests and lint).
- minSdk 17 / compileSdk 29 / targetSdk 29 remain unchanged. The final API 13–35 requirement is outstanding.

## Required workflow for every change
1. Read the relevant source and current branch version before editing.
2. Make a narrow change with a descriptive commit on kids-home/preparation.
3. Run the GitHub Actions workflow and inspect the actual job result and logs.
4. Fix compile/test/lint regressions before starting the next dependent stage.
5. Update README.md and ARCHITECTURE.md when implementation status or architecture changes.
6. Add tests for pure logic and migration behavior where possible. Device-only behavior must be marked unverified until tested on a device/emulator.
7. Report exact commit/run links and clearly distinguish implemented, CI-verified, and device-verified work.
