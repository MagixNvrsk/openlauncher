package com.benny.openlauncher.activity;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsCommsUtils;
import com.benny.openlauncher.util.KidsCommunicationPolicy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Internal child SMS entry point: conversations exist only for permitted numbers. */
public final class KidsSmsActivity extends Activity {
    private static final class SmsContact {
        final String displayName;
        final String phoneNumber;
        final Bitmap photo;

        SmsContact(String displayName, String phoneNumber, Bitmap photo) {
            this.displayName = displayName;
            this.phoneNumber = phoneNumber;
            this.photo = photo;
        }
    }

    private DatabaseHelper database;
    private LinearLayout contactContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        database = new DatabaseHelper(this);
        setContentView(createContent());
    }

    @Override
    protected void onDestroy() {
        if (database != null) database.close();
        super.onDestroy();
    }

    private View createContent() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xfff4f7ff);
        root.addView(KidsCommsUi.createHeader(this, "Сообщения",
                "Переписка только с разрешёнными контактами", new View.OnClickListener() {
                    @Override public void onClick(View view) { finish(); }
                }));

        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 12),
                KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 20));

        if (!database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false)) {
            content.addView(KidsCommsUi.createInfoText(this,
                    "SMS пока отключены. Попросите родителей включить их в настройках KidsHome."));
            scroll.addView(content);
            root.addView(scroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
            return root;
        }

        if (!KidsCommsUtils.isTelephonyAvailable(this)) {
            content.addView(KidsCommsUi.createInfoText(this,
                    "На этом устройстве нет телефонной связи. SMS недоступны."));
            scroll.addView(content);
            root.addView(scroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
            return root;
        }

        if (!KidsCommsUtils.hasPermission(this, Manifest.permission.SEND_SMS)) {
            content.addView(KidsCommsUi.createInfoText(this,
                    "Разрешение на отправку SMS не выдано. Попросите родителей включить SMS "
                            + "в разделе «Звонки и SMS» настроек KidsHome."));
        }

        if (database.isKidCommEnabled(DatabaseHelper.COMM_DIALPAD_ENABLED, false)) {
            TextView newChat = new TextView(this);
            newChat.setText("Написать на номер…");
            newChat.setTextColor(0xff2e5ca8);
            newChat.setTextSize(17);
            newChat.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            newChat.setPadding(KidsCommsUi.dp(this, 4), KidsCommsUi.dp(this, 12),
                    KidsCommsUi.dp(this, 4), KidsCommsUi.dp(this, 12));
            newChat.setClickable(true);
            newChat.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) { showNewConversationDialog(); }
            });
            content.addView(newChat);
        }

        TextView listTitle = new TextView(this);
        listTitle.setText("Разрешённые контакты");
        listTitle.setTextColor(0xff263653);
        listTitle.setTextSize(19);
        listTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        listTitle.setPadding(0, KidsCommsUi.dp(this, 6), 0, KidsCommsUi.dp(this, 8));
        content.addView(listTitle);

        contactContainer = new LinearLayout(this);
        contactContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(contactContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        populateContacts();

        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        return root;
    }

    private void populateContacts() {
        contactContainer.removeAllViews();
        List<SmsContact> contacts = collectContacts();
        if (contacts.isEmpty()) {
            contactContainer.addView(KidsCommsUi.createInfoText(this,
                    database.getKidContactMode() == KidsCommunicationPolicy.MODE_ALLOWLIST
                            ? "Список пуст. Попросите родителей добавить разрешённые контакты в настройках KidsHome."
                            : "Нет доступных контактов. Родители могут разрешить доступ к контактам "
                                    + "или включить набор номера в настройках KidsHome."));
            return;
        }
        for (final SmsContact contact : contacts) {
            View row = KidsCommsUi.createContactRow(this, contact.displayName,
                    contact.phoneNumber, contact.photo, new View.OnClickListener() {
                        @Override public void onClick(View view) {
                            openConversation(contact.phoneNumber, contact.displayName);
                        }
                    });
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rowParams.bottomMargin = KidsCommsUi.dp(this, 8);
            contactContainer.addView(row, rowParams);
        }
    }

    private List<SmsContact> collectContacts() {
        List<SmsContact> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<DatabaseHelper.KidContact> allowed = database.getKidAllowedContacts();
        List<DatabaseHelper.KidContact> blocked = database.getKidBlockedContacts();
        List<String> allowedNumbers = KidsCommsUtils.numbers(allowed);
        List<String> blockedNumbers = KidsCommsUtils.numbers(blocked);
        int mode = database.getKidContactMode();

        for (DatabaseHelper.KidContact contact : allowed) {
            if (contact == null || !KidsCommunicationPolicy.isValidNumber(contact.phoneNumber)) {
                continue;
            }
            if (!KidsCommunicationPolicy.isAllowed(contact.phoneNumber, mode,
                    allowedNumbers, blockedNumbers)) {
                continue;
            }
            String key = KidsCommunicationPolicy.conversationKey(contact.phoneNumber);
            if (!seen.add(key)) continue;
            Bitmap photo = KidsCommsUtils.loadContactPhotoByNumber(this, contact.phoneNumber);
            result.add(new SmsContact(contact.displayName, contact.phoneNumber, photo));
        }

        if (mode == KidsCommunicationPolicy.MODE_BLOCKLIST
                && KidsCommsUtils.hasPermission(this, Manifest.permission.READ_CONTACTS)) {
            List<KidsCommsUtils.DeviceContact> deviceContacts =
                    KidsCommsUtils.loadDeviceContacts(this, KidsCommsUtils.DEFAULT_CONTACT_LIMIT);
            for (KidsCommsUtils.DeviceContact contact : deviceContacts) {
                if (!KidsCommunicationPolicy.isAllowed(contact.phoneNumber, mode,
                        allowedNumbers, blockedNumbers)) {
                    continue;
                }
                String key = KidsCommunicationPolicy.conversationKey(contact.phoneNumber);
                if (!seen.add(key)) continue;
                result.add(new SmsContact(contact.displayName, contact.phoneNumber, null));
            }
        }
        return result;
    }

    private void showNewConversationDialog() {
        final EditText numberInput = new EditText(this);
        numberInput.setSingleLine(true);
        numberInput.setInputType(InputType.TYPE_CLASS_PHONE);
        numberInput.setHint("Номер телефона");
        new AlertDialog.Builder(this)
                .setTitle("Новое сообщение")
                .setView(numberInput)
                .setPositiveButton("Открыть", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        openConversation(numberInput.getText().toString(), null);
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void openConversation(String rawNumber, String displayName) {
        if (!database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false)) {
            KidsCommsUi.showMessage(this, "SMS отключены",
                    "Попросите родителей включить SMS в настройках KidsHome.");
            return;
        }
        String number = rawNumber == null ? "" : rawNumber.trim();
        if (!KidsCommunicationPolicy.isValidNumber(number)) {
            KidsCommsUi.showMessage(this, "Неверный номер",
                    "Введите номер телефона (не менее 3 цифр).");
            return;
        }
        List<DatabaseHelper.KidContact> allowed = database.getKidAllowedContacts();
        List<DatabaseHelper.KidContact> blocked = database.getKidBlockedContacts();
        if (!KidsCommunicationPolicy.isAllowed(number, database.getKidContactMode(),
                KidsCommsUtils.numbers(allowed), KidsCommsUtils.numbers(blocked))) {
            database.logKidPhoneEvent("sms_blocked", number,
                    System.currentTimeMillis(), "out");
            KidsCommsUi.showMessage(this, "Этот номер не разрешён",
                    "Переписка с номером " + number + " заблокирована настройками KidsHome. "
                            + "Попросите родителей разрешить этот номер.");
            return;
        }
        Intent conversation = new Intent(this, KidsConversationActivity.class);
        conversation.putExtra(KidsConversationActivity.EXTRA_NUMBER, number);
        if (displayName != null) {
            conversation.putExtra(KidsConversationActivity.EXTRA_NAME, displayName);
        }
        startActivity(conversation);
    }
}
