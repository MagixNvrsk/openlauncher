package com.benny.openlauncher.util;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.provider.Telephony;
import android.support.annotation.RequiresApi;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Helpers for the optional default SMS/MMS handler role (API 21+).
 *
 * <p>The role is never requested silently: parent settings show an explanation first and the
 * final choice is always made in the system dialog. On API 21-28 the legacy
 * {@code ACTION_CHANGE_DEFAULT} confirmation is used; on API 29+ the platform {@code ROLE_SMS}
 * role request is used. Runtime SMS/MMS permissions are requested only after the role is held.
 * Observer mode ({@code SMS_RECEIVED}, API 13-20 and non-default mode) remains unchanged.</p>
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

    /** Default-role mode is offered on API 21+ devices with telephony. */
    public static boolean isSupported(Context context) {
        return context != null && Build.VERSION.SDK_INT >= 21
                && KidsCommsUtils.isTelephonyAvailable(context);
    }

    /** True while Android reports KidsHome as the default SMS package. */
    public static boolean isHeld(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 19) return false;
        try {
            String packageName = Telephony.Sms.getDefaultSmsPackage(context);
            return packageName != null && packageName.equals(context.getPackageName());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean isRoleAvailable(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                RoleManager roles = (RoleManager) context.getSystemService(Context.ROLE_SERVICE);
                return roles != null && roles.isRoleAvailable(RoleManager.ROLE_SMS);
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        return Build.VERSION.SDK_INT >= 21 && KidsCommsUtils.isTelephonyAvailable(context);
    }

    /**
     * Returns the system intent that asks the user to pick KidsHome as default SMS app, or
     * {@code null} when this version does not offer the role.
     */
    public static Intent createRequestIntent(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 21) return null;
        if (Build.VERSION.SDK_INT >= 29) {
            return createRoleRequestIntent(context);
        }
        try {
            Intent intent = new Intent("android.provider.Telephony.ACTION_CHANGE_DEFAULT");
            intent.putExtra("package", context.getPackageName());
            return intent;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @RequiresApi(api = 29)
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
        Intent intent = null;
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                intent = new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS);
            }
        } catch (RuntimeException ignored) { }
        if (intent == null) {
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
