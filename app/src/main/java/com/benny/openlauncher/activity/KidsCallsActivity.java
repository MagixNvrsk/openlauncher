package com.benny.openlauncher.activity;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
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

/**
 * Internal child call screen. Calls are placed only for parent-permitted numbers;
 * it never opens the system dialer, so there is no Back route into it.
 */
public final class KidsCallsActivity extends Activity {
    private static final class CallContact {
        final String displayName;
        final String phoneNumber;
        final Bitmap photo;

        CallContact(String displayName, String phoneNumber, Bitmap photo) {
            this.displayName = displayName;
            this.phoneNumber = phoneNumber;
            this.photo = photo;
        }
    }

    private DatabaseHelper database;
    private TextView statusMessage;
    private EditText dialInput;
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

        root.addView(KidsCommsUi.createHeader(this, "Звонки",
                "Только номера, разрешённые родителями", new View.OnClickListener() {
                    @Override public void onClick(View view) { finish(); }
                }));

        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 12),
                KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 20));

        boolean callsEnabled = database.isKidCommEnabled(
                DatabaseHelper.COMM_CALLS_ENABLED, false);
        if (!callsEnabled) {
            content.addView(KidsCommsUi.createInfoText(this,
                    "Звонки пока отключены. Попросите родителей включить их в настройках KidsHome."));
            scroll.addView(content);
            root.addView(scroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
            return root;
        }

        if (!KidsCommsUtils.isTelephonyAvailable(this)) {
            content.addView(KidsCommsUi.createInfoText(this,
                    "На этом устройстве нет телефонной связи. Звонки недоступны."));
            scroll.addView(content);
            root.addView(scroll, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
            return root;
        }

        if (!KidsCommsUtils.hasPermission(this, Manifest.permission.CALL_PHONE)) {
            content.addView(KidsCommsUi.createInfoText(this,
                    "Разрешение на звонки не выдано. Попросите родителей включить звонки "
                            + "в разделе «Звонки и SMS» настроек KidsHome."));
        }

        statusMessage = new TextView(this);
        statusMessage.setTextSize(18);
        statusMessage.setTextColor(0xff9c2b2b);
        statusMessage.setBackground(KidsCommsUi.roundRect(0xffffe6e6,
                KidsCommsUi.dp(this, 12)));
        statusMessage.setPadding(KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 12),
                KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 12));
        statusMessage.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.bottomMargin = KidsCommsUi.dp(this, 10);
        content.addView(statusMessage, statusParams);

        if (database.isKidCommEnabled(DatabaseHelper.COMM_DIALPAD_ENABLED, false)) {
            TextView dialLabel = new TextView(this);
            dialLabel.setText("Набрать номер");
            dialLabel.setTextColor(0xff263653);
            dialLabel.setTextSize(18);
            dialLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            content.addView(dialLabel);

            LinearLayout dialRow = new LinearLayout(this);
            dialRow.setOrientation(LinearLayout.HORIZONTAL);
            dialRow.setGravity(Gravity.CENTER_VERTICAL);
            dialInput = new EditText(this);
            dialInput.setSingleLine(true);
            dialInput.setInputType(InputType.TYPE_CLASS_PHONE);
            dialInput.setTextSize(20);
            dialInput.setHint("Номер телефона");
            dialRow.addView(dialInput, new LinearLayout.LayoutParams(
                    0, KidsCommsUi.dp(this, 56), 1));
            Button callButton = new Button(this);
            callButton.setText("Позвонить");
            callButton.setTextSize(15);
            callButton.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    attemptCall(dialInput.getText().toString(), null);
                }
            });
            dialRow.addView(callButton, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, KidsCommsUi.dp(this, 56)));
            LinearLayout.LayoutParams dialParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dialParams.bottomMargin = KidsCommsUi.dp(this, 14);
            content.addView(dialRow, dialParams);
        } else {
            TextView note = new TextView(this);
            note.setText("Набор номера отключён родителями — звонить можно только по контактам из списка.");
            note.setTextColor(0xff4b5870);
            note.setTextSize(14);
            note.setPadding(0, 0, 0, KidsCommsUi.dp(this, 12));
            content.addView(note);
        }

        TextView listTitle = new TextView(this);
        listTitle.setText("Разрешённые контакты");
        listTitle.setTextColor(0xff263653);
        listTitle.setTextSize(19);
        listTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        listTitle.setPadding(0, 0, 0, KidsCommsUi.dp(this, 8));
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
        if (contactContainer == null) return;
        contactContainer.removeAllViews();
        List<CallContact> contacts = collectContacts();
        if (contacts.isEmpty()) {
            contactContainer.addView(KidsCommsUi.createInfoText(this,
                    database.getKidContactMode() == KidsCommunicationPolicy.MODE_ALLOWLIST
                            ? "Список пуст. Попросите родителей добавить разрешённые контакты в настройках KidsHome."
                            : "Нет доступных контактов. Родители могут разрешить доступ к контактам "
                                    + "или включить набор номера в настройках KidsHome."));
            return;
        }
        for (final CallContact contact : contacts) {
            View row = KidsCommsUi.createContactRow(this, contact.displayName,
                    contact.phoneNumber, contact.photo, new View.OnClickListener() {
                        @Override public void onClick(View view) {
                            attemptCall(contact.phoneNumber, contact.displayName);
                        }
                    });
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowParams.bottomMargin = KidsCommsUi.dp(this, 8);
            contactContainer.addView(row, rowParams);
        }
    }

    private List<CallContact> collectContacts() {
        List<CallContact> result = new ArrayList<>();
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
            result.add(new CallContact(contact.displayName, contact.phoneNumber, photo));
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
                result.add(new CallContact(contact.displayName, contact.phoneNumber, null));
            }
        }
        return result;
    }

    private void showStatus(String message) {
        if (statusMessage != null) {
            statusMessage.setText(message);
            statusMessage.setVisibility(View.VISIBLE);
        }
    }

    private void attemptCall(String rawNumber, String displayName) {
        if (!database.isKidCommEnabled(DatabaseHelper.COMM_CALLS_ENABLED, false)) {
            showStatus("Звонки отключены родителями.");
            return;
        }
        final String number = rawNumber == null ? "" : rawNumber.trim();
        if (!KidsCommunicationPolicy.isValidNumber(number)) {
            showStatus("Введите корректный номер телефона (не менее 3 цифр).");
            return;
        }
        List<DatabaseHelper.KidContact> allowed = database.getKidAllowedContacts();
        List<DatabaseHelper.KidContact> blocked = database.getKidBlockedContacts();
        if (!KidsCommunicationPolicy.isAllowed(number, database.getKidContactMode(),
                KidsCommsUtils.numbers(allowed), KidsCommsUtils.numbers(blocked))) {
            database.logKidPhoneEvent("call_blocked", number,
                    System.currentTimeMillis(), "out");
            showStatus("Этот номер не разрешён. Попросите родителей добавить его в разрешённые.");
            KidsCommsUi.showMessage(this, "Этот номер не разрешён",
                    "Звонок на номер " + number + " заблокирован настройками KidsHome. "
                            + "Попросите родителей разрешить этот номер.");
            return;
        }
        if (!KidsCommsUtils.isTelephonyAvailable(this)) {
            showStatus("На этом устройстве нет телефонной связи.");
            return;
        }
        if (KidsCommsUtils.isSimAbsentOrNotReady(this)) {
            showStatus("SIM-карта не найдена или ещё не готова. Проверьте SIM-карту.");
            return;
        }
        if (!KidsCommsUtils.hasPermission(this, Manifest.permission.CALL_PHONE)) {
            showStatus("Нет разрешения на звонки. Попросите родителей включить звонки "
                    + "в настройках KidsHome.");
            return;
        }
        try {
            database.logKidPhoneEvent("call_outgoing", number,
                    System.currentTimeMillis(), "out");
            Intent call = new Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null));
            startActivity(call);
        } catch (SecurityException error) {
            showStatus("Не удалось позвонить: нет разрешения на звонки.");
        } catch (ActivityNotFoundException error) {
            showStatus("На устройстве не найдено приложение для звонков.");
        } catch (RuntimeException error) {
            showStatus("Не удалось позвонить. Проверьте SIM-карту и настройки телефона.");
        }
    }
}
