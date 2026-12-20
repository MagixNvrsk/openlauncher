package com.benny.openlauncher.activity;

import android.Manifest;
import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsCommsUtils;
import com.benny.openlauncher.util.KidsCommunicationPolicy;
import com.benny.openlauncher.util.KidsDefaultSmsRole;
import com.benny.openlauncher.util.KidsSmsSender;
import com.benny.openlauncher.util.KidsTelephonyStore;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Local conversation screen; never opens the system SMS app. */
public final class KidsConversationActivity extends Activity {
    public static final String EXTRA_NUMBER = "com.benny.openlauncher.extra.CHILD_NUMBER";
    public static final String EXTRA_NAME = "com.benny.openlauncher.extra.CHILD_NAME";
    public static final String EXTRA_DRAFT = "com.benny.openlauncher.extra.SMS_DRAFT";
    private static final int MAX_BODY_LENGTH = 1000;

    private DatabaseHelper database;
    private String phoneNumber;
    private String displayName;
    private LinearLayout messageContainer;
    private ScrollView messageScroll;
    private EditText messageInput;
    private TextView statusMessage;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        database = new DatabaseHelper(this);
        phoneNumber = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_NUMBER);
        displayName = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_NAME);
        if (!KidsCommunicationPolicy.isValidNumber(phoneNumber)
                || !KidsCommunicationPolicy.isAllowed(phoneNumber,
                        database.getKidContactMode(),
                        KidsCommsUtils.numbers(database.getKidAllowedContacts()),
                        KidsCommsUtils.numbers(database.getKidBlockedContacts()))) {
            android.widget.Toast.makeText(this, "Этот номер не разрешён.",
                    android.widget.Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        String label = displayName == null || displayName.trim().length() == 0
                ? phoneNumber : displayName;
        setContentView(createContent(label));
        renderMessages();
        if (savedInstanceState == null && messageInput != null) {
            String draft = getIntent() == null ? null
                    : getIntent().getStringExtra(EXTRA_DRAFT);
            if (draft != null && draft.length() > 0) {
                if (draft.length() > MAX_BODY_LENGTH) draft = draft.substring(0, MAX_BODY_LENGTH);
                messageInput.setText(draft);
                messageInput.setSelection(messageInput.getText().length());
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (database != null) database.close();
        super.onDestroy();
    }

    private View createContent(String label) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xfff4f7ff);
        root.addView(KidsCommsUi.createHeader(this, label, phoneNumber,
                new View.OnClickListener() {
                    @Override public void onClick(View view) { finish(); }
                }));

        if (!database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false)) {
            LinearLayout content = new LinearLayout(this);
            content.setPadding(KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 12),
                    KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 12));
            content.addView(KidsCommsUi.createInfoText(this,
                    "SMS пока отключены. Попросите родителей включить их в настройках KidsHome."));
            root.addView(content);
            return root;
        }

        if (!KidsCommsUtils.hasPermission(this, Manifest.permission.SEND_SMS)) {
            LinearLayout noteWrap = new LinearLayout(this);
            noteWrap.setPadding(KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 10),
                    KidsCommsUi.dp(this, 12), 0);
            noteWrap.addView(KidsCommsUi.createInfoText(this,
                    "Разрешение на отправку SMS не выдано. Попросите родителей включить SMS "
                            + "в настройках KidsHome."));
            root.addView(noteWrap);
        }

        messageScroll = new ScrollView(this);
        messageContainer = new LinearLayout(this);
        messageContainer.setOrientation(LinearLayout.VERTICAL);
        messageContainer.setPadding(KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 10),
                KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 10));
        messageScroll.addView(messageContainer);
        root.addView(messageScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        statusMessage = new TextView(this);
        statusMessage.setTextSize(15);
        statusMessage.setTextColor(0xff9c2b2b);
        statusMessage.setPadding(KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 6),
                KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 6));
        statusMessage.setVisibility(View.GONE);
        root.addView(statusMessage, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setPadding(KidsCommsUi.dp(this, 10), KidsCommsUi.dp(this, 8),
                KidsCommsUi.dp(this, 10), KidsCommsUi.dp(this, 10));
        inputRow.setBackgroundColor(0xffe4edff);

        messageInput = new EditText(this);
        messageInput.setHint("Сообщение");
        messageInput.setTextSize(17);
        messageInput.setMaxLines(4);
        messageInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        messageInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        inputRow.addView(messageInput, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        Button sendButton = new Button(this);
        sendButton.setText("Отправить");
        sendButton.setTextSize(15);
        sendButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { sendCurrentMessage(); }
        });
        inputRow.addView(sendButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, KidsCommsUi.dp(this, 56)));
        root.addView(inputRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return root;
    }

    private void renderMessages() {
        if (messageContainer == null) return;
        messageContainer.removeAllViews();
        String key = KidsCommunicationPolicy.conversationKey(phoneNumber);
        List<DatabaseHelper.KidSmsMessage> messages = database.getKidSmsMessages(key);
        if (messages.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Сообщений пока нет. Напишите первое сообщение.");
            empty.setTextColor(0xff4b5870);
            empty.setTextSize(16);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(KidsCommsUi.dp(this, 16), KidsCommsUi.dp(this, 24),
                    KidsCommsUi.dp(this, 16), KidsCommsUi.dp(this, 24));
            messageContainer.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
        int maxWidth = Math.max(KidsCommsUi.dp(this, 180),
                getResources().getDisplayMetrics().widthPixels - KidsCommsUi.dp(this, 84));
        for (DatabaseHelper.KidSmsMessage message : messages) {
            boolean outgoing = "out".equals(message.direction);
            TextView bubble = new TextView(this);
            String timestamp = timeFormat.format(new Date(message.timestamp));
            bubble.setText(message.body);
            bubble.append("\n");
            bubble.append(timestamp);
            bubble.setTextSize(17);
            bubble.setTextColor(0xff263653);
            bubble.setPadding(KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 8),
                    KidsCommsUi.dp(this, 12), KidsCommsUi.dp(this, 8));
            bubble.setBackground(KidsCommsUi.roundRect(
                    outgoing ? 0xffd9e6ff : 0xffffffff, KidsCommsUi.dp(this, 14)));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.gravity = outgoing ? Gravity.END : Gravity.START;
            params.bottomMargin = KidsCommsUi.dp(this, 8);
            bubble.setMaxWidth(maxWidth);
            messageContainer.addView(bubble, params);
        }
        if (messageScroll != null) {
            messageScroll.post(new Runnable() {
                @Override public void run() {
                    if (messageScroll != null) messageScroll.fullScroll(View.FOCUS_DOWN);
                }
            });
        }
    }

    private void showStatus(String message) {
        if (statusMessage != null) {
            statusMessage.setText(message);
            statusMessage.setVisibility(View.VISIBLE);
        }
    }

    private void sendCurrentMessage() {
        String body = messageInput == null ? "" : messageInput.getText().toString().trim();
        if (body.length() == 0) {
            showStatus("Введите текст сообщения.");
            return;
        }
        if (body.length() > MAX_BODY_LENGTH) {
            showStatus("Сообщение слишком длинное (не более 1000 символов).");
            return;
        }
        if (!database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false)) {
            showStatus("SMS отключены родителями.");
            return;
        }
        if (!KidsCommunicationPolicy.isAllowed(phoneNumber, database.getKidContactMode(),
                KidsCommsUtils.numbers(database.getKidAllowedContacts()),
                KidsCommsUtils.numbers(database.getKidBlockedContacts()))) {
            database.logKidPhoneEvent("sms_blocked", phoneNumber,
                    System.currentTimeMillis(), "out");
            showStatus("Этот номер не разрешён. Сообщение не отправлено.");
            return;
        }
        if (!KidsCommsUtils.isTelephonyAvailable(this)) {
            showStatus("На этом устройстве нет телефонной связи. Отправить SMS нельзя.");
            return;
        }
        if (KidsCommsUtils.isSimAbsentOrNotReady(this)) {
            showStatus("SIM-карта не найдена или ещё не готова. Проверьте SIM-карту.");
            return;
        }
        if (!KidsCommsUtils.hasPermission(this, Manifest.permission.SEND_SMS)) {
            showStatus("Нет разрешения на отправку SMS. Попросите родителей включить SMS "
                    + "в настройках KidsHome.");
            return;
        }
        try {
            long now = System.currentTimeMillis();
            KidsSmsSender.sendTextMessage(this, phoneNumber, body, now);
            String key = KidsCommunicationPolicy.conversationKey(phoneNumber);
            database.saveKidSmsMessage(key, "out", body, now);
            database.logKidPhoneEvent("sms_outgoing", phoneNumber, now, "out");
            if (KidsDefaultSmsRole.isHeld(this)) {
                KidsTelephonyStore.insertSmsSent(this, phoneNumber, body, now);
            }
            messageInput.setText("");
            if (statusMessage != null) statusMessage.setVisibility(View.GONE);
            renderMessages();
        } catch (RuntimeException error) {
            showStatus("Не удалось отправить SMS. Проверьте SIM-карту и разрешение на SMS.");
        }
    }
}
