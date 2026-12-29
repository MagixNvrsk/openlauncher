package com.benny.openlauncher.receivers;

import android.app.admin.DeviceAdminReceiver;

/**
 * Real Device Admin receiver (stage 1 prototype) replacing the legacy broadcast stub.
 *
 * <p>Device Owner activation is manual and only through ADB on a clean/reset device:</p>
 * <pre>
 * adb shell dpm set-device-owner com.benny.openlauncher/.receivers.KidsDeviceAdminReceiver
 * </pre>
 *
 * <p>Lock Task, always-on VPN, restrictions and PIN pause/deactivation are wired in later
 * stages of the remote scope (KIDSHOME_DEVICE_OWNER_SPEC.md).</p>
 */
public final class KidsDeviceAdminReceiver extends DeviceAdminReceiver {
}
