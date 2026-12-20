package com.benny.openlauncher.util;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.provider.ContactsContract;
import android.telephony.TelephonyManager;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Local helpers for the internal call/SMS screens. Nothing leaves the device. */
public final class KidsCommsUtils {
    public static final int DEFAULT_CONTACT_LIMIT = 300;

    private KidsCommsUtils() { }

    public static final class DeviceContact {
        public final String displayName;
        public final String phoneNumber;

        public DeviceContact(String displayName, String phoneNumber) {
            this.displayName = displayName;
            this.phoneNumber = phoneNumber;
        }
    }

    public static boolean hasPermission(Context context, String permission) {
        if (context == null || permission == null) return false;
        if (Build.VERSION.SDK_INT >= 23) {
            return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        }
        return context.getPackageManager().checkPermission(
                permission, context.getPackageName()) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isTelephonyAvailable(Context context) {
        if (context == null) return false;
        PackageManager pm = context.getPackageManager();
        return pm != null && pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY);
    }

    public static boolean isSimAbsentOrNotReady(Context context) {
        if (context == null) return true;
        try {
            TelephonyManager manager = (TelephonyManager) context.getSystemService(
                    Context.TELEPHONY_SERVICE);
            if (manager == null) return true;
            int state = manager.getSimState();
            return state != TelephonyManager.SIM_STATE_READY;
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    public static List<String> numbers(List<DatabaseHelper.KidContact> contacts) {
        List<String> result = new ArrayList<>();
        if (contacts == null) return result;
        for (DatabaseHelper.KidContact contact : contacts) {
            if (contact != null && KidsCommunicationPolicy.isValidNumber(contact.phoneNumber)) {
                result.add(contact.phoneNumber);
            }
        }
        return result;
    }

    /** Reads device contacts only when READ_CONTACTS has already been granted by the parent. */
    public static List<DeviceContact> loadDeviceContacts(Context context, int limit) {
        List<DeviceContact> result = new ArrayList<>();
        if (context == null || !hasPermission(context, Manifest.permission.READ_CONTACTS)) {
            return result;
        }
        Cursor cursor = null;
        Set<String> seen = new HashSet<>();
        try {
            cursor = context.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER
                    },
                    null, null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC");
            while (cursor != null && cursor.moveToNext() && result.size() < limit) {
                String name = cursor.getString(0);
                String number = cursor.getString(1);
                if (!KidsCommunicationPolicy.isValidNumber(number)) continue;
                String key = KidsCommunicationPolicy.conversationKey(number);
                if (key.length() == 0 || !seen.add(key)) continue;
                String cleanNumber = number.trim();
                String cleanName = name == null || name.trim().length() == 0
                        ? cleanNumber : name.trim();
                result.add(new DeviceContact(cleanName, cleanNumber));
            }
        } catch (RuntimeException ignored) {
            // Missing provider/permission or OEM quirks: screens fall back to manual contacts.
        } finally {
            if (cursor != null) cursor.close();
        }
        return result;
    }

    public static String initialOf(String displayName, String phoneNumber) {
        String value = displayName == null ? "" : displayName.trim();
        if (value.length() == 0) value = phoneNumber == null ? "" : phoneNumber.trim();
        if (value.length() == 0) return "?";
        return value.substring(0, 1).toUpperCase(java.util.Locale.getDefault());
    }

    /** Optional local contact photo; returns null when unavailable or READ_CONTACTS is missing. */
    public static Bitmap loadContactPhotoByNumber(Context context, String phoneNumber) {
        if (context == null || !KidsCommunicationPolicy.isValidNumber(phoneNumber)
                || !hasPermission(context, Manifest.permission.READ_CONTACTS)) {
            return null;
        }
        Cursor cursor = null;
        InputStream input = null;
        try {
            Uri lookup = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(phoneNumber));
            cursor = context.getContentResolver().query(lookup,
                    new String[]{ContactsContract.PhoneLookup._ID}, null, null, null);
            if (cursor == null || !cursor.moveToFirst()) return null;
            long contactId = cursor.getLong(0);
            Uri contactUri = ContentUris.withAppendedId(
                    ContactsContract.Contacts.CONTENT_URI, contactId);
            input = ContactsContract.Contacts.openContactPhotoInputStream(
                    context.getContentResolver(), contactUri, false);
            if (input == null) return null;
            return BitmapFactory.decodeStream(input);
        } catch (RuntimeException ignored) {
            return null;
        } catch (OutOfMemoryError ignored) {
            return null;
        } finally {
            if (input != null) {
                try { input.close(); } catch (Exception ignored) { }
            }
            if (cursor != null) cursor.close();
        }
    }
}
