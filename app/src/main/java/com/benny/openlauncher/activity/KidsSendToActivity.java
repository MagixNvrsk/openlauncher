package com.benny.openlauncher.activity;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;

import com.benny.openlauncher.util.DatabaseHelper;
import com.benny.openlauncher.util.KidsCommsUtils;
import com.benny.openlauncher.util.KidsCommunicationPolicy;
import com.benny.openlauncher.util.KidsSmsUriParser;

/**
 * External entry point declared for the default SMS role ({@code SENDTO} for
 * {@code sms:}/{@code smsto:}/{@code mms:}/{@code mmsto:}). It never sends a message on its own:
 * a valid allowed SMS opens the internal conversation with the text pre-filled as a draft.
 * Outgoing MMS is unsupported and reported explicitly.
 */
public final class KidsSendToActivity extends Activity {
    private static final String EXTRA_SMS_BODY = "sms_body";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            finish();
            return;
        }
        handleIntent(getIntent());
    }

    private void handleIntent(Intent intent) {
        if (intent == null) {
            showAndFinish("Не удалось открыть сообщение.");
            return;
        }
        String data = intent.getDataString();
        KidsSmsUriParser.Result parsed = KidsSmsUriParser.parse(data,
                intent.getStringExtra(EXTRA_SMS_BODY),
                intent.getStringExtra(Intent.EXTRA_TEXT));
        if (parsed.error == KidsSmsUriParser.ERROR_UNSUPPORTED_URI) {
            showAndFinish("Неподдерживаемая ссылка. KidsHome открывает только SMS-сообщения.");
            return;
        }
        if (parsed.isMms()) {
            showAndFinish("Отправка MMS не поддерживается. Можно отправить только SMS.");
            return;
        }
        if (parsed.error == KidsSmsUriParser.ERROR_MULTIPLE_RECIPIENTS) {
            showAndFinish("Отправка нескольким получателям не поддерживается.");
            return;
        }
        if (parsed.error == KidsSmsUriParser.ERROR_INVALID_ADDRESS) {
            showAndFinish("Некорректный номер получателя.");
            return;
        }
        if (parsed.error == KidsSmsUriParser.ERROR_BODY_TOO_LONG) {
            showAndFinish("Сообщение слишком длинное (не более 1000 символов).");
            return;
        }
        if (!parsed.isSuccess()) {
            showAndFinish("Некорректный номер получателя.");
            return;
        }
        if (!KidsCommsUtils.isTelephonyAvailable(this)) {
            showAndFinish("На этом устройстве нет телефонной связи. Отправить SMS нельзя.");
            return;
        }

        DatabaseHelper database = null;
        try {
            database = new DatabaseHelper(this);
            if (!database.isKidCommEnabled(DatabaseHelper.COMM_SMS_ENABLED, false)) {
                showAndFinish("SMS отключены для ребёнка. Изменить настройки может родитель "
                        + "в приложении KidsHome.");
                return;
            }
            boolean allowed = KidsCommunicationPolicy.isAllowed(parsed.destination,
                    database.getKidContactMode(),
                    KidsCommsUtils.numbers(database.getKidAllowedContacts()),
                    KidsCommsUtils.numbers(database.getKidBlockedContacts()));
            if (!allowed) {
                try {
                    database.logKidPhoneEvent("sms_blocked", parsed.destination,
                            System.currentTimeMillis(), "out");
                } catch (RuntimeException ignored) { }
                showAndFinish("Этот номер недоступен для переписки в KidsHome.");
                return;
            }
        } catch (RuntimeException error) {
            showAndFinish("Не удалось открыть переписку.");
            return;
        } finally {
            if (database != null) database.close();
        }

        if (!KidsCommsUtils.hasPermission(this, Manifest.permission.SEND_SMS)) {
            showAndFinish("Нет разрешения на отправку SMS. Попросите родителей включить SMS "
                    + "в настройках KidsHome.");
            return;
        }

        Intent conversation = new Intent(this, KidsConversationActivity.class);
        conversation.putExtra(KidsConversationActivity.EXTRA_NUMBER, parsed.destination);
        conversation.putExtra(KidsConversationActivity.EXTRA_NAME, parsed.destination);
        if (parsed.body != null && parsed.body.length() > 0) {
            conversation.putExtra(KidsConversationActivity.EXTRA_DRAFT, parsed.body);
        }
        try {
            startActivity(conversation);
        } catch (RuntimeException ignored) { }
        finish();
    }

    private void showAndFinish(String message) {
        if (isFinishing()) return;
        try {
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("Сообщения KidsHome")
                    .setMessage(message)
                    .setPositiveButton("Понятно", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface dialog, int which) {
                            finish();
                        }
                    })
                    .setOnCancelListener(new DialogInterface.OnCancelListener() {
                        @Override public void onCancel(DialogInterface dialog) { finish(); }
                    })
                    .create();
            dialog.setCanceledOnTouchOutside(false);
            dialog.show();
        } catch (RuntimeException ignored) {
            finish();
        }
    }
}
