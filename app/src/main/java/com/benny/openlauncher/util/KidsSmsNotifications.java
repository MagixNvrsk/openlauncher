package com.benny.openlauncher.util;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.benny.openlauncher.R;
import com.benny.openlauncher.activity.KidsConversationActivity;
import com.benny.openlauncher.activity.KidsSmsActivity;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Local notifications for default-SMS-role incoming messages. Notification text never contains
 * message bodies or verification codes: it only says that a message from an allowed contact
 * arrived and opens the internal conversation. Pass-through notifications are fully generic.
 */
public final class KidsSmsNotifications {
    private static final String CHANNEL_ID = "kid_sms_messages";
    private static final AtomicInteger NEXT_ID = new AtomicInteger(5200);

    private KidsSmsNotifications() { }

    public static boolean areNotificationsEnabled(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT < 24) return true;
        try {
            NotificationManager manager = (NotificationManager) context.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            return manager != null && manager.areNotificationsEnabled();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static void notifyAllowedSms(Context context, String sender, long timestampMs) {
        postAllowed(context, sender, false);
    }

    public static void notifyAllowedMms(Context context, String sender, long timestampMs) {
        postAllowed(context, sender, true);
    }

    /** Basic neutral notification used while filtering is suspended (pass-through delivery). */
    public static void notifyPassThrough(Context context, boolean mms) {
        if (context == null) return;
        try {
            ensureChannel(context);
            NotificationManager manager = notificationManager(context);
            if (manager == null) return;
            Notification.Builder builder = newBuilder(context);
            if (builder == null) return;
            builder.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("Новое входящее сообщение")
                    .setContentText("Входящее сообщение передано в системное приложение сообщений.")
                    .setAutoCancel(true);
            notifySafely(manager, nextId(), builder.build());
        } catch (RuntimeException ignored) { }
    }

    /** Generic failure hint for allowed downloads; reveals neither sender nor content. */
    public static void notifyMmsDownloadFailed(Context context) {
        notifySimple(context, "Не удалось получить MMS",
                "Не удалось скачать входящее MMS. Попросите родителей проверить настройки MMS.");
    }

    /** Generic hint when a pass-through message could not be written to the system provider. */
    public static void notifyPassThroughStoreFailed(Context context) {
        notifySimple(context, "Не удалось сохранить сообщение",
                "Входящее сообщение не удалось передать в системное приложение сообщений. "
                        + "Попросите родителей проверить настройки SMS/MMS.");
    }

    /** Generic outgoing failure hint; no recipient or message text is shown. */
    public static void notifySmsSendFailed(Context context) {
        notifySimple(context, "Не удалось отправить SMS",
                "Проверьте SIM-карту и разрешение на отправку SMS.");
    }

    private static void notifySimple(Context context, String title, String text) {
        if (context == null) return;
        try {
            ensureChannel(context);
            NotificationManager manager = notificationManager(context);
            if (manager == null) return;
            Notification.Builder builder = newBuilder(context);
            if (builder == null) return;
            builder.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true);
            notifySafely(manager, nextId(), builder.build());
        } catch (RuntimeException ignored) { }
    }

    private static void postAllowed(Context context, String sender, boolean mms) {
        if (context == null) return;
        try {
            ensureChannel(context);
            NotificationManager manager = notificationManager(context);
            if (manager == null) return;
            Intent open;
            int requestCode;
            if (sender != null && KidsCommunicationPolicy.isValidNumber(sender)) {
                open = new Intent(context, KidsConversationActivity.class);
                open.putExtra(KidsConversationActivity.EXTRA_NUMBER, sender);
                open.putExtra(KidsConversationActivity.EXTRA_NAME, sender);
                requestCode = 1000 + (KidsCommunicationPolicy.conversationKey(sender).hashCode()
                        & 0x3fffffff);
            } else {
                open = new Intent(context, KidsSmsActivity.class);
                requestCode = 999;
            }
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent contentIntent;
            try {
                contentIntent = PendingIntent.getActivity(context, requestCode, open, flags);
            } catch (RuntimeException ignored) {
                return;
            }
            Notification.Builder builder = newBuilder(context);
            if (builder == null) return;
            builder.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(mms ? "Новое MMS" : "Новое SMS")
                    .setContentText(mms
                            ? "Мультимедиа-сообщение от разрешённого контакта. Откройте KidsHome."
                            : "Сообщение от разрешённого контакта. Откройте KidsHome, чтобы прочитать.")
                    .setContentIntent(contentIntent)
                    .setAutoCancel(true);
            if (Build.VERSION.SDK_INT >= 21) {
                builder.setCategory(Notification.CATEGORY_MESSAGE);
            }
            notifySafely(manager, nextId(), builder.build());
        } catch (RuntimeException ignored) { }
    }

    private static NotificationManager notificationManager(Context context) {
        return (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    private static Notification.Builder newBuilder(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            return new Notification.Builder(context, CHANNEL_ID);
        }
        return new Notification.Builder(context);
    }

    private static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager manager = notificationManager(context);
            if (manager == null) return;
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "Сообщения KidsHome", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("Уведомления о входящих SMS и MMS в KidsHome.");
            manager.createNotificationChannel(channel);
        } catch (RuntimeException ignored) { }
    }

    private static void notifySafely(NotificationManager manager, int id, Notification notification) {
        try {
            manager.notify(id, notification);
        } catch (RuntimeException ignored) {
            // Android 13+ may deny POST_NOTIFICATIONS; the message is still delivered to storage.
        }
    }

    private static int nextId() {
        return NEXT_ID.incrementAndGet();
    }
}
