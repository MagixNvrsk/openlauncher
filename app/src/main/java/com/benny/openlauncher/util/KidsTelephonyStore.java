package com.benny.openlauncher.util;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.provider.Telephony;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Additive writes into the system Telephony provider while KidsHome holds the default SMS/MMS
 * role. Only new rows are inserted; existing threads/messages are never updated or deleted.
 * Every operation catches provider and permission failures and returns {@code null}/{@code false}
 * so callers can degrade safely. This path is only used in default-role mode (API 21+); observer
 * mode (SMS_RECEIVED) continues to store only locally.
 *
 * <p>Provider persistence follows the public AOSP layout (sms/inbox, sms/sent, mms/inbox,
 * mms/&lt;id&gt;/part, mms/&lt;id&gt;/addr) and remains device-unverified until tested on target
 * APIs/OEM builds.</p>
 */
public final class KidsTelephonyStore {
    private static final Uri SMS_INBOX = Uri.parse("content://sms/inbox");
    private static final Uri SMS_SENT = Uri.parse("content://sms/sent");
    private static final Uri MMS_INBOX = Uri.parse("content://mms/inbox");
    private static final String MMS_BASE = "content://mms/";
    private static final int MMS_MESSAGE_BOX_INBOX = 1;
    private static final int MMS_MESSAGE_TYPE_RETRIEVE_CONF = 0x84;
    private static final int MMS_VERSION_1_2 = 18;
    // PduHeaders address types used by Telephony.Mms.Addr.
    private static final int ADDR_FROM = 0x89;
    private static final int ADDR_TO = 0x97;
    private static final int ADDR_CC = 0x82;
    private static final int ADDR_BCC = 0x81;

    private KidsTelephonyStore() { }

    public static Uri insertSmsInbox(Context context, String address, String body,
                                     long timestampMs, boolean read) {
        return insertSms(context, SMS_INBOX, address, body, timestampMs, read);
    }

    public static Uri insertSmsSent(Context context, String address, String body,
                                    long timestampMs) {
        return insertSms(context, SMS_SENT, address, body, timestampMs, true);
    }

    private static Uri insertSms(Context context, Uri uri, String address, String body,
                                 long timestampMs, boolean read) {
        if (context == null || uri == null || address == null || body == null) return null;
        String cleanAddress = address.trim();
        if (cleanAddress.length() == 0 || cleanAddress.length() > 64 || body.length() == 0) {
            return null;
        }
        try {
            ContentResolver resolver = context.getContentResolver();
            if (resolver == null) return null;
            long timestamp = timestampMs > 0L ? timestampMs : System.currentTimeMillis();
            ContentValues values = new ContentValues();
            values.put("address", cleanAddress);
            values.put("body", body);
            values.put("date", timestamp);
            values.put("read", read ? 1 : 0);
            if (Build.VERSION.SDK_INT >= 19) {
                values.put("date_sent", timestamp);
                values.put("seen", read ? 1 : 0);
            }
            long threadId = getOrCreateThreadId(context, cleanAddress);
            if (threadId > 0L) values.put("thread_id", threadId);
            return resolver.insert(uri, values);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static long getOrCreateThreadId(Context context, String address) {
        if (context == null || address == null || address.trim().length() == 0
                || Build.VERSION.SDK_INT < 19) {
            return 0L;
        }
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                return Telephony.Threads.getOrCreateThreadId(context, address);
            } catch (RuntimeException ignored) {
                return 0L;
            }
        }
        // API 19-22 do not expose Telephony.Threads publicly; the hidden method was available
        // before non-SDK-interface restrictions (API 28+), so reflection is a safe fallback.
        try {
            Class<?> threads = Class.forName("android.provider.Telephony$Threads");
            java.lang.reflect.Method method = threads.getMethod(
                    "getOrCreateThreadId", Context.class, String.class);
            Object value = method.invoke(null, context, address);
            return value instanceof Long ? (Long) value : 0L;
        } catch (Exception ignored) {
            return 0L;
        }
    }

    /**
     * Persists a parsed incoming MMS into {@code content://mms/inbox}. Returns the inserted
     * message URI, or {@code null} on any parse/provider failure.
     */
    public static Uri insertMmsInbox(Context context, KidsMmsPdu.Message message,
                                     long timestampMs) {
        if (context == null || message == null || !message.valid) return null;
        try {
            ContentResolver resolver = context.getContentResolver();
            if (resolver == null) return null;
            long now = timestampMs > 0L ? timestampMs : System.currentTimeMillis();
            long dateMs = message.dateMs > 0L ? message.dateMs : now;
            long dateSeconds = Math.max(0L, dateMs / 1000L);

            long dummyId = System.currentTimeMillis();
            if (dummyId <= 0L) dummyId = 1L;
            boolean textOnly = true;
            if (message.parts != null) {
                for (KidsMmsPdu.Part part : message.parts) {
                    if (part == null) continue;
                    String mime = normalizeContentType(part.contentType);
                    if (!"application/smil".equalsIgnoreCase(mime)
                            && !"text/plain".equalsIgnoreCase(mime)) {
                        textOnly = false;
                    }
                    if (!persistPart(resolver, part, mime, dummyId)) {
                        // Keep going: a message with a partially missing attachment is still
                        // better than losing the whole message; record it as non-text.
                        textOnly = false;
                    }
                }
            }

            long threadId = 0L;
            if (message.sender.length() > 0) {
                threadId = getOrCreateThreadId(context, message.sender);
            }

            ContentValues values = new ContentValues();
            values.put("msg_box", MMS_MESSAGE_BOX_INBOX);
            if (threadId > 0L) values.put("thread_id", threadId);
            values.put("read", 0);
            values.put("seen", 0);
            values.put("date", dateSeconds);
            values.put("date_sent", dateSeconds);
            if (message.subject != null && message.subject.length() > 0) {
                values.put("sub", truncate(message.subject, 500));
                values.put("sub_cs", 106);
            }
            values.put("ct_t", normalizeContentType(message.contentType));
            values.put("m_type", MMS_MESSAGE_TYPE_RETRIEVE_CONF);
            values.put("v", MMS_VERSION_1_2);
            values.put("text_only", textOnly ? 1 : 0);
            Uri inserted = resolver.insert(MMS_INBOX, values);
            if (inserted == null) return null;
            long msgId = ContentUris.parseId(inserted);
            if (msgId < 0L) return null;

            // Move the parts created under the temporary message id to the real message id.
            try {
                ContentValues partUpdate = new ContentValues();
                partUpdate.put("msg_id", msgId);
                resolver.update(Uri.parse(MMS_BASE + dummyId + "/part"), partUpdate, null, null);
            } catch (RuntimeException ignored) { }

            if (message.sender.length() > 0) {
                insertAddress(resolver, msgId, ADDR_FROM, message.sender);
            }
            insertAddresses(resolver, msgId, ADDR_TO, message.to);
            insertAddresses(resolver, msgId, ADDR_CC, message.cc);
            insertAddresses(resolver, msgId, ADDR_BCC, message.bcc);
            return inserted;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean persistPart(ContentResolver resolver, KidsMmsPdu.Part part,
                                       String mime, long dummyId) {
        try {
            ContentValues values = new ContentValues();
            values.put("ct", mime);
            if (part.charset != 0) values.put("chset", part.charset);
            if ("application/smil".equalsIgnoreCase(mime)) values.put("seq", -1);
            if (part.name != null && part.name.length() > 0) {
                values.put("name", truncate(part.name, 255));
            }
            if (part.filename != null && part.filename.length() > 0) {
                values.put("fn", truncate(part.filename, 255));
            }
            if (part.contentId != null && part.contentId.length() > 0) {
                values.put("cid", truncate(part.contentId, 512));
            }
            if (part.contentLocation != null && part.contentLocation.length() > 0) {
                values.put("cl", truncate(part.contentLocation, 512));
            }
            Uri partUri = resolver.insert(Uri.parse(MMS_BASE + dummyId + "/part"), values);
            if (partUri == null) return false;
            if (part.storesAsText()) {
                String text = part.text;
                if (text == null) text = new String(part.data == null ? new byte[0] : part.data);
                ContentValues textValues = new ContentValues();
                textValues.put("text", text);
                return resolver.update(partUri, textValues, null, null) > 0;
            }
            if (part.data == null || part.data.length == 0) return true;
            OutputStream output = null;
            try {
                output = resolver.openOutputStream(partUri);
                if (output == null) return false;
                output.write(part.data);
                output.flush();
                return true;
            } finally {
                if (output != null) {
                    try { output.close(); } catch (Exception ignored) { }
                }
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void insertAddresses(ContentResolver resolver, long msgId, int type,
                                        List<String> addresses) {
        if (addresses == null) return;
        for (String address : new ArrayList<>(addresses)) {
            if (address == null) continue;
            String clean = address.trim();
            if (clean.length() == 0 || clean.length() > 256) continue;
            insertAddress(resolver, msgId, type, clean);
        }
    }

    private static void insertAddress(ContentResolver resolver, long msgId, int type,
                                      String address) {
        try {
            ContentValues values = new ContentValues();
            values.put("address", truncate(address, 256));
            values.put("type", type);
            values.put("charset", 106);
            resolver.insert(Uri.parse(MMS_BASE + msgId + "/addr"), values);
        } catch (RuntimeException ignored) { }
    }

    private static String normalizeContentType(String raw) {
        if (raw == null) return "application/octet-stream";
        String value = raw.trim().toLowerCase(Locale.US);
        if (value.length() == 0 || value.length() > 127) return "application/octet-stream";
        if ("image/jpg".equals(value)) return "image/jpeg";
        if (value.startsWith("multipart/")) return "application/octet-stream";
        boolean slash = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '/') {
                if (slash) return "application/octet-stream";
                slash = true;
            } else if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '-' || c == '+')) {
                return "application/octet-stream";
            }
        }
        if (!slash || value.startsWith("/") || value.endsWith("/")) {
            return "application/octet-stream";
        }
        return value;
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }
}
