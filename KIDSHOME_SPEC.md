# KidsHome — Product Specification and Acceptance Criteria

**Status:** Approved requirements supplied by the project owner.  
**Repository:** `MagixNvrsk/openlauncher`  
**Implementation language:** Java only.  
**Network policy:** No internet access, advertising, analytics, telemetry, or third-party data collection.

This document is the authoritative product specification for the KidsHome fork. Requirements below are mandatory unless a platform limitation is explicitly documented and the feature is safely hidden or degraded on that Android version.

## 1. Product concept

KidsHome is a complete replacement Android home screen for children. Children see only parent-approved application tiles, organized into purpose-based groups, a persistent five-slot dock, child-friendly wallpapers and a simple interface. Parents configure application visibility, groups, time limits, contacts and calling/SMS permissions behind a four-digit PIN. All app data remains local.

## 2. Platform and compatibility

- One Java application build: `minSdkVersion 13` (Android 3.2), `targetSdkVersion 35`.
- Branch behavior by `Build.VERSION.SDK_INT`; unavailable functionality must be hidden or safely degraded, never crash.
- Prefer Android platform APIs. No Kotlin and no AndroidX migration (AndroidX requires API 21); retain only dependencies demonstrably required for API 13 compatibility.
- API 21+: `UsageStatsManager`; API 13–20: legacy usage tracker described below.
- API 24+: optional `CallScreeningService`; API 29+: `RoleManager` roles, including HOME and CALL_SCREENING where supported.
- API 30+: declare package visibility using `<queries>` for MAIN/LAUNCHER. Do not request `QUERY_ALL_PACKAGES`.
- Target API 35. Upgrade compile SDK as required; current upstream baseline compile/target is 29 and minSdk is 17, so this is a compatibility migration, not a version-number-only change.

## 3. Architecture and storage

Logical modules (may be implemented as Java packages within the existing Gradle module to preserve the upstream architecture):

- `launcher`: home activity, pages, grid, tiles and dock.
- `apps-registry`: installed-app discovery, parental allowlist, groups and app assignments.
- `time-tracking`: usage tracking, schedules, daily limits and blocking.
- `phone`: allowed contacts/numbers, call UI and outgoing call guard.
- `messaging`: allowed conversations, SMS sending and inbound filtering.
- `parental`: PIN gate, setup wizard and parent settings.
- `theme`: boys/girls palettes, icons and wallpapers.
- `storage`: SQLite and SharedPreferences.

SQLite stores application groups and assignments, limits, usage statistics/logs, call/SMS logs and local configuration data. SharedPreferences stores salted PIN hash (SHA-256 + salt) and appropriate settings. Migrations must preserve the existing OpenLauncher home layout; never drop existing user data on upgrade.

API 13–20 usage tracking: register app launches initiated by KidsHome, poll the foreground task via `ActivityManager` from a service every 1 second, and pause accounting while the screen is off. API 21+: use `UsageStatsManager` with the required user-granted usage access and graceful fallback.

## 4. Home screen

- Keep the HOME activity filter with `CATEGORY_HOME` and `CATEGORY_DEFAULT`. API 29+ should request `ROLE_HOME` where available. Provide a “Set as home app” action and a reminder when KidsHome is not the selected launcher.
- 1–3 horizontally pageable desktops; configurable grid from 3×4 through 5×6, default 4×5.
- Persistent bottom dock with exactly five slots.
- Optional search searches only parent-approved apps.
- Large 96dp app icons, labels, animated taps; child long-press permits tile drag/reposition only, with saved layout and no system context menus.
- Status bar remains visible. The launcher cannot reliably block the system notification shade; document this limitation. Offer Screen Pinning guidance.
- At least six built-in static child wallpapers: space, dinosaurs, cars, princesses, unicorns and animals. Parent selects wallpaper. Allow choosing a photo through permitted gallery access. No live wallpapers.
- First-render target under 500ms; cache icons (SQLite metadata + files) and avoid paging delays.

## 5. Applications, groups and time limits

Default groups: Games, Programs, Learning, Creativity. Parent can add, rename, delete, reorder groups and select group icons from the theme. Main screen supports either all tiles together or group tabs.

Parent app picker shows installed apps with icons, search and checkboxes. An app belongs to one group only. Newly installed apps are hidden until explicitly approved; do not notify in the status bar. Show “Check new apps” only inside PIN-protected settings. Uninstalled approved apps disappear from the child screen.

Limits:
- Daily group limit.
- Per-app daily limit overriding its group limit.
- Time-of-day schedules (example: games allowed 16:00–19:00).
- Overall daily screen-time limit.
- Priority order: overall daily limit → group limit → individual app limit.
- On exhaustion, show a friendly blocking screen (example: “Play time is over”) and allow the child to request more time. Queue requests for parent PIN approval; a system dialog may be used on supported API 28+ only if technically appropriate.
- Parent statistics: today and weekly usage by group/app; allow resetting today's counters.

## 6. Calls and SMS

Dock defaults: Calls, SMS, Camera, Photos, Home. Parent can configure each slot to an internal screen, a specific approved app, or empty. Dock stays visible while changing desktops.

Calls:
- Internal allowed-contact list with `READ_CONTACTS`, large names/photos and tap-to-call.
- Dial pad disabled by default; parent may enable it.
- Use `ACTION_CALL` with `CALL_PHONE` only for an allowed number. Unapproved number shows a clear “This number is not allowed” screen.
- Parent chooses allowlist-only or allow-all-except-blocklist mode.

SMS:
- Internal conversations only for permitted contacts.
- Send via `SmsManager.sendTextMessage` and `SEND_SMS`.
- Read inbound messages only when enabled and granted `RECEIVE_SMS` + `READ_SMS`; display only messages from permitted numbers. Other conversations must not be exposed in the child UI.
- Outgoing calls/SMS to disallowed numbers are blocked with a child-friendly explanation.
- API 24+: optionally request `ROLE_CALL_SCREENING` and use `CallScreeningService` to silence/reject blacklisted incoming calls.
- API 13–23: full incoming-call blocking is unavailable; show an app notification and hide blacklisted callers from the child's in-app log. Document the limitation honestly.
- Call/SMS screens are excluded from Recents and require PIN to re-enter from inside the app; do not provide a Back route into the system dialer.
- Handle no-SIM, missing permissions, send failures and unavailable telephony with clear messages.

Permissions are requested only when the parent enables/uses the relevant feature, with an explanation screen first. Google Play policy restricts SMS/call permissions for apps outside eligible default roles; document sideload vs Play distribution implications.

## 7. Parent mode and PIN

First-run wizard: select theme/wallpaper, set a four-digit PIN, choose groups/apps and permitted contacts.

Parent settings are accessible only after PIN entry, via a discreet corner control or long-press on empty space followed by PIN. After five incorrect attempts, lock entry for 30 seconds.

Parent settings include:
- Themes and wallpapers.
- Groups and app membership.
- Group, app and overall limits plus schedules.
- Dock slot configuration.
- Allowed contacts/numbers, allowlist/blocklist mode and dial-pad setting.
- PIN management.
- Usage statistics and daily reset.
- New-app review reminder.

PIN stored as SHA-256 hash with random salt; never store the PIN in plaintext. KidsHome cannot prevent access to Android system Settings unless the parent explicitly adds that app to the allowed apps; document this clearly.

## 8. Interface and themes

Two themes: Boys and Girls, with different palettes, icons, sounds and wallpapers; geometry stays identical. Minimum touch target 72dp, text 18sp, high contrast, icon + text labels. Tile pulse and 200–300ms transitions. Dock does not disappear during page changes.

## 9. Privacy, reliability and localization

- No `INTERNET` permission in the manifest or merged manifests. No network calls, ads, analytics or third-party telemetry.
- All information stays on device.
- Correctly pause time tracking on screen-off.
- Hide tiles for removed apps.
- Show clear errors for failed SMS/calls and missing permissions.
- Russian and English resources: `values-ru` and `values-en`.
- Check every permission and API call against minSdk 13. Request runtime permissions only on Android versions that support them; handle older install-time permission behavior.
- Do not claim that a launcher can block Android system UI, notification shade, Settings or incoming calls on platform versions where it cannot.

## 10. Delivery stages

1. Launcher shell: HOME intent/ROLE_HOME, pages, grid and dock.
2. App registry: parental app picker, allowlist, groups, icons and launching.
3. Time tracking: UsageStatsManager + API<21 tracker, limits and blocking.
4. Themes, wallpapers and animations.
5. Calls and SMS: contacts, allow/block lists and API 24+ CallScreeningService.
6. Parental settings and PIN.
7. Test on API 13, 19, 21, 24, 29, 34 and 35; test launcher assigned/not assigned, no SIM and missing permissions.

## 11. Acceptance criteria

- After selecting KidsHome as launcher, Home button and device boot open KidsHome.
- Child sees only approved apps, organized by purpose; group, app and overall limits are enforced accurately with a friendly blocking screen.
- Calls and SMS are possible only to permitted numbers in allowlist mode, or to all except blocked numbers in blocklist mode.
- Blacklisted incoming calls are blocked on API 24+ when the screening role is granted; on older APIs they are hidden from the child's app log and the limitation is documented.
- Parent can configure five dock slots; desktops, wallpapers, groups and app visibility are PIN-protected.
- The app makes no internet requests and has no INTERNET permission.
- On API 13, unsupported features are hidden/degraded safely without crashes.

## Release verification checklist

- [ ] Baseline upstream build succeeds before functional modifications.
- [ ] APK builds with minSdk 13 and targetSdk 35.
- [ ] Merged manifest has no INTERNET permission.
- [ ] No QUERY_ALL_PACKAGES; MAIN/LAUNCHER queries are present for API 30+.
- [ ] Database migration preserves existing desktop/dock layout.
- [ ] API 13 / 19 / 21 / 24 / 29 / 34 / 35 test matrix completed.
- [ ] HOME role and boot/home behavior tested.
- [ ] Missing permission, no-SIM, removed app, screen-off and limit-exhaustion cases tested.
- [ ] APK artifact and build/test report attached to release.
