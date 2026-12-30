package com.benny.openlauncher.activity;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.app.role.RoleManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.net.VpnService;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsCommsUtils;
import com.benny.openlauncher.util.KidsCommunicationPolicy;
import com.benny.openlauncher.util.KidsDefaultSmsRole;
import com.benny.openlauncher.util.KidsMmsDownloader;
import com.benny.openlauncher.util.KidsMmsFileStore;
import com.benny.openlauncher.util.KidsMmsQuarantinePolicy;
import com.benny.openlauncher.util.KidsDeviceOwnerManager;
import com.benny.openlauncher.util.KidsRemotePolicy;
import com.benny.openlauncher.util.KidsScreenPinning;
import com.benny.openlauncher.util.KidsSyncManager;
import com.benny.openlauncher.util.KidsSyncPolicy;
import com.benny.openlauncher.util.KidsSyncScheduler;
import com.benny.openlauncher.receivers.KidsDeviceAdminReceiver;
import com.benny.openlauncher.service.KidsNetworkGuardService;
import com.benny.openlauncher.service.KidsUsageTrackingService;
import android.os.Build;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.text.SimpleDateFormat;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PIN-protected first parent screen: approve launcher apps and assign them to a category. */
public final class KidsParentActivity extends Activity {
    private static final String PREFS = "kid_parent_security";
    private static final String KEY_SALT = "pin_salt";
    private static final String KEY_HASH = "pin_hash";
    private static final String KEY_FIRST_RUN_SETUP_COMPLETE = "first_run_setup_complete";
    private static final int WALLPAPER_PICK_REQUEST = 4301;
    private static final int REQUEST_CALL_PERMISSION = 4302;
    private static final int REQUEST_SMS_PERMISSION = 4303;
    private static final int REQUEST_SMS_INBOUND_PERMISSION = 4304;
    private static final int REQUEST_CONTACTS_PERMISSION = 4305;
    private static final int REQUEST_SCREENING_ROLE = 4306;
    private static final int REQUEST_DEFAULT_SMS_ROLE = 4307;
    private static final int REQUEST_DEFAULT_SMS_PERMISSIONS = 4308;
    private static final int REQUEST_VPN_CONSENT = 4309;
    private static final String KEY_CUSTOM_WALLPAPER = "custom_wallpaper";
    private static final String WALLPAPER_FILE = "kid-home-wallpaper.jpg";
    private static final long MAX_WALLPAPER_BYTES = 20L * 1024L * 1024L;

    private DatabaseHelper database;
    private Spinner groupSpinner;
    private LinearLayout appList;
    private EditText searchInput;
    private final List<Long> groupIds = new ArrayList<>();
    private final List<String> groupNames = new ArrayList<>();
    private final Map<String, CheckBox> appChecks = new HashMap<>();
    private final List<ResolveInfo> launchableApps = new ArrayList<>();
    private long selectedGroupId = -1;
    private int failedAttempts;
    private long lockUntil;
    private String pendingContactRule;
    private boolean parentAuthenticated;
    private boolean lastDefaultSmsHeld;
    private boolean skipNextResumeWarning;
    private String lastDefaultSmsWarningKey = "";
    private LinearLayout smsStatusPanel;
    private TextView smsStatusText;
    private Button smsStatusPrimaryButton;
    private Button smsStatusSecondaryButton;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        database = new DatabaseHelper(this);
        database.ensureKidDefaultGroups();
        SharedPreferences security = getSharedPreferences(PREFS, MODE_PRIVATE);
        failedAttempts = security.getInt("failed_attempts", 0);
        lockUntil = security.getLong("pin_lock_until", 0L);
        if (hasPin()) {
            showPinDialog(false);
        } else {
            showPinDialog(true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!parentAuthenticated || database == null) return;
        reconcileStaleQuarantineDownloads();
        if (skipNextResumeWarning) {
            skipNextResumeWarning = false;
            syncDefaultSmsState(false);
        } else {
            syncDefaultSmsState(true);
        }
    }

    @Override
    protected void onDestroy() {
        if (database != null) database.close();
        super.onDestroy();
    }

    /**
     * Re-checks the default SMS role on every parent resume and refreshes the status panel.
     * Shows a blocking warning when required runtime permissions are missing, a pass-through
     * warning while the role is held with SMS/inbound disabled, and a notice when the role was
     * lost in Android Settings.
     */
    private void syncDefaultSmsState(boolean showWarnings) {
        if (database == null || !parentAuthenticated) return;
        boolean supported = KidsDefaultSmsRole.isSupported(this);
        boolean held = supported && KidsDefaultSmsRole.isHeld(this);
        boolean missingPermissions = held && !KidsDefaultSmsRole.hasAllRequiredPermissions(this);
        boolean sms = database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false);
        boolean inbound = database.isKidCommEnabled(
                DatabaseHelper.COMM_SMS_INBOUND_ENABLED, false);
        boolean passThrough = held && (!sms || !inbound);
        boolean roleLost = lastDefaultSmsHeld && !held;
        lastDefaultSmsHeld = held;
        refreshDefaultSmsStatusPanel(supported, held, missingPermissions, passThrough,
                sms, inbound);

        if (!showWarnings || !supported) return;
        if (missingPermissions) {
            String key = "missing_permissions";
            if (!key.equals(lastDefaultSmsWarningKey)) {
                lastDefaultSmsWarningKey = key;
                showMissingSmsPermissionsWarning();
            }
            return;
        }
        if (passThrough) {
            String key = "pass_through:" + sms + ":" + inbound;
            if (!key.equals(lastDefaultSmsWarningKey)) {
                lastDefaultSmsWarningKey = key;
                showPassThroughWarning(sms, inbound);
            }
            return;
        }
        if (roleLost) {
            String key = "role_lost";
            if (!key.equals(lastDefaultSmsWarningKey)) {
                lastDefaultSmsWarningKey = key;
                showRoleLostNotice();
            }
            return;
        }
        lastDefaultSmsWarningKey = "";
    }

    private void refreshDefaultSmsStatusPanel(boolean supported, boolean held,
                                               boolean missingPermissions, boolean passThrough,
                                               boolean sms, boolean inbound) {
        if (smsStatusPanel == null || smsStatusText == null
                || smsStatusPrimaryButton == null || smsStatusSecondaryButton == null) {
            return;
        }
        if (!supported) {
            smsStatusPanel.setVisibility(View.GONE);
            return;
        }
        smsStatusPanel.setVisibility(View.VISIBLE);
        if (held && missingPermissions) {
            smsStatusPanel.setBackgroundColor(0xffffe3e3);
            smsStatusText.setText("Не хватает разрешений для SMS/MMS. Пока они не выданы, "
                    + "входящие SMS и MMS могут не приниматься и не сохраняться.");
            smsStatusPrimaryButton.setVisibility(View.VISIBLE);
            smsStatusPrimaryButton.setText("Выдать разрешения");
            smsStatusPrimaryButton.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    showDefaultSmsPermissionExplanation();
                }
            });
            smsStatusSecondaryButton.setVisibility(View.VISIBLE);
            smsStatusSecondaryButton.setText("Настройки Android");
            smsStatusSecondaryButton.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    KidsDefaultSmsRole.openDefaultSmsSettings(KidsParentActivity.this);
                }
            });
        } else if (held && passThrough) {
            smsStatusPanel.setBackgroundColor(0xfffff1c9);
            String what = !sms && !inbound ? "SMS и входящие SMS выключены"
                    : (!sms ? "SMS выключены" : "входящие SMS выключены");
            smsStatusText.setText("Роль SMS/MMS по умолчанию удерживается, но " + what
                    + ": все входящие SMS и MMS передаются в системное приложение без "
                    + "фильтрации и карантина.");
            smsStatusPrimaryButton.setVisibility(View.VISIBLE);
            smsStatusPrimaryButton.setText("Настройки Android");
            smsStatusPrimaryButton.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    KidsDefaultSmsRole.openDefaultSmsSettings(KidsParentActivity.this);
                }
            });
            smsStatusSecondaryButton.setVisibility(View.VISIBLE);
            smsStatusSecondaryButton.setText("Звонки и SMS");
            smsStatusSecondaryButton.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) { showCommunicationSettings(); }
            });
        } else if (held) {
            smsStatusPanel.setBackgroundColor(0xffe4edff);
            smsStatusText.setText("Роль SMS/MMS по умолчанию: KidsHome. Разрешения выданы, "
                    + "фильтрация и карантин активны.");
            smsStatusPrimaryButton.setVisibility(View.VISIBLE);
            smsStatusPrimaryButton.setText("Роль и разрешения");
            smsStatusPrimaryButton.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) { showDefaultSmsRoleInfo(); }
            });
            smsStatusSecondaryButton.setVisibility(View.GONE);
        } else {
            smsStatusPanel.setBackgroundColor(0xffeef1f7);
            smsStatusText.setText("Роль SMS/MMS по умолчанию не выдана: KidsHome работает в "
                    + "режиме наблюдателя и не фильтрует входящие SMS/MMS.");
            smsStatusPrimaryButton.setVisibility(View.VISIBLE);
            smsStatusPrimaryButton.setText("Подробнее");
            smsStatusPrimaryButton.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) { showDefaultSmsRoleInfo(); }
            });
            smsStatusSecondaryButton.setVisibility(View.GONE);
        }
    }

    private void showMissingSmsPermissionsWarning() {
        if (isFinishing()) return;
        List<String> missing = KidsDefaultSmsRole.missingPermissions(this);
        StringBuilder names = new StringBuilder();
        for (String permission : missing) {
            if (names.length() > 0) names.append(", ");
            names.append(KidsDefaultSmsRole.permissionDisplayName(permission));
        }
        new AlertDialog.Builder(this)
                .setTitle("Не хватает разрешений для SMS/MMS")
                .setMessage("KidsHome назначен приложением SMS/MMS по умолчанию, но не получил "
                        + "обязательные разрешения: " + names + ".\n\n"
                        + "Пока разрешения не выданы, входящие SMS и MMS могут не приниматься, "
                        + "а сообщения — не сохраняться. Выдайте разрешения или смените "
                        + "приложение SMS/MMS в настройках Android.")
                .setCancelable(false)
                .setPositiveButton("Выдать разрешения", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        showDefaultSmsPermissionExplanation();
                    }
                })
                .setNeutralButton("Настройки Android", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        KidsDefaultSmsRole.openDefaultSmsSettings(KidsParentActivity.this);
                    }
                })
                .setNegativeButton("Позже", null)
                .show();
    }

    private void showPassThroughWarning(boolean sms, boolean inbound) {
        if (isFinishing()) return;
        String what = !sms && !inbound ? "SMS и входящие SMS выключены"
                : (!sms ? "SMS выключены" : "входящие SMS выключены");
        new AlertDialog.Builder(this)
                .setTitle("SMS отключены при роли по умолчанию")
                .setMessage("KidsHome остаётся приложением SMS/MMS по умолчанию, но " + what
                        + ".\n\nЧтобы сообщения не терялись, KidsHome временно передаёт все "
                        + "входящие SMS и MMS в системное хранилище и показывает базовые "
                        + "уведомления без фильтрации и карантина.\n\nВключите SMS и входящие "
                        + "SMS в разделе «Звонки и SMS» или выберите другое приложение "
                        + "SMS/MMS в настройках Android.")
                .setCancelable(false)
                .setPositiveButton("Настройки Android", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        KidsDefaultSmsRole.openDefaultSmsSettings(KidsParentActivity.this);
                    }
                })
                .setNeutralButton("Звонки и SMS", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        showCommunicationSettings();
                    }
                })
                .setNegativeButton("Позже", null)
                .show();
    }

    private void showRoleLostNotice() {
        if (isFinishing()) return;
        new AlertDialog.Builder(this)
                .setTitle("Роль SMS/MMS потеряна")
                .setMessage("KidsHome больше не является приложением SMS/MMS по умолчанию. "
                        + "Приём и фильтрация SMS/MMS остановлены, запись в системное "
                        + "хранилище не выполняется, уведомления не создаются.\n\nСохранённые "
                        + "переписки, карантин и настройки остались на месте. Назначить "
                        + "KidsHome снова можно в настройках Android.")
                .setCancelable(false)
                .setPositiveButton("Настройки Android", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        KidsDefaultSmsRole.openDefaultSmsSettings(KidsParentActivity.this);
                    }
                })
                .setNegativeButton("Понятно", null)
                .show();
    }

    private void reconcileStaleQuarantineDownloads() {
        if (database == null) return;
        try {
            long now = System.currentTimeMillis();
            List<DatabaseHelper.KidQuarantineEntry> entries =
                    database.getKidQuarantineEntries();
            for (DatabaseHelper.KidQuarantineEntry entry : entries) {
                if (entry == null) continue;
                if (!KidsMmsQuarantinePolicy.isStaleDownload(entry.downloadState,
                        entry.downloadStartedMs, now,
                        KidsMmsQuarantinePolicy.DOWNLOAD_TIMEOUT_MS)) {
                    continue;
                }
                database.updateKidQuarantineDownload(entry.id,
                        DatabaseHelper.QUARANTINE_STATE_FAILED,
                        "Загрузка MMS не завершилась за отведённое время. Попробуйте ещё раз.",
                        "", "");
                KidsMmsFileStore.deletePrivateFile(KidsParentActivity.this,
                        KidsMmsFileStore.quarantineFile(KidsParentActivity.this, entry.id)
                                .getAbsolutePath());
            }
        } catch (RuntimeException ignored) { }
    }

    private boolean hasPin() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).contains(KEY_HASH);
    }

    private void showPinDialog(final boolean setup) {
        final EditText pinInput = new EditText(this);
        pinInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pinInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        pinInput.setGravity(Gravity.CENTER);
        pinInput.setTextSize(26);
        pinInput.setHint(setup ? "Придумайте PIN из 4 цифр" : "Введите родительский PIN");

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(setup ? "Защита настроек" : "Родительский режим")
                .setMessage(setup ? "Этот код будет открывать родительские настройки." :
                        "Доступ к настройкам есть только у родителей.")
                .setView(pinInput)
                .setCancelable(false)
                .setPositiveButton(setup ? "Продолжить" : "Войти", null)
                .setNegativeButton(setup ? "Отмена" : "Выход", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) { finish(); }
                }).create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View view) {
                        String value = pinInput.getText().toString();
                        if (value.length() != 4) {
                            pinInput.setError("Нужно ровно 4 цифры");
                            return;
                        }
                        if (setup) {
                            dialog.dismiss();
                            confirmNewPin(value);
                        } else {
                            long now = System.currentTimeMillis();
                            if (now < lockUntil) {
                                long seconds = Math.max(1, (lockUntil - now + 999) / 1000);
                                Toast.makeText(KidsParentActivity.this,
                                        "Попробуйте через " + seconds + " сек.", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            if (matchesPin(value)) {
                                failedAttempts = 0;
                                lockUntil = 0L;
                                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                                        .putInt("failed_attempts", 0)
                                        .putLong("pin_lock_until", 0L)
                                        .apply();
                                dialog.dismiss();
                                showParentSettings();
                            } else {
                                failedAttempts++;
                                pinInput.setText("");
                                pinInput.setError("Неверный PIN");
                                if (failedAttempts >= 5) {
                                    failedAttempts = 0;
                                    lockUntil = System.currentTimeMillis() + 30000L;
                                    Toast.makeText(KidsParentActivity.this,
                                            "Слишком много попыток. Блокировка на 30 секунд.",
                                            Toast.LENGTH_LONG).show();
                                }
                                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                                        .putInt("failed_attempts", failedAttempts)
                                        .putLong("pin_lock_until", lockUntil)
                                        .apply();
                            }
                        }
                    }
                });
            }
        });
        dialog.show();
    }

    private void confirmNewPin(final String firstPin) {
        final EditText confirm = new EditText(this);
        confirm.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        confirm.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        confirm.setGravity(Gravity.CENTER);
        confirm.setTextSize(26);
        new AlertDialog.Builder(this)
                .setTitle("Повторите PIN")
                .setMessage("Введите тот же код ещё раз.")
                .setView(confirm)
                .setCancelable(false)
                .setPositiveButton("Сохранить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        String second = confirm.getText().toString();
                        if (!firstPin.equals(second)) {
                            Toast.makeText(KidsParentActivity.this,
                                    "Коды не совпали. Начните настройку заново.",
                                    Toast.LENGTH_LONG).show();
                            showPinDialog(true);
                            return;
                        }
                        savePin(firstPin);
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                                .putBoolean(KEY_FIRST_RUN_SETUP_COMPLETE, false).apply();
                        showParentSettings();
                    }
                })
                .setNegativeButton("Отмена", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) { finish(); }
                }).show();
    }

    private boolean areNotificationsEnabled() {
        NotificationManager manager =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        return manager != null && manager.areNotificationsEnabled();
    }

    /**
     * Notification controls are opened only from the PIN-protected parent screen.
     * On Android 13+ the declared POST_NOTIFICATIONS permission is reflected here.
     * With targetSdk 29 Android may control the first permission prompt timing.
     */
    private void openNotificationSettings() {
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        try {
            startActivity(intent);
        } catch (RuntimeException e) {
            Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            fallback.setData(Uri.fromParts("package", getPackageName(), null));
            try {
                startActivity(fallback);
            } catch (RuntimeException ignored) {
                Toast.makeText(this, "Не удалось открыть настройки уведомлений.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void savePin(String pin) {
        byte[] salt = new byte[16];
        fillSecureRandom(salt);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_SALT, toHex(salt))
                .putString(KEY_HASH, hash(pin, salt))
                .apply();
    }

    /** Uses the documented Android workaround for SecureRandom on Android 4.3 and older. */
    @android.annotation.SuppressLint("TrulyRandom")
    private static void fillSecureRandom(byte[] out) {
        if (out == null || out.length == 0) return;
        try {
            SecureRandom random = SecureRandom.getInstance("SHA1PRNG");
            byte[] seed = random.generateSeed(16);
            random.setSeed(seed);
            random.nextBytes(out);
        } catch (Exception error) {
            throw new IllegalStateException("SecureRandom is unavailable", error);
        }
    }

    private boolean matchesPin(String pin) {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String saltText = prefs.getString(KEY_SALT, "");
        String expected = prefs.getString(KEY_HASH, "");
        if (saltText.length() != 32 || expected.length() == 0) return false;
        byte[] salt = fromHex(saltText);
        return expected.equals(hash(pin, salt));
    }

    private String hash(String pin, byte[] salt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(salt);
            byte[] result = digest.digest(pin.getBytes("UTF-8"));
            return toHex(result);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private String toHex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte value : bytes) out.append(String.format(java.util.Locale.US, "%02x", value & 0xff));
        return out.toString();
    }

    private byte[] fromHex(String value) {
        byte[] bytes = new byte[value.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

    private void showParentSettings() {
        groupIds.clear();
        groupIds.addAll(database.getKidGroupIds());
        groupNames.clear();
        groupNames.addAll(database.getKidGroupNames());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        root.setBackgroundColor(0xfff4f7ff);

        TextView heading = new TextView(this);
        heading.setText("Разрешённые приложения");
        heading.setTextSize(23);
        heading.setTextColor(0xff263653);
        heading.setPadding(0, 0, 0, dp(12));
        root.addView(heading);

        smsStatusPanel = new LinearLayout(this);
        smsStatusPanel.setOrientation(LinearLayout.VERTICAL);
        smsStatusPanel.setPadding(dp(12), dp(10), dp(12), dp(10));
        smsStatusPanel.setVisibility(View.GONE);
        smsStatusText = new TextView(this);
        smsStatusText.setTextSize(15);
        smsStatusText.setTextColor(0xff35445f);
        smsStatusPanel.addView(smsStatusText);
        LinearLayout smsStatusButtons = new LinearLayout(this);
        smsStatusButtons.setOrientation(LinearLayout.HORIZONTAL);
        smsStatusPrimaryButton = new Button(this);
        smsStatusPrimaryButton.setTextSize(13);
        smsStatusSecondaryButton = new Button(this);
        smsStatusSecondaryButton.setTextSize(13);
        smsStatusButtons.addView(smsStatusPrimaryButton,
                new LinearLayout.LayoutParams(0, dp(44), 1));
        smsStatusButtons.addView(smsStatusSecondaryButton,
                new LinearLayout.LayoutParams(0, dp(44), 1));
        smsStatusPanel.addView(smsStatusButtons);
        root.addView(smsStatusPanel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        SharedPreferences parentPrefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!parentPrefs.getBoolean(KEY_FIRST_RUN_SETUP_COMPLETE, true)) {
            LinearLayout setupPanel = new LinearLayout(this);
            setupPanel.setOrientation(LinearLayout.VERTICAL);
            setupPanel.setPadding(dp(12), dp(10), dp(12), dp(10));
            setupPanel.setBackgroundColor(0xffe4edff);

            TextView setupTitle = new TextView(this);
            setupTitle.setText("Первичная настройка KidsHome");
            setupTitle.setTextSize(19);
            setupTitle.setTextColor(0xff263653);
            setupTitle.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
            setupPanel.addView(setupTitle);

            int approvedCount = database.getKidAllowedAppComponents().size();
            int contactsCount = database.getKidAllowedContacts().size();
            String usageStatus = KidsUsageTrackingService.hasUsageAccess(this)
                    ? "разрешён" : "ещё не разрешён";
            String notificationsStatus = areNotificationsEnabled() ? "включены" : "выключены";
            TextView setupSummary = new TextView(this);
            setupSummary.setText("1. PIN родителя создан.\n"
                    + "2. Групп приложений: " + groupNames.size() + ". Разрешённых приложений: "
                    + approvedCount + ". Выберите их ниже и нажмите «Сохранить разрешения».\n"
                    + "3. Для ограничений времени включите доступ к статистике использования "
                    + "(сейчас: " + usageStatus + ") и уведомления (сейчас: " + notificationsStatus
                    + "). На Android 10+ уведомление возвращает ребёнка на главный экран после лимита.\n"
                    + "4. Контакты и связь: разрешённых контактов " + contactsCount
                    + ", звонки " + (database.isKidCommEnabled(DatabaseHelper.COMM_CALLS_ENABLED, false) ? "включены" : "выключены")
                    + ", SMS " + (database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false) ? "включены" : "выключены")
                    + " (необязательно; настраивается в разделе «Звонки и SMS»).\n"
                    + "5. Выберите оформление и при необходимости задайте ограничения времени. "
                    + "Все параметры можно изменить позднее.");
            setupSummary.setTextSize(14);
            setupSummary.setTextColor(0xff35445f);
            setupSummary.setPadding(0, dp(8), 0, dp(8));
            setupPanel.addView(setupSummary);

            Button chooseAppearance = new Button(this);
            chooseAppearance.setText("Выбрать обои и оформление");
            chooseAppearance.setTextSize(14);
            setupPanel.addView(chooseAppearance, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(44)));
            chooseAppearance.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) { showAppearancePicker(); }
            });

            Button configureLimits = new Button(this);
            configureLimits.setText("Настроить ограничения времени");
            configureLimits.setTextSize(14);
            setupPanel.addView(configureLimits, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(44)));
            configureLimits.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) { showTimeLimitMenu(); }
            });

            Button finishSetup = new Button(this);
            finishSetup.setText("Завершить первичную настройку");
            finishSetup.setTextSize(14);
            setupPanel.addView(finishSetup, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(46)));
            finishSetup.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) { tryFinishSetup(); }
            });
            root.addView(setupPanel, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        TextView groupLabel = new TextView(this);
        groupLabel.setText("Группа");
        groupLabel.setTextSize(17);
        root.addView(groupLabel);

        groupSpinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, groupNames);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        groupSpinner.setAdapter(adapter);
        root.addView(groupSpinner);

        Button manageGroups = new Button(this);
        manageGroups.setText("Управление группами");
        manageGroups.setTextSize(15);
        root.addView(manageGroups, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        manageGroups.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showGroupManager(); }
        });

        Button usageAccess = new Button(this);
        usageAccess.setText(KidsUsageTrackingService.hasUsageAccess(this)
                ? "Учёт времени: разрешён" : "Разрешить учёт времени");
        usageAccess.setTextSize(15);
        root.addView(usageAccess, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        usageAccess.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                if (!KidsUsageTrackingService.hasUsageAccess(KidsParentActivity.this)) {
                    new AlertDialog.Builder(KidsParentActivity.this)
                            .setTitle("Доступ к статистике")
                            .setMessage("Для подсчёта времени Android должен разрешить KidsHome доступ к статистике использования приложений. Данные остаются на устройстве.")
                            .setPositiveButton("Открыть настройки", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface dialog, int which) {
                                    KidsUsageTrackingService.openUsageAccessSettings(KidsParentActivity.this);
                                }
                            })
                            .setNegativeButton("Отмена", null)
                            .show();
                } else {
                    Toast.makeText(KidsParentActivity.this,
                            "Учёт времени запускается на главном экране KidsHome.",
                            Toast.LENGTH_LONG).show();
                }
            }
        });

        Button notificationSettings = new Button(this);
        notificationSettings.setText(areNotificationsEnabled()
                ? "Уведомления: разрешены — настройки"
                : "Уведомления: отключены — включить");
        notificationSettings.setTextSize(15);
        root.addView(notificationSettings, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        notificationSettings.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                openNotificationSettings();
            }
        });

        Button timeLimits = new Button(this);
        timeLimits.setText("Ограничения времени");
        timeLimits.setTextSize(15);
        root.addView(timeLimits, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        timeLimits.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showTimeLimitMenu(); }
        });

        Button remotePolicy = new Button(this);
        remotePolicy.setText("Интернет и время приложений");
        remotePolicy.setTextSize(15);
        root.addView(remotePolicy, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        remotePolicy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showRemotePolicyEditor(); }
        });

        Button remoteSync = new Button(this);
        remoteSync.setText("Синхронизация с сервером");
        remoteSync.setTextSize(15);
        root.addView(remoteSync, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        remoteSync.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showRemoteSyncDialog(); }
        });

        Button networkFilter = new Button(this);
        networkFilter.setText("Сетевой фильтр (VPN)");
        networkFilter.setTextSize(15);
        root.addView(networkFilter, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        networkFilter.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showNetworkFilterDialog(); }
        });

        Button usageStats = new Button(this);
        usageStats.setText("Статистика использования");
        usageStats.setTextSize(15);
        root.addView(usageStats, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        usageStats.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showUsageStatistics(); }
        });


        Button appearance = new Button(this);
        appearance.setText("Обои и оформление");
        appearance.setTextSize(15);
        root.addView(appearance, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        appearance.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showAppearancePicker(); }
        });

        Button timeRequests = new Button(this);
        timeRequests.setText("Запросы дополнительного времени");
        timeRequests.setTextSize(15);
        root.addView(timeRequests, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        timeRequests.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showTimeExtensionRequests(); }
        });

        Button contacts = new Button(this);
        contacts.setText("Разрешённые контакты");
        contacts.setTextSize(15);
        root.addView(contacts, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        contacts.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showContactManager(); }
        });

        Button communications = new Button(this);
        communications.setText("Звонки и SMS");
        communications.setTextSize(15);
        root.addView(communications, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        communications.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showCommunicationSettings(); }
        });

        Button security = new Button(this);
        security.setText("Безопасность и закрепление экрана");
        security.setTextSize(15);
        root.addView(security, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        security.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showSecurityGuidance(); }
        });

        Button deviceOwner = new Button(this);
        deviceOwner.setText("Защищённый режим устройства");
        deviceOwner.setTextSize(15);
        root.addView(deviceOwner, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        deviceOwner.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showDeviceOwnerSection(); }
        });

        Button changePin = new Button(this);
        changePin.setText("Изменить родительский PIN");
        changePin.setTextSize(15);
        root.addView(changePin, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        changePin.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showChangePinDialog(); }
        });

        TextView help = new TextView(this);
        help.setText("Отметьте приложения, которые ребёнок сможет запускать в выбранной группе. Новые приложения скрыты, пока вы их не разрешите.");
        help.setTextSize(15);
        help.setTextColor(0xff4b5870);
        help.setPadding(0, dp(10), 0, dp(10));
        root.addView(help);

        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setTextSize(17);
        searchInput.setHint("Поиск приложения");
        root.addView(searchInput, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52)));

        appList = new LinearLayout(this);
        appList.setOrientation(LinearLayout.VERTICAL);
        root.addView(appList, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        Button save = new Button(this);
        save.setText("Сохранить разрешения");
        save.setTextSize(17);
        root.addView(save, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(58)));
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { saveCurrentGroup(); }
        });

        // The whole parent settings page scrolls: on a phone screen the buttons above
        // (policy editor, VPN filter, limits, groups) do not all fit at once.
        ScrollView pageScroll = new ScrollView(this);
        pageScroll.setFillViewport(true);
        pageScroll.addView(root);
        setContentView(pageScroll);
        loadLaunchableApps();
        if (groupIds.isEmpty()) {
            Toast.makeText(this, "Не удалось создать группы.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        groupSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                                  int position, long id) {
                if (selectedGroupId != -1L) saveCurrentGroup();
                selectedGroupId = groupIds.get(position);
                populateAppList(false);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                populateAppList(true);
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        groupSpinner.setSelection(0);
        parentAuthenticated = true;
        syncDefaultSmsState(true);
    }

    // ---- First-run setup requirements (Usage Access + notifications) ----

    private void tryFinishSetup() {
        if (!KidsUsageTrackingService.hasUsageAccess(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("Нужен доступ к статистике")
                    .setMessage("Без доступа к статистике использования ограничения времени "
                            + "не смогут работать. Разрешите KidsHome доступ к статистике "
                            + "использования приложений.")
                    .setPositiveButton("Открыть настройки", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            KidsUsageTrackingService.openUsageAccessSettings(
                                    KidsParentActivity.this);
                        }
                    })
                    .setNeutralButton("Завершить всё равно", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            checkNotificationsBeforeFinish();
                        }
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
            return;
        }
        checkNotificationsBeforeFinish();
    }

    private void checkNotificationsBeforeFinish() {
        if (!areNotificationsEnabled()) {
            new AlertDialog.Builder(this)
                    .setTitle("Уведомления выключены")
                    .setMessage("Для ограничений времени на Android 10+ KidsHome показывает "
                            + "уведомление, нажатие на которое возвращает ребёнка на главный "
                            + "экран после исчерпания лимита. Без уведомлений этот возврат "
                            + "не сработает. Включите уведомления для KidsHome.")
                    .setPositiveButton("Открыть настройки", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            openNotificationSettings();
                        }
                    })
                    .setNeutralButton("Завершить всё равно", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            completeFirstRunSetup();
                        }
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
            return;
        }
        completeFirstRunSetup();
    }

    private void completeFirstRunSetup() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_FIRST_RUN_SETUP_COMPLETE, true).apply();
        Toast.makeText(KidsParentActivity.this,
                "Первичная настройка завершена. Параметры можно менять в любое время.",
                Toast.LENGTH_LONG).show();
        showParentSettings();
    }

    /** Opens the daily quota editor for the whole device, current group or one app. */
    /** Changes the PIN after the parent has successfully authenticated this session. */
    private void showChangePinDialog() {
        final EditText first = new EditText(this);
        first.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        first.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        first.setGravity(Gravity.CENTER);
        first.setTextSize(26);
        first.setHint("Новый PIN из 4 цифр");
        new AlertDialog.Builder(this)
                .setTitle("Изменение PIN")
                .setMessage("Придумайте новый код. Старый PIN уже проверен при входе в родительский режим.")
                .setView(first)
                .setPositiveButton("Продолжить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        final String newPin = first.getText().toString();
                        if (newPin.length() != 4) {
                            Toast.makeText(KidsParentActivity.this,
                                    "Нужно ровно 4 цифры.", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        final EditText second = new EditText(KidsParentActivity.this);
                        second.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
                        second.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
                        second.setGravity(Gravity.CENTER);
                        second.setTextSize(26);
                        second.setHint("Повторите новый PIN");
                        new AlertDialog.Builder(KidsParentActivity.this)
                                .setTitle("Подтверждение PIN")
                                .setView(second)
                                .setPositiveButton("Сохранить", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int result) {
                                        if (!newPin.equals(second.getText().toString())) {
                                            Toast.makeText(KidsParentActivity.this,
                                                    "Коды не совпали. PIN не изменён.",
                                                    Toast.LENGTH_LONG).show();
                                            return;
                                        }
                                        savePin(newPin);
                                        Toast.makeText(KidsParentActivity.this,
                                                "Родительский PIN изменён.",
                                                Toast.LENGTH_LONG).show();
                                    }
                                })
                                .setNegativeButton("Отмена", null)
                                .show();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showTimeLimitMenu() {
        final String[] choices = {"Общее время на день", "Лимит текущей группы",
                "Лимит приложения в текущей группе"};
        new AlertDialog.Builder(this)
                .setTitle("Ограничения времени")
                .setItems(choices, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            showTimeLimitEditor("total", "all", "Общее время на день");
                        } else if (which == 1) {
                            if (selectedGroupId != -1L) {
                                showTimeLimitEditor("group", String.valueOf(selectedGroupId),
                                        "Лимит группы: " + groupNames.get(groupIds.indexOf(selectedGroupId)));
                            }
                        } else {
                            showAppTimeLimitPicker();
                        }
                    }
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void showAppTimeLimitPicker() {
        if (selectedGroupId == -1L) return;
        final List<String> components =
                database.getKidAllowedAppComponentsForGroup(selectedGroupId);
        final List<String> labels = new ArrayList<>();
        final List<String> packageComponents = new ArrayList<>();
        for (String component : components) {
            int separator = component.indexOf('/');
            if (separator <= 0) continue;
            String packageName = component.substring(0, separator);
            String activityName = component.substring(separator + 1);
            String label = component;
            for (ResolveInfo info : launchableApps) {
                if (info.activityInfo != null
                        && packageName.equals(info.activityInfo.packageName)
                        && activityName.equals(info.activityInfo.name)) {
                    label = info.loadLabel(getPackageManager()).toString();
                    break;
                }
            }
            labels.add(label);
            packageComponents.add(component);
        }
        if (labels.isEmpty()) {
            Toast.makeText(this, "Сначала разрешите приложения в этой группе.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Выберите приложение")
                .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        String component = packageComponents.get(which);
                        showTimeLimitEditor("app", component, labels.get(which));
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showTimeLimitEditor(final String scopeType, final String scopeId,
                                     String title) {
        final EditText minutesInput = new EditText(this);
        minutesInput.setSingleLine(true);
        minutesInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        minutesInput.setHint("Минут в день (0 — без дневного лимита)");
        DatabaseHelper.KidTimeLimit existing =
                database.getKidTimeLimit(scopeType, scopeId);
        if (existing != null && existing.dailyMinutes > 0) {
            minutesInput.setText(String.valueOf(existing.dailyMinutes));
        }

        final CheckBox scheduleEnabled = new CheckBox(this);
        scheduleEnabled.setText("Разрешать использование только по расписанию");
        final EditText startInput = new EditText(this);
        startInput.setSingleLine(true);
        startInput.setInputType(InputType.TYPE_CLASS_DATETIME);
        startInput.setHint("Начало, ЧЧ:ММ");
        startInput.setText("09:00");
        final EditText endInput = new EditText(this);
        endInput.setSingleLine(true);
        endInput.setInputType(InputType.TYPE_CLASS_DATETIME);
        endInput.setHint("Окончание, ЧЧ:ММ");
        endInput.setText("20:00");

        final CheckBox[] dayChecks = new CheckBox[7];
        final String[] dayLabels = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};
        LinearLayout days = new LinearLayout(this);
        days.setOrientation(LinearLayout.HORIZONTAL);
        int daysMask = 0x7f;
        int startMinute = 9 * 60;
        int endMinute = 20 * 60;
        boolean hasExistingSchedule = false;
        if (existing != null && existing.scheduleJson != null
                && existing.scheduleJson.startsWith("v1|")) {
            String[] parts = existing.scheduleJson.split("\\|");
            if (parts.length == 4) {
                try {
                    daysMask = Integer.parseInt(parts[1]);
                    startMinute = Integer.parseInt(parts[2]);
                    endMinute = Integer.parseInt(parts[3]);
                    hasExistingSchedule = daysMask > 0 && startMinute >= 0
                            && startMinute < 1440 && endMinute >= 0 && endMinute < 1440;
                } catch (NumberFormatException ignored) {
                    hasExistingSchedule = false;
                }
            }
        }
        if (hasExistingSchedule) {
            startInput.setText(formatClock(startMinute));
            endInput.setText(formatClock(endMinute));
            scheduleEnabled.setChecked(true);
        }
        for (int i = 0; i < dayChecks.length; i++) {
            final int day = i;
            dayChecks[i] = new CheckBox(this);
            dayChecks[i].setText(dayLabels[i]);
            dayChecks[i].setTextSize(12);
            dayChecks[i].setPadding(0, 0, 0, 0);
            dayChecks[i].setChecked((daysMask & (1 << i)) != 0);
            days.addView(dayChecks[i], new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }

        final LinearLayout windowRow = new LinearLayout(this);
        windowRow.setOrientation(LinearLayout.HORIZONTAL);
        windowRow.addView(startInput, new LinearLayout.LayoutParams(0, dp(52), 1));
        windowRow.addView(endInput, new LinearLayout.LayoutParams(0, dp(52), 1));
        View.OnClickListener updateScheduleInputs = new View.OnClickListener() {
            @Override public void onClick(View view) {
                boolean enabled = scheduleEnabled.isChecked();
                startInput.setEnabled(enabled);
                endInput.setEnabled(enabled);
                for (CheckBox check : dayChecks) check.setEnabled(enabled);
            }
        };
        scheduleEnabled.setOnClickListener(updateScheduleInputs);
        updateScheduleInputs.onClick(scheduleEnabled);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), dp(4));
        content.addView(minutesInput, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56)));
        content.addView(scheduleEnabled);
        content.addView(days);
        content.addView(windowRow);
        TextView note = new TextView(this);
        note.setText("Расписание задаёт разрешённые часы в выбранные дни. Например, 22:00–06:00 означает ночное окно до следующего утра. Одинаковое начало и окончание — весь выбранный день.");
        note.setTextSize(13);
        note.setPadding(0, dp(8), 0, 0);
        content.addView(note);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(content)
                .setPositiveButton("Сохранить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        String value = minutesInput.getText().toString().trim();
                        int minutes = 0;
                        if (value.length() > 0) {
                            try {
                                minutes = Integer.parseInt(value);
                            } catch (NumberFormatException ignored) {
                                minutes = -1;
                            }
                        }
                        if (minutes < 0 || minutes > 1440) {
                            Toast.makeText(KidsParentActivity.this,
                                    "Укажите число от 0 до 1440 минут.",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String schedule = null;
                        if (scheduleEnabled.isChecked()) {
                            int mask = 0;
                            for (int i = 0; i < dayChecks.length; i++) {
                                if (dayChecks[i].isChecked()) mask |= (1 << i);
                            }
                            int start = parseClock(startInput.getText().toString());
                            int end = parseClock(endInput.getText().toString());
                            if (mask == 0 || start < 0 || end < 0) {
                                Toast.makeText(KidsParentActivity.this,
                                        "Выберите дни и укажите время в формате ЧЧ:ММ.",
                                        Toast.LENGTH_LONG).show();
                                return;
                            }
                            schedule = "v1|" + mask + "|" + start + "|" + end;
                        }
                        database.setKidTimeLimit(scopeType, scopeId, minutes, schedule);
                        Toast.makeText(KidsParentActivity.this,
                                minutes == 0 && schedule == null
                                        ? "Ограничение удалено."
                                        : "Ограничение сохранено.",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private int parseClock(String value) {
        if (value == null || !value.matches("\\d{2}:\\d{2}")) return -1;
        try {
            int hour = Integer.parseInt(value.substring(0, 2));
            int minute = Integer.parseInt(value.substring(3, 5));
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return -1;
            return hour * 60 + minute;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private String formatClock(int minuteOfDay) {
        return String.format(java.util.Locale.US, "%02d:%02d",
                minuteOfDay / 60, minuteOfDay % 60);
    }

    private void showGroupManager() {
        if (selectedGroupId != -1L) saveCurrentGroup();
        final String[] names = groupNames.toArray(new String[0]);
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Группы приложений")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        showGroupActions(which);
                    }
                })
                .setPositiveButton("Добавить группу", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        showAddGroupDialog();
                    }
                })
                .setNegativeButton("Закрыть", null);
        builder.show();
    }

    private void showGroupActions(final int index) {
        if (index < 0 || index >= groupIds.size()) return;
        final long groupId = groupIds.get(index);
        final String groupName = groupNames.get(index);
        final String[] actions = {"Переименовать", "Переместить выше",
                "Переместить ниже", "Удалить"};
        new AlertDialog.Builder(this)
                .setTitle(groupName)
                .setItems(actions, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            showRenameGroupDialog(groupId, groupName, index);
                        } else if (which == 1) {
                            database.moveKidGroup(groupId, -1);
                            refreshGroupSpinner(Math.max(0, index - 1));
                        } else if (which == 2) {
                            database.moveKidGroup(groupId, 1);
                            refreshGroupSpinner(Math.min(groupIds.size() - 1, index + 1));
                        } else {
                            new AlertDialog.Builder(KidsParentActivity.this)
                                    .setTitle("Удалить группу?")
                                    .setMessage("Группа и разрешения приложений в ней будут удалены.")
                                    .setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int w) {
                                            database.deleteKidGroup(groupId);
                                            database.ensureKidDefaultGroups();
                                            refreshGroupSpinner(Math.max(0, index - 1));
                                        }
                                    })
                                    .setNegativeButton("Отмена", null)
                                    .show();
                        }
                    }
                })
                .setNegativeButton("Назад", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        showGroupManager();
                    }
                })
                .show();
    }

    private void showAddGroupDialog() {
        final EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint("Название группы");
        new AlertDialog.Builder(this)
                .setTitle("Новая группа")
                .setView(name)
                .setPositiveButton("Добавить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        String value = name.getText().toString().trim();
                        if (value.length() == 0) {
                            Toast.makeText(KidsParentActivity.this,
                                    "Введите название группы.", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        long id = database.createKidGroup(value);
                        refreshGroupSpinner(groupIds.size());
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showRenameGroupDialog(final long groupId, String oldName, final int index) {
        final EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setText(oldName);
        new AlertDialog.Builder(this)
                .setTitle("Переименовать группу")
                .setView(name)
                .setPositiveButton("Сохранить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        String value = name.getText().toString().trim();
                        if (value.length() == 0) {
                            Toast.makeText(KidsParentActivity.this,
                                    "Название не может быть пустым.", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        database.renameKidGroup(groupId, value);
                        refreshGroupSpinner(index);
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void refreshGroupSpinner(int preferredIndex) {
        groupIds.clear();
        groupIds.addAll(database.getKidGroupIds());
        groupNames.clear();
        groupNames.addAll(database.getKidGroupNames());
        selectedGroupId = -1L;
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, groupNames);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        groupSpinner.setAdapter(adapter);
        if (!groupIds.isEmpty()) {
            groupSpinner.setSelection(Math.max(0, Math.min(preferredIndex, groupIds.size() - 1)));
        } else {
            appList.removeAllViews();
        }
    }


    private void showTimeExtensionRequests() {
        final List<DatabaseHelper.KidTimeRequest> requests = database.getPendingKidTimeRequests();
        if (requests.isEmpty()) { new AlertDialog.Builder(this).setTitle("Дополнительное время").setMessage("Ожидающих запросов нет.").setPositiveButton("Закрыть", null).show(); return; }
        final String[] labels = new String[requests.size()];
        for (int i=0;i<requests.size();i++) {
            DatabaseHelper.KidTimeRequest r=requests.get(i);
            String scope="total".equals(r.scopeType) ? "Общее время" : "app".equals(r.scopeType) ? resolveAppLabel(r.scopeId) : "Группа " + r.scopeId;
            labels[i]=scope+" · +"+r.requestedMinutes+" мин · "+r.day;
        }
        new AlertDialog.Builder(this).setTitle("Запросы ребёнка").setItems(labels, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d,int which) { if(which>=0 && which<requests.size()) showTimeRequestDecision(requests.get(which)); }
        }).setNegativeButton("Закрыть",null).show();
    }

    private String resolveAppLabel(String component) {
        int slash=component==null ? -1 : component.indexOf('/');
        String pkg=slash>0 ? component.substring(0,slash) : component;
        try { return getPackageManager().getApplicationInfo(pkg,0).loadLabel(getPackageManager()).toString(); }
        catch(Exception ignored) { return pkg==null ? "Приложение" : pkg; }
    }

    private void showTimeRequestDecision(final DatabaseHelper.KidTimeRequest request) {
        String scope="total".equals(request.scopeType) ? "общее дневное время" : "app".equals(request.scopeType) ? "приложение "+resolveAppLabel(request.scopeId) : "группу "+request.scopeId;
        new AlertDialog.Builder(this).setTitle("Дополнительное время")
                .setMessage("Ребёнок просит +"+request.requestedMinutes+" минут для "+scope+" на дату "+request.day+".\nОдобрение увеличит дневной лимит только на эту дату. Расписание доступа не меняется.")
                .setPositiveButton("Разрешить",new DialogInterface.OnClickListener(){@Override public void onClick(DialogInterface d,int w){database.resolveKidTimeRequest(request.id,true);Toast.makeText(KidsParentActivity.this,"Дополнительное время разрешено.",Toast.LENGTH_SHORT).show();showTimeExtensionRequests();}})
                .setNegativeButton("Отказать",new DialogInterface.OnClickListener(){@Override public void onClick(DialogInterface d,int w){database.resolveKidTimeRequest(request.id,false);Toast.makeText(KidsParentActivity.this,"В запросе отказано.",Toast.LENGTH_SHORT).show();showTimeExtensionRequests();}})
                .setNeutralButton("Назад",new DialogInterface.OnClickListener(){@Override public void onClick(DialogInterface d,int w){showTimeExtensionRequests();}}).show();
    }

    /** Shows local usage summaries for today and the rolling seven-day period. */
    private void showUsageStatistics() {
        Calendar today = Calendar.getInstance();
        Calendar weekStart = (Calendar) today.clone();
        weekStart.add(Calendar.DAY_OF_YEAR, -6);
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd",
                java.util.Locale.US);
        String todayKey = format.format(today.getTime());
        String weekKey = format.format(weekStart.getTime());
        StringBuilder report = new StringBuilder();
        report.append("СЕГОДНЯ · ").append(todayKey).append("\n");
        appendUsageSection(report, "По группам", database.getKidUsageByGroup(todayKey, todayKey), false);
        appendUsageSection(report, "По приложениям", database.getKidUsageByApp(todayKey, todayKey), true);
        report.append("\nПОСЛЕДНИЕ 7 ДНЕЙ · ").append(weekKey)
                .append(" — ").append(todayKey).append("\n");
        appendUsageSection(report, "По группам", database.getKidUsageByGroup(weekKey, todayKey), false);
        appendUsageSection(report, "По приложениям", database.getKidUsageByApp(weekKey, todayKey), true);

        TextView body = new TextView(this);
        body.setText(report.toString());
        body.setTextSize(15);
        body.setTextColor(0xff263653);
        body.setPadding(dp(18), dp(12), dp(18), dp(12));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        new AlertDialog.Builder(this)
                .setTitle("Статистика времени")
                .setView(scroll)
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private void appendUsageSection(StringBuilder report, String heading,
                                    List<DatabaseHelper.KidUsageSummary> rows,
                                    boolean resolveAppLabels) {
        report.append("\n").append(heading).append(":\n");
        if (rows.isEmpty()) {
            report.append("  Пока нет данных.\n");
            return;
        }
        PackageManager pm = getPackageManager();
        int shown = 0;
        for (DatabaseHelper.KidUsageSummary row : rows) {
            if (row.usedSeconds <= 0) continue;
            String label = row.label;
            if (resolveAppLabels) {
                try {
                    label = pm.getApplicationInfo(row.key, 0).loadLabel(pm).toString();
                } catch (PackageManager.NameNotFoundException ignored) {
                    label = row.key;
                } catch (RuntimeException ignored) {
                    label = row.key;
                }
            }
            report.append("  • ").append(label).append(" — ")
                    .append(formatUsageDuration(row.usedSeconds)).append("\n");
            shown++;
        }
        if (shown == 0) report.append("  Пока нет данных.\n");
    }

    private String formatUsageDuration(int seconds) {
        int safe = Math.max(0, seconds);
        int hours = safe / 3600;
        int minutes = (safe % 3600) / 60;
        int remainder = safe % 60;
        if (hours > 0) return hours + " ч " + minutes + " мин";
        if (minutes > 0) return minutes + " мин " + remainder + " с";
        return remainder + " с";
    }

    private void showAppearancePicker() {
        final android.content.SharedPreferences prefs = getSharedPreferences(
                com.benny.openlauncher.util.KidsHomeThemes.PREFS, MODE_PRIVATE);
        int selected = com.benny.openlauncher.util.KidsHomeThemes.normalize(
                prefs.getInt(com.benny.openlauncher.util.KidsHomeThemes.KEY_THEME, 0));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Обои и оформление")
                .setSingleChoiceItems(
                        com.benny.openlauncher.util.KidsHomeThemes.NAMES, selected,
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface dialog, int which) {
                                prefs.edit().putInt(
                                        com.benny.openlauncher.util.KidsHomeThemes.KEY_THEME,
                                        com.benny.openlauncher.util.KidsHomeThemes.normalize(which))
                                        .putBoolean(KEY_CUSTOM_WALLPAPER, false)
                                        .apply();
                                Toast.makeText(KidsParentActivity.this,
                                        "Градиентное оформление сохранено.",
                                        Toast.LENGTH_SHORT).show();
                                dialog.dismiss();
                            }
                        })
                .setNeutralButton("Выбрать фото…", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        openWallpaperPicker();
                    }
                })
                .setPositiveButton("Удалить фото", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        deleteCustomWallpaper();
                    }
                })
                .setNegativeButton("Закрыть", null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(
                new File(getFilesDir(), WALLPAPER_FILE).exists());
    }

    private void openWallpaperPicker() {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.setType("image/*");
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(pick, "Выберите обои"), WALLPAPER_PICK_REQUEST);
        } catch (RuntimeException error) {
            Toast.makeText(this, "Не удалось открыть выбор изображений.", Toast.LENGTH_LONG).show();
        }
    }

    private void deleteCustomWallpaper() {
        File image = new File(getFilesDir(), WALLPAPER_FILE);
        if (image.exists() && !image.delete()) {
            Toast.makeText(this, "Не удалось удалить сохранённое фото.", Toast.LENGTH_LONG).show();
            return;
        }
        getSharedPreferences(com.benny.openlauncher.util.KidsHomeThemes.PREFS, MODE_PRIVATE)
                .edit().putBoolean(KEY_CUSTOM_WALLPAPER, false).apply();
        Toast.makeText(this, "Возвращены встроенные обои.", Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VPN_CONSENT) {
            if (resultCode == RESULT_OK) {
                launchNetworkGuardService();
            } else {
                Toast.makeText(this,
                        "Без разрешения Android на VPN сетевой фильтр не запустится.",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode == REQUEST_DEFAULT_SMS_ROLE) {
            skipNextResumeWarning = true;
            lastDefaultSmsWarningKey = "";
            boolean held = KidsDefaultSmsRole.isHeld(this);
            syncDefaultSmsState(false);
            if (held) {
                Toast.makeText(this,
                        "KidsHome назначен приложением SMS/MMS по умолчанию.",
                        Toast.LENGTH_LONG).show();
                if (!KidsDefaultSmsRole.missingPermissions(this).isEmpty()) {
                    showDefaultSmsPermissionExplanation();
                } else {
                    showDefaultSmsRoleInfo();
                }
            } else {
                Toast.makeText(this,
                        "Роль приложения SMS по умолчанию не выдана. Сообщения не фильтруются.",
                        Toast.LENGTH_LONG).show();
                showDefaultSmsRoleInfo();
            }
            return;
        }
        if (requestCode == REQUEST_SCREENING_ROLE) {
            RoleManager roles = (RoleManager) getSystemService(ROLE_SERVICE);
            boolean held = roles != null && roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING);
            Toast.makeText(this, held
                            ? "KidsHome назначен приложением фильтрации звонков."
                            : "Роль фильтрации звонков не выдана. Входящие звонки не блокируются.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (requestCode != WALLPAPER_PICK_REQUEST || resultCode != RESULT_OK
                || data == null || data.getData() == null) return;
        Uri source = data.getData();
        File target = new File(getFilesDir(), WALLPAPER_FILE);
        File temporary = new File(getFilesDir(), WALLPAPER_FILE + ".tmp");
        InputStream input = null;
        FileOutputStream output = null;
        try {
            input = getContentResolver().openInputStream(source);
            if (input == null) throw new IOException("Image stream unavailable");
            output = new FileOutputStream(temporary);
            byte[] buffer = new byte[8192];
            int count;
            long copiedBytes = 0L;
            while ((count = input.read(buffer)) != -1) {
                copiedBytes += count;
                if (copiedBytes > MAX_WALLPAPER_BYTES) {
                    throw new IOException("Wallpaper image exceeds 20 MB limit");
                }
                output.write(buffer, 0, count);
            }
            if (copiedBytes == 0L) throw new IOException("Empty image");
            output.flush();
            output.getFD().sync();
            output.close();
            output = null;
            input.close();
            input = null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(temporary.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw new IOException("Unsupported image");
            }
            int sample = 1;
            while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            Bitmap check = BitmapFactory.decodeFile(temporary.getAbsolutePath(), options);
            if (check == null) throw new IOException("Image decode failed");
            check.recycle();
            if (target.exists() && !target.delete()) throw new IOException("Cannot replace wallpaper");
            if (!temporary.renameTo(target)) throw new IOException("Cannot save wallpaper");
            getSharedPreferences(com.benny.openlauncher.util.KidsHomeThemes.PREFS, MODE_PRIVATE)
                    .edit().putBoolean(KEY_CUSTOM_WALLPAPER, true).apply();
            Toast.makeText(this, "Фото сохранено как обои KidsHome.", Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            temporary.delete();
            Toast.makeText(this, "Не удалось сохранить это изображение.", Toast.LENGTH_LONG).show();
        } finally {
            try { if (input != null) input.close(); } catch (IOException ignored) { }
            try { if (output != null) output.close(); } catch (IOException ignored) { }
        }
    }

    // ---- Parental call/SMS configuration ----

    private void showCommunicationSettings() {
        final boolean calls = database.isKidCommEnabled(DatabaseHelper.COMM_CALLS_ENABLED, false);
        final boolean sms = database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false);
        final boolean inbound = database.isKidCommEnabled(DatabaseHelper.COMM_SMS_INBOUND_ENABLED, false);
        final boolean dialpad = database.isKidCommEnabled(DatabaseHelper.COMM_DIALPAD_ENABLED, false);
        final int mode = database.getKidContactMode();
        final boolean defaultSmsHeld = KidsDefaultSmsRole.isHeld(this);
        final int quarantineCount = database.countKidQuarantineEntries();
        final String[] items = {
                "Звонки: " + (calls ? "включены" : "выключены"),
                "SMS: " + (sms ? "включены" : "выключены"),
                "Входящие SMS: " + (inbound ? "включены" : "выключены"),
                "Набор номера: " + (dialpad ? "разрешён" : "отключён"),
                "Режим: " + (mode == KidsCommunicationPolicy.MODE_ALLOWLIST
                        ? "только разрешённые" : "все, кроме запрещённых"),
                "Разрешённые контакты",
                "Запрещённые контакты",
                "Входящие звонки (CallScreeningService)",
                "Роль SMS/MMS по умолчанию: " + (defaultSmsHeld ? "KidsHome" : "не выдана"),
                "Карантин SMS/MMS" + (quarantineCount > 0 ? " (" + quarantineCount + ")" : "")
        };
        new AlertDialog.Builder(this)
                .setTitle("Звонки и SMS")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            if (calls) {
                                database.setKidCommEnabled(
                                        DatabaseHelper.COMM_CALLS_ENABLED, false);
                                showCommunicationSettings();
                            } else {
                                showPermissionExplanation("Разрешение на звонки",
                                        "KidsHome будет звонить только на разрешённые вами номера "
                                                + "через системный вызов ACTION_CALL. Для этого нужно "
                                                + "разрешение «Телефон» (CALL_PHONE). Остальные звонки "
                                                + "внутри KidsHome блокируются, но лаунчер не может "
                                                + "запретить другие приложения-звонки.",
                                        REQUEST_CALL_PERMISSION,
                                        new String[]{Manifest.permission.CALL_PHONE});
                            }
                        } else if (which == 1) {
                            if (sms) {
                                database.setKidCommEnabled(
                                        DatabaseHelper.COMM_SMS_ENABLED, false);
                                database.setKidCommEnabled(
                                        DatabaseHelper.COMM_SMS_INBOUND_ENABLED, false);
                                showCommunicationSettings();
                            } else {
                                showPermissionExplanation("Разрешение на SMS",
                                        "KidsHome будет отправлять SMS только разрешённым номерам "
                                                + "через SmsManager. Для этого нужно разрешение "
                                                + "«SMS» (SEND_SMS). Сообщения хранятся только на "
                                                + "устройстве.",
                                        REQUEST_SMS_PERMISSION,
                                        new String[]{Manifest.permission.SEND_SMS});
                            }
                        } else if (which == 2) {
                            if (inbound) {
                                database.setKidCommEnabled(
                                        DatabaseHelper.COMM_SMS_INBOUND_ENABLED, false);
                                showCommunicationSettings();
                            } else if (!sms) {
                                Toast.makeText(KidsParentActivity.this,
                                        "Сначала включите SMS.", Toast.LENGTH_SHORT).show();
                            } else {
                                showPermissionExplanation("Входящие SMS",
                                        "Чтобы показывать входящие сообщения только от разрешённых "
                                                + "контактов, KidsHome нужно разрешение на приём и "
                                                + "чтение SMS (RECEIVE_SMS и READ_SMS). Сообщения "
                                                + "от других номеров не сохраняются и не показываются "
                                                + "ребёнку.",
                                        REQUEST_SMS_INBOUND_PERMISSION,
                                        new String[]{Manifest.permission.RECEIVE_SMS,
                                                Manifest.permission.READ_SMS});
                            }
                        } else if (which == 3) {
                            database.setKidCommEnabled(DatabaseHelper.COMM_DIALPAD_ENABLED,
                                    !dialpad);
                            showCommunicationSettings();
                        } else if (which == 4) {
                            database.setKidContactMode(
                                    mode == KidsCommunicationPolicy.MODE_ALLOWLIST
                                            ? KidsCommunicationPolicy.MODE_BLOCKLIST
                                            : KidsCommunicationPolicy.MODE_ALLOWLIST);
                            showCommunicationSettings();
                        } else if (which == 5) {
                            showContactRuleManager("allow");
                        } else if (which == 6) {
                            showContactRuleManager("block");
                        } else if (which == 7) {
                            showCallScreeningInfo();
                        } else if (which == 8) {
                            showDefaultSmsRoleInfo();
                        } else if (which == 9) {
                            showQuarantine();
                        }
                    }
                })
                .setNegativeButton("Закрыть", null)
                .show();
        syncDefaultSmsState(false);
    }

    private void showPermissionExplanation(final String title, final String explanation,
                                           final int requestCode, final String[] permissions) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(explanation)
                .setPositiveButton("Разрешить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (!allPermissionsGranted(permissions)) {
                            requestPermissions(permissions, requestCode);
                        } else {
                            applyPermissionResult(requestCode,
                                    allPermissionsGranted(permissions));
                        }
                    }
                })
                .setNegativeButton("Отмена", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (requestCode == REQUEST_CONTACTS_PERMISSION) {
                            String ruleType = pendingContactRule == null
                                    ? "allow" : pendingContactRule;
                            pendingContactRule = null;
                            Toast.makeText(KidsParentActivity.this,
                                    "Без доступа к контактам можно добавлять номера вручную.",
                                    Toast.LENGTH_LONG).show();
                            showContactRuleManager(ruleType);
                        } else {
                            Toast.makeText(KidsParentActivity.this,
                                    "Функция остаётся отключённой.", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .show();
    }

    private boolean allPermissionsGranted(String[] permissions) {
        if (permissions == null) return false;
        for (String permission : permissions) {
            if (!KidsCommsUtils.hasPermission(this, permission)) return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults != null && grantResults.length > 0;
        if (granted) {
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    granted = false;
                    break;
                }
            }
        }
        applyPermissionResult(requestCode, granted);
    }

    private void applyPermissionResult(int requestCode, boolean granted) {
        if (requestCode == REQUEST_CALL_PERMISSION) {
            database.setKidCommEnabled(DatabaseHelper.COMM_CALLS_ENABLED, granted);
            Toast.makeText(this, granted
                            ? "Звонки включены. Добавьте разрешённые контакты."
                            : "Без разрешения «Телефон» звонки остаются отключены.",
                    Toast.LENGTH_LONG).show();
            showCommunicationSettings();
        } else if (requestCode == REQUEST_SMS_PERMISSION) {
            database.setKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, granted);
            if (!granted) {
                database.setKidCommEnabled(
                        DatabaseHelper.COMM_SMS_INBOUND_ENABLED, false);
            }
            Toast.makeText(this, granted
                            ? "SMS включены. Добавьте разрешённые контакты."
                            : "Без разрешения «SMS» отправка сообщений остаётся отключена.",
                    Toast.LENGTH_LONG).show();
            showCommunicationSettings();
        } else if (requestCode == REQUEST_SMS_INBOUND_PERMISSION) {
            boolean smsEnabled = database.isKidCommEnabled(
                    DatabaseHelper.COMM_SMS_ENABLED, false);
            boolean enabled = granted && smsEnabled;
            database.setKidCommEnabled(DatabaseHelper.COMM_SMS_INBOUND_ENABLED, enabled);
            Toast.makeText(this, enabled
                            ? "Входящие SMS включены для разрешённых контактов."
                            : (granted
                                ? "Сначала включите SMS, затем входящие сообщения."
                                : "Без разрешения на SMS входящие сообщения не сохраняются."),
                    Toast.LENGTH_LONG).show();
            showCommunicationSettings();
        } else if (requestCode == REQUEST_CONTACTS_PERMISSION) {
            String ruleType = pendingContactRule == null ? "allow" : pendingContactRule;
            pendingContactRule = null;
            if (granted) {
                showDeviceContactPicker(ruleType);
            } else {
                Toast.makeText(this,
                        "Без доступа к контактам можно добавлять номера вручную.",
                        Toast.LENGTH_LONG).show();
                showContactRuleManager(ruleType);
            }
        } else if (requestCode == REQUEST_DEFAULT_SMS_PERMISSIONS) {
            skipNextResumeWarning = true;
            lastDefaultSmsWarningKey = "";
            syncDefaultSmsState(false);
            List<String> missing = KidsDefaultSmsRole.missingPermissions(this);
            if (missing.isEmpty()) {
                Toast.makeText(this,
                        "Разрешения для SMS и MMS выданы.",
                        Toast.LENGTH_LONG).show();
            } else {
                StringBuilder names = new StringBuilder();
                for (String permission : missing) {
                    if (names.length() > 0) names.append(", ");
                    names.append(KidsDefaultSmsRole.permissionDisplayName(permission));
                }
                Toast.makeText(this,
                        "Не выданы разрешения: " + names + ". Сообщения не будут приниматься.",
                        Toast.LENGTH_LONG).show();
            }
            showDefaultSmsRoleInfo();
        }
    }

    private void showCallScreeningInfo() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Входящие звонки (CallScreeningService)")
                .setNegativeButton("Закрыть", null);
        RoleManager roles = (RoleManager) getSystemService(ROLE_SERVICE);
        boolean available = roles != null
                && roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING);
        boolean held = available && roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING);
        String status = held ? "Сейчас KidsHome назначен приложением фильтрации звонков."
                : (available ? "Роль фильтрации звонков пока не выдана."
                : "На этом устройстве роль фильтрации звонков недоступна.");
        builder.setMessage(status + "\n\nКогда роль выдана, KidsHome отклоняет и скрывает "
                        + "входящие с номерами, запрещёнными текущим режимом "
                        + "(«только разрешённые» или «все, кроме запрещённых»). "
                        + "Экстренные вызовы и входящие на устройстве без роли не контролируются.")
                .setPositiveButton(held ? "Открыть настройки" : "Настроить",
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface dialog, int which) {
                                requestCallScreeningRole();
                            }
                        });
        builder.show();
    }

    private void requestCallScreeningRole() {
        RoleManager roles = (RoleManager) getSystemService(ROLE_SERVICE);
        if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
            if (roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) {
                openCallScreeningSettings();
                return;
            }
            try {
                startActivityForResult(
                        roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING),
                        REQUEST_SCREENING_ROLE);
                return;
            } catch (RuntimeException ignored) { }
        }
        openCallScreeningSettings();
    }

    private void openCallScreeningSettings() {
        Intent intent;
        try {
            intent = new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS);
        } catch (RuntimeException ignored) {
            intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", getPackageName(), null));
        }
        try {
            startActivity(intent);
        } catch (RuntimeException error) {
            try {
                Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                fallback.setData(Uri.fromParts("package", getPackageName(), null));
                startActivity(fallback);
            } catch (RuntimeException ignored) {
                Toast.makeText(this, "Не удалось открыть настройки фильтрации звонков.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---- Default SMS/MMS role, quarantine and Screen Pinning (API 21+) ----

    private void showDefaultSmsRoleInfo() {
        if (!KidsDefaultSmsRole.isSupported(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("Роль SMS/MMS по умолчанию")
                    .setMessage("На этом устройстве роль приложения SMS/MMS по умолчанию "
                            + "недоступна (нужны Android 5.0+ и поддержка телефонии).\n\n"
                            + "KidsHome работает в режиме наблюдателя: он может сохранять "
                            + "входящие SMS от разрешённых контактов, но не может блокировать "
                            + "или скрывать сообщения от других отправителей. Входящие MMS "
                            + "в этом режиме не фильтруются.")
                    .setPositiveButton("Понятно", null)
                    .show();
            return;
        }
        final boolean held = KidsDefaultSmsRole.isHeld(this);
        final boolean available = KidsDefaultSmsRole.isRoleAvailable(this);
        final boolean sms = database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false);
        final boolean inbound = database.isKidCommEnabled(
                DatabaseHelper.COMM_SMS_INBOUND_ENABLED, false);
        final List<String> missing = KidsDefaultSmsRole.missingPermissions(this);
        StringBuilder message = new StringBuilder();
        message.append("Роль приложения SMS/MMS по умолчанию (Android 5.0+, API 21+) позволяет "
                + "KidsHome принимать входящие SMS и MMS вместо системного приложения:")
                .append("\n• сообщения от разрешённых контактов сохраняются в переписке KidsHome;")
                .append("\n• SMS/MMS от запрещённых отправителей не записываются в системное "
                        + "хранилище и не показываются ребёнку, а сохраняются в карантине для "
                        + "родителя (для MMS — только метаданные, вложение скачивается по "
                        + "вашему запросу);")
                .append("\n• если SMS или входящие SMS выключены, но роль остаётся у KidsHome, "
                        + "все входящие SMS и MMS передаются в системное хранилище без фильтрации.")
                .append("\n\nИсходящие MMS не поддерживаются. Без этой роли KidsHome остаётся "
                        + "наблюдателем: SMS_RECEIVED не закрывает доступ к сообщениям другим "
                        + "приложениям, а входящие MMS не обрабатываются.")
                .append("\n\nСтатус роли: ").append(held ? "выдана KidsHome"
                        : (available ? "не выдана" : "недоступна на устройстве"))
                .append("\nSMS: ").append(sms ? "включены" : "выключены")
                .append(", входящие SMS: ").append(inbound ? "включены" : "выключены");
        if (held && (!sms || !inbound)) {
            message.append("\nВнимание: роль удерживается при выключенных SMS/входящих — "
                    + "сейчас действует pass-through без фильтрации.");
        }
        if (missing.isEmpty()) {
            message.append("\nРазрешения: все необходимые выданы.");
        } else {
            message.append("\nНе хватает разрешений: ");
            for (int i = 0; i < missing.size(); i++) {
                if (i > 0) message.append(", ");
                message.append(KidsDefaultSmsRole.permissionDisplayName(missing.get(i)));
            }
            message.append(held ? "."
                    : ". Они запрашиваются только после выдачи роли и объяснения.");
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Роль SMS/MMS по умолчанию")
                .setMessage(message.toString())
                .setNegativeButton("Закрыть", null);
        if (held) {
            builder.setPositiveButton("Настройки Android", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    KidsDefaultSmsRole.openDefaultSmsSettings(KidsParentActivity.this);
                }
            });
            builder.setNeutralButton("Разрешения", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    showDefaultSmsPermissionExplanation();
                }
            });
        } else if (available) {
            builder.setPositiveButton("Выдать роль", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    requestDefaultSmsRole();
                }
            });
        }
        builder.show();
    }

    private void requestDefaultSmsRole() {
        if (!KidsDefaultSmsRole.isSupported(this)) return;
        Intent intent = KidsDefaultSmsRole.createRequestIntent(this);
        if (intent == null) {
            KidsDefaultSmsRole.openDefaultSmsSettings(this);
            return;
        }
        try {
            startActivityForResult(intent, REQUEST_DEFAULT_SMS_ROLE);
        } catch (RuntimeException error) {
            KidsDefaultSmsRole.openDefaultSmsSettings(this);
        }
    }

    private void showDefaultSmsPermissionExplanation() {
        if (!KidsDefaultSmsRole.isHeld(this)) {
            Toast.makeText(this,
                    "Сначала назначьте KidsHome приложением SMS/MMS по умолчанию.",
                    Toast.LENGTH_LONG).show();
            showDefaultSmsRoleInfo();
            return;
        }
        final List<String> missing = KidsDefaultSmsRole.missingPermissions(this);
        if (missing.isEmpty()) {
            Toast.makeText(this, "Все разрешения для SMS и MMS уже выданы.",
                    Toast.LENGTH_SHORT).show();
            showDefaultSmsRoleInfo();
            return;
        }
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < missing.size(); i++) {
            if (i > 0) list.append(", ");
            list.append(KidsDefaultSmsRole.permissionDisplayName(missing.get(i)));
        }
        new AlertDialog.Builder(this)
                .setTitle("Разрешения для SMS и MMS")
                .setMessage("KidsHome нужны разрешения: " + list + ".\n\n"
                        + "Приём SMS, MMS и WAP-push нужен для получения входящих сообщений. "
                        + "Чтение SMS — чтобы записывать и показывать сообщения в системном "
                        + "хранилище. Отправка SMS используется только для разрешённых "
                        + "контактов из экрана переписки KidsHome.\n\n"
                        + "Разрешения запрашиваются только после этого объяснения. Если "
                        + "отказаться, входящие сообщения не будут приниматься.")
                .setPositiveButton("Разрешить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        requestPermissions(missing.toArray(new String[missing.size()]),
                                REQUEST_DEFAULT_SMS_PERMISSIONS);
                    }
                })
                .setNegativeButton("Не сейчас", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        showDefaultSmsRoleInfo();
                    }
                })
                .show();
    }

    private void showQuarantine() {
        final List<DatabaseHelper.KidQuarantineEntry> entries =
                database.getKidQuarantineEntries();
        if (entries.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("Карантин SMS/MMS")
                    .setMessage("Карантин пуст. Сюда попадают SMS и MMS от отправителей, "
                            + "запрещённых правилами, пока KidsHome исполняет роль приложения "
                            + "SMS/MMS по умолчанию. Такие сообщения не записываются в "
                            + "системное хранилище и не показываются ребёнку.")
                    .setPositiveButton("Понятно", null)
                    .show();
            return;
        }
        final String[] labels = new String[entries.size()];
        SimpleDateFormat format = new SimpleDateFormat("dd.MM HH:mm",
                java.util.Locale.getDefault());
        for (int i = 0; i < entries.size(); i++) {
            DatabaseHelper.KidQuarantineEntry entry = entries.get(i);
            String prefix = DatabaseHelper.QUARANTINE_TYPE_MMS.equals(entry.messageType)
                    ? "[MMS] " : "[SMS] ";
            String sender = entry.sender == null || entry.sender.trim().length() == 0
                    ? "неизвестный отправитель" : entry.sender.trim();
            String brief;
            if (DatabaseHelper.QUARANTINE_TYPE_MMS.equals(entry.messageType)) {
                brief = entry.subject != null && entry.subject.trim().length() > 0
                        ? entry.subject.trim() : quarantineStateLabel(entry);
            } else {
                brief = entry.body == null ? "" : entry.body;
            }
            brief = brief.replace('\n', ' ').replace('\r', ' ').trim();
            if (brief.length() > 40) brief = brief.substring(0, 40) + "…";
            labels[i] = prefix + format.format(new Date(entry.timestamp)) + " · "
                    + sender + (brief.length() > 0 ? " · " + brief : "");
        }
        new AlertDialog.Builder(this)
                .setTitle("Карантин SMS/MMS (" + entries.size() + ")")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which < 0 || which >= entries.size()) return;
                        showQuarantineEntry(entries.get(which).id);
                    }
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private String quarantineStateLabel(DatabaseHelper.KidQuarantineEntry entry) {
        String state = entry.downloadState == null ? DatabaseHelper.QUARANTINE_STATE_NONE
                : entry.downloadState;
        if (DatabaseHelper.QUARANTINE_STATE_DOWNLOADED.equals(state)) {
            return "вложение загружено";
        }
        if (DatabaseHelper.QUARANTINE_STATE_DOWNLOADING.equals(state)) {
            return "загрузка…";
        }
        if (DatabaseHelper.QUARANTINE_STATE_FAILED.equals(state)) {
            return "ошибка загрузки";
        }
        if (DatabaseHelper.QUARANTINE_STATE_EXPIRED.equals(state)) {
            return "срок действия истёк";
        }
        return "вложение не загружено";
    }

    private void showQuarantineEntry(final long id) {
        final DatabaseHelper.KidQuarantineEntry entry = database.getKidQuarantineEntry(id);
        if (entry == null) {
            showQuarantine();
            return;
        }
        final boolean isMms = DatabaseHelper.QUARANTINE_TYPE_MMS.equals(entry.messageType);
        final long now = System.currentTimeMillis();
        final String state = entry.downloadState == null ? DatabaseHelper.QUARANTINE_STATE_NONE
                : entry.downloadState;
        final boolean downloaded = DatabaseHelper.QUARANTINE_STATE_DOWNLOADED.equals(state);
        final boolean downloading = DatabaseHelper.QUARANTINE_STATE_DOWNLOADING.equals(state);
        final boolean expired = DatabaseHelper.QUARANTINE_STATE_EXPIRED.equals(state)
                || (!downloaded && !downloading
                && entry.expiryMs > 0L && entry.expiryMs <= now);
        final boolean canDownload = isMms && !downloaded && !downloading && !expired;

        StringBuilder message = new StringBuilder();
        SimpleDateFormat format = new SimpleDateFormat("dd.MM.yyyy HH:mm",
                java.util.Locale.getDefault());
        message.append("Отправитель: ")
                .append(entry.sender == null || entry.sender.trim().length() == 0
                        ? "неизвестный" : entry.sender.trim())
                .append("\nПолучено: ").append(format.format(new Date(entry.timestamp)))
                .append("\nПричина: запрещённый отправитель\n");
        if (!isMms) {
            message.append("\nТекст сообщения:\n").append(entry.body == null ? "" : entry.body);
        } else {
            if (entry.subject != null && entry.subject.trim().length() > 0) {
                message.append("\nТема: ").append(entry.subject.trim());
            }
            if (entry.sizeBytes > 0L) {
                message.append("\nРазмер: ").append(formatSize(entry.sizeBytes));
            }
            message.append("\n\n");
            if (downloaded) {
                message.append("Вложение загружено по запросу родителя и хранится только в "
                        + "приватном хранилище KidsHome.\n");
                if (entry.summary != null && entry.summary.length() > 0) {
                    message.append(entry.summary);
                }
            } else if (downloading) {
                message.append("Загрузка MMS выполняется…");
            } else if (DatabaseHelper.QUARANTINE_STATE_FAILED.equals(state)) {
                message.append("Не удалось скачать MMS");
                if (entry.downloadError != null && entry.downloadError.length() > 0) {
                    message.append(": ").append(entry.downloadError);
                } else {
                    message.append(".");
                }
            } else if (expired) {
                message.append("Срок действия MMS истёк, загрузка недоступна.");
            } else {
                message.append("Вложение не загружено. Автоматическая загрузка отключена: "
                        + "MMS можно скачать только по вашему запросу.");
            }
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(isMms ? "MMS в карантине" : "SMS в карантине")
                .setMessage(message.toString());
        if (canDownload) {
            builder.setPositiveButton("Скачать MMS", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    if (requestQuarantineDownload(entry)) {
                        Toast.makeText(KidsParentActivity.this,
                                "Загрузка MMS запущена. Статус появится в карантине.",
                                Toast.LENGTH_LONG).show();
                    }
                    showQuarantineEntry(entry.id);
                }
            });
            builder.setNeutralButton("Удалить", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    confirmDeleteQuarantine(entry);
                }
            });
            builder.setNegativeButton("Назад", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    showQuarantine();
                }
            });
        } else if (isMms && (downloaded || expired || downloading)) {
            if (!downloading) {
                builder.setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (expired && !downloaded) {
                            database.updateKidQuarantineDownload(entry.id,
                                    DatabaseHelper.QUARANTINE_STATE_EXPIRED, "", "", "");
                        }
                        confirmDeleteQuarantine(entry);
                    }
                });
            }
            builder.setNegativeButton("Назад", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    showQuarantine();
                }
            });
        } else {
            builder.setPositiveButton(isMms ? "Обновить" : "Удалить",
                    new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            if (isMms) {
                                showQuarantineEntry(entry.id);
                            } else {
                                confirmDeleteQuarantine(entry);
                            }
                        }
                    });
            builder.setNegativeButton("Назад", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    showQuarantine();
                }
            });
        }
        builder.show();
    }

    private boolean requestQuarantineDownload(DatabaseHelper.KidQuarantineEntry entry) {
        if (entry == null) return false;
        if (!KidsDefaultSmsRole.isSupported(this) || !KidsDefaultSmsRole.isHeld(this)) {
            Toast.makeText(this,
                    "Чтобы скачать MMS из карантина, назначьте KidsHome приложением "
                            + "SMS/MMS по умолчанию.",
                    Toast.LENGTH_LONG).show();
            return false;
        }
        if (entry.expiryMs > 0L && entry.expiryMs <= System.currentTimeMillis()) {
            database.updateKidQuarantineDownload(entry.id,
                    DatabaseHelper.QUARANTINE_STATE_EXPIRED, "", "", "");
            Toast.makeText(this, "Срок действия MMS истёк.", Toast.LENGTH_LONG).show();
            return false;
        }
        if (entry.contentLocation == null || entry.contentLocation.trim().length() == 0) {
            database.updateKidQuarantineDownload(entry.id,
                    DatabaseHelper.QUARANTINE_STATE_FAILED,
                    "В уведомлении MMS нет адреса для загрузки.", "", "");
            Toast.makeText(this, "Не удалось запустить загрузку MMS.", Toast.LENGTH_LONG).show();
            return false;
        }
        database.updateKidQuarantineDownload(entry.id,
                DatabaseHelper.QUARANTINE_STATE_DOWNLOADING, "", "", "");
        KidsMmsFileStore.deletePrivateFile(this,
                KidsMmsFileStore.quarantineFile(this, entry.id).getAbsolutePath());
        boolean started = KidsMmsDownloader.start(this, KidsMmsDownloader.KIND_QUARANTINE,
                0, entry.id, entry.sender, entry.timestamp, entry.contentLocation,
                entry.subscriptionId);
        if (!started) {
            DatabaseHelper.KidQuarantineEntry fresh = database.getKidQuarantineEntry(entry.id);
            if (fresh == null || !DatabaseHelper.QUARANTINE_STATE_FAILED.equals(
                    fresh.downloadState)) {
                database.updateKidQuarantineDownload(entry.id,
                        DatabaseHelper.QUARANTINE_STATE_FAILED,
                        "Не удалось запустить загрузку MMS.", "", "");
            }
            Toast.makeText(this, "Не удалось запустить загрузку MMS.", Toast.LENGTH_LONG).show();
            return false;
        }
        return true;
    }

    private void confirmDeleteQuarantine(final DatabaseHelper.KidQuarantineEntry entry) {
        if (entry == null) return;
        new AlertDialog.Builder(this)
                .setTitle("Удалить сообщение?")
                .setMessage("Сообщение и загруженное вложение будут удалены из карантина "
                        + "KidsHome безвозвратно.")
                .setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        DatabaseHelper.KidQuarantineEntry fresh =
                                database.getKidQuarantineEntry(entry.id);
                        String localPath = fresh == null ? entry.localPath : fresh.localPath;
                        database.deleteKidQuarantineEntry(entry.id);
                        KidsMmsFileStore.deletePrivateFile(
                                KidsParentActivity.this, localPath);
                        Toast.makeText(KidsParentActivity.this,
                                "Удалено из карантина.", Toast.LENGTH_SHORT).show();
                        showQuarantine();
                    }
                })
                .setNegativeButton("Отмена", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        showQuarantineEntry(entry.id);
                    }
                })
                .show();
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024L) return bytes + " Б";
        if (bytes < 1024L * 1024L) {
            return String.format(java.util.Locale.US, "%.1f КБ", bytes / 1024.0);
        }
        return String.format(java.util.Locale.US, "%.1f МБ",
                bytes / (1024.0 * 1024.0));
    }

    private void showSecurityGuidance() {
        final boolean pinned = KidsScreenPinning.isPinned(this);
        final boolean autoPin = KidsScreenPinning.isAutoPinEnabled(this);
        final boolean secure = KidsScreenPinning.isDeviceSecure(this);
        final String[] items = {
                "Закрепить KidsHome сейчас",
                "Автозакрепление при открытии KidsHome: "
                        + (autoPin ? "включено" : "выключено"),
                "Настройки безопасности Android (Закрепление экрана)",
                "Настройки уведомлений",
                "Как работает закрепление и ограничения"
        };
        new AlertDialog.Builder(this)
                .setTitle("Безопасность и закрепление экрана")
                .setMessage("Сейчас: " + (pinned ? "экран закреплён" : "экран не закреплён")
                        + ". Блокировка устройства (PIN, графический ключ или пароль): "
                        + (secure ? "настроена" : "не настроена") + ".")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            confirmPinKidsHome();
                        } else if (which == 1) {
                            if (autoPin) {
                                KidsScreenPinning.setAutoPinEnabled(
                                        KidsParentActivity.this, false);
                                Toast.makeText(KidsParentActivity.this,
                                        "Автозакрепление выключено.",
                                        Toast.LENGTH_SHORT).show();
                            } else {
                                KidsScreenPinning.setAutoPinEnabled(
                                        KidsParentActivity.this, true);
                                Toast.makeText(KidsParentActivity.this,
                                        "Автозакрепление включено: при каждом открытии KidsHome "
                                                + "экран будет закрепляться. Для выхода "
                                                + "используйте родительский PIN.",
                                        Toast.LENGTH_LONG).show();
                            }
                            showSecurityGuidance();
                        } else if (which == 2) {
                            openSecuritySettings();
                        } else if (which == 3) {
                            openNotificationSettings();
                        } else if (which == 4) {
                            showPinningExplanation();
                        }
                    }
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void confirmPinKidsHome() {
        String message = "Перед закреплением включите в настройках безопасности Android "
                + "«Закрепление экрана» и «Спрашивать PIN перед снятием закрепления». Для этого "
                + "на устройстве должна быть блокировка экрана (PIN, графический ключ или пароль).\n\n"
                + (KidsScreenPinning.isDeviceSecure(this) ? ""
                : "Сейчас блокировка экрана не настроена: система может не запрашивать PIN "
                + "при снятии закрепления.\n\n")
                + "После подтверждения откроется экран ребёнка в режиме закрепления. Чтобы "
                + "выйти, родитель должен долго нажать на заголовок «Мой мир» в KidsHome и "
                + "ввести родительский PIN, либо снять закрепление системным способом "
                + "(удерживайте «Обзор» и «Назад»).\n\n"
                + "Закрепление экрана — не полноценный киоск: оно не заменяет Device Owner/DPC, "
                + "экстренные вызовы и системные функции не блокируются.";
        new AlertDialog.Builder(this)
                .setTitle("Закрепить KidsHome?")
                .setMessage(message)
                .setPositiveButton("Закрепить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        KidsScreenPinning.requestPinOnce(KidsParentActivity.this);
                        try {
                            Intent home = new Intent(KidsParentActivity.this,
                                    KidsHomeActivity.class);
                            home.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                            startActivity(home);
                        } catch (RuntimeException error) {
                            Toast.makeText(KidsParentActivity.this,
                                    "Не удалось открыть KidsHome.",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        finish();
                    }
                })
                .setNeutralButton("Настройки безопасности", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        openSecuritySettings();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showPinningExplanation() {
        new AlertDialog.Builder(this)
                .setTitle("Закрепление экрана и ограничения")
                .setMessage("KidsHome — лаунчер с добросовестным (best-effort) ограничением. "
                        + "Он не может надёжно скрыть шторку уведомлений, системные настройки, "
                        + "другие приложения, системный экран звонка или экстренные вызовы "
                        + "и не заменяет Device Owner/DPC.\n\n"
                        + "Дополнительный барьер — встроенное «Закрепление экрана» (Screen "
                        + "Pinning, Android 5.0+). Включите его в настройках безопасности "
                        + "Android и добавьте «Спрашивать PIN перед снятием закрепления»; "
                        + "затем нажмите «Закрепить KidsHome сейчас» или включите "
                        + "автозакрепление. Пока экран закреплён, выход из меню недавних "
                        + "приложений требует разблокировки устройства, а выход в настройки "
                        + "KidsHome — родительского PIN (долгое нажатие на заголовок «Мой мир»).\n\n"
                        + "На разных прошивках путь к настройкам закрепления и поведение "
                        + "системных кнопок могут отличаться; экстренные вызовы не блокируются. "
                        + "Для ограничений времени обязательно включите уведомления "
                        + "(на Android 10+ уведомление возвращает в KidsHome) и доступ "
                        + "к статистике использования.")
                .setPositiveButton("Настройки безопасности", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        openSecuritySettings();
                    }
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    private void openSecuritySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
        } catch (RuntimeException error) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (RuntimeException ignored) {
                Toast.makeText(this, "Не удалось открыть настройки безопасности.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---- Parent contact allow/block list editor ----

    private void showContactManager() {
        showContactRuleManager("allow");
    }

    private void showContactRuleManager(final String ruleType) {
        final boolean allow = "allow".equals(ruleType);
        final List<DatabaseHelper.KidContact> contacts = allow
                ? database.getKidAllowedContacts()
                : database.getKidBlockedContacts();
        final String[] labels = new String[contacts.size()];
        for (int i = 0; i < contacts.size(); i++) {
            DatabaseHelper.KidContact contact = contacts.get(i);
            labels[i] = contact.displayName + " — " + contact.phoneNumber;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(allow ? "Разрешённые контакты" : "Запрещённые контакты");
        if (labels.length == 0) {
            builder.setMessage(allow
                    ? "Список пуст. Добавьте контакты, которым ребёнку разрешено звонить или писать из KidsHome."
                    : "Список пуст. В режиме «все, кроме запрещённых» звонки и SMS на эти номера будут блокироваться.");
        } else {
            builder.setItems(labels, new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    if (which < 0 || which >= contacts.size()) return;
                    final DatabaseHelper.KidContact selected = contacts.get(which);
                    new AlertDialog.Builder(KidsParentActivity.this)
                            .setTitle(selected.displayName)
                            .setMessage(selected.phoneNumber)
                            .setPositiveButton(allow ? "Удалить из разрешённых"
                                    : "Удалить из запрещённых",
                                    new DialogInterface.OnClickListener() {
                                        @Override public void onClick(DialogInterface d, int w) {
                                            if (allow) {
                                                database.deleteKidAllowedContact(selected.phoneNumber);
                                            } else {
                                                database.deleteKidBlockedContact(selected.phoneNumber);
                                            }
                                            showContactRuleManager(ruleType);
                                        }
                                    })
                            .setNegativeButton("Назад", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    showContactRuleManager(ruleType);
                                }
                            }).show();
                }
            });
        }
        builder.setPositiveButton("Добавить", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface dialog, int which) {
                showAddContactDialog(ruleType);
            }
        });
        builder.setNeutralButton("Из контактов", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface dialog, int which) {
                ensureReadContactsForPicker(ruleType);
            }
        });
        builder.setNegativeButton("Закрыть", null);
        builder.show();
    }

    private void ensureReadContactsForPicker(final String ruleType) {
        if (KidsCommsUtils.hasPermission(this, Manifest.permission.READ_CONTACTS)) {
            showDeviceContactPicker(ruleType);
            return;
        }
        pendingContactRule = ruleType;
        showPermissionExplanation("Доступ к контактам",
                "KidsHome прочитает список контактов только на этом устройстве, чтобы вы "
                        + "выбрали номер для списка. Данные не отправляются в сеть и не передаются "
                        + "третьим лицам.",
                REQUEST_CONTACTS_PERMISSION,
                new String[]{Manifest.permission.READ_CONTACTS});
    }

    private void showDeviceContactPicker(final String ruleType) {
        final List<KidsCommsUtils.DeviceContact> contacts =
                KidsCommsUtils.loadDeviceContacts(this, 300);
        if (contacts.isEmpty()) {
            Toast.makeText(this, "Контакты не найдены или доступ к контактам не разрешён.",
                    Toast.LENGTH_LONG).show();
            showContactRuleManager(ruleType);
            return;
        }
        final String[] labels = new String[contacts.size()];
        for (int i = 0; i < contacts.size(); i++) {
            KidsCommsUtils.DeviceContact contact = contacts.get(i);
            labels[i] = contact.displayName + " — " + contact.phoneNumber;
        }
        new AlertDialog.Builder(this)
                .setTitle("allow".equals(ruleType)
                        ? "Выбрать разрешённый контакт" : "Выбрать запрещённый контакт")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (which < 0 || which >= contacts.size()) return;
                        KidsCommsUtils.DeviceContact contact = contacts.get(which);
                        if (database.saveKidContactRule(ruleType, contact.displayName,
                                contact.phoneNumber)) {
                            Toast.makeText(KidsParentActivity.this,
                                    "Контакт добавлен.", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(KidsParentActivity.this,
                                    "Не удалось сохранить контакт.", Toast.LENGTH_LONG).show();
                        }
                        showContactRuleManager(ruleType);
                    }
                })
                .setNegativeButton("Назад", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        showContactRuleManager(ruleType);
                    }
                })
                .show();
    }

    private void showAddContactDialog(final String ruleType) {
        final boolean allow = "allow".equals(ruleType);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(4));
        final EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint("Имя контакта");
        final EditText phone = new EditText(this);
        phone.setSingleLine(true);
        phone.setInputType(InputType.TYPE_CLASS_PHONE);
        phone.setHint("Номер телефона");
        form.addView(name);
        form.addView(phone);
        new AlertDialog.Builder(this)
                .setTitle(allow ? "Новый разрешённый контакт" : "Новый запрещённый контакт")
                .setMessage("Введите имя и номер вручную. Данные хранятся только в KidsHome.")
                .setView(form)
                .setPositiveButton("Сохранить", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (database.saveKidContactRule(ruleType, name.getText().toString(),
                                phone.getText().toString())) {
                            Toast.makeText(KidsParentActivity.this,
                                    "Контакт добавлен.", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(KidsParentActivity.this,
                                    "Укажите корректный номер (не менее 3 цифр).",
                                    Toast.LENGTH_LONG).show();
                        }
                        showContactRuleManager(ruleType);
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void loadLaunchableApps() {
        launchableApps.clear();
        Intent query = new Intent(Intent.ACTION_MAIN);
        query.addCategory(Intent.CATEGORY_LAUNCHER);
        launchableApps.addAll(getPackageManager().queryIntentActivities(query, 0));
        java.util.Collections.sort(launchableApps, new java.util.Comparator<ResolveInfo>() {
            @Override public int compare(ResolveInfo a, ResolveInfo b) {
                return a.loadLabel(getPackageManager()).toString().compareToIgnoreCase(
                        b.loadLabel(getPackageManager()).toString());
            }
        });
    }

    private void populateAppList(boolean preservePending) {
        Map<String, Boolean> pending = new HashMap<>();
        if (preservePending) {
            for (Map.Entry<String, CheckBox> entry : appChecks.entrySet()) {
                pending.put(entry.getKey(), entry.getValue().isChecked());
            }
        }
        appList.removeAllViews();
        appChecks.clear();
        Set<String> approved = new HashSet<>(
                database.getKidAllowedAppComponentsForGroup(selectedGroupId));
        String filter = searchInput == null ? "" : searchInput.getText().toString()
                .trim().toLowerCase(java.util.Locale.getDefault());
        for (ResolveInfo info : launchableApps) {
            if (info.activityInfo == null) continue;
            CharSequence appLabel = info.loadLabel(getPackageManager());
            boolean matchesFilter = appLabel.toString()
                    .toLowerCase(java.util.Locale.getDefault()).contains(filter);
            final String component = info.activityInfo.packageName + "/" + info.activityInfo.name;
            CheckBox check = new CheckBox(this);
            check.setText(appLabel);
            check.setTextSize(17);
            check.setMinHeight(dp(52));
            check.setCompoundDrawablePadding(dp(10));
            try {
                check.setCompoundDrawablesWithIntrinsicBounds(
                        info.loadIcon(getPackageManager()), null, null, null);
            } catch (RuntimeException ignored) { }
            check.setChecked(pending.containsKey(component)
                    ? pending.get(component) : approved.contains(component));
            appChecks.put(component, check);
            if (matchesFilter) {
                appList.addView(check, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
        }
    }

    private void saveCurrentGroup() {
        List<String> selected = new ArrayList<>();
        for (ResolveInfo info : launchableApps) {
            if (info.activityInfo == null) continue;
            String component = info.activityInfo.packageName + "/" + info.activityInfo.name;
            CheckBox check = appChecks.get(component);
            if (check != null && check.isChecked()) selected.add(component);
        }
        database.replaceKidAllowedAppsForGroup(selectedGroupId, selected);
        Toast.makeText(this, "Разрешения сохранены.", Toast.LENGTH_SHORT).show();
    }

    // ---- Remote sync client: pairing and manual sync (stage 8) ----

    private void showRemoteSyncDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), dp(4));

        final TextView status = new TextView(this);
        status.setTextSize(14);
        status.setTextColor(0xff263653);
        content.addView(status);

        final Button enrollButton = new Button(this);
        enrollButton.setText("Привязать по коду");
        enrollButton.setTextSize(14);
        content.addView(enrollButton);

        final Button syncButton = new Button(this);
        syncButton.setText("Синхронизировать сейчас");
        syncButton.setTextSize(14);
        content.addView(syncButton);

        final Button unenrollButton = new Button(this);
        unenrollButton.setText("Отвязать устройство");
        unenrollButton.setTextSize(14);
        content.addView(unenrollButton);

        final Runnable refresh = new Runnable() {
            @Override public void run() {
                boolean enrolled = KidsSyncManager.isEnrolled(database);
                StringBuilder builder = new StringBuilder();
                if (enrolled) {
                    builder.append("Устройство привязано к семье.\nID: ")
                            .append(database.getKidDeviceId());
                    builder.append("\nВерсия политики: ").append(database.getKidPolicyVersion());
                    long lastSync = database.getKidLastSyncAt();
                    builder.append("\nПоследняя синхронизация: ");
                    builder.append(lastSync > 0
                            ? new SimpleDateFormat("dd.MM.yyyy HH:mm",
                                    java.util.Locale.getDefault()).format(new Date(lastSync))
                            : "ещё не было");
                    String error = database.getKidLastSyncError();
                    if (error != null && error.length() > 0) {
                        builder.append("\nОшибка: ").append(error);
                    }
                } else {
                    builder.append("Устройство не привязано — онлайн-функции выключены.\n")
                            .append("Введите 8-значный код привязки из MAX-бота или ")
                            .append("админ-кабинета (действует 10 минут).");
                }
                status.setText(builder.toString());
                enrollButton.setVisibility(enrolled ? View.GONE : View.VISIBLE);
                syncButton.setVisibility(enrolled ? View.VISIBLE : View.GONE);
                unenrollButton.setVisibility(enrolled ? View.VISIBLE : View.GONE);
            }
        };
        refresh.run();

        enrollButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showRemoteSyncEnrollDialog(refresh); }
        });
        syncButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                syncButton.setEnabled(false);
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String error = KidsSyncManager.syncOnce(
                                KidsParentActivity.this, database);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                syncButton.setEnabled(true);
                                Toast.makeText(KidsParentActivity.this,
                                        error == null ? "Синхронизация выполнена." : error,
                                        Toast.LENGTH_LONG).show();
                                refresh.run();
                            }
                        });
                    }
                }).start();
            }
        });
        unenrollButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                new AlertDialog.Builder(KidsParentActivity.this)
                        .setTitle("Отвязать устройство")
                        .setMessage("Устройство перестанет получать политику с сервера; "
                                + "локальные настройки останутся. Продолжить?")
                        .setPositiveButton("Отвязать", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface dialog, int which) {
                                new Thread(new Runnable() {
                                    @Override public void run() {
                                        KidsSyncManager.unenroll(
                                                KidsParentActivity.this, database);
                                        runOnUiThread(new Runnable() {
                                            @Override public void run() {
                                                Toast.makeText(KidsParentActivity.this,
                                                        "Устройство отвязано.",
                                                        Toast.LENGTH_LONG).show();
                                                refresh.run();
                                            }
                                        });
                                    }
                                }).start();
                            }
                        })
                        .setNegativeButton("Отмена", null)
                        .show();
            }
        });

        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        new AlertDialog.Builder(this)
                .setTitle("Синхронизация с сервером")
                .setView(scroll)
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private void showRemoteSyncEnrollDialog(final Runnable refresh) {
        final EditText codeInput = new EditText(this);
        codeInput.setSingleLine(true);
        codeInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        codeInput.setHint("Код привязки (8 цифр)");
        new AlertDialog.Builder(this)
                .setTitle("Код привязки")
                .setMessage("Код создаётся родителем в MAX-боте или администратором в "
                        + "админ-кабинете и действует 10 минут.")
                .setView(codeInput)
                .setPositiveButton("Привязать", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        final String code = codeInput.getText().toString().trim();
                        if (!KidsSyncPolicy.isValidPairingCode(code)) {
                            Toast.makeText(KidsParentActivity.this,
                                    "Введите 8 цифр кода привязки.", Toast.LENGTH_LONG).show();
                            return;
                        }
                        Toast.makeText(KidsParentActivity.this, "Привязка…",
                                Toast.LENGTH_SHORT).show();
                        new Thread(new Runnable() {
                            @Override public void run() {
                                String error = KidsSyncManager.enroll(
                                        KidsParentActivity.this, database, code);
                                if (error == null) {
                                    KidsSyncScheduler.schedulePeriodic(KidsParentActivity.this);
                                    String syncError = KidsSyncManager.syncOnce(
                                            KidsParentActivity.this, database);
                                    if (syncError != null) {
                                        error = "Привязано, но синхронизация не удалась: "
                                                + syncError;
                                    }
                                }
                                final String result = error;
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        Toast.makeText(KidsParentActivity.this,
                                                result == null ? "Устройство привязано." : result,
                                                Toast.LENGTH_LONG).show();
                                        refresh.run();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ---- Remote policy: internet and time per approved application (stage 3) ----

    private void showRemotePolicyEditor() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(8));

        final Button onlineToggle = new Button(this);
        onlineToggle.setTextSize(14);
        final TextView onlineHint = new TextView(this);
        onlineHint.setTextSize(13);
        onlineHint.setTextColor(0xff4b5870);
        final Runnable refreshOnline = new Runnable() {
            @Override public void run() {
                boolean enabled = database.isKidOnlineAccessEnabled();
                onlineToggle.setText(enabled
                        ? "Онлайн-доступ: ВКЛЮЧЁН (нажмите, чтобы выключить)"
                        : "Онлайн-доступ: ВЫКЛЮЧЕН (нажмите, чтобы включить)");
                onlineHint.setText(enabled
                        ? "Интернет получают только приложения с отметкой «Разрешить интернет»."
                        : "Интернет запрещён всем приложениям, даже отмеченным «Разрешить интернет».");
            }
        };
        refreshOnline.run();
        onlineToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                database.setKidOnlineAccessEnabled(!database.isKidOnlineAccessEnabled());
                refreshOnline.run();
                KidsNetworkGuardService.refreshIfRunning(KidsParentActivity.this);
            }
        });
        content.addView(onlineToggle, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));
        content.addView(onlineHint);

        final Button syncInterval = new Button(this);
        syncInterval.setTextSize(14);
        syncInterval.setText("Интервал синхронизации: " + database.getKidSyncIntervalMinutes() + " мин");
        syncInterval.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { showSyncIntervalPicker(syncInterval); }
        });
        content.addView(syncInterval, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48)));

        TextView listTitle = new TextView(this);
        listTitle.setText("Приложения (нажмите, чтобы настроить)");
        listTitle.setTextSize(16);
        listTitle.setTextColor(0xff263653);
        listTitle.setPadding(0, dp(10), 0, dp(4));
        content.addView(listTitle);

        List<String> components = database.getKidAllowedAppComponents();
        if (components.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Сначала отметьте разрешённые приложения в списке ниже и нажмите «Сохранить разрешения».");
            empty.setTextSize(14);
            empty.setTextColor(0xff4b5870);
            content.addView(empty);
        }
        for (final String component : components) {
            final String label = resolveAppLabel(component);
            int slash = component.indexOf('/');
            String pkg = slash > 0 ? component.substring(0, slash) : component;
            String act = slash > 0 ? component.substring(slash + 1) : "";
            DatabaseHelper.KidAppPolicy policy = database.getKidAppPolicy(pkg, act);
            Button row = new Button(this);
            row.setAllCaps(false);
            row.setTextSize(14);
            row.setText(label + "\n" + policySummary(policy));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) { showAppPolicyDialog(component, label); }
            });
            content.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        new AlertDialog.Builder(this)
                .setTitle("Интернет и время приложений")
                .setView(scroll)
                .setPositiveButton("Готово", null)
                .show();
    }

    private String policySummary(DatabaseHelper.KidAppPolicy policy) {
        String time;
        if (KidsRemotePolicy.TIME_MODE_UNLIMITED.equals(policy.timeMode)) {
            time = "без ограничения (общий лимит и расписания действуют)";
        } else if (KidsRemotePolicy.TIME_MODE_LIMITED.equals(policy.timeMode)) {
            time = "лимит " + policy.dailyMinutes + " мин/день";
        } else {
            time = "не настроено — приложение скрыто";
        }
        String internet = policy.internetAllowed ? "интернет разрешён" : "без интернета";
        return time + " · " + internet;
    }

    private void showSyncIntervalPicker(final Button syncButton) {
        final List<Integer> presets = KidsRemotePolicy.SYNC_INTERVAL_PRESETS;
        final String[] labels = new String[presets.size()];
        int checked = 0;
        int current = database.getKidSyncIntervalMinutes();
        for (int i = 0; i < presets.size(); i++) {
            labels[i] = presets.get(i) + " минут";
            if (presets.get(i) == current) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Интервал синхронизации")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        database.setKidSyncIntervalMinutes(presets.get(which));
                        syncButton.setText("Интервал синхронизации: " + presets.get(which) + " мин");
                        KidsSyncScheduler.schedulePeriodic(KidsParentActivity.this);
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showAppPolicyDialog(final String component, String label) {
        int sep = component.indexOf('/');
        final String pkg = sep > 0 ? component.substring(0, sep) : component;
        final String act = sep > 0 ? component.substring(sep + 1) : "";
        final DatabaseHelper.KidAppPolicy existing = database.getKidAppPolicy(pkg, act);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), dp(4));

        final CheckBox internet = new CheckBox(this);
        internet.setText("Разрешить интернет (если онлайн-доступ включён)");
        internet.setTextSize(15);
        internet.setChecked(existing.internetAllowed);
        content.addView(internet);

        final RadioGroup modes = new RadioGroup(this);
        final RadioButton hidden = new RadioButton(this);
        hidden.setText("Не настроено (приложение скрыто)");
        hidden.setId(View.generateViewId());
        final RadioButton unlimited = new RadioButton(this);
        unlimited.setText("Без ограничения (общий лимит и расписания действуют)");
        unlimited.setId(View.generateViewId());
        final RadioButton limited = new RadioButton(this);
        limited.setText("Ограничить по времени");
        limited.setId(View.generateViewId());
        modes.addView(hidden);
        modes.addView(unlimited);
        modes.addView(limited);
        content.addView(modes);

        final EditText minutes = new EditText(this);
        minutes.setSingleLine(true);
        minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
        minutes.setHint("Минут в день (1–1440)");
        if (existing.dailyMinutes > 0) minutes.setText(String.valueOf(existing.dailyMinutes));
        content.addView(minutes, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52)));

        if (KidsRemotePolicy.TIME_MODE_UNLIMITED.equals(existing.timeMode)) {
            modes.check(unlimited.getId());
        } else if (KidsRemotePolicy.TIME_MODE_LIMITED.equals(existing.timeMode)) {
            modes.check(limited.getId());
        } else {
            modes.check(hidden.getId());
        }
        final Runnable syncMinutesState = new Runnable() {
            @Override public void run() {
                minutes.setEnabled(modes.getCheckedRadioButtonId() == limited.getId());
            }
        };
        modes.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup group, int checkedId) {
                syncMinutesState.run();
            }
        });
        syncMinutesState.run();

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(label)
                .setView(content)
                .setPositiveButton("Сохранить", null)
                .setNegativeButton("Отмена", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View view) {
                                int checkedId = modes.getCheckedRadioButtonId();
                                String mode;
                                int daily = 0;
                                if (checkedId == unlimited.getId()) {
                                    mode = KidsRemotePolicy.TIME_MODE_UNLIMITED;
                                } else if (checkedId == limited.getId()) {
                                    String value = minutes.getText().toString().trim();
                                    int parsed = -1;
                                    try {
                                        parsed = value.length() == 0 ? -1 : Integer.parseInt(value);
                                    } catch (NumberFormatException ignored) {
                                        parsed = -1;
                                    }
                                    if (parsed <= 0 || parsed > 1440) {
                                        Toast.makeText(KidsParentActivity.this,
                                                "Укажите число минут от 1 до 1440.",
                                                Toast.LENGTH_SHORT).show();
                                        return;
                                    }
                                    mode = KidsRemotePolicy.TIME_MODE_LIMITED;
                                    daily = parsed;
                                } else {
                                    mode = KidsRemotePolicy.TIME_MODE_NOT_CONFIGURED;
                                }
                                database.setKidAppPolicy(pkg, act, internet.isChecked(), mode, daily);
                                KidsNetworkGuardService.refreshIfRunning(KidsParentActivity.this);
                                Toast.makeText(KidsParentActivity.this, "Сохранено.",
                                        Toast.LENGTH_SHORT).show();
                                dialog.dismiss();
                                showRemotePolicyEditor();
                            }
                        });
            }
        });
        dialog.show();
    }

    // ---- VPN network guard: system consent and status (stage 3) ----

    private void showNetworkFilterDialog() {
        boolean running = KidsNetworkGuardService.isRunning();
        Intent consent = VpnService.prepare(this);
        String message = "Локальный сетевой фильтр (VPN) отбрасывает трафик приложений, "
                + "которым интернет не разрешён. Разрешённые приложения и системные "
                + "исключения работают через обычную сеть.\n\n"
                + "Статус фильтра: " + (running ? "активен" : "не активен") + ".\n"
                + "Системное разрешение на VPN: " + (consent == null ? "выдано" : "нужно выдать") + ".\n\n"
                + "Пока фильтр не активен, запуск приложений из детского экрана блокируется.";
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Сетевой фильтр (VPN)")
                .setMessage(message)
                .setNegativeButton("Закрыть", null);
        if (running) {
            builder.setPositiveButton("Остановить фильтр", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    KidsNetworkGuardService.stop(KidsParentActivity.this);
                    Toast.makeText(KidsParentActivity.this,
                            "Сетевой фильтр остановлен.", Toast.LENGTH_SHORT).show();
                }
            });
        } else {
            builder.setPositiveButton("Включить фильтр", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    requestNetworkFilterStart();
                }
            });
        }
        builder.show();
    }

    private void requestNetworkFilterStart() {
        Intent consent = VpnService.prepare(this);
        if (consent != null) {
            startActivityForResult(consent, REQUEST_VPN_CONSENT);
        } else {
            launchNetworkGuardService();
        }
    }

    private void launchNetworkGuardService() {
        try {
            KidsNetworkGuardService.start(this);
            Toast.makeText(this, "Сетевой фильтр запускается. Проверьте статус в этом разделе.",
                    Toast.LENGTH_LONG).show();
        } catch (RuntimeException error) {
            Toast.makeText(this, "Не удалось запустить сетевой фильтр.", Toast.LENGTH_LONG).show();
        }
    }

    // ---- Device Owner: protected device mode (stage 4) ----

    private boolean applyDeviceOwnerPolicy() {
        List<String> packages = database.getKidApprovedPackageNames();
        return KidsDeviceOwnerManager.applyPolicy(this, packages, false);
    }

    private void showDeviceOwnerSection() {
        final boolean owner = KidsDeviceOwnerManager.isDeviceOwner(this);
        final boolean adminActive = KidsDeviceOwnerManager.isAdminActive(this);
        final boolean paused = KidsDeviceOwnerManager.isPaused(this);
        final boolean lockTask = KidsDeviceOwnerManager.isLockTaskActive(this);
        final boolean vpnRunning = KidsNetworkGuardService.isRunning();
        final String vpnPackage = KidsDeviceOwnerManager.getAlwaysOnVpnPackage(this);

        String status;
        if (owner) {
            status = "активен";
        } else if (adminActive) {
            status = "ограниченно доступно (администратор устройства без прав Device Owner)";
        } else {
            status = "не активен";
        }

        final String adbCommand = "adb shell dpm set-device-owner " + getPackageName()
                + "/" + KidsDeviceAdminReceiver.class.getName();
        String message = "Статус Device Owner: " + status + ".\n"
                + "Always-on VPN: " + (vpnPackage == null ? "не настроен" : vpnPackage) + ".\n"
                + "Сетевой фильтр: " + (vpnRunning ? "активен" : "не активен") + ".\n"
                + "Lock Task: " + (lockTask ? "активен" : "не активен")
                + (paused ? ", пауза включена" : "") + ".\n\n"
                + "Защищённый режим предназначен для выделенного детского устройства. "
                + "Активация Device Owner возможна только на чистом/сброшенном устройстве "
                + "через ADB (после factory reset).\n"
                + "ADB-команда: " + adbCommand + "\n\n"
                + "QR/NFC provisioning и VPN lockdown пока не поддерживаются.";

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(8));

        TextView info = new TextView(this);
        info.setTextSize(14);
        info.setTextColor(0xff263653);
        info.setText(message);
        content.addView(info);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Защищённый режим устройства")
                .setView(wrapInScroll(content))
                .setNegativeButton("Закрыть", null)
                .create();

        addDeviceOwnerButton(content, "Применить политику (Lock Task, ограничения, VPN)",
                new View.OnClickListener() {
                    @Override public void onClick(View view) {
                        boolean ok = applyDeviceOwnerPolicy();
                        String text;
                        if (ok) {
                            text = "Политика Device Owner применена.";
                        } else if (!KidsDeviceOwnerManager.isDeviceOwner(KidsParentActivity.this)) {
                            text = "Device Owner не активен: сначала назначьте его через ADB "
                                    + "на сброшенном устройстве.";
                        } else {
                            text = "Политика не применена: сначала выдайте системное разрешение "
                                    + "на VPN в разделе «Сетевой фильтр (VPN)».";
                        }
                        Toast.makeText(KidsParentActivity.this, text, Toast.LENGTH_LONG).show();
                        dialog.dismiss();
                        showDeviceOwnerSection();
                    }
                });
        if (paused) {
            addDeviceOwnerButton(content, "Снять паузу и вернуть защищённый режим",
                    new View.OnClickListener() {
                        @Override public void onClick(View view) {
                            KidsDeviceOwnerManager.resume(KidsParentActivity.this);
                            applyDeviceOwnerPolicy();
                            KidsNetworkGuardService.start(KidsParentActivity.this);
                            Toast.makeText(KidsParentActivity.this,
                                    "Пауза снята: защищённый режим снова активен.",
                                    Toast.LENGTH_LONG).show();
                            dialog.dismiss();
                            showDeviceOwnerSection();
                        }
                    });
        } else {
            addDeviceOwnerButton(content, "Включить Lock Task (перейти в детский экран)",
                    new View.OnClickListener() {
                        @Override public void onClick(View view) {
                            if (!KidsDeviceOwnerManager.isDeviceOwner(KidsParentActivity.this)) {
                                Toast.makeText(KidsParentActivity.this,
                                        "Device Owner не активен: сначала назначьте его через ADB.",
                                        Toast.LENGTH_LONG).show();
                                return;
                            }
                            applyDeviceOwnerPolicy();
                            KidsDeviceOwnerManager.resume(KidsParentActivity.this);
                            KidsNetworkGuardService.start(KidsParentActivity.this);
                            dialog.dismiss();
                            openKidsHome();
                        }
                    });
            addDeviceOwnerButton(content, "Пауза (снять Lock Task и остановить фильтр)",
                    new View.OnClickListener() {
                        @Override public void onClick(View view) {
                            dialog.dismiss();
                            confirmDeviceOwnerPause();
                        }
                    });
        }
        if (owner) {
            addDeviceOwnerButton(content, "Деактивировать Device Owner",
                    new View.OnClickListener() {
                        @Override public void onClick(View view) {
                            dialog.dismiss();
                            confirmDeviceOwnerDeactivate();
                        }
                    });
        }
        addDeviceOwnerButton(content, "Скопировать ADB-команду",
                new View.OnClickListener() {
                    @Override public void onClick(View view) {
                        copyTextToClipboard("ADB-команда Device Owner", adbCommand);
                    }
                });

        dialog.show();
    }

    private ScrollView wrapInScroll(LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        return scroll;
    }

    private void addDeviceOwnerButton(LinearLayout content, String text,
                                      View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setOnClickListener(listener);
        content.addView(button, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void confirmDeviceOwnerPause() {
        new AlertDialog.Builder(this)
                .setTitle("Пауза защищённого режима")
                .setMessage("Lock Task будет снят, сетевой фильтр остановлен. Device Owner и "
                        + "ограничения сохранятся; вернуть режим можно кнопкой «Снять паузу».")
                .setPositiveButton("Пауза", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        KidsDeviceOwnerManager.pause(KidsParentActivity.this, KidsParentActivity.this);
                        Toast.makeText(KidsParentActivity.this, "Пауза включена.",
                                Toast.LENGTH_LONG).show();
                        showDeviceOwnerSection();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void confirmDeviceOwnerDeactivate() {
        new AlertDialog.Builder(this)
                .setTitle("Деактивировать Device Owner?")
                .setMessage("Будут сняты ограничения, always-on VPN и Lock Task, очищен список "
                        + "Lock Task, а Device Owner удалён. Действие нельзя отменить; назначить "
                        + "режим заново можно только через ADB на сброшенном устройстве.")
                .setPositiveButton("Деактивировать", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        boolean ok = KidsDeviceOwnerManager.deactivate(
                                KidsParentActivity.this, KidsParentActivity.this);
                        Toast.makeText(KidsParentActivity.this, ok
                                        ? "Device Owner деактивирован."
                                        : "Не удалось деактивировать автоматически — выполните factory reset.",
                                Toast.LENGTH_LONG).show();
                        showDeviceOwnerSection();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void copyTextToClipboard(String label, String text) {
        try {
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard == null) return;
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, text));
            Toast.makeText(this, "ADB-команда скопирована.", Toast.LENGTH_SHORT).show();
        } catch (RuntimeException error) {
            Toast.makeText(this, "Не удалось скопировать команду.", Toast.LENGTH_SHORT).show();
        }
    }

    private void openKidsHome() {
        try {
            Intent home = new Intent(this, KidsHomeActivity.class);
            home.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(home);
            finish();
        } catch (RuntimeException error) {
            Toast.makeText(this, "Не удалось открыть KidsHome.", Toast.LENGTH_LONG).show();
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
