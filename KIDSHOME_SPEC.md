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
- API 21+: optional default SMS/MMS handler role (implemented on `kids-home/default-sms-impl` per §12; hidden below API 21, where SMS behaviour remains observer-only per §6; device verification pending).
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
- API 24+: declare `CallScreeningService`; API 29+: request `ROLE_CALL_SCREENING` and use the service to silence/reject disallowed incoming calls where Android binds it. On API 24–28 Android binds call screening only for the default dialer, so a third-party launcher cannot filter incoming calls there.
- API < 24 and API 24–28 without a system binding: incoming-call blocking is unavailable. In this stage KidsHome has no incoming-call log UI and does not log or notify for blocked incoming calls (see the documented scope reduction below).
- Call/SMS screens are excluded from Recents and require PIN to re-enter from inside the app; do not provide a Back route into the system dialer.
- Handle no-SIM, missing permissions, send failures and unavailable telephony with clear messages.

Permissions are requested only when the parent enables/uses the relevant feature, with an explanation screen first. Google Play policy restricts SMS/call permissions for apps outside eligible default roles; document sideload vs Play distribution implications.

### Implemented scope and threat-model decision (2026-12-19)

- **Threat model decision:** KidsHome remains a best-effort launcher with no Device Owner/DPC deployment. It cannot reliably hide Android Settings, the notification shade, other apps/dialers/SMS apps, notification actions, the system in-call UI, or emergency calls. Parent settings include Screen Pinning guidance plus shortcuts to Android security and notification settings. The first-run setup requires Usage Access (API 21+) and notifications for time limits; trying to finish setup while either is missing shows a warning and requires an explicit “finish anyway” confirmation. All data stays local; `INTERNET` remains absent.
- **Internal screens:** `KidsCallsActivity`, `KidsSmsActivity` and `KidsConversationActivity` are non-exported, excluded from Recents, and opened from the child dock only after the parent enables the feature. Parent configuration remains behind the parent PIN. No child screen opens the system dialer or system SMS composer.
- **Calls:** outgoing calls use `ACTION_CALL` only after the current allowlist/blocklist policy allows the number; disallowed numbers get the child-friendly “Этот номер не разрешён” dialog and never leave KidsHome. Dial pad is disabled by default. `READ_CONTACTS` is requested only when the parent chooses device contacts; when granted, allowed contacts show local photos and large names (when available), otherwise manual contacts still work with initials. The system in-call UI opened by `ACTION_CALL` is OS-owned and may expose dialer/call log after the call; other dialer apps remain usable unless the OS environment is locked down separately.
- **SMS:** outgoing SMS use `SmsManager` only for permitted numbers. Inbound SMS are stored locally and shown in internal conversations only when the parent enabled SMS and inbound SMS and granted `RECEIVE_SMS` + `READ_SMS`; disallowed senders are not stored in the message body (policy event only in `kid_phone_log`). KidsHome is not the default SMS app, so other SMS apps and their notifications can still show messages; system-wide SMS blocking is not claimed. In blocklist mode with `READ_CONTACTS` denied, only manually allowed contacts and (if enabled) dial-pad entry are listed. Messages from unknown non-blocked senders stay hidden until that number is added to contacts/allowlist or opened via dial pad.
- **Incoming calls:** `KidsCallScreeningService` is declared for API 24+ and fails open on errors. On API 29+ after the parent grants `ROLE_CALL_SCREENING`, incoming calls from disallowed numbers are disallowed/rejected and skipped in notifications; outgoing call details reported on API 29+ are forwarded without blocking. On API 24–28 only the default dialer can use call screening, and below API 24 the API does not exist, so incoming calls are not blocked or logged there. Emergency calls are not blocked.
- **Permission timing and distribution:** `READ_CONTACTS`, `CALL_PHONE`, `SEND_SMS`, `RECEIVE_SMS` and `READ_SMS` are declared with `<uses-feature android:name="android.hardware.telephony" android:required="false" />`; none are requested at startup. Each is requested only after a parent-facing explanation when the parent enables the linked feature or chooses device contacts; denial leaves the feature off and offers the manual fallback where applicable. Sideload/F-Droid is the chosen distribution (2026-12-19); Google Play is out of scope, and any future Play distribution would require a separate call/SMS policy review.
- **Default SMS/MMS handler role (branch `kids-home/default-sms-impl`):** the owner-approved §12 design is implemented for API 21+ behind the parent PIN and is **not yet device-verified**; until device verification is recorded, the observer model described above remains the verified behaviour. Parent settings show role status, request the role before runtime SMS permissions, warn with a shortcut to Android Default apps when SMS/inbound is disabled while the role is held, show a blocking warning when a required runtime permission is denied, and list the parent-only quarantine (blocked SMS bodies and MMS metadata, with parent-requested download of unexpired quarantined MMS where the platform allows). While the role is held, `SMS_DELIVER` and `WAP_PUSH_DELIVER` replace the `SMS_RECEIVED` observer path; missing role means default delivery does nothing and existing local conversations stay readable. No `INTERNET` permission is added. See §12 for components, limits and the device-verification checklist.

## 7. Parent mode and PIN

First-run wizard: select theme/wallpaper, set a four-digit PIN, choose groups/apps and permitted contacts, enable Usage Access (API 21+) and notifications. Usage Access and notifications are required for time-limit enforcement/return-home; attempting to finish setup while either is missing shows a warning and requires explicit confirmation to finish anyway. Screen Pinning guidance and security/notification settings shortcuts are available from parent settings.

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
- Blacklisted incoming calls are blocked on API 29+ when `ROLE_CALL_SCREENING` is granted; on API 24–28 only the default dialer can screen, and on API < 24 they cannot be blocked. Those limitations, the absence of pre-29 fallback notifications, and the non-default-SMS-app limitation are documented in §6.
- Parent can configure five dock slots; desktops, wallpapers, groups and app visibility are PIN-protected.
- The app makes no internet requests and has no INTERNET permission.
- On API 13, unsupported features are hidden/degraded safely without crashes.

## 12. Approved plan — default SMS/MMS handler role (implemented; device verification pending)

**Status:** Requirements approved by the project owner on 2026-12-19 (see 12.9). Implementation, manifest components, permissions and additive schema v5 are present on `kids-home/default-sms-impl`; local unit tests (75 across 8 classes, including 4 new classes/41 new tests), assemble and lint pass, and CI run [#50605548369](https://github.com/MagixNvrsk/openlauncher/actions/runs/50605548369) passed (debug APK, unit tests, Android lint, artifact upload). **No feature in this section is device-verified yet.** The merged manifests for both flavors were checked locally: `INTERNET` and `QUERY_ALL_PACKAGES` remain absent. Until the device matrix in 12.8 is recorded, treat the §6 observer model as the only device-proven SMS behaviour; when the role is not held, default delivery (`SMS_DELIVER`, `WAP_PUSH_DELIVER`) does nothing and `SMS_RECEIVED` observer behaviour is unchanged.

### 12.1 Goal and non-goals

- **Goal:** provide an optional, parent-controlled mode (API 21+, see 12.2) in which KidsHome is the device's default SMS/MMS handler. It would receive `SMS_DELIVER` / `WAP_PUSH_DELIVER`, apply the allowlist/blocklist policy to system delivery, notifications, outgoing SMS and external SMS intents, write permitted messages into the system Telephony provider and keep blocked messages in a parent-only quarantine.
- **Non-goals and honest limits:**
  - This is not OS-wide SMS blocking. Other apps holding `RECEIVE_SMS` may still receive the non-abortable `SMS_RECEIVED` notification broadcast and observe incoming messages; KidsHome cannot block that broadcast.
  - The user/parent can still change the default SMS app in Android Settings unless the environment is restricted separately; KidsHome cannot prevent that without Device Owner/DPC. Screen Pinning integration is planned as a cooperative best-effort layer (see 12.7).
  - Outgoing MMS is not required: `mms:` / `mmsto:` intents and MMS attachment requests show a clear localized "MMS send is not supported" message and never silently drop content. Incoming MMS receive is mandatory.
  - `INTERNET` remains forbidden (§9). No network access beyond platform telephony APIs as constrained in 12.5.
  - API 13–18 has no platform default SMS role; API 19–20 have the platform role but KidsHome does not offer default-role mode there because incoming MMS support starts at API 21. SMS remains observer-only on API 13–20.

### 12.2 API-level behaviour

| API | Selection / status | Behaviour |
|---|---|---|
| 13–20 | Default role not offered by KidsHome (no platform role below 19; hidden on 19–20 because of the MMS requirement) | Hide default-role UI; keep the §6 observer model. |
| 21–28 | Check `Telephony.Sms.getDefaultSmsPackage()`; request via `Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT` with `EXTRA_PACKAGE_NAME` (system confirmation UI) | Eligible only when every required manifest component in 12.3 is present; the app cannot grant itself the role. |
| 29+ | `RoleManager.ROLE_SMS` (`isRoleAvailable`, `isRoleHeld`, `createRequestRoleIntent`); verify with `getDefaultSmsPackage()` | If the role is unavailable or there is no telephony messaging feature, hide/disable the option with a clear explanation. |

### 12.3 Required manifest components (implemented)

- **SMS delivery receiver:** intent filter for `android.provider.Telephony.SMS_DELIVER`, `android:exported="true"`, `android:permission="android.permission.BROADCAST_SMS"`; requires runtime `RECEIVE_SMS`.
- **MMS/WAP Push delivery receiver:** intent filter for `android.provider.Telephony.WAP_PUSH_DELIVER` with `<data android:mimeType="application/vnd.wap.mms-message" />`, `android:exported="true"`, `android:permission="android.permission.BROADCAST_WAP_PUSH"`.
- **Exported `ACTION_SENDTO` activity:** `CATEGORY_DEFAULT` and schemes `sms`, `smsto`, `mms`, `mmsto`. For SMS it parses destination and optional text, never auto-sends, applies the allowlist/blocklist policy, and shows a child-friendly error for disallowed numbers or unavailable SMS. For `mms`/`mmsto` it shows a clear localized "MMS send is not supported" message without sending or silently dropping text. It is callable by other apps, so all extras must be validated and treated as untrusted.
- **Exported `ACTION_RESPOND_VIA_MESSAGE` service:** `CATEGORY_DEFAULT`, schemes `sms`, `smsto`, `mms`, `mmsto`, `android:permission="android.permission.SEND_RESPOND_VIA_MESSAGE"`. It is reachable only by the system/Phone app (signature permission), but must still validate the destination and enforce the same policy; no bypass is allowed. MMS respond requests are rejected with the unsupported state.
- **Permissions:** add `RECEIVE_MMS` and `RECEIVE_WAP_PUSH` to the existing SMS permissions and keep `<uses-feature android:name="android.hardware.telephony" android:required="false" />`. Do not declare `WRITE_SMS` speculatively: write access to the Telephony provider is granted to the default handler through the platform role/AppOps; verify on target APIs during implementation and keep Play declarations consistent.
- **Existing `SMS_RECEIVED` receiver:** remains for non-default mode only. While KidsHome is the default handler, `SMS_DELIVER` is the single ingestion path; duplicate storage/notification must be prevented.

### 12.4 Role request, permission order and feature lifecycle

- The option lives in PIN-protected parent settings (API 21+, telephony feature present). It first shows an explanation screen: KidsHome would receive all SMS/MMS, disallowed messages would not be shown/notified to the child but would be kept in a parent-only quarantine, other apps with `RECEIVE_SMS` may still observe `SMS_RECEIVED`, the role can be changed back in Android Settings, and best-effort limits remain. Only then is the system role dialog launched. The app never changes the role silently.
- For default-role mode, request the role **before** SMS runtime permissions (Google Play default-handler rule). After the role is held, request the needed runtime permissions (`RECEIVE_SMS`, `READ_SMS`, `SEND_SMS`, and `RECEIVE_MMS` / `RECEIVE_WAP_PUSH` where applicable) with explanations; denial leaves the affected feature off and shows guidance.
- Re-check role status on resume. If the role is lost (user selected another app), stop provider writes and default-delivery handling, show the status in parent settings, and do not crash; existing local conversations remain readable.
- If the parent disables SMS, disables inbound SMS, or turns off the SMS feature while KidsHome still holds the role, messages must not be silently lost. The parent sees a warning and a shortcut to Android Default apps settings; while the role is still held, KidsHome switches to **pass-through delivery for all incoming SMS and MMS**: every message is written to the system Telephony provider and gets a basic notification, with allowlist/blocklist filtering and quarantine suspended. If the role is released, default-delivery handling stops and the §6 observer model applies again.
- **Distribution:** sideload/F-Droid is the chosen target (owner decision, 2026-12-19); Google Play distribution of the default SMS role is out of scope. If Play is revisited later, Google Play allows SMS permissions for the default handler only (or an approved exception) and requires the role request before permission prompts, a privacy policy, core-functionality disclosure and a Permissions Declaration Form; a home-screen launcher as an SMS client carries significant review risk, and non-default observer mode using SMS permissions would need to be disabled without the role/approved exception.

### 12.5 Delivery, MMS and storage behaviour

- **Incoming SMS (`SMS_DELIVER`):** parse single/multipart PDUs with API guards and normalize the sender through `KidsCommunicationPolicy`. If SMS/inbound is enabled and the sender is allowed, save locally (`kid_sms_messages`) **and** insert into the system `Telephony.Sms` Inbox (correct thread, address, date and read state), then post a notification that opens the internal conversation. If the sender is disallowed, do not write a provider row, do not show it in child screens and do not post a child notification; instead store sender, body, timestamp and policy reason in a parent-only local quarantine table (for example `kid_sms_quarantine`, additive migration). Quarantine entries are readable and deletable only from PIN-protected parent settings, are never returned by child conversation queries, and are not duplicated into `kid_phone_log`. When the parent has disabled SMS or inbound SMS while the role is held, the pass-through rule in 12.4 replaces filtering and quarantine.
- **Notifications:** local notification channel for allowed messages with privacy-respecting content, an explicit PendingIntent (immutable where supported), and Android 13+ permission handling aligned with §7. Tapping opens the non-exported internal conversation. Quarantine produces no child-facing notification; if a parent-facing hint is added, it reveals no message content on the lock screen.
- **Outgoing SMS while default:** the system no longer writes app-sent messages to the provider automatically. After policy checks and `SmsManager` send, insert the message into `Telephony.Sms.Sent` (and reflect failure/delivery status via explicit PendingIntents where implemented) in addition to the local database. `ACTION_SENDTO` opens a safe compose path with explicit send (never auto-send). `RESPOND_VIA_MESSAGE` sends only to policy-allowed numbers and rejects disallowed ones. Outgoing MMS is not implemented; `mms:` / `mmsto:` and attachment requests show the localized unsupported message.
- **Provider persistence:** writes must be additive to existing user messages. Never delete or rewrite existing threads/messages; handle provider exceptions without crashing; missing role/permission degrades safely. If KidsHome holds the role but a required runtime permission is denied, parent settings show a blocking warning with a shortcut to grant it or release the role; device behavior of `SMS_DELIVER` in that state must be verified.
- **MMS receive (required; outgoing MMS not required):**
  - Handle `WAP_PUSH_DELIVER` by parsing the MMS notification defensively, applying sender policy, downloading allowed-sender MMS through platform `SmsManager.downloadMultimediaMessage` on API 21+, writing the result to the system `Telephony.Mms` provider and posting a notification for allowed senders.
  - For blocked/unknown senders, do not write to the Telephony provider, do not auto-download, do not notify the child and do not show the message in child screens. Store the notification metadata (sender, subject if present, timestamp, size, expiry) in the parent-only quarantine; the parent may explicitly request download of an unexpired quarantined MMS into quarantine through the same platform API where supported, with failure reasons shown if download is unavailable or expired.
  - `mms:` / `mmsto:` intents and MMS attachment requests must show a clear localized "MMS send is not supported" message and never silently drop content. Leaving `WAP_PUSH_DELIVER` unhandled is not acceptable because it would lose incoming MMS.
  - **No-`INTERNET` invariant:** MMS download must work through platform MMS/telephony APIs without adding `INTERNET` to the app manifest. If any target API or OEM requires app-level network permission, implementation is blocked and must be escalated rather than relaxing §9.
  - MMS PDUs are untrusted network input: parse defensively with bounds checks, catch malformed input and never crash.

### 12.6 Threat-model and risk notes

- Residual risks remain: `SMS_RECEIVED` observers in other apps, default-app switching in Settings, notification shade/other apps (same best-effort model as §6/§7); environment restriction (12.7) reduces but does not eliminate them.
- As default handler KidsHome would process verification codes and private SMS/MMS locally; data stays on-device and nothing is sent anywhere. Blocked messages stay in parent-only quarantine in private local storage, not in the Telephony provider and not in child-visible conversations; message bodies are not duplicated into `kid_phone_log`, and the parent can delete quarantine entries.
- Exported surface: `ACTION_SENDTO` is callable by any app (validate input, never auto-send, enforce policy); `ACTION_RESPOND_VIA_MESSAGE` is protected by the signature-level `SEND_RESPOND_VIA_MESSAGE` permission but still enforces policy.
- Role loss/disable must not drop messages; pass-through delivery in 12.4 is required whenever the role is held with SMS/inbound disabled.
- MMS parsing is a large attack surface; defensive parsing and negative tests are required. Quarantine must not auto-download untrusted attachments.
- MMS download must respect the no-`INTERNET` invariant; if a target API/OEM requires app-level network permission, escalate instead of relaxing §9.
- Play policy rejection risk and OEM differences (dual SIM, MMS APN, provider columns, role quirks) are expected; device verification is mandatory.

### 12.7 Environment restriction (Screen Pinning and stronger options)

**Owner requirement (2026-12-19):** limit the child environment (Screen Pinning and similar). The baseline is in-app Screen Pinning; a Device Owner/DPC lock-down is not approved and remains a separate decision (12.9).

**Baseline — in-app Screen Pinning (API 21+, no Device Owner):**

- PIN-protected parent settings gain an environment-restriction section with an explanation, current pinning state, a shortcut to Android security/Screen Pinning settings, and an action to pin KidsHome. Pinning starts via `Activity.startLockTask()` from the foreground KidsHome activity after explicit parent confirmation; the app never pins silently. State is read with `ActivityManager.getLockTaskModeState()` on API 23+ (`LOCK_TASK_MODE_PINNED` / `LOCK_TASK_MODE_LOCKED`) and deprecated `isInLockTaskMode()` on API 21–22.
- On stock Android without Device Owner this enters screen pinning (`LOCK_TASK_MODE_PINNED`): Home/Overview and launching other apps are blocked, the status bar and notifications are hidden, and exit uses the system unpin gesture plus the device credential when "Ask for PIN/pattern before unpinning" is enabled. KidsHome may call `stopLockTask()` only after parent PIN confirmation; if the user unpins via the system gesture, KidsHome detects loss of pinned state and returns to the child home/PIN flow without crashing. OEM behavior varies; emergency calling is never blocked.
- Setup guidance requires the parent to set a device lock-screen PIN/pattern/password and enable the "ask for credential before unpinning" option. The KidsHome parental PIN is separate and does not replace the device credential. After a reboot or unpin, the system confirmation may be required again. Parent settings show whether pinning is active and whether the device has a secure lock screen; KidsHome does not claim it can set the device credential. Auto-pin when the child home starts may be offered only as an explicit parent-enabled option that still obeys any system confirmation.
- Screen Pinning is a cooperative best-effort layer, not a secure kiosk: a person with the device credential can unpin and reach the lock screen/Settings; emergency calls remain available; OEM notification/status surfaces may behave differently. It must not be described as a Device Owner lock.

**Stronger option — Device Owner / DPC (not approved; separate decision):**

- True kiosk-style `LOCK_TASK_MODE_LOCKED` requires provisioning KidsHome (or a DPC) as Device Owner on an unprovisioned device or via factory reset: `DevicePolicyManager.setLockTaskPackages()` for allowlisted apps and `setLockTaskFeatures()` to control system UI. Device-owner user restrictions (for example `DISALLOW_CONFIG_DEFAULT_APPS` and `DISALLOW_APPS_CONTROL`) can additionally protect default-app and app settings where the OEM honors them.
- This changes the documented threat model ("no Device Owner/DPC"), requires provisioning/factory-reset/exit semantics and additional policy and OEM compatibility review. A separate draft TZ is in [KIDSHOME_DEVICE_OWNER_SPEC.md](KIDSHOME_DEVICE_OWNER_SPEC.md); it is not approved and not implemented. The Screen Pinning baseline does not depend on it.

### 12.8 Implementation plan and acceptance

1. Do not expose the role request or declare default-role manifest components until SMS and MMS delivery work end-to-end; being selected as default without delivery would lose messages.
2. Implement `SMS_DELIVER`, provider writes, notifications, outgoing provider writes, external `SENDTO` / `RESPOND_VIA_MESSAGE` policy enforcement, parent-only quarantine, pass-through on disable and role loss, with tests.
3. Implement `WAP_PUSH_DELIVER` and MMS receive/download/store/notify, MMS quarantine metadata and parent-requested download, and clear unsupported MMS-send paths; verify the no-`INTERNET` invariant on target APIs.
4. Add parent UI for role request/status/permission ordering and environment restriction (Screen Pinning state/actions and guidance), plus the pinned-state flow in the child home and parent settings.
5. Update `AGENT.md`, `ROADMAP.md`, `README.md` and `ARCHITECTURE.md`, distinguishing implemented, CI-verified and device-verified behavior.
6. Tests: unit tests for policy reuse, mode/role state transitions, quarantine and pure parsing helpers; device tests on API 21, 24, 29, 34 and 35 plus an OEM build covering role prompt, SMS in/out provider rows, blocked SMS/MMS quarantine (not in provider or child screens), external intents, MMS receive/download, pass-through when disabled, role loss, no-SIM, missing permissions, Screen Pinning start/exit/unpin and merged manifests without `INTERNET`.
7. Acceptance: CI green and the device matrix recorded. Implementation on `kids-home/default-sms-impl` is complete through steps 1–5 with CI passing; **step 6 device tests remain open**, so the device-verified acceptance gate is not yet met. If MMS download on a target API/OEM requires app `INTERNET` permission, stop and escalate instead of relaxing §9.

### 12.9 Recorded decisions and open items

**Recorded by the project owner (2026-12-19):**

- Incoming MMS: full receive required; outgoing MMS not needed (`mms:`/`mmsto:` show an unsupported message, no silent drop).
- Blocked messages: parent-only quarantine — SMS body stored locally; MMS notification metadata stored and attachment downloaded only on explicit parent request where the platform allows; never written to the provider or shown/notified to the child.
- SMS disabled while role held: pass-through for all incoming SMS and MMS (provider write plus basic notification; filtering and quarantine suspended) as long as KidsHome holds the role.
- Minimum API for default-role mode: 21+; hide the option on API 13–20 and keep observer behavior. `minSdk` remains 17.
- Distribution: **sideload/F-Droid** (chosen 2026-12-19); Google Play distribution is out of scope.
- Environment restriction: in-app Screen Pinning integration (12.7) is required baseline. Device Owner/DPC is not implemented or approved for code yet; a separate draft TZ is maintained in [KIDSHOME_DEVICE_OWNER_SPEC.md](KIDSHOME_DEVICE_OWNER_SPEC.md) for later review.

**Open items:**

- Device Owner/DPC: review the separate TZ and decide whether/when to approve it (requires provisioning/factory reset and a threat-model revision).
- Device-validated implementation details: quarantine retention/UX, provider columns and OEM differences, MMS download behavior without `INTERNET`, and `SMS_DELIVER` behavior when the role is held but a runtime permission is denied.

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
