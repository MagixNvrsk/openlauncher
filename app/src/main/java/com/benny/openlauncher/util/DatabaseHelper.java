package com.benny.openlauncher.util;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

import com.benny.openlauncher.manager.Setup;
import com.benny.openlauncher.model.App;
import com.benny.openlauncher.model.Item;
import com.benny.openlauncher.util.Definitions.ItemPosition;
import com.benny.openlauncher.util.Definitions.ItemState;

import java.util.ArrayList;
import java.util.List;

public class DatabaseHelper extends SQLiteOpenHelper {
    private static final String DATABASE_HOME = "home.db";
    private static final String TABLE_HOME = "home";

    private static final String COLUMN_TIME = "time";
    private static final String COLUMN_TYPE = "type";
    private static final String COLUMN_LABEL = "label";
    private static final String COLUMN_X_POS = "x";
    private static final String COLUMN_Y_POS = "y";
    private static final String COLUMN_DATA = "data";
    private static final String COLUMN_PAGE = "page";
    private static final String COLUMN_DESKTOP = "desktop";
    private static final String COLUMN_STATE = "state";

    private static final String SQL_DELETE = "DROP TABLE IF EXISTS ";
    private static final String SQL_QUERY = "SELECT * FROM ";
    private static final String SQL_CREATE =
            "CREATE TABLE " + TABLE_HOME + " ("
                    + COLUMN_TIME + " INTEGER PRIMARY KEY,"
                    + COLUMN_TYPE + " VARCHAR,"
                    + COLUMN_LABEL + " VARCHAR,"
                    + COLUMN_X_POS + " INTEGER,"
                    + COLUMN_Y_POS + " INTEGER,"
                    + COLUMN_DATA + " VARCHAR,"
                    + COLUMN_PAGE + " INTEGER,"
                    + COLUMN_DESKTOP + " INTEGER,"
                    + COLUMN_STATE + " INTEGER)";

    protected SQLiteDatabase _db;
    protected Context _context;

    public DatabaseHelper(Context c) {
        super(c, DATABASE_HOME, null, 7);
        _db = getWritableDatabase();
        _context = c;
    }

    public static final String COMM_CALLS_ENABLED = "calls_enabled";
    public static final String COMM_SMS_ENABLED = "sms_enabled";
    public static final String COMM_SMS_INBOUND_ENABLED = "sms_inbound_enabled";
    public static final String COMM_DIALPAD_ENABLED = "dialpad_enabled";
    public static final String COMM_CONTACT_MODE = "contact_mode";

    public void onCreate(SQLiteDatabase db) {
        db.execSQL(SQL_CREATE);
        createKidsHomeTables(db);
        createKidTimeRequestTables(db);
        createKidCommunicationTables(db);
        createKidSmsQuarantineTables(db);
        createKidRemotePolicyTables(db);
    }

    /** Schema upgrades are additive; the existing launcher layout must never be dropped. */
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) createKidsHomeTables(db);
        if (oldVersion < 3) createKidTimeRequestTables(db);
        if (oldVersion < 4) createKidCommunicationTables(db);
        if (oldVersion < 5) createKidSmsQuarantineTables(db);
        if (oldVersion < 6) createKidRemotePolicyTables(db);
        if (oldVersion < 7) upgradeKidSync(db);
    }

    /** Stage 8 additive migration (v6 -> v7): client_uuid mapping for time requests. */
    private void upgradeKidSync(SQLiteDatabase db) {
        try {
            db.execSQL("ALTER TABLE kid_time_requests ADD COLUMN client_uuid TEXT");
        } catch (RuntimeException ignored) {
            // Column already exists (fresh database or partially upgraded schema).
        }
    }

    @Override
    public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        Log.w(getClass().getName(), "Database downgrade requested; preserving existing tables.");
    }

    /** Returns the explicitly approved launcher components. Unapproved apps stay hidden. */
    public List<String> getKidAllowedAppComponents() {
        List<String> components = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT package_name, activity_name FROM kid_allowed_apps ORDER BY position ASC",
                null);
        try {
            while (cursor.moveToNext()) {
                components.add(cursor.getString(0) + "/" + cursor.getString(1));
            }
        } finally {
            cursor.close();
        }
        return components;
    }

    /** Creates the four starter categories once, without overwriting parent changes. */
    public void ensureKidDefaultGroups() {
        Cursor cursor = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM kid_groups", null);
        int count = 0;
        try {
            if (cursor.moveToFirst()) count = cursor.getInt(0);
        } finally {
            cursor.close();
        }
        if (count != 0) return;
        String[] names = {"Игры", "Программы", "Обучение", "Творчество"};
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (int i = 0; i < names.length; i++) {
                ContentValues values = new ContentValues();
                values.put("name", names[i]);
                values.put("position", i);
                db.insert("kid_groups", null, values);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public List<Long> getKidGroupIds() {
        List<Long> ids = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id FROM kid_groups ORDER BY position ASC, id ASC", null);
        try {
            while (cursor.moveToNext()) ids.add(cursor.getLong(0));
        } finally {
            cursor.close();
        }
        return ids;
    }

    public List<String> getKidGroupNames() {
        List<String> names = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT name FROM kid_groups ORDER BY position ASC, id ASC", null);
        try {
            while (cursor.moveToNext()) names.add(cursor.getString(0));
        } finally {
            cursor.close();
        }
        return names;
    }

    public List<String> getKidAllowedAppComponentsForGroup(long groupId) {
        List<String> components = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT package_name, activity_name FROM kid_allowed_apps WHERE group_id = ? ORDER BY position ASC",
                new String[]{String.valueOf(groupId)});
        try {
            while (cursor.moveToNext()) {
                components.add(cursor.getString(0) + "/" + cursor.getString(1));
            }
        } finally {
            cursor.close();
        }
        return components;
    }

    /** Returns every approved launcher component for a package, ordered deterministically. */
    public List<String> getKidAllowedAppComponentsForPackage(String packageName) {
        List<String> components = new ArrayList<>();
        if (packageName == null || packageName.trim().length() == 0) return components;
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT package_name, activity_name FROM kid_allowed_apps WHERE package_name = ? ORDER BY position ASC, activity_name ASC",
                new String[]{packageName});
        try {
            while (cursor.moveToNext()) {
                String pkg = cursor.getString(0);
                String activity = cursor.getString(1);
                if (pkg != null && activity != null && activity.length() > 0) {
                    components.add(pkg + "/" + activity);
                }
            }
        } finally {
            cursor.close();
        }
        return components;
    }

    /** Replaces only one category; approvals in other categories are preserved. */
    public void replaceKidAllowedAppsForGroup(long groupId, List<String> components) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("kid_allowed_apps", "group_id = ?",
                    new String[]{String.valueOf(groupId)});
            int position = 0;
            for (String component : components) {
                int separator = component.indexOf('/');
                if (separator <= 0 || separator == component.length() - 1) continue;
                String packageName = component.substring(0, separator);
                String activityName = component.substring(separator + 1);
                ContentValues values = new ContentValues();
                values.put("package_name", packageName);
                values.put("activity_name", activityName);
                values.put("group_id", groupId);
                values.put("position", position++);
                db.insertWithOnConflict("kid_allowed_apps", null, values,
                        SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public long createKidGroup(String name) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.length() == 0) return -1L;
        SQLiteDatabase db = getWritableDatabase();
        Cursor cursor = db.rawQuery("SELECT COALESCE(MAX(position), -1) + 1 FROM kid_groups", null);
        int position = 0;
        try {
            if (cursor.moveToFirst()) position = cursor.getInt(0);
        } finally {
            cursor.close();
        }
        ContentValues values = new ContentValues();
        values.put("name", cleanName);
        values.put("position", position);
        return db.insert("kid_groups", null, values);
    }

    public boolean renameKidGroup(long groupId, String name) {
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.length() == 0) return false;
        ContentValues values = new ContentValues();
        values.put("name", cleanName);
        return getWritableDatabase().update("kid_groups", values, "id = ?",
                new String[]{String.valueOf(groupId)}) > 0;
    }

    public boolean deleteKidGroup(long groupId) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("kid_allowed_apps", "group_id = ?",
                    new String[]{String.valueOf(groupId)});
            int deleted = db.delete("kid_groups", "id = ?",
                    new String[]{String.valueOf(groupId)});
            db.setTransactionSuccessful();
            return deleted > 0;
        } finally {
            db.endTransaction();
        }
    }

    public boolean moveKidGroup(long groupId, int direction) {
        if (direction != -1 && direction != 1) return false;
        SQLiteDatabase db = getWritableDatabase();
        List<Long> ids = new ArrayList<>();
        Cursor cursor = db.rawQuery(
                "SELECT id FROM kid_groups ORDER BY position ASC, id ASC", null);
        try {
            while (cursor.moveToNext()) ids.add(cursor.getLong(0));
        } finally {
            cursor.close();
        }
        int index = ids.indexOf(groupId);
        int target = index + direction;
        if (index < 0 || target < 0 || target >= ids.size()) return false;
        Long current = ids.get(index);
        ids.set(index, ids.get(target));
        ids.set(target, current);
        db.beginTransaction();
        try {
            for (int i = 0; i < ids.size(); i++) {
                ContentValues values = new ContentValues();
                values.put("position", i);
                db.update("kid_groups", values, "id = ?",
                        new String[]{String.valueOf(ids.get(i))});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return true;
    }

    /** Saves or removes a daily time limit. A value <= 0 removes the limit. */
    public void setKidTimeLimit(String scopeType, String scopeId, int dailyMinutes,
                                String scheduleJson) {
        if (!isValidLimitScope(scopeType, scopeId)) return;
        SQLiteDatabase db = getWritableDatabase();
        if (dailyMinutes <= 0 && (scheduleJson == null || scheduleJson.length() == 0)) {
            db.delete("kid_time_limits", "scope_type = ? AND scope_id = ?",
                    new String[]{scopeType, scopeId});
            return;
        }
        ContentValues values = new ContentValues();
        values.put("scope_type", scopeType);
        values.put("scope_id", scopeId);
        values.put("daily_minutes", Math.max(0, dailyMinutes));
        values.put("schedule_json", scheduleJson);
        db.insertWithOnConflict("kid_time_limits", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private boolean isValidLimitScope(String type, String id) {
        return ("total".equals(type) || "group".equals(type) || "app".equals(type))
                && id != null && id.trim().length() > 0;
    }

    public KidTimeLimit getKidTimeLimit(String scopeType, String scopeId) {
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT daily_minutes, schedule_json FROM kid_time_limits WHERE scope_type = ? AND scope_id = ?",
                new String[]{scopeType, scopeId});
        try {
            if (!cursor.moveToFirst()) return null;
            return new KidTimeLimit(scopeType, scopeId, cursor.getInt(0), cursor.getString(1));
        } finally {
            cursor.close();
        }
    }

    /** Records a non-negative usage delta for a local calendar day and app package. */
    public void addKidUsage(String day, String packageName, int seconds) {
        if (day == null || packageName == null || seconds <= 0) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put("day", day);
        values.put("package_name", packageName);
        values.put("used_seconds", 0);
        db.insertWithOnConflict("kid_usage_daily", null, values, SQLiteDatabase.CONFLICT_IGNORE);
        db.execSQL("UPDATE kid_usage_daily SET used_seconds = used_seconds + ? WHERE day = ? AND package_name = ?",
                new Object[]{seconds, day, packageName});
    }

    public int getKidUsageSeconds(String day, String packageName) {
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(used_seconds), 0) FROM kid_usage_daily WHERE day = ? AND package_name = ?",
                new String[]{day, packageName});
        try {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } finally {
            cursor.close();
        }
    }

    public int getKidTotalUsageSeconds(String day) {
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(used_seconds), 0) FROM kid_usage_daily WHERE day = ?",
                new String[]{day});
        try {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } finally {
            cursor.close();
        }
    }

    /** Returns the group assigned to an approved launcher component, or -1. */
    public long getKidGroupIdForComponent(String component) {
        if (component == null) return -1L;
        int separator = component.indexOf('/');
        if (separator <= 0 || separator == component.length() - 1) return -1L;
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT group_id FROM kid_allowed_apps WHERE package_name = ? AND activity_name = ?",
                new String[]{component.substring(0, separator), component.substring(separator + 1)});
        try {
            return cursor.moveToFirst() && !cursor.isNull(0) ? cursor.getLong(0) : -1L;
        } finally {
            cursor.close();
        }
    }

    /** Sum of today's tracked package usage for all apps currently assigned to a group. */
    public int getKidGroupUsageSeconds(String day, long groupId) {
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COALESCE(SUM(u.used_seconds), 0) FROM kid_usage_daily u " +
                        "WHERE u.day = ? AND u.package_name IN " +
                        "(SELECT DISTINCT package_name FROM kid_allowed_apps WHERE group_id = ?)",
                new String[]{day, String.valueOf(groupId)});
        try {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } finally {
            cursor.close();
        }
    }

    /** Usage totals grouped by app package for an inclusive ISO date range. */
    public List<KidUsageSummary> getKidUsageByApp(String startDay, String endDay) {
        List<KidUsageSummary> rows = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT package_name, COALESCE(SUM(used_seconds), 0) AS total_seconds " +
                        "FROM kid_usage_daily WHERE day >= ? AND day <= ? " +
                        "GROUP BY package_name ORDER BY total_seconds DESC, package_name ASC",
                new String[]{startDay, endDay});
        try {
            while (cursor.moveToNext()) {
                rows.add(new KidUsageSummary(cursor.getString(0), cursor.getString(0),
                        cursor.getInt(1)));
            }
        } finally {
            cursor.close();
        }
        return rows;
    }

    /** Usage totals grouped by the current parent-assigned app group. */
    public List<KidUsageSummary> getKidUsageByGroup(String startDay, String endDay) {
        List<KidUsageSummary> rows = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT g.name, COALESCE(SUM(u.used_seconds), 0) AS total_seconds " +
                        "FROM kid_groups g " +
                        "LEFT JOIN (SELECT DISTINCT group_id, package_name FROM kid_allowed_apps " +
                        "WHERE group_id IS NOT NULL) a ON a.group_id = g.id " +
                        "LEFT JOIN (SELECT package_name, SUM(used_seconds) AS used_seconds " +
                        "FROM kid_usage_daily WHERE day >= ? AND day <= ? " +
                        "GROUP BY package_name) u ON u.package_name = a.package_name " +
                        "GROUP BY g.id, g.name ORDER BY total_seconds DESC, g.position ASC",
                new String[]{startDay, endDay});
        try {
            while (cursor.moveToNext()) {
                rows.add(new KidUsageSummary(cursor.getString(0), cursor.getString(0),
                        cursor.getInt(1)));
            }
        } finally {
            cursor.close();
        }
        return rows;
    }

    public static final class KidUsageSummary {
        public final String key;
        public final String label;
        public final int usedSeconds;

        public KidUsageSummary(String key, String label, int usedSeconds) {
            this.key = key;
            this.label = label;
            this.usedSeconds = Math.max(0, usedSeconds);
        }
    }

    public static final class KidTimeLimit {
        public final String scopeType;
        public final String scopeId;
        public final int dailyMinutes;
        public final String scheduleJson;

        public KidTimeLimit(String scopeType, String scopeId, int dailyMinutes, String scheduleJson) {
            this.scopeType = scopeType;
            this.scopeId = scopeId;
            this.dailyMinutes = dailyMinutes;
            this.scheduleJson = scheduleJson;
        }
    }

    /** Returns only contacts explicitly approved by the parent. Numbers are stored locally. */
    public List<KidContact> getKidAllowedContacts() {
        return getKidContactsByRule("allow");
    }

    /** Returns contacts explicitly blocked by the parent for blocklist mode. */
    public List<KidContact> getKidBlockedContacts() {
        return getKidContactsByRule("block");
    }

    private List<KidContact> getKidContactsByRule(String ruleType) {
        List<KidContact> contacts = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT phone_number, display_name FROM kid_contact_rules " +
                        "WHERE rule_type = ? ORDER BY display_name COLLATE NOCASE ASC",
                new String[]{ruleType});
        try {
            while (cursor.moveToNext()) {
                contacts.add(new KidContact(cursor.getString(0), cursor.getString(1)));
            }
        } finally {
            cursor.close();
        }
        return contacts;
    }

    /** Adds or updates a parent-approved contact. */
    public boolean saveKidAllowedContact(String displayName, String phoneNumber) {
        return saveKidContactRule("allow", displayName, phoneNumber);
    }

    /** Adds or updates a parent-blocked contact. */
    public boolean saveKidBlockedContact(String displayName, String phoneNumber) {
        return saveKidContactRule("block", displayName, phoneNumber);
    }

    public boolean saveKidContactRule(String ruleType, String displayName, String phoneNumber) {
        if (!"allow".equals(ruleType) && !"block".equals(ruleType)) return false;
        String name = displayName == null ? "" : displayName.trim();
        String number = phoneNumber == null ? "" : phoneNumber.trim();
        if (!KidsCommunicationPolicy.isValidNumber(number) || number.length() > 64) return false;
        if (name.length() == 0) name = number;
        if (name.length() > 80) name = name.substring(0, 80);
        ContentValues values = new ContentValues();
        values.put("phone_number", number);
        values.put("display_name", name);
        values.put("rule_type", ruleType);
        getWritableDatabase().insertWithOnConflict("kid_contact_rules", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
        return true;
    }

    public boolean deleteKidAllowedContact(String phoneNumber) {
        if (phoneNumber == null) return false;
        return getWritableDatabase().delete("kid_contact_rules",
                "phone_number = ? AND rule_type = 'allow'",
                new String[]{phoneNumber}) > 0;
    }

    public boolean deleteKidBlockedContact(String phoneNumber) {
        if (phoneNumber == null) return false;
        return getWritableDatabase().delete("kid_contact_rules",
                "phone_number = ? AND rule_type = 'block'",
                new String[]{phoneNumber}) > 0;
    }

    public static final class KidContact {
        public final String phoneNumber;
        public final String displayName;

        public KidContact(String phoneNumber, String displayName) {
            this.phoneNumber = phoneNumber;
            this.displayName = displayName;
        }
    }

    /** Local settings for calls/SMS; no network or external sharing is involved. */
    public String getKidCommSetting(String key, String defaultValue) {
        if (key == null) return defaultValue;
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT value FROM kid_comm_settings WHERE key = ?", new String[]{key});
        try {
            return cursor.moveToFirst() ? cursor.getString(0) : defaultValue;
        } finally {
            cursor.close();
        }
    }

    public void setKidCommSetting(String key, String value) {
        if (key == null) return;
        ContentValues values = new ContentValues();
        values.put("key", key);
        values.put("value", value == null ? "" : value);
        getWritableDatabase().insertWithOnConflict("kid_comm_settings", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public boolean isKidCommEnabled(String key, boolean defaultValue) {
        return "1".equals(getKidCommSetting(key, defaultValue ? "1" : "0"));
    }

    public void setKidCommEnabled(String key, boolean enabled) {
        setKidCommSetting(key, enabled ? "1" : "0");
    }

    public int getKidContactMode() {
        try {
            return KidsCommunicationPolicy.normalizeMode(
                    Integer.parseInt(getKidCommSetting(COMM_CONTACT_MODE, "0")));
        } catch (NumberFormatException ignored) {
            return KidsCommunicationPolicy.MODE_ALLOWLIST;
        }
    }

    public void setKidContactMode(int mode) {
        setKidCommSetting(COMM_CONTACT_MODE,
                String.valueOf(KidsCommunicationPolicy.normalizeMode(mode)));
    }

    public void logKidPhoneEvent(String eventType, String phoneNumber, long eventTime,
                                 String direction) {
        if (eventType == null || phoneNumber == null) return;
        ContentValues values = new ContentValues();
        values.put("event_type", eventType);
        values.put("phone_number", phoneNumber);
        values.put("event_time", eventTime);
        values.put("direction", direction);
        getWritableDatabase().insert("kid_phone_log", null, values);
    }

    public boolean saveKidSmsMessage(String contactNumber, String direction, String body,
                                     long timestamp) {
        if (contactNumber == null || contactNumber.trim().length() == 0
                || body == null || body.length() == 0) {
            return false;
        }
        if (!"in".equals(direction) && !"out".equals(direction)) return false;
        ContentValues values = new ContentValues();
        values.put("contact_number", contactNumber);
        values.put("direction", direction);
        values.put("body", body);
        values.put("timestamp", timestamp);
        values.put("read", "in".equals(direction) ? 0 : 1);
        return getWritableDatabase().insert("kid_sms_messages", null, values) > 0;
    }

    public List<KidSmsMessage> getKidSmsMessages(String contactNumber) {
        List<KidSmsMessage> messages = new ArrayList<>();
        if (contactNumber == null) return messages;
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id, contact_number, direction, body, timestamp FROM kid_sms_messages " +
                        "WHERE contact_number = ? ORDER BY timestamp ASC, id ASC",
                new String[]{contactNumber});
        try {
            while (cursor.moveToNext()) {
                messages.add(new KidSmsMessage(cursor.getLong(0), cursor.getString(1),
                        cursor.getString(2), cursor.getString(3), cursor.getLong(4)));
            }
        } finally {
            cursor.close();
        }
        return messages;
    }

    public static final class KidSmsMessage {
        public final long id;
        public final String contactNumber;
        public final String direction;
        public final String body;
        public final long timestamp;

        public KidSmsMessage(long id, String contactNumber, String direction, String body,
                             long timestamp) {
            this.id = id;
            this.contactNumber = contactNumber;
            this.direction = direction;
            this.body = body;
            this.timestamp = timestamp;
        }
    }

    private void createKidCommunicationTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_comm_settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_phone_log (id INTEGER PRIMARY KEY AUTOINCREMENT, event_type TEXT NOT NULL, phone_number TEXT NOT NULL, event_time INTEGER NOT NULL, direction TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_contact_rules (phone_number TEXT PRIMARY KEY, display_name TEXT, rule_type TEXT NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_sms_messages (id INTEGER PRIMARY KEY AUTOINCREMENT, contact_number TEXT NOT NULL, direction TEXT NOT NULL, body TEXT NOT NULL, timestamp INTEGER NOT NULL, read INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kid_sms_contact_time ON kid_sms_messages(contact_number, timestamp)");
    }

    // ---- Parent-only quarantine for blocked default-SMS-role messages (schema v5) ----

    public static final String QUARANTINE_TYPE_SMS = "sms";
    public static final String QUARANTINE_TYPE_MMS = "mms";
    public static final String QUARANTINE_STATE_NONE = "none";
    public static final String QUARANTINE_STATE_DOWNLOADING = "downloading";
    public static final String QUARANTINE_STATE_DOWNLOADED = "downloaded";
    public static final String QUARANTINE_STATE_FAILED = "failed";
    public static final String QUARANTINE_STATE_EXPIRED = "expired";

    private void createKidSmsQuarantineTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_sms_quarantine ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "message_type TEXT NOT NULL, "
                + "sender TEXT NOT NULL, "
                + "body TEXT NOT NULL DEFAULT '', "
                + "subject TEXT NOT NULL DEFAULT '', "
                + "timestamp INTEGER NOT NULL, "
                + "reason TEXT NOT NULL, "
                + "content_location TEXT NOT NULL DEFAULT '', "
                + "transaction_id TEXT NOT NULL DEFAULT '', "
                + "size_bytes INTEGER NOT NULL DEFAULT 0, "
                + "expiry_ms INTEGER NOT NULL DEFAULT 0, "
                + "subscription_id INTEGER NOT NULL DEFAULT -1, "
                + "download_started_ms INTEGER NOT NULL DEFAULT 0, "
                + "download_state TEXT NOT NULL DEFAULT 'none', "
                + "download_error TEXT NOT NULL DEFAULT '', "
                + "local_path TEXT NOT NULL DEFAULT '', "
                + "summary TEXT NOT NULL DEFAULT '', "
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kid_sms_quarantine_time ON kid_sms_quarantine(timestamp DESC)");
    }

    /**
     * Stage 2 additive migration (v5 -> v6): per-application remote policy
     * (internet_allowed, time_mode, daily_minutes) and remote settings
     * (online_access_enabled, sync_interval_minutes). Existing tables and layout
     * are untouched; an absent policy row means not_configured / no internet.
     */
    private void createKidRemotePolicyTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_app_policy ("
                + "package_name TEXT NOT NULL, "
                + "activity_name TEXT NOT NULL, "
                + "internet_allowed INTEGER NOT NULL DEFAULT 0, "
                + "time_mode TEXT NOT NULL DEFAULT 'not_configured', "
                + "daily_minutes INTEGER NOT NULL DEFAULT 0, "
                + "updated_at INTEGER NOT NULL DEFAULT 0, "
                + "PRIMARY KEY(package_name, activity_name))");
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_remote_settings ("
                + "key TEXT PRIMARY KEY, "
                + "value TEXT NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kid_app_policy_mode ON kid_app_policy(time_mode)");
    }

    /** Per-application remote policy; missing row means not_configured and no internet. */
    public static final class KidAppPolicy {
        public final String packageName;
        public final String activityName;
        public final boolean internetAllowed;
        public final String timeMode;
        public final int dailyMinutes;

        public KidAppPolicy(String packageName, String activityName,
                            boolean internetAllowed, String timeMode, int dailyMinutes) {
            this.packageName = packageName;
            this.activityName = activityName;
            this.internetAllowed = internetAllowed;
            this.timeMode = KidsRemotePolicy.normalizeTimeMode(timeMode);
            this.dailyMinutes = Math.max(0, dailyMinutes);
        }
    }

    public KidAppPolicy getKidAppPolicy(String packageName, String activityName) {
        if (packageName == null || activityName == null) {
            return new KidAppPolicy(packageName, activityName, false,
                    KidsRemotePolicy.TIME_MODE_NOT_CONFIGURED, 0);
        }
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT internet_allowed, time_mode, daily_minutes FROM kid_app_policy "
                        + "WHERE package_name = ? AND activity_name = ?",
                new String[]{packageName, activityName});
        try {
            if (cursor.moveToFirst()) {
                return new KidAppPolicy(packageName, activityName,
                        cursor.getInt(0) != 0, cursor.getString(1), cursor.getInt(2));
            }
        } finally {
            cursor.close();
        }
        return new KidAppPolicy(packageName, activityName, false,
                KidsRemotePolicy.TIME_MODE_NOT_CONFIGURED, 0);
    }

    public void setKidAppPolicy(String packageName, String activityName,
                                boolean internetAllowed, String timeMode, int dailyMinutes) {
        if (packageName == null || activityName == null) return;
        String mode = KidsRemotePolicy.normalizeTimeMode(timeMode);
        ContentValues values = new ContentValues();
        values.put("package_name", packageName);
        values.put("activity_name", activityName);
        values.put("internet_allowed", internetAllowed ? 1 : 0);
        values.put("time_mode", mode);
        values.put("daily_minutes", Math.max(0, dailyMinutes));
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("kid_app_policy", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Approved components of a group with configured time (not_configured apps are hidden). */
    public List<String> getKidVisibleAppComponentsForGroup(long groupId) {
        List<String> components = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT a.package_name, a.activity_name FROM kid_allowed_apps a "
                        + "LEFT JOIN kid_app_policy p ON p.package_name = a.package_name "
                        + "AND p.activity_name = a.activity_name "
                        + "WHERE a.group_id = ? AND COALESCE(p.time_mode, ?) != ? "
                        + "ORDER BY a.position ASC",
                new String[]{String.valueOf(groupId),
                        KidsRemotePolicy.TIME_MODE_NOT_CONFIGURED,
                        KidsRemotePolicy.TIME_MODE_NOT_CONFIGURED});
        try {
            while (cursor.moveToNext()) {
                components.add(cursor.getString(0) + "/" + cursor.getString(1));
            }
        } finally {
            cursor.close();
        }
        return components;
    }

    /**
     * Packages with approved applications whose per-application policy allows the
     * internet. Callers must also check {@link #isKidOnlineAccessEnabled()}: with the
     * global online switch off (the default) nothing gets network access.
     */
    public List<String> getKidOnlineAllowedPackages() {
        List<String> packages = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT DISTINCT p.package_name FROM kid_app_policy p "
                        + "JOIN kid_allowed_apps a ON a.package_name = p.package_name "
                        + "AND a.activity_name = p.activity_name "
                        + "WHERE p.internet_allowed = 1 AND p.time_mode != ? "
                        + "ORDER BY p.package_name ASC",
                new String[]{KidsRemotePolicy.TIME_MODE_NOT_CONFIGURED});
        try {
            while (cursor.moveToNext()) packages.add(cursor.getString(0));
        } finally {
            cursor.close();
        }
        return packages;
    }

    /** Distinct packages of approved applications (Device Owner Lock Task allowlist). */
    public List<String> getKidApprovedPackageNames() {
        List<String> packages = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT DISTINCT package_name FROM kid_allowed_apps ORDER BY package_name ASC", null);
        try {
            while (cursor.moveToNext()) {
                String packageName = cursor.getString(0);
                if (packageName != null && packageName.length() > 0) packages.add(packageName);
            }
        } finally {
            cursor.close();
        }
        return packages;
    }

    private String getKidRemoteSetting(String key, String defaultValue) {
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT value FROM kid_remote_settings WHERE key = ?", new String[]{key});
        try {
            if (cursor.moveToFirst()) {
                String value = cursor.getString(0);
                if (value != null) return value;
            }
        } finally {
            cursor.close();
        }
        return defaultValue;
    }

    private void setKidRemoteSetting(String key, String value) {
        ContentValues values = new ContentValues();
        values.put("key", key);
        values.put("value", value == null ? "" : value);
        getWritableDatabase().insertWithOnConflict("kid_remote_settings", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Global online access is disabled by default (stage 2). */
    public boolean isKidOnlineAccessEnabled() {
        return "1".equals(getKidRemoteSetting("online_access_enabled", "0"));
    }

    public void setKidOnlineAccessEnabled(boolean enabled) {
        setKidRemoteSetting("online_access_enabled", enabled ? "1" : "0");
    }

    /** Sync interval preset in minutes: 15/30/60/120/240, default 15. */
    public int getKidSyncIntervalMinutes() {
        String stored = getKidRemoteSetting("sync_interval_minutes",
                String.valueOf(KidsRemotePolicy.DEFAULT_SYNC_INTERVAL_MINUTES));
        try {
            return KidsRemotePolicy.normalizeSyncIntervalMinutes(Integer.parseInt(stored));
        } catch (NumberFormatException ignored) {
            return KidsRemotePolicy.DEFAULT_SYNC_INTERVAL_MINUTES;
        }
    }

    public void setKidSyncIntervalMinutes(int minutes) {
        setKidRemoteSetting("sync_interval_minutes",
                String.valueOf(KidsRemotePolicy.normalizeSyncIntervalMinutes(minutes)));
    }

    // ---- Remote sync state (stage 8) ----

    /** Base URL of kids-api; stored value overrides the default for tests. */
    public String getKidApiBaseUrl() {
        String stored = getKidRemoteSetting("api_base_url", "");
        return stored == null || stored.trim().isEmpty()
                ? KidsSyncPolicy.API_BASE_URL : stored.trim();
    }

    public String getKidDeviceId() {
        return getKidRemoteSetting("device_id", "");
    }

    public void setKidDeviceId(String value) {
        setKidRemoteSetting("device_id", value == null ? "" : value);
    }

    /** Token is stored encrypted by Android Keystore (see {@link KidsTokenCrypto}). */
    public String getKidDeviceTokenEnc() {
        return getKidRemoteSetting("device_token", "");
    }

    public void setKidDeviceTokenEnc(String value) {
        setKidRemoteSetting("device_token", value == null ? "" : value);
    }

    public int getKidPolicyVersion() {
        try {
            return Integer.parseInt(getKidRemoteSetting("policy_version", "0"));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    public void setKidPolicyVersion(int version) {
        setKidRemoteSetting("policy_version", String.valueOf(Math.max(0, version)));
    }

    public long getKidLastSyncAt() {
        try {
            return Long.parseLong(getKidRemoteSetting("last_sync_at", "0"));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    public void setKidLastSyncAt(long millis) {
        setKidRemoteSetting("last_sync_at", String.valueOf(Math.max(0L, millis)));
    }

    public String getKidLastSyncError() {
        return getKidRemoteSetting("last_sync_error", "");
    }

    public void setKidLastSyncError(String message) {
        setKidRemoteSetting("last_sync_error", message == null ? "" : message);
    }

    public void clearKidSyncIdentity() {
        setKidRemoteSetting("device_id", "");
        setKidRemoteSetting("device_token", "");
        setKidRemoteSetting("policy_version", "0");
        setKidRemoteSetting("last_sync_at", "0");
        setKidRemoteSetting("last_sync_error", "");
    }

    public static final class KidSyncTimeRequest {
        public final long id;
        public final String clientUuid;
        public final String day;
        public final String scopeType;
        public final String scopeId;
        public final int minutes;

        public KidSyncTimeRequest(long id, String clientUuid, String day,
                                  String scopeType, String scopeId, int minutes) {
            this.id = id;
            this.clientUuid = clientUuid;
            this.day = day;
            this.scopeType = scopeType;
            this.scopeId = scopeId;
            this.minutes = minutes;
        }
    }

    /**
     * Pending local extra-time requests with a stable client_uuid (assigned on first use),
     * ready for the kids-api sync payload.
     */
    public List<KidSyncTimeRequest> getKidPendingSyncTimeRequests() {
        SQLiteDatabase db = getWritableDatabase();
        List<Long> missing = new ArrayList<>();
        Cursor cursor = db.rawQuery(
                "SELECT id FROM kid_time_requests WHERE status = 'pending' "
                        + "AND (client_uuid IS NULL OR client_uuid = '')", null);
        try {
            while (cursor.moveToNext()) missing.add(cursor.getLong(0));
        } finally {
            cursor.close();
        }
        for (long requestId : missing) {
            ContentValues values = new ContentValues();
            values.put("client_uuid", KidsSyncPolicy.newClientUuid());
            db.update("kid_time_requests", values, "id = ?",
                    new String[]{String.valueOf(requestId)});
        }
        List<KidSyncTimeRequest> result = new ArrayList<>();
        Cursor rows = db.rawQuery(
                "SELECT id, client_uuid, day, scope_type, scope_id, requested_minutes "
                        + "FROM kid_time_requests WHERE status = 'pending' "
                        + "ORDER BY created_at ASC LIMIT 100", null);
        try {
            while (rows.moveToNext()) {
                result.add(new KidSyncTimeRequest(rows.getLong(0), rows.getString(1),
                        rows.getString(2), rows.getString(3), rows.getString(4),
                        rows.getInt(5)));
            }
        } finally {
            rows.close();
        }
        return result;
    }

    public boolean hasKidRecentPendingTimeRequests(long windowMs) {
        long since = System.currentTimeMillis() - Math.max(0L, windowMs);
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT 1 FROM kid_time_requests "
                        + "WHERE status = 'pending' AND created_at >= ? LIMIT 1",
                new String[]{String.valueOf(since)});
        try {
            return cursor.moveToFirst();
        } finally {
            cursor.close();
        }
    }

    /** Applies a server decision to a pending local request (idempotent by client_uuid). */
    public boolean applyKidRemoteTimeDecision(String clientUuid, String serverStatus,
                                              int grantedMinutes) {
        if (clientUuid == null || !KidsSyncPolicy.isValidClientUuid(clientUuid)) return false;
        String localStatus = KidsSyncPolicy.localStatusForDecision(serverStatus);
        if (localStatus == null) return false;
        boolean approve = KidsSyncPolicy.LOCAL_STATUS_APPROVED.equals(localStatus);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Cursor cursor = db.rawQuery(
                    "SELECT id, day, scope_type, scope_id, requested_minutes "
                            + "FROM kid_time_requests "
                            + "WHERE client_uuid = ? AND status = 'pending' LIMIT 1",
                    new String[]{clientUuid});
            long requestId;
            String day, scopeType, scopeId;
            int requested;
            try {
                if (!cursor.moveToFirst()) return false;
                requestId = cursor.getLong(0);
                day = cursor.getString(1);
                scopeType = cursor.getString(2);
                scopeId = cursor.getString(3);
                requested = cursor.getInt(4);
            } finally {
                cursor.close();
            }
            long now = System.currentTimeMillis();
            ContentValues decision = new ContentValues();
            decision.put("status", localStatus);
            decision.put("resolved_at", now);
            if (db.update("kid_time_requests", decision, "id = ? AND status = 'pending'",
                    new String[]{String.valueOf(requestId)}) != 1) {
                return false;
            }
            if (approve) {
                int minutes = KidsSyncPolicy.effectiveGrantedMinutes(grantedMinutes, requested);
                ContentValues grant = new ContentValues();
                grant.put("request_id", requestId);
                grant.put("day", day);
                grant.put("scope_type", scopeType);
                grant.put("scope_id", scopeId);
                grant.put("extra_minutes", minutes);
                grant.put("created_at", now);
                db.insertWithOnConflict("kid_time_grants", null, grant,
                        SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    public static final class KidRemoteAppPolicy {
        public final String packageName;
        public final String activityName;
        public final boolean approved;
        public final boolean internetAllowed;
        public final String timeMode;
        public final int dailyMinutes;

        public KidRemoteAppPolicy(String packageName, String activityName, boolean approved,
                                  boolean internetAllowed, String timeMode, int dailyMinutes) {
            this.packageName = packageName == null ? "" : packageName;
            this.activityName = activityName == null ? "" : activityName;
            this.approved = approved;
            this.internetAllowed = internetAllowed;
            this.timeMode = KidsRemotePolicy.normalizeTimeMode(timeMode);
            this.dailyMinutes = Math.max(0, Math.min(10080, dailyMinutes));
        }
    }

    /**
     * Transactionally applies the server policy (stage 8): global online switch, sync interval,
     * approved applications and per-app time modes. Launcher layout, PIN, contacts, SMS and
     * usage history are never touched.
     */
    public void applyKidRemotePolicy(boolean onlineAccessEnabled, int syncIntervalMinutes,
                                     List<KidRemoteAppPolicy> apps) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            setKidOnlineAccessEnabled(onlineAccessEnabled);
            setKidSyncIntervalMinutes(syncIntervalMinutes);
            if (apps != null) {
                List<Long> groupIds = getKidGroupIds();
                Long defaultGroupId = groupIds.isEmpty() ? null : groupIds.get(0);
                for (KidRemoteAppPolicy app : apps) {
                    if (app == null) continue;
                    String pkg = app.packageName.trim();
                    String act = app.activityName.trim();
                    if (pkg.length() == 0) continue;
                    if (!app.approved) {
                        db.delete("kid_allowed_apps",
                                "package_name = ? AND activity_name = ?", new String[]{pkg, act});
                        db.delete("kid_app_policy",
                                "package_name = ? AND activity_name = ?", new String[]{pkg, act});
                        continue;
                    }
                    Cursor exists = db.rawQuery(
                            "SELECT 1 FROM kid_allowed_apps "
                                    + "WHERE package_name = ? AND activity_name = ? LIMIT 1",
                            new String[]{pkg, act});
                    boolean present;
                    try {
                        present = exists.moveToFirst();
                    } finally {
                        exists.close();
                    }
                    if (!present && act.length() > 0 && defaultGroupId != null) {
                        ContentValues allowed = new ContentValues();
                        allowed.put("package_name", pkg);
                        allowed.put("activity_name", act);
                        allowed.put("group_id", defaultGroupId);
                        allowed.put("position", 1000);
                        db.insertWithOnConflict("kid_allowed_apps", null, allowed,
                                SQLiteDatabase.CONFLICT_IGNORE);
                    }
                    ContentValues policy = new ContentValues();
                    policy.put("package_name", pkg);
                    policy.put("activity_name", act);
                    policy.put("internet_allowed", app.internetAllowed ? 1 : 0);
                    policy.put("time_mode", app.timeMode);
                    policy.put("daily_minutes", app.dailyMinutes);
                    policy.put("updated_at", System.currentTimeMillis());
                    db.insertWithOnConflict("kid_app_policy", null, policy,
                            SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public static final class KidQuarantineEntry {
        public final long id;
        public final String messageType;
        public final String sender;
        public final String body;
        public final String subject;
        public final long timestamp;
        public final String reason;
        public final String contentLocation;
        public final String transactionId;
        public final long sizeBytes;
        public final long expiryMs;
        public final int subscriptionId;
        public final long downloadStartedMs;
        public final String downloadState;
        public final String downloadError;
        public final String localPath;
        public final String summary;
        public final long createdAt;

        public KidQuarantineEntry(long id, String messageType, String sender, String body,
                                  String subject, long timestamp, String reason,
                                  String contentLocation, String transactionId, long sizeBytes,
                                  long expiryMs, int subscriptionId, long downloadStartedMs,
                                  String downloadState, String downloadError,
                                  String localPath, String summary, long createdAt) {
            this.id = id;
            this.messageType = messageType;
            this.sender = sender;
            this.body = body;
            this.subject = subject;
            this.timestamp = timestamp;
            this.reason = reason;
            this.contentLocation = contentLocation;
            this.transactionId = transactionId;
            this.sizeBytes = sizeBytes;
            this.expiryMs = expiryMs;
            this.subscriptionId = subscriptionId;
            this.downloadStartedMs = downloadStartedMs;
            this.downloadState = downloadState;
            this.downloadError = downloadError;
            this.localPath = localPath;
            this.summary = summary;
            this.createdAt = createdAt;
        }
    }

    public long insertKidSmsQuarantineSms(String sender, String body, long timestamp,
                                          String reason) {
        if (sender == null) sender = "";
        if (body == null || body.length() == 0) return -1L;
        ContentValues values = new ContentValues();
        values.put("message_type", QUARANTINE_TYPE_SMS);
        values.put("sender", limit(sender, 64));
        values.put("body", body);
        values.put("subject", "");
        values.put("timestamp", timestamp > 0 ? timestamp : System.currentTimeMillis());
        values.put("reason", reason == null ? "" : reason);
        values.put("content_location", "");
        values.put("transaction_id", "");
        values.put("size_bytes", (long) body.getBytes(
                java.nio.charset.Charset.forName("UTF-8")).length);
        values.put("expiry_ms", 0L);
        values.put("download_state", QUARANTINE_STATE_NONE);
        values.put("download_error", "");
        values.put("local_path", "");
        values.put("summary", "");
        values.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("kid_sms_quarantine", null, values);
    }

    public long insertKidMmsQuarantine(String sender, String subject, long timestamp,
                                       String reason, String contentLocation,
                                       String transactionId, long sizeBytes, long expiryMs,
                                       int subscriptionId) {
        ContentValues values = new ContentValues();
        values.put("message_type", QUARANTINE_TYPE_MMS);
        values.put("sender", limit(sender == null ? "" : sender, 64));
        values.put("body", "");
        values.put("subject", limit(subject == null ? "" : subject, 500));
        values.put("timestamp", timestamp > 0 ? timestamp : System.currentTimeMillis());
        values.put("reason", reason == null ? "" : reason);
        values.put("content_location",
                limit(contentLocation == null ? "" : contentLocation, 4096));
        values.put("transaction_id", limit(transactionId == null ? "" : transactionId, 128));
        values.put("size_bytes", Math.max(0L, sizeBytes));
        values.put("expiry_ms", Math.max(0L, expiryMs));
        values.put("subscription_id", subscriptionId);
        values.put("download_started_ms", 0L);
        values.put("download_state", QUARANTINE_STATE_NONE);
        values.put("download_error", "");
        values.put("local_path", "");
        values.put("summary", "");
        values.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("kid_sms_quarantine", null, values);
    }

    public List<KidQuarantineEntry> getKidQuarantineEntries() {
        List<KidQuarantineEntry> result = new ArrayList<>();
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id, message_type, sender, body, subject, timestamp, reason, "
                        + "content_location, transaction_id, size_bytes, expiry_ms, "
                        + "subscription_id, download_started_ms, download_state, download_error, "
                        + "local_path, summary, created_at "
                        + "FROM kid_sms_quarantine ORDER BY timestamp DESC, id DESC", null);
        try {
            while (cursor.moveToNext()) result.add(readKidQuarantineEntry(cursor));
        } finally {
            cursor.close();
        }
        return result;
    }

    public KidQuarantineEntry getKidQuarantineEntry(long id) {
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT id, message_type, sender, body, subject, timestamp, reason, "
                        + "content_location, transaction_id, size_bytes, expiry_ms, "
                        + "subscription_id, download_started_ms, download_state, download_error, "
                        + "local_path, summary, created_at "
                        + "FROM kid_sms_quarantine WHERE id = ?", new String[]{String.valueOf(id)});
        try {
            return cursor.moveToFirst() ? readKidQuarantineEntry(cursor) : null;
        } finally {
            cursor.close();
        }
    }

    public int countKidQuarantineEntries() {
        Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM kid_sms_quarantine", null);
        try {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        } finally {
            cursor.close();
        }
    }

    public boolean updateKidQuarantineDownload(long id, String state, String error,
                                               String localPath, String summary) {
        if (state == null) return false;
        ContentValues values = new ContentValues();
        values.put("download_state", state);
        values.put("download_error", error == null ? "" : limit(error, 500));
        values.put("download_started_ms",
                QUARANTINE_STATE_DOWNLOADING.equals(state) ? System.currentTimeMillis() : 0L);
        if (localPath != null) values.put("local_path", limit(localPath, 1024));
        if (summary != null) values.put("summary", limit(summary, 2000));
        return getWritableDatabase().update("kid_sms_quarantine", values, "id = ?",
                new String[]{String.valueOf(id)}) > 0;
    }

    public boolean deleteKidQuarantineEntry(long id) {
        return getWritableDatabase().delete("kid_sms_quarantine", "id = ?",
                new String[]{String.valueOf(id)}) > 0;
    }

    private static KidQuarantineEntry readKidQuarantineEntry(Cursor cursor) {
        return new KidQuarantineEntry(cursor.getLong(0), cursor.getString(1),
                cursor.getString(2), cursor.getString(3), cursor.getString(4),
                cursor.getLong(5), cursor.getString(6), cursor.getString(7),
                cursor.getString(8), cursor.getLong(9), cursor.getLong(10),
                cursor.getInt(11), cursor.getLong(12), cursor.getString(13),
                cursor.getString(14), cursor.getString(15), cursor.getString(16),
                cursor.getLong(17));
    }

    private static String limit(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }


    public boolean createKidTimeRequest(String day, String scopeType, String scopeId, int minutes) {
        if (day == null || !isValidLimitScope(scopeType, scopeId) || minutes < 5 || minutes > 120) return false;
        SQLiteDatabase db = getWritableDatabase();
        Cursor existing = db.rawQuery("SELECT id FROM kid_time_requests WHERE day = ? AND scope_type = ? AND scope_id = ? AND status = 'pending' LIMIT 1", new String[]{day, scopeType, scopeId});
        try { if (existing.moveToFirst()) return false; } finally { existing.close(); }
        ContentValues values = new ContentValues();
        values.put("day", day); values.put("scope_type", scopeType); values.put("scope_id", scopeId);
        values.put("requested_minutes", minutes); values.put("status", "pending"); values.put("created_at", System.currentTimeMillis());
        return db.insert("kid_time_requests", null, values) > 0;
    }

    public List<KidTimeRequest> getPendingKidTimeRequests() {
        List<KidTimeRequest> result = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT id, day, scope_type, scope_id, requested_minutes, created_at FROM kid_time_requests WHERE status = 'pending' ORDER BY created_at ASC", null);
        try { while (c.moveToNext()) result.add(new KidTimeRequest(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getLong(5))); }
        finally { c.close(); }
        return result;
    }

    public boolean resolveKidTimeRequest(long requestId, boolean approve) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Cursor c = db.rawQuery("SELECT day, scope_type, scope_id, requested_minutes FROM kid_time_requests WHERE id = ? AND status = 'pending'", new String[]{String.valueOf(requestId)});
            String day, type, id; int minutes;
            try { if (!c.moveToFirst()) return false; day=c.getString(0); type=c.getString(1); id=c.getString(2); minutes=c.getInt(3); }
            finally { c.close(); }
            ContentValues decision = new ContentValues();
            decision.put("status", approve ? "approved" : "denied"); decision.put("resolved_at", System.currentTimeMillis());
            if (db.update("kid_time_requests", decision, "id = ? AND status = 'pending'", new String[]{String.valueOf(requestId)}) != 1) return false;
            if (approve) {
                ContentValues grant = new ContentValues();
                grant.put("request_id", requestId); grant.put("day", day); grant.put("scope_type", type);
                grant.put("scope_id", id); grant.put("extra_minutes", minutes); grant.put("created_at", System.currentTimeMillis());
                db.insert("kid_time_grants", null, grant);
            }
            db.setTransactionSuccessful(); return true;
        } finally { db.endTransaction(); }
    }

    public int getKidApprovedExtraMinutes(String day, String scopeType, String scopeId) {
        Cursor c = getReadableDatabase().rawQuery("SELECT COALESCE(SUM(extra_minutes), 0) FROM kid_time_grants WHERE day = ? AND scope_type = ? AND scope_id = ?", new String[]{day, scopeType, scopeId});
        try { return c.moveToFirst() ? c.getInt(0) : 0; } finally { c.close(); }
    }

    public static final class KidTimeRequest {
        public final long id; public final String day, scopeType, scopeId; public final int requestedMinutes; public final long createdAt;
        public KidTimeRequest(long id, String day, String scopeType, String scopeId, int requestedMinutes, long createdAt) {
            this.id=id; this.day=day; this.scopeType=scopeType; this.scopeId=scopeId; this.requestedMinutes=requestedMinutes; this.createdAt=createdAt;
        }
    }

    private void createKidTimeRequestTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_time_requests (id INTEGER PRIMARY KEY AUTOINCREMENT, day TEXT NOT NULL, scope_type TEXT NOT NULL, scope_id TEXT NOT NULL, requested_minutes INTEGER NOT NULL, status TEXT NOT NULL DEFAULT 'pending', created_at INTEGER NOT NULL, resolved_at INTEGER, client_uuid TEXT)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kid_time_requests_pending ON kid_time_requests(status, created_at)");
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_time_grants (id INTEGER PRIMARY KEY AUTOINCREMENT, request_id INTEGER NOT NULL UNIQUE, day TEXT NOT NULL, scope_type TEXT NOT NULL, scope_id TEXT NOT NULL, extra_minutes INTEGER NOT NULL, created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_kid_time_grants_scope_day ON kid_time_grants(day, scope_type, scope_id)");
    }

    private void createKidsHomeTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_groups (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, position INTEGER NOT NULL DEFAULT 0, icon TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_allowed_apps (package_name TEXT NOT NULL, activity_name TEXT NOT NULL, group_id INTEGER, position INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(package_name, activity_name), FOREIGN KEY(group_id) REFERENCES kid_groups(id) ON DELETE SET NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_time_limits (id INTEGER PRIMARY KEY AUTOINCREMENT, scope_type TEXT NOT NULL, scope_id TEXT NOT NULL, daily_minutes INTEGER NOT NULL, schedule_json TEXT, UNIQUE(scope_type, scope_id))");
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_usage_daily (day TEXT NOT NULL, package_name TEXT NOT NULL, used_seconds INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(day, package_name))");
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_phone_log (id INTEGER PRIMARY KEY AUTOINCREMENT, event_type TEXT NOT NULL, phone_number TEXT NOT NULL, event_time INTEGER NOT NULL, direction TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS kid_contact_rules (phone_number TEXT PRIMARY KEY, display_name TEXT, rule_type TEXT NOT NULL)");
    }

    public void createItem(Item item, int page, Definitions.ItemPosition itemPosition) {
        Log.i(this.getClass().getName(), String.format("createItem: %s (ID: %d)", item.getLabel(), item.getId()));
        ContentValues itemValues = new ContentValues();
        itemValues.put(COLUMN_TIME, item.getId());
        itemValues.put(COLUMN_TYPE, item.getType().toString());
        itemValues.put(COLUMN_LABEL, item.getLabel());
        itemValues.put(COLUMN_X_POS, item.getX());
        itemValues.put(COLUMN_Y_POS, item.getY());

        String concat = "";
        switch (item.getType()) {
            case APP:
            case SHORTCUT:
                Tool.saveIcon(_context, Tool.drawableToBitmap(item.getIcon()), Integer.toString(item.getId()));
                itemValues.put(COLUMN_DATA, Tool.getIntentAsString(item.getIntent()));
                break;
            case GROUP:
                for (Item tmp : item.getItems()) {
                    if (tmp != null) {
                        concat += tmp.getId() + Definitions.DELIMITER;
                    }
                }
                itemValues.put(COLUMN_DATA, concat);
                break;
            case ACTION:
                itemValues.put(COLUMN_DATA, item.getActionValue());
                break;
            case WIDGET:
                concat = item.getWidgetValue()
                        + Definitions.DELIMITER
                        + item.getSpanX()
                        + Definitions.DELIMITER
                        + item.getSpanY();
                itemValues.put(COLUMN_DATA, concat);
                break;
        }
        itemValues.put(COLUMN_PAGE, page);
        itemValues.put(COLUMN_DESKTOP, itemPosition.ordinal());

        // item will always be visible when first added
        itemValues.put(COLUMN_STATE, 1);
        _db.insert(TABLE_HOME, null, itemValues);
    }

    public void saveItem(Item item) {
        updateItem(item);
    }

    public void saveItem(Item item, Definitions.ItemState state) {
        updateItem(item, state);
    }

    public void saveItem(Item item, int page, Definitions.ItemPosition itemPosition) {
        String SQL_QUERY_SPECIFIC = SQL_QUERY + TABLE_HOME + " WHERE " + COLUMN_TIME + " = " + item.getId();
        Cursor cursor = _db.rawQuery(SQL_QUERY_SPECIFIC, null);
        if (cursor.getCount() == 0) {
            createItem(item, page, itemPosition);
        } else if (cursor.getCount() == 1) {
            updateItem(item, page, itemPosition);
        }
    }

    public void deleteItem(Item item, boolean deleteSubItems) {
        // if the item is a group then remove all entries
        if (deleteSubItems && item.getType() == Item.Type.GROUP) {
            for (Item i : item.getGroupItems()) {
                deleteItem(i, deleteSubItems);
            }
        }

        // delete the item itself
        _db.delete(TABLE_HOME, COLUMN_TIME + " = ?", new String[]{String.valueOf(item.getId())});
    }

    public void deleteItems(App app) {
        _db.delete(TABLE_HOME,
                COLUMN_TYPE + " = '" + Item.Type.WIDGET + "' AND " + COLUMN_LABEL + " LIKE ?",
                new String[]{app.getPackageName() + Definitions.DELIMITER + "%"});
        _db.delete(TABLE_HOME,
                COLUMN_TYPE + " = '" + Item.Type.APP + "' AND " + COLUMN_DATA + " = ?",
                new String[]{Tool.getIntentAsString(Tool.getIntentFromApp(app))});
    }

    public List<List<Item>> getDesktop() {
        String SQL_QUERY_DESKTOP = SQL_QUERY + TABLE_HOME;
        Cursor cursor = _db.rawQuery(SQL_QUERY_DESKTOP, null);
        List<List<Item>> desktop = new ArrayList<>();
        if (cursor.moveToFirst()) {
            int pageColumnIndex = cursor.getColumnIndex(COLUMN_PAGE);
            int desktopColumnIndex = cursor.getColumnIndex(COLUMN_DESKTOP);
            int stateColumnIndex = cursor.getColumnIndex(COLUMN_STATE);
            do {
                int page = Integer.parseInt(cursor.getString(pageColumnIndex));
                int desktopVar = Integer.parseInt(cursor.getString(desktopColumnIndex));
                int stateVar = Integer.parseInt(cursor.getString(stateColumnIndex));
                while (page >= desktop.size()) {
                    desktop.add(new ArrayList<>());
                }
                if (desktopVar == ItemPosition.Desktop.ordinal() && stateVar == ItemState.Visible.ordinal()) {
                    desktop.get(page).add(getSelection(cursor));
                }
            } while (cursor.moveToNext());
        }
        cursor.close();
        return desktop;
    }

    public List<Item> getDock() {
        String SQL_QUERY_DESKTOP = SQL_QUERY + TABLE_HOME;
        Cursor cursor = _db.rawQuery(SQL_QUERY_DESKTOP, null);
        List<Item> dock = new ArrayList<>();
        if (cursor.moveToFirst()) {
            int desktopColumnIndex = cursor.getColumnIndex(COLUMN_DESKTOP);
            int stateColumnIndex = cursor.getColumnIndex(COLUMN_STATE);
            do {
                int desktopVar = Integer.parseInt(cursor.getString(desktopColumnIndex));
                int stateVar = Integer.parseInt(cursor.getString(stateColumnIndex));
                if (desktopVar == ItemPosition.Dock.ordinal() && stateVar == ItemState.Visible.ordinal()) {
                    dock.add(getSelection(cursor));
                }
            } while (cursor.moveToNext());
        }
        cursor.close();
        return dock;
    }

    public Item getItem(int id) {
        String SQL_QUERY_SPECIFIC = SQL_QUERY + TABLE_HOME + " WHERE " + COLUMN_TIME + " = " + id;
        Cursor cursor = _db.rawQuery(SQL_QUERY_SPECIFIC, null);
        Item item = null;
        if (cursor.moveToFirst()) {
            item = getSelection(cursor);
        }
        cursor.close();
        return item;
    }

    // update data attribute for an item
    public void updateItem(Item item) {
        Log.i(this.getClass().getName(), String.format("updateItem: %s %d", item.getLabel(), item.getId()));

        ContentValues itemValues = new ContentValues();
        itemValues.put(COLUMN_LABEL, item.getLabel());
        itemValues.put(COLUMN_X_POS, item.getX());
        itemValues.put(COLUMN_Y_POS, item.getY());

        String concat = "";
        switch (item.getType()) {
            case APP:
            case SHORTCUT:
                Tool.saveIcon(_context, Tool.drawableToBitmap(item.getIcon()), Integer.toString(item.getId()));
                itemValues.put(COLUMN_DATA, Tool.getIntentAsString(item.getIntent()));
                break;
            case GROUP:
                for (Item tmp : item.getItems()) {
                    concat += tmp.getId() + Definitions.DELIMITER;
                }
                itemValues.put(COLUMN_DATA, concat);
                break;
            case ACTION:
                itemValues.put(COLUMN_DATA, item.getActionValue());
                break;
            case WIDGET:
                concat = item.getWidgetValue()
                        + Definitions.DELIMITER
                        + item.getSpanX()
                        + Definitions.DELIMITER
                        + item.getSpanY();
                itemValues.put(COLUMN_DATA, concat);
                break;
        }
        _db.update(TABLE_HOME, itemValues, COLUMN_TIME + " = " + item.getId(), null);
    }

    // update the state of an item
    public void updateItem(Item item, Definitions.ItemState state) {
        Log.i(this.getClass().getName(), String.format("updateItem: %s %d", item.getLabel(), item.getId()));

        ContentValues itemValues = new ContentValues();
        itemValues.put(COLUMN_STATE, state.ordinal());

        _db.update(TABLE_HOME, itemValues, COLUMN_TIME + " = " + item.getId(), null);
    }

    // update the fields only used by the database
    public void updateItem(Item item, int page, Definitions.ItemPosition itemPosition) {
        Log.i(this.getClass().getName(), String.format("updateItem: %s %d", item.getLabel(), item.getId()));

        deleteItem(item, false);
        createItem(item, page, itemPosition);
    }

    private Item getSelection(Cursor cursor) {
        Item item = new Item();
        int id = Integer.parseInt(cursor.getString(cursor.getColumnIndex(COLUMN_TIME)));
        Item.Type type = Item.Type.valueOf(cursor.getString(cursor.getColumnIndex(COLUMN_TYPE)));
        String label = cursor.getString(cursor.getColumnIndex(COLUMN_LABEL));
        int x = Integer.parseInt(cursor.getString(cursor.getColumnIndex(COLUMN_X_POS)));
        int y = Integer.parseInt(cursor.getString(cursor.getColumnIndex(COLUMN_Y_POS)));
        String data = cursor.getString(cursor.getColumnIndex(COLUMN_DATA));

        item.setId(id);
        item.setLabel(label);
        item.setX(x);
        item.setY(y);
        item.setType(type);

        String[] dataSplit;
        switch (type) {
            case APP: {
                item.setIntent(Tool.getIntentFromString(data));
                item.setShortcutInfo(Tool.getShortcutInfo(_context, item.getIntent().getComponent().getPackageName()));
                App app = Setup.get().getAppLoader().findItemApp(item);
                item.setIcon(app != null ? app.getIcon() : null);
                break;
            }
            case SHORTCUT: {
                item.setIntent(Tool.getIntentFromString(data));
                item.setIcon(Tool.getIcon(_context, Integer.toString(item.getId())));
                if (item.getIcon() == null) {
                    App app = Setup.get().getAppLoader().findItemApp(item);
                    item.setIcon(app != null ? app.getIcon() : null);
                }
                break;
            }
            case GROUP: {
                item.setItems(new ArrayList<>());
                dataSplit = data.split(Definitions.DELIMITER);
                for (String string : dataSplit) {
                    if (string.isEmpty()) continue;
                    Item groupItem = getItem(Integer.parseInt(string));
                    if (groupItem != null) {
                        item.getItems().add(groupItem);
                    }
                }
                break;
            }
            case ACTION: {
                item.setActionValue(Integer.parseInt(data));
                break;
            }
            case WIDGET: {
                dataSplit = data.split(Definitions.DELIMITER);
                item.setWidgetValue(Integer.parseInt(dataSplit[0]));
                item.setSpanX(Integer.parseInt(dataSplit[1]));
                item.setSpanY(Integer.parseInt(dataSplit[2]));
                break;
            }
        }

        return item;
    }

    public void addPage(int position) {
        _db.execSQL("UPDATE " + TABLE_HOME + " SET " + COLUMN_PAGE + " = " + COLUMN_PAGE + " + 1 WHERE " + COLUMN_PAGE + " >= ?",
                new String[] {String.valueOf(position)});
    }

    public void removePage(int position) {
        _db.execSQL("UPDATE " + TABLE_HOME + " SET " + COLUMN_PAGE + " = " + COLUMN_PAGE + " - 1 WHERE " + COLUMN_PAGE + " > ?",
                new String[] {String.valueOf(position)});
    }

    public void open() {
        _db = getWritableDatabase();
    }
}
