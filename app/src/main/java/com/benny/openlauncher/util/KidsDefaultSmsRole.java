package com.benny.openlauncher.util;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.provider.Telephony;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Helpers for the optional default SMS/MMS handler role (minSdk 29+).
 *
 * <p>The role is never requested silently: parent settings show an explanation first and the
 * final choice is always made in the system dialog. The platform {@code ROLE_SMS} role request
 * is used. Runtime SMS/MMS permissions are requested only after the role is held.
 * Observer mode ({@code SMS_RECEIVED}, non-default mode) remains unchanged.</p>
 */
public final class KidsDefaultSmsRole {
    public static final String[] REQUIRED_PERMISSIONS = {
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_MMS,
            Manifest.permission.RECEIVE_WAP_PUSH
    };

    private KidsDefaultSmsRole() { }

    /** Default-role mode is offered on devices with telephony. */
    public static boolean isSupported(Context context) {
        return context != null
                && KidsCommsUtils.isTelephonyAvailable(context);
    }

    /** True while Android reports KidsHome as the default SMS package. */
    public static boolean isHeld(Context context) {
        if (context == null) return false;
        try {
            String packageName = Telephony.Sms.getDefaultSmsPackage(context);
            return packageName != null && packageName.equals(context.getPackageName());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean isRoleAvailable(Context context) {
        if (context == null) return false;
        try {
            RoleManager roles = (RoleManager) context.getSystemService(Context.ROLE_SERVICE);
            return roles != null && roles.isRoleAvailable(RoleManager.ROLE_SMS);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * Returns the system intent that asks the user to pick KidsHome as default SMS app, or
     * {@code null} when the platform does not offer the role.
     */
    public static Intent createRequestIntent(Context context) {
        if (context == null) return null;
        return createRoleRequestIntent(context);
    }

    private static Intent createRoleRequestIntent(Context context) {
        try {
            RoleManager roles = (RoleManager) context.getSystemService(Context.ROLE_SERVICE);
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_SMS)) {
                return roles.createRequestRoleIntent(RoleManager.ROLE_SMS);
            }
        } catch (RuntimeException ignored) { }
        return null;
    }

    public static List<String> missingPermissions(Context context) {
        List<String> missing = new ArrayList<>();
        for (String permission : REQUIRED_PERMISSIONS) {
            if (!KidsCommsUtils.hasPermission(context, permission)) missing.add(permission);
        }
        return missing;
    }

    public static boolean hasAllRequiredPermissions(Context context) {
        return missingPermissions(context).isEmpty();
    }

    public static String permissionDisplayName(String permission) {
        if (Manifest.permission.RECEIVE_SMS.equals(permission)) return "приём SMS";
        if (Manifest.permission.READ_SMS.equals(permission)) return "чтение SMS";
        if (Manifest.permission.SEND_SMS.equals(permission)) return "отправка SMS";
        if (Manifest.permission.RECEIVE_MMS.equals(permission)) return "приём MMS";
        if (Manifest.permission.RECEIVE_WAP_PUSH.equals(permission)) return "приём MMS-уведомлений";
        return "разрешение SMS";
    }

    /** Opens Android's default-apps screen (or the closest available fallback). */
    public static void openDefaultSmsSettings(Context context) {
        if (context == null) return;
        Intent intent;
        try {
            intent = new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS);
        } catch (RuntimeException ignored) {
            intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", context.getPackageName(), null));
        }
        try {
            if (!(context instanceof android.app.Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
        } catch (RuntimeException error) {
            try {
                Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                fallback.setData(Uri.fromParts("package", context.getPackageName(), null));
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
            } catch (RuntimeException ignored) {
                Toast.makeText(context, "Не удалось открыть настройки приложений Android.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }
}
