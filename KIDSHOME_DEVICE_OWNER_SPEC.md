# KidsHome — optional Device Owner / DPC lock-down (specification draft)

**Status:** Terms of reference drafted for separate project-owner review (2026-12-19). Not approved and not implemented. The current threat model remains the best-effort launcher without Device Owner/DPC (`KIDSHOME_SPEC.md` §6, `AGENT.md`). The approved baseline for environment restriction is in-app Screen Pinning (`KIDSHOME_SPEC.md` §12.7); this document describes the stronger optional path only.

**Distribution:** sideload/F-Droid (owner decision, 2026-12-19). No Google Play requirements apply to this draft; `INTERNET` remains forbidden.

## 1. Goal and non-goals

- **Goal:** an optional mode for a dedicated child device where KidsHome is provisioned as **Device Owner (DO)** so the parent can enforce a kiosk-like environment: true Lock Task mode (`LOCK_TASK_MODE_LOCKED`), a package allowlist, controlled system UI, and device-owner restrictions that protect the child environment, the KidsHome HOME role and the default SMS/MMS handler role described in `KIDSHOME_SPEC.md` §12.
- **Non-goals and honest limits:**
  - DO cannot be added to an already-configured daily-driver phone in place. Provisioning requires an unprovisioned device (in practice usually a factory reset) or the platform's managed-device setup flow. Parent data on that device is wiped.
  - This does not replace the parental PIN; DO administration is protected by the device credential and by keeping developer options/USB debugging off in production use. KidsHome cannot recover a forgotten parental PIN — the documented last resort is a factory reset via device recovery.
  - Emergency calling must remain available. Hardware power/reboot, recovery/factory reset, OEM-specific buttons and services cannot be fully controlled by an app.
  - No `INTERNET`, ads, analytics, telemetry or third-party SDKs; all data stays local. DO does not add any network permission. Platform telephony/MMS download constraints from `KIDSHOME_SPEC.md` §12.5 still apply.
  - This is not a Play-distribution feature; it is for sideload/F-Droid builds. It must never be enabled silently or during normal first-run setup.

## 2. Existing code and manifest notes (must be fixed before implementation)

- `app/src/main/java/com/benny/openlauncher/receivers/DeviceAdminReceiver.java` is an upstream stub: it extends `BroadcastReceiver`, only logs, and is **not** a real `android.app.admin.DeviceAdminReceiver`. The manifest currently declares it with `BIND_DEVICE_ADMIN` and `res/xml/device_admin.xml` containing `<force-lock />`. This is legacy cleanup debt (`ROADMAP.md`), not Device Owner support.
- Before any DO implementation: replace the stub with a real `android.app.admin.DeviceAdminReceiver` subclass (or add a new component and remove the old one), audit the device-admin policy XML to the minimum required, and verify no admin activation or lock-now behavior happens in normal builds. The legacy `LauncherAction` `DevicePolicyManager.lockNow()` path must be audited and removed or gated as part of that cleanup.
- DO must be opt-in behind PIN-protected parent settings. Putting the component in a separate build flavor/variant is preferred if it also keeps the normal APK free of unused admin declarations; otherwise the component may exist in the single APK only if it is inert until explicit platform provisioning. Final packaging is an open decision (section 8).

## 3. Provisioning, activation and decommissioning

- **Minimum platform:** Device Owner APIs exist from API 21, but configurable Lock Task UI (`setLockTaskFeatures`) requires API 28. Recommended minimum for DO mode is **API 28+**; on API 21–27 only hide/disable DO mode or offer a clearly labeled partial mode (open decision in section 8). The default SMS role itself remains API 21+ per `KIDSHOME_SPEC.md` §12.2.
- **Provisioning methods to document in parent settings:**
  - **ADB (owner/development):** on a factory-fresh/unprovisioned device, `adb shell dpm set-device-owner <package>/<receiver>` (exact component after implementation). This is the primary documented method for the first device-verification pass.
  - **QR/NFC managed provisioning:** during setup, using platform provisioning extras (`ACTION_PROVISION_MANAGED_DEVICE` API 23+, `EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME` API 23+; NFC MIME provisioning API 21+). This requires the APK to be preinstalled or otherwise available during setup; because the app has no `INTERNET`, no in-app download is allowed. Support depends on OEM/Android version and is optional for the first stage.
  - **Factory reset required** for an already-used device. Parent UI must state this in plain language before showing instructions.
- **Parent UI (PIN-protected):**
  - status: not Device Owner / Device Owner active / lock task active / restrictions partially unavailable on this OEM or API;
  - explanation of dedicated-device/factory-reset consequences and provisioning instructions (copyable ADB command or QR/NFC guidance where supported);
  - controls to activate/refresh policy, sync the allowlist, re-enter Lock Task, pause Lock Task for parent maintenance, and decommission DO;
  - no automatic attempts to become Device Owner, no hidden provisioning, and no DO controls in the child UI.
- **Decommissioning / exit:**
  - Parent PIN + explicit confirmation; stop Lock Task, clear user restrictions and lock-task configuration, remove the allowlist, then clear Device Owner (`clearDeviceOwnerApp` API 21+, deprecated since API 26 — verify exact behavior on target APIs/OEMs) or document factory reset as fallback. A DO app cannot simply be uninstalled while it remains Device Owner.
  - Provide a parent "pause lock task" path that stops Lock Task without clearing DO, allowing maintenance, with re-lock on returning to child mode. Do not clear DO silently.
  - Forgot PIN: no backdoor; document factory reset via device recovery/settings as the last resort (wipes data).
- **Persistence:** DO status, restrictions and lock task must be restored after reboot/boot to child home where the platform permits. Re-check `DevicePolicyManager.isDeviceOwnerApp(packageName)` and lock-task state (`ActivityManager.getLockTaskModeState()`) on startup/resume; never crash if provisioning was removed externally.

## 4. Enforcement policy

- **Lock Task and allowlist:**
  - `DevicePolicyManager.setLockTaskPackages(admin, packages)` (API 21+) allows the allowlist: KidsHome plus packages of parent-approved child apps. `setLockTaskPackages` is package-level, so any exported activity in an allowlisted package can be started; parent UI must warn about this and keep the list in sync when app approval changes. Never allowlist Settings, other dialers/SMS apps, file managers or browsers unless the parent explicitly approves that package as a child app.
  - Call `startLockTask()` only after provisioning and parent confirmation; with DO + allowlist this enters `LOCK_TASK_MODE_LOCKED`. `stopLockTask()` is invoked only from the parent PIN flow. If KidsHome is not the HOME handler, configure KidsHome as the persistent HOME preferred activity (for example via DO preferred-activity policy) before enabling HOME navigation, so the Home control cannot escape to the stock launcher.
  - `setLockTaskFeatures(admin, flags)` (API 28+): target configuration keeps the child inside KidsHome and approved apps — disable Overview, notifications/status bar and global actions (`LOCK_TASK_FEATURE_OVERVIEW`, `LOCK_TASK_FEATURE_NOTIFICATIONS`, `LOCK_TASK_FEATURE_GLOBAL_ACTIONS` unset). Enable `LOCK_TASK_FEATURE_HOME` only if needed to return from an approved child app to KidsHome after verifying that Home resolves to KidsHome; decide whether `LOCK_TASK_FEATURE_KEYGUARD` stays enabled to preserve the device-credential safety net. The exact flag combination must be device-tested on API 28+ (emergency calling must stay available).
- **Default SMS/MMS role protection:**
  - KidsHome still requests the default SMS role through the normal parent flow and permission order in `KIDSHOME_SPEC.md` §12.4; DO must not silently grant the role or runtime SMS permissions.
  - On API 34+, add `UserManager.DISALLOW_CONFIG_DEFAULT_APPS` via DO to prevent changing default apps (including the default SMS app) while locked down, if the OEM honors it. On API 28–33 this restriction does not exist: Lock Task hides Settings while locked, but default-app changes may still be reachable through OEM surfaces, so the limitation must be documented. `DISALLOW_APPS_CONTROL` (API 21+) protects apps from uninstall/disable/clear-data through Settings.
  - When KidsHome holds the default SMS/MMS role, SMS/MMS behavior (full incoming MMS, parent quarantine, pass-through when SMS is disabled, unsupported outgoing MMS) remains exactly as specified in `KIDSHOME_SPEC.md` §12.4–12.5.
- **Other restrictions:** keep the set minimal and parent-visible. Start with `DISALLOW_APPS_CONTROL` (API 21+) and `DISALLOW_CONFIG_DEFAULT_APPS` (API 34+). Do not add restrictions that break calls/SMS, telephony, wallpaper/gallery import, or the parent's ability to exit; any additional restriction (for example debugging or adding users) requires explicit approval and is listed as an open decision. All restrictions must be removed on decommissioning.
- **No `INTERNET`:** provisioning/instructions must not add network permissions to the app. Any QR/NFC flow that uses network belongs to platform setup, not the app; the app itself stays offline.

## 5. Threat-model and privacy impact

- Adopting this document changes the documented threat model from "best-effort launcher without Device Owner/DPC" to an optional Device Owner mode. That change requires explicit owner approval and updates to `KIDSHOME_SPEC.md` §6, `AGENT.md`, `ROADMAP.md`, `README.md` and `ARCHITECTURE.md` before implementation is claimed.
- Residual risks that remain even with DO: emergency dialer, hardware keys/power, recovery/factory reset, OEM-specific system surfaces, bugs in OEM lock-task enforcement, approved child apps exposing unintended exported activities/content, and a parent who enables USB debugging or shares the device credential. Document these honestly; do not describe DO mode as an unbreakable lock.
- Privacy is unchanged: all data stays local, no telemetry, no `INTERNET`; blocked messages remain in the parent-only quarantine described in `KIDSHOME_SPEC.md` §12.5. Quarantine and SMS/MMS handling are not made less private by DO.

## 6. UI requirements

- **Parent settings (PIN):** dedicated "Device Owner / Lock-down" section with provisioning status, dedicated-device and factory-reset warning, provisioning instructions, allowlist sync status/warnings, lock task start/pause, restriction status (including unsupported items on API/OEM), and decommission confirmation.
- **Child screen:** no DO controls and no provisioning prompts. Approved child apps open normally; unapproved apps/Settings must be unreachable while locked task is active, as far as the platform allows.
- **First-run/setup:** keep the existing first-run checklist unchanged; DO provisioning is never part of normal first-run and is never offered as a silent or default action.

## 7. Implementation plan and acceptance (only after approval)

1. Clean up the legacy device-admin stub/policy, add tests/pure state helpers for DO status, allowlist sync, restriction set and lock-task transitions; keep existing behavior unchanged when not DO.
2. Implement real DeviceAdminReceiver component and provisioning/status/decommission flows; document ADB first, optional QR/NFC later.
3. Implement Lock Task allowlist/features, HOME preferred-activity guard, restriction set, and reboot/re-entry logic with guarded API calls and OEM-safe failure handling.
4. Integrate parent UI and update all documentation/threat model; keep default SMS/MMS plan and Screen Pinning baseline behavior consistent.
5. Tests: unit tests for pure logic; device verification on API 28, 29, 34, 35 and at least one non-stock OEM build covering provisioning on a clean device, DO status, Lock Task mode, Home/approved-app navigation, blocked Settings/unapproved apps/other default SMS changes, emergency call availability, SMS/MMS receive/send/pass-through while DO, reboot persistence, pause/resume, decommission/clear DO, uninstall attempt, forgotten-PIN/factory-reset documentation, and merged manifest without `INTERNET`.
6. Acceptance: separate owner approval, CI green, and the device matrix recorded. Until then this document is a draft TZ and no DO behavior is implemented or claimed.

## 8. Open decisions for the owner

- Minimum API for DO mode: recommended API 28+, or offer a partial API 21–27 mode without `setLockTaskFeatures`?
- Packaging: separate build flavor for DO vs single sideload/F-Droid APK with inert DO component.
- Provisioning methods in the first stage: ADB only vs also QR/NFC managed provisioning.
- Exact Lock Task feature flags (HOME/KEYGUARD) and whether to add extra user restrictions beyond `DISALLOW_APPS_CONTROL` and `DISALLOW_CONFIG_DEFAULT_APPS` (API 34+).
- Pause semantics: should "pause lock task" keep DO + restrictions active, or temporarily remove restrictions as well?
- Whether to accept the platform limitation that default-app changes cannot be blocked on API 28–33 (before `DISALLOW_CONFIG_DEFAULT_APPS` exists) or require API 34+ for DO mode.
