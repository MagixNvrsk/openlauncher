package com.benny.openlauncher.activity;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.ActivityNotFoundException;
import android.net.Uri;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import java.io.File;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.benny.openlauncher.model.App;
import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsTimeLimitPolicy;
import com.benny.openlauncher.service.KidsUsageTrackingService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * First KidsHome shell: the child desktop displays only components explicitly
 * approved in kid_allowed_apps. Parent configuration is implemented in later stages.
 */
public final class KidsHomeActivity extends Activity {
    private static final int HOME_ROLE_REQUEST = 4201;
    private static final int COLUMNS = 4;
    private static final int ROWS = 5;
    private static final int PAGE_CAPACITY = COLUMNS * ROWS;
    private static final int PAGE_COUNT = 3;

    private static final class KidAppEntry {
        final String groupName;
        final ResolveInfo resolveInfo;

        KidAppEntry(String groupName, ResolveInfo resolveInfo) {
            this.groupName = groupName;
            this.resolveInfo = resolveInfo;
        }
    }

    private final List<KidAppEntry> approvedApps = new ArrayList<>();
    private DatabaseHelper database;
    private HorizontalScrollView desktopPages;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        database = new DatabaseHelper(this);
        loadApprovedApps();
        setContentView(createContent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (database != null) {
            approvedApps.clear();
            loadApprovedApps();
            setContentView(createContent());
            if (Build.VERSION.SDK_INT < 21 || KidsUsageTrackingService.hasUsageAccess(this)) {
                Intent tracking = new Intent(this, KidsUsageTrackingService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(tracking);
                else startService(tracking);
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (database != null) {
            database.close();
        }
        super.onDestroy();
    }

    private void loadApprovedApps() {
        approvedApps.clear();
        Map<String, ResolveInfo> launchablesByComponent = new HashMap<>();
        Intent query = new Intent(Intent.ACTION_MAIN);
        query.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> launchables = getPackageManager().queryIntentActivities(query, 0);
        for (ResolveInfo info : launchables) {
            if (info.activityInfo == null) continue;
            String component = info.activityInfo.packageName + "/" + info.activityInfo.name;
            launchablesByComponent.put(component, info);
        }

        List<Long> groupIds = database.getKidGroupIds();
        List<String> groupNames = database.getKidGroupNames();
        for (int i = 0; i < groupIds.size() && i < groupNames.size(); i++) {
            List<String> components = database.getKidAllowedAppComponentsForGroup(groupIds.get(i));
            for (String component : components) {
                ResolveInfo info = launchablesByComponent.get(component);
                if (info != null) approvedApps.add(new KidAppEntry(groupNames.get(i), info));
            }
        }
    }

    private View createContent() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int theme = com.benny.openlauncher.util.KidsHomeThemes.normalize(
                getSharedPreferences(com.benny.openlauncher.util.KidsHomeThemes.PREFS,
                        MODE_PRIVATE).getInt(
                        com.benny.openlauncher.util.KidsHomeThemes.KEY_THEME, 0));
        android.content.SharedPreferences appearancePrefs = getSharedPreferences(
                com.benny.openlauncher.util.KidsHomeThemes.PREFS, MODE_PRIVATE);
        File customWallpaper = new File(getFilesDir(), "kid-home-wallpaper.jpg");
        Bitmap customBitmap = appearancePrefs.getBoolean("custom_wallpaper", false)
                ? decodeWallpaper(customWallpaper) : null;
        if (customBitmap != null) {
            BitmapDrawable photo = new BitmapDrawable(getResources(), customBitmap);
            photo.setGravity(Gravity.FILL);
            root.setBackgroundDrawable(photo);
        } else {
            root.setBackground(com.benny.openlauncher.util.KidsHomeThemes.wallpaper(theme));
        }

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(12), dp(16), dp(12));
        header.setBackgroundColor(com.benny.openlauncher.util.KidsHomeThemes.headerColor(theme));

        TextView title = new TextView(this);
        title.setText("Мой мир");
        title.setTextColor(Color.WHITE);
        title.setTextSize(25);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(52), 1));
        title.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View view) {
                startActivity(new Intent(KidsHomeActivity.this, KidsParentActivity.class));
                return true;
            }
        });


        Button homeButton = new Button(this);
        homeButton.setText("Назначить главным");
        homeButton.setTextSize(12);
        homeButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { requestHomeRole(); }
        });
        header.addView(homeButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)));
        root.addView(header);

        if (approvedApps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Здесь появятся приложения,\nкоторые разрешат родители.");
            empty.setTextColor(Color.rgb(55, 67, 91));
            empty.setTextSize(21);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(28), dp(24), dp(28), dp(24));
            root.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        } else {
            HorizontalScrollView horizontal = new HorizontalScrollView(this);
            desktopPages = horizontal;
            horizontal.setHorizontalScrollBarEnabled(false);
            horizontal.setFillViewport(false);
            LinearLayout pages = new LinearLayout(this);
            pages.setOrientation(LinearLayout.HORIZONTAL);
            int pageWidth = getResources().getDisplayMetrics().widthPixels;
            for (int page = 0; page < PAGE_COUNT; page++) {
                pages.addView(createPage(page, pageWidth),
                        new LinearLayout.LayoutParams(pageWidth,
                                LinearLayout.LayoutParams.MATCH_PARENT));
            }
            horizontal.addView(pages);
            root.addView(horizontal, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        }

        root.addView(createDock());
        return root;
    }

    private Bitmap decodeWallpaper(File file) {
        if (!file.isFile()) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int sample = 1;
        while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        try {
            return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        } catch (OutOfMemoryError ignored) {
            return null;
        }
    }

    private View createPage(int page, int pageWidth) {
        LinearLayout pageContent = new LinearLayout(this);
        pageContent.setOrientation(LinearLayout.VERTICAL);
        pageContent.setPadding(dp(8), dp(10), dp(8), dp(12));
        int first = page * PAGE_CAPACITY;
        int last = Math.min(approvedApps.size(), first + PAGE_CAPACITY);
        int cellWidth = Math.max(dp(72), (pageWidth - dp(16)) / COLUMNS);

        String activeGroup = null;
        GridLayout groupGrid = null;
        for (int index = first; index < last; index++) {
            KidAppEntry entry = approvedApps.get(index);
            if (!entry.groupName.equals(activeGroup)) {
                activeGroup = entry.groupName;
                TextView groupTitle = new TextView(this);
                groupTitle.setText(activeGroup);
                groupTitle.setTextColor(Color.rgb(38, 54, 83));
                groupTitle.setTextSize(20);
                groupTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                groupTitle.setPadding(dp(8), dp(8), dp(8), dp(4));
                pageContent.addView(groupTitle);

                groupGrid = new GridLayout(this);
                groupGrid.setColumnCount(COLUMNS);
                groupGrid.setPadding(0, 0, 0, dp(8));
                pageContent.addView(groupGrid);
            }

            GridLayout.LayoutParams params = new GridLayout.LayoutParams();
            params.width = cellWidth;
            params.height = dp(124);
            params.setGravity(Gravity.CENTER);
            groupGrid.addView(createAppTile(entry.resolveInfo), params);
        }
        return pageContent;
    }

    private View createAppTile(final ResolveInfo info) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(3), dp(4), dp(3), dp(4));
        tile.setBackground(roundRect(Color.WHITE, dp(18)));
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(info.loadIcon(getPackageManager()));
        tile.addView(icon, new LinearLayout.LayoutParams(dp(72), dp(72)));

        TextView label = new TextView(this);
        label.setText(info.loadLabel(getPackageManager()));
        label.setTextColor(Color.rgb(35, 45, 65));
        label.setTextSize(14);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(2);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
        labelParams.topMargin = dp(3);
        tile.addView(label, labelParams);

        tile.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                String component = info.activityInfo.packageName + "/" + info.activityInfo.name;
                if (!isLaunchAllowed(component, info.loadLabel(getPackageManager()).toString())) {
                    return;
                }
                try {
                    Intent launch = new Intent(Intent.ACTION_MAIN);
                    launch.addCategory(Intent.CATEGORY_LAUNCHER);
                    launch.setComponent(new ComponentName(
                            info.activityInfo.packageName, info.activityInfo.name));
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                } catch (RuntimeException ignored) {
                    loadApprovedApps();
                    recreate();
                }
            }
        });
        return tile;
    }

    /** Enforces saved daily quotas before an approved app can be launched. */
    private boolean isLaunchAllowed(String component, String appLabel) {
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new Date(System.currentTimeMillis()));
        DatabaseHelper.KidTimeLimit totalRow = database.getKidTimeLimit("total", "all");
        long groupId = database.getKidGroupIdForComponent(component);
        DatabaseHelper.KidTimeLimit groupRow = groupId < 0 ? null
                : database.getKidTimeLimit("group", String.valueOf(groupId));
        DatabaseHelper.KidTimeLimit appRow = database.getKidTimeLimit("app", component);
        KidsTimeLimitPolicy.Limit total = toPolicyLimit(totalRow, database.getKidApprovedExtraMinutes(day, "total", "all"));
        KidsTimeLimitPolicy.Limit group = toPolicyLimit(groupRow, groupId < 0 ? 0 : database.getKidApprovedExtraMinutes(day, "group", String.valueOf(groupId)));
        KidsTimeLimitPolicy.Limit app = toPolicyLimit(appRow, database.getKidApprovedExtraMinutes(day, "app", component));
        int usedTotal = database.getKidTotalUsageSeconds(day);
        int usedGroup = groupId < 0 ? 0 : database.getKidGroupUsageSeconds(day, groupId);
        int usedApp = database.getKidUsageSeconds(day,
                component.substring(0, component.indexOf('/')));
        Calendar now = Calendar.getInstance();
        int dayOfWeek = (now.get(Calendar.DAY_OF_WEEK) + 5) % 7;
        int minuteOfDay = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        KidsTimeLimitPolicy.Decision decision = KidsTimeLimitPolicy.evaluate(
                usedTotal, total, usedGroup, group, usedApp, app, dayOfWeek, minuteOfDay);
        boolean scheduleOpen = total == null || !total.hasSchedule
                || total.isScheduledAt(dayOfWeek, minuteOfDay);
        KidsTimeLimitPolicy.Limit selectedWindow = app != null && app.isEnabled() ? app : group;
        if (scheduleOpen && selectedWindow != null && selectedWindow.hasSchedule) {
            scheduleOpen = selectedWindow.isScheduledAt(dayOfWeek, minuteOfDay);
        }
        if (decision.allowed) return true;
        String reason;
        if ("total".equals(decision.blockingScope)) {
            reason = "Общее дневное время закончилось.";
        } else if ("app".equals(decision.blockingScope)) {
            reason = "Время для приложения «" + appLabel + "» закончилось.";
        } else {
            reason = "Время для этой группы приложений закончилось.";
        }
        final String requestScope = decision.blockingScope == null ? "total" : decision.blockingScope;
        final String requestScopeId = decision.blockingScopeId == null ? "all" : decision.blockingScopeId;
        AlertDialog.Builder blockedDialog = new AlertDialog.Builder(this).setTitle("Время для отдыха")
                .setMessage(reason + (scheduleOpen
                        ? "\nМожно отправить родителям запрос на дополнительное время."
                        : "\nСейчас действует расписание запрета. Запрос дополнительного дневного времени его не изменит."));
        blockedDialog.setPositiveButton("Понятно", null);
        if (scheduleOpen) {
            blockedDialog.setNeutralButton("Попросить время",
                    (dialog, which) -> showExtraTimeRequest(requestScope, requestScopeId, day));
        }
        blockedDialog.show();
        return false;
    }

    private void showExtraTimeRequest(final String scopeType, final String scopeId, final String day) {
        final String[] choices = {"15 минут", "30 минут", "60 минут"};
        final int[] minutes = {15, 30, 60};
        new AlertDialog.Builder(this).setTitle("Запрос дополнительного времени").setItems(choices, (dialog, which) -> {
            if (which < 0 || which >= minutes.length) return;
            boolean saved = database.createKidTimeRequest(day, scopeType, scopeId, minutes[which]);
            new AlertDialog.Builder(this).setMessage(saved ? "Запрос отправлен родителям." : "Для этого ограничения уже есть ожидающий запрос.")
                    .setPositiveButton("Хорошо", null).show();
        }).setNegativeButton("Отмена", null).show();
    }

    private KidsTimeLimitPolicy.Limit toPolicyLimit(DatabaseHelper.KidTimeLimit row, int extraMinutes) {
        if (row == null) return null;
        String encoded = row.scheduleJson;
        if (encoded != null && encoded.startsWith("v1|")) {
            String[] parts = encoded.split("\\|");
            if (parts.length == 4) {
                try {
                    int mask = Integer.parseInt(parts[1]);
                    int start = Integer.parseInt(parts[2]);
                    int end = Integer.parseInt(parts[3]);
                    if (mask > 0 && mask <= 0x7f && start >= 0 && start < 1440
                            && end >= 0 && end < 1440) {
                        return new KidsTimeLimitPolicy.Limit(row.scopeType, row.scopeId,
                                row.dailyMinutes + Math.max(0, extraMinutes), start, end, mask);
                    }
                } catch (NumberFormatException ignored) { }
            }
        }
        int effectiveMinutes = row.dailyMinutes + Math.max(0, extraMinutes);
        if (effectiveMinutes <= 0) return null;
        return new KidsTimeLimitPolicy.Limit(row.scopeType, row.scopeId, effectiveMinutes);
    }

    private View createDock() {
        LinearLayout dock = new LinearLayout(this);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(4), dp(8), dp(4), dp(8));
        dock.setBackgroundColor(Color.rgb(224, 232, 250));
        final String[] labels = {"Звонки", "СМС", "Камера", "Фото", "Домой"};
        final String[] actions = {"calls", "sms", "camera", "photos", "home"};
        for (int i = 0; i < labels.length; i++) {
            final String action = actions[i];
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(2), dp(2), dp(2), dp(2));
            item.setFocusable(true);
            item.setClickable(true);
            item.setContentDescription(labels[i]);
            TextView glyph = new TextView(this);
            glyph.setText(labels[i].substring(0, 1));
            glyph.setTextColor(Color.WHITE);
            glyph.setTextSize(19);
            glyph.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            glyph.setGravity(Gravity.CENTER);
            glyph.setBackground(roundRect(Color.rgb(91, 126, 202), dp(24)));
            item.addView(glyph, new LinearLayout.LayoutParams(dp(44), dp(44)));
            TextView label = new TextView(this);
            label.setText(labels[i]);
            label.setTextColor(Color.rgb(40, 52, 77));
            label.setTextSize(10);
            label.setGravity(Gravity.CENTER);
            item.addView(label);
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    launchDockAction(action);
                }
            });
            dock.addView(item, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        return dock;
    }

    /**
     * Opens the device's system app without granting KidsHome permission to place
     * calls, send SMS, or read the photo library. Contact allow-list enforcement
     * will be added in the parent-controlled communication stage.
     */
    private void launchDockAction(String action) {
        if ("home".equals(action)) {
            if (desktopPages != null) desktopPages.smoothScrollTo(0, 0);
            return;
        }

        Intent intent;
        if ("calls".equals(action) || "sms".equals(action)) {
            showAllowedContactPicker(action);
            return;
        } else if ("camera".equals(action)) {
            intent = new Intent("android.media.action.IMAGE_CAPTURE");
        } else if ("photos".equals(action)) {
            intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("image/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent = Intent.createChooser(intent, "Выберите фотографию");
        } else {
            return;
        }

        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException error) {
            String message = "На устройстве не найдено подходящее приложение.";
            new AlertDialog.Builder(this)
                    .setTitle("Функция недоступна")
                    .setMessage(message)
                    .setPositiveButton("Понятно", null)
                    .show();
        }
    }

    /** Child communication entry point: only parent-approved local contacts are offered. */
    private void showAllowedContactPicker(final String action) {
        List<DatabaseHelper.KidContact> contacts = database.getKidAllowedContacts();
        if (contacts.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("Контакты не настроены")
                    .setMessage("Попросите родителей добавить разрешённые контакты в настройках KidsHome.")
                    .setPositiveButton("Понятно", null)
                    .show();
            return;
        }
        final String[] labels = new String[contacts.size()];
        for (int i = 0; i < contacts.size(); i++) {
            DatabaseHelper.KidContact contact = contacts.get(i);
            labels[i] = contact.displayName + "  " + contact.phoneNumber;
        }
        new AlertDialog.Builder(this)
                .setTitle("Выберите контакт")
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dialog, int which) {
                        if (which < 0 || which >= contacts.size()) return;
                        String number = contacts.get(which).phoneNumber;
                        Intent intent = "calls".equals(action)
                                ? new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
                                : new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null));
                        try {
                            startActivity(intent);
                        } catch (ActivityNotFoundException | SecurityException error) {
                            new AlertDialog.Builder(KidsHomeActivity.this)
                                    .setTitle("Функция недоступна")
                                    .setMessage("На устройстве не найдено приложение для этой операции.")
                                    .setPositiveButton("Понятно", null)
                                    .show();
                        }
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void requestHomeRole() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                RoleManager roles = (RoleManager) getSystemService(ROLE_SERVICE);
                if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)
                        && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                    startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME),
                            HOME_ROLE_REQUEST);
                    return;
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
            } else {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        } catch (RuntimeException ignored) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private GradientDrawable roundRect(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radius);
        return shape;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
