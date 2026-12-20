package com.benny.openlauncher.util;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Small defensive parser for untrusted MMS/WAP Push PDUs.
 *
 * <p>Only the headers and parts needed by KidsHome are decoded. Every length and count is bounded
 * before allocation/reading, malformed input is rejected as a whole, and no Android classes are
 * used so the parser can be unit-tested on the JVM. This is not a general-purpose MMS library.</p>
 */
public final class KidsMmsPdu {
    private static final int MAX_PDU_BYTES = 8 * 1024 * 1024;
    private static final int MAX_PARTS = 64;
    private static final int MAX_STRING_BYTES = 16 * 1024;
    private static final int MAX_PREVIEW_CHARS = 1500;
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Charset ASCII = Charset.forName("US-ASCII");

    public static final int MESSAGE_TYPE_NOTIFICATION_IND = 0x82;
    public static final int MESSAGE_TYPE_RETRIEVE_CONF = 0x84;

    // MMS header field names (OMA-TS-MMS-ENC).
    private static final int BCC = 0x81;
    private static final int CC = 0x82;
    private static final int CONTENT_LOCATION = 0x83;
    private static final int CONTENT_TYPE = 0x84;
    private static final int DATE = 0x85;
    private static final int DELIVERY_REPORT = 0x86;
    private static final int DELIVERY_TIME = 0x87;
    private static final int EXPIRY = 0x88;
    private static final int FROM = 0x89;
    private static final int MESSAGE_CLASS = 0x8A;
    private static final int MESSAGE_ID = 0x8B;
    private static final int MESSAGE_TYPE = 0x8C;
    private static final int MMS_VERSION = 0x8D;
    private static final int MESSAGE_SIZE = 0x8E;
    private static final int PRIORITY = 0x8F;
    private static final int READ_REPORT = 0x90;
    private static final int REPORT_ALLOWED = 0x91;
    private static final int RESPONSE_STATUS = 0x92;
    private static final int RESPONSE_TEXT = 0x93;
    private static final int SENDER_VISIBILITY = 0x94;
    private static final int STATUS = 0x95;
    private static final int SUBJECT = 0x96;
    private static final int TO = 0x97;
    private static final int TRANSACTION_ID = 0x98;
    private static final int RETRIEVE_STATUS = 0x99;
    private static final int RETRIEVE_TEXT = 0x9A;
    private static final int READ_STATUS = 0x9B;
    private static final int REPLY_CHARGING = 0x9C;
    private static final int REPLY_CHARGING_DEADLINE = 0x9D;
    private static final int REPLY_CHARGING_ID = 0x9E;
    private static final int REPLY_CHARGING_SIZE = 0x9F;
    private static final int PREVIOUSLY_SENT_BY = 0xA0;
    private static final int PREVIOUSLY_SENT_DATE = 0xA1;
    private static final int STORE = 0xA2;
    private static final int MM_STATE = 0xA3;
    private static final int MM_FLAGS = 0xA4;
    private static final int STORE_STATUS = 0xA5;
    private static final int STORE_STATUS_TEXT = 0xA6;
    private static final int STORED = 0xA7;
    private static final int TOTALS = 0xA9;
    private static final int MBOX_TOTALS = 0xAA;
    private static final int QUOTAS = 0xAB;
    private static final int MBOX_QUOTAS = 0xAC;
    private static final int MESSAGE_COUNT = 0xAD;
    private static final int START = 0xAF;
    private static final int DISTRIBUTION_INDICATOR = 0xB1;
    private static final int ELEMENT_DESCRIPTOR = 0xB2;
    private static final int LIMIT = 0xB3;
    private static final int RECOMMENDED_RETRIEVAL_MODE = 0xB4;
    private static final int RECOMMENDED_RETRIEVAL_MODE_TEXT = 0xB5;
    private static final int STATUS_TEXT = 0xB6;
    private static final int APPLIC_ID = 0xB7;
    private static final int REPLY_APPLIC_ID = 0xB8;
    private static final int AUX_APPLIC_ID = 0xB9;
    private static final int CONTENT_CLASS = 0xBA;
    private static final int DRM_CONTENT = 0xBB;
    private static final int ADAPTATION_ALLOWED = 0xBC;
    private static final int REPLACE_ID = 0xBD;
    private static final int CANCEL_ID = 0xBE;
    private static final int CANCEL_STATUS = 0xBF;

    // WAP content-type parameter ids.
    private static final int PARAM_Q = 0x80;
    private static final int PARAM_CHARSET = 0x81;
    private static final int PARAM_TYPE = 0x83;
    private static final int PARAM_DEP_NAME = 0x85;
    private static final int PARAM_DEP_FILENAME = 0x86;
    private static final int PARAM_CT_MR_TYPE = 0x89;
    private static final int PARAM_DEP_START = 0x8A;
    private static final int PARAM_NAME = 0x97;
    private static final int PARAM_FILENAME = 0x98;
    private static final int PARAM_START = 0x99;

    // Part header ids.
    private static final int PART_CONTENT_LOCATION = 0x8E;
    private static final int PART_CONTENT_ID = 0xC0;
    private static final int PART_CONTENT_DISPOSITION = 0xC5;
    private static final int PART_CONTENT_TRANSFER_ENCODING = 0xC8;
    private static final int PART_DEP_CONTENT_DISPOSITION = 0xAE;

    private static final String[] CONTENT_TYPES = {
            "*/*", "text/*", "text/html", "text/plain", "text/x-hdml", "text/x-ttml",
            "text/x-vCalendar", "text/x-vCard", "text/vnd.wap.wml", "text/vnd.wap.wmlscript",
            "text/vnd.wap.wta-event", "multipart/*", "multipart/mixed", "multipart/form-data",
            "multipart/byterantes", "multipart/alternative", "application/*",
            "application/java-vm", "application/x-www-form-urlencoded", "application/x-hdmlc",
            "application/vnd.wap.wmlc", "application/vnd.wap.wmlscriptc",
            "application/vnd.wap.wta-eventc", "application/vnd.wap.uaprof",
            "application/vnd.wap.wtls-ca-certificate", "application/vnd.wap.wtls-user-certificate",
            "application/x-x509-ca-cert", "application/x-x509-user-cert", "image/*",
            "image/gif", "image/jpeg", "image/tiff", "image/png", "image/vnd.wap.wbmp",
            "application/vnd.wap.multipart.*", "application/vnd.wap.multipart.mixed",
            "application/vnd.wap.multipart.form-data", "application/vnd.wap.multipart.byteranges",
            "application/vnd.wap.multipart.alternative", "application/xml", "text/xml",
            "application/vnd.wap.wbxml", "application/x-x968-cross-cert",
            "application/x-x968-ca-cert", "application/x-x968-user-cert", "text/vnd.wap.si",
            "application/vnd.wap.sic", "text/vnd.wap.sl", "application/vnd.wap.slc",
            "text/vnd.wap.co", "application/vnd.wap.coc",
            "application/vnd.wap.multipart.related", "application/vnd.wap.sia",
            "text/vnd.wap.connectivity-xml", "application/vnd.wap.connectivity-wbxml",
            "application/pkcs7-mime", "application/vnd.wap.hashed-certificate",
            "application/vnd.wap.signed-certificate", "application/vnd.wap.cert-response",
            "application/xhtml+xml", "application/wml+xml", "text/css",
            "application/vnd.wap.mms-message", "application/vnd.wap.rollover-certificate",
            "application/vnd.wap.locc+wbxml", "application/vnd.wap.loc+xml",
            "application/vnd.syncml.dm+wbxml", "application/vnd.syncml.dm+xml",
            "application/vnd.syncml.notification", "application/vnd.wap.xhtml+xml",
            "application/vnd.wv.csp.cir", "application/vnd.oma.dd+xml",
            "application/vnd.oma.drm.message", "application/vnd.oma.drm.content",
            "application/vnd.oma.drm.rights+xml", "application/vnd.oma.drm.rights+wbxml",
            "application/vnd.wv.csp+xml", "application/vnd.wv.csp+wbxml",
            "application/vnd.syncml.ds.notification", "audio/*", "video/*",
            "application/vnd.oma.dd2+xml", "application/mikey"
    };

    private KidsMmsPdu() { }

    public static final class Notification {
        public final boolean valid;
        public final String sender;
        public final String subject;
        public final String contentLocation;
        public final String transactionId;
        public final long dateMs;
        public final long expiryMs;
        public final long sizeBytes;

        private Notification(boolean valid, String sender, String subject, String contentLocation,
                             String transactionId, long dateMs, long expiryMs, long sizeBytes) {
            this.valid = valid;
            this.sender = sender == null ? "" : sender;
            this.subject = subject == null ? "" : subject;
            this.contentLocation = contentLocation == null ? "" : contentLocation;
            this.transactionId = transactionId == null ? "" : transactionId;
            this.dateMs = dateMs;
            this.expiryMs = expiryMs;
            this.sizeBytes = sizeBytes;
        }

        static Notification invalid() {
            return new Notification(false, "", "", "", "", 0L, 0L, 0L);
        }
    }

    public static final class Part {
        public final String contentType;
        public final String name;
        public final String filename;
        public final String contentId;
        public final String contentLocation;
        public final String charsetName;
        public final int charset;
        public final String transferEncoding;
        public final byte[] data;
        public final String text;

        Part(String contentType, String name, String filename, String contentId,
             String contentLocation, String charsetName, int charset, String transferEncoding,
             byte[] data, String text) {
            this.contentType = contentType == null ? "*/*" : contentType;
            this.name = name == null ? "" : name;
            this.filename = filename == null ? "" : filename;
            this.contentId = contentId == null ? "" : contentId;
            this.contentLocation = contentLocation == null ? "" : contentLocation;
            this.charsetName = charsetName == null ? "UTF-8" : charsetName;
            this.charset = charset;
            this.transferEncoding = transferEncoding == null ? "" : transferEncoding;
            this.data = data == null ? new byte[0] : data;
            this.text = text;
        }

        public boolean storesAsText() {
            String mime = contentType.toLowerCase(Locale.US);
            return "text/plain".equals(mime) || "text/html".equals(mime)
                    || "application/smil".equals(mime);
        }
    }

    public static final class Message {
        public final boolean valid;
        public final String sender;
        public final String subject;
        public final long dateMs;
        public final String contentType;
        public final String startContentId;
        public final List<String> to;
        public final List<String> cc;
        public final List<String> bcc;
        public final List<Part> parts;
        public final int rawSize;

        private Message(boolean valid, String sender, String subject, long dateMs,
                        String contentType, String startContentId, List<String> to,
                        List<String> cc, List<String> bcc, List<Part> parts, int rawSize) {
            this.valid = valid;
            this.sender = sender == null ? "" : sender;
            this.subject = subject == null ? "" : subject;
            this.dateMs = dateMs;
            this.contentType = contentType == null || contentType.length() == 0
                    ? "application/vnd.wap.multipart.related" : contentType;
            this.startContentId = startContentId == null ? "" : startContentId;
            this.to = Collections.unmodifiableList(to == null ? new ArrayList<String>() : to);
            this.cc = Collections.unmodifiableList(cc == null ? new ArrayList<String>() : cc);
            this.bcc = Collections.unmodifiableList(bcc == null ? new ArrayList<String>() : bcc);
            this.parts = Collections.unmodifiableList(parts == null ? new ArrayList<Part>() : parts);
            this.rawSize = rawSize;
        }

        static Message invalid() {
            return new Message(false, "", "", 0L, "", "", null, null, null, null, 0);
        }

        public boolean isTextOnly() {
            for (Part part : parts) {
                String mime = part.contentType.toLowerCase(Locale.US);
                if (!"application/smil".equals(mime) && !"text/plain".equals(mime)) return false;
            }
            return true;
        }

        /** First plain-text body if any, otherwise empty string. */
        public String plainText() {
            for (Part part : parts) {
                if ("text/plain".equalsIgnoreCase(part.contentType)
                        && part.text != null && part.text.length() > 0) {
                    return part.text;
                }
            }
            return "";
        }

        public String previewText() {
            String text = plainText();
            if (text.length() == 0) text = subject;
            if (text.length() == 0) return "MMS-сообщение";
            return truncate(sanitizeDisplay(text), MAX_PREVIEW_CHARS);
        }

        public boolean hasDownloadableAttachment() {
            return !parts.isEmpty() && !isTextOnly();
        }
    }

    public static Notification parseNotification(byte[] pdu) {
        return parseNotification(pdu, System.currentTimeMillis());
    }

    public static Notification parseNotification(byte[] pdu, long nowMs) {
        if (pdu == null || pdu.length == 0 || pdu.length > MAX_PDU_BYTES) {
            return Notification.invalid();
        }
        try {
            Reader reader = new Reader(pdu);
            Headers headers = parseHeaders(reader, nowMs);
            if (headers == null) return Notification.invalid();
            if (headers.messageType != MESSAGE_TYPE_NOTIFICATION_IND || headers.mmsVersion == 0) {
                return Notification.invalid();
            }
            String location = headers.contentLocation == null ? "" : headers.contentLocation.trim();
            if (location.length() == 0 || location.length() > 4096) {
                return Notification.invalid();
            }
            if (headers.expirySeconds < 0L) return Notification.invalid();
            long dateMs = headers.dateSeconds > 0L
                    ? secondsToMillis(headers.dateSeconds) : nowMs;
            long expiryMs = headers.expirySeconds > 0L
                    ? secondsToMillis(headers.expirySeconds) : 0L;
            return new Notification(true, sanitizeAddress(headers.from),
                    truncate(sanitizeDisplay(headers.subject), 500), location,
                    truncate(headers.transactionId, 128), dateMs, expiryMs,
                    Math.max(0L, headers.messageSize));
        } catch (PduException | RuntimeException ignored) {
            return Notification.invalid();
        }
    }

    public static Message parseRetrieve(byte[] pdu) {
        if (pdu == null || pdu.length == 0 || pdu.length > MAX_PDU_BYTES) {
            return Message.invalid();
        }
        try {
            Reader reader = new Reader(pdu);
            Headers headers = parseHeaders(reader, System.currentTimeMillis());
            if (headers == null || headers.messageType != MESSAGE_TYPE_RETRIEVE_CONF
                    || headers.mmsVersion == 0 || headers.contentType == null) {
                return Message.invalid();
            }
            ContentType ct = headers.contentType;
            boolean multipart = ct.mime.toLowerCase(Locale.US).contains("multipart");
            List<Part> parts;
            if (multipart) {
                parts = parseParts(reader, 0);
                if (parts == null) return Message.invalid();
            } else {
                // Single-part MMS: the remaining bytes are the part content.
                byte[] data = reader.readBytes(reader.remaining());
                String text = null;
                String mime = ct.mime.toLowerCase(Locale.US);
                if ("text/plain".equals(mime) || "text/html".equals(mime)) {
                    text = decodeText(data, ct.charsetName);
                }
                parts = new ArrayList<>(1);
                parts.add(new Part(ct.mime, ct.name, ct.filename, "", "", ct.charsetName,
                        ct.charsetMib, "", data, text));
            }
            long dateMs = headers.dateSeconds > 0L ? secondsToMillis(headers.dateSeconds) : 0L;
            return new Message(true, sanitizeAddress(headers.from),
                    truncate(sanitizeDisplay(headers.subject), 500), dateMs, ct.mime,
                    ct.startParam, headers.to, headers.cc, headers.bcc, parts, pdu.length);
        } catch (PduException | RuntimeException ignored) {
            return Message.invalid();
        }
    }

    // ---- Headers ----

    private static final class Headers {
        int messageType;
        int mmsVersion;
        String from = "";
        String subject = "";
        String contentLocation = "";
        String transactionId = "";
        long dateSeconds;
        long expirySeconds;
        long messageSize;
        ContentType contentType;
        final List<String> to = new ArrayList<>();
        final List<String> cc = new ArrayList<>();
        final List<String> bcc = new ArrayList<>();
    }

    private static final class ContentType {
        String mime = "*/*";
        String name = "";
        String filename = "";
        String startParam = "";
        String typeParam = "";
        String charsetName = "UTF-8";
        int charsetMib = 106;
    }

    private static Headers parseHeaders(Reader reader, long nowMs) throws PduException {
        Headers headers = new Headers();
        while (reader.remaining() > 0) {
            int header = reader.readByte();
            if (header == 0) break;
            if (header >= 32 && header <= 127) {
                // Application header: the token byte is the first byte of the text-string name.
                reader.pos--;
                reader.readTextString();
                reader.readTextString();
                continue;
            }
            switch (header) {
                case MESSAGE_TYPE:
                    headers.messageType = reader.readByte();
                    break;
                case MMS_VERSION:
                    headers.mmsVersion = reader.readShortInteger();
                    break;
                case DATE:
                    headers.dateSeconds = reader.readLongInteger();
                    break;
                case MESSAGE_SIZE:
                    headers.messageSize = reader.readLongInteger();
                    break;
                case REPLY_CHARGING_SIZE:
                    reader.readLongInteger();
                    break;
                case DELIVERY_TIME:
                    readTimeValue(reader, nowMs);
                    break;
                case EXPIRY:
                    headers.expirySeconds = readTimeValue(reader, nowMs);
                    break;
                case REPLY_CHARGING_DEADLINE:
                    readTimeValue(reader, nowMs);
                    break;
                case MESSAGE_COUNT:
                case START:
                case LIMIT:
                    reader.readIntegerValue();
                    break;
                case TRANSACTION_ID:
                    headers.transactionId = reader.readTextStringUtf8();
                    break;
                case CONTENT_LOCATION:
                    headers.contentLocation = reader.readTextStringUtf8();
                    break;
                case MESSAGE_ID:
                case REPLY_CHARGING_ID:
                case APPLIC_ID:
                case REPLY_APPLIC_ID:
                case AUX_APPLIC_ID:
                case REPLACE_ID:
                case CANCEL_ID:
                    reader.readTextString();
                    break;
                case SUBJECT:
                    headers.subject = reader.readEncodedString();
                    break;
                case RESPONSE_TEXT:
                case RETRIEVE_TEXT:
                case STORE_STATUS_TEXT:
                case STATUS_TEXT:
                case RECOMMENDED_RETRIEVAL_MODE_TEXT:
                    reader.readEncodedString();
                    break;
                case FROM:
                    headers.from = parseFrom(reader);
                    break;
                case TO:
                    headers.to.add(stripAddressSuffix(reader.readEncodedString()));
                    break;
                case CC:
                    headers.cc.add(stripAddressSuffix(reader.readEncodedString()));
                    break;
                case BCC:
                    headers.bcc.add(stripAddressSuffix(reader.readEncodedString()));
                    break;
                case MESSAGE_CLASS:
                    if (reader.peekByte() >= 0x80) reader.readByte();
                    else reader.readTextString();
                    break;
                case PREVIOUSLY_SENT_BY:
                    reader.readValueLength();
                    reader.readIntegerValue();
                    reader.readEncodedString();
                    break;
                case PREVIOUSLY_SENT_DATE:
                    reader.readValueLength();
                    reader.readIntegerValue();
                    reader.readLongInteger();
                    break;
                case MM_FLAGS:
                    reader.readValueLength();
                    reader.readByte();
                    reader.readEncodedString();
                    break;
                case MBOX_TOTALS:
                case MBOX_QUOTAS:
                    reader.readValueLength();
                    reader.readByte();
                    reader.readIntegerValue();
                    break;
                case ELEMENT_DESCRIPTOR:
                    parseContentType(reader, false);
                    break;
                case CONTENT_TYPE:
                    headers.contentType = parseContentType(reader, true);
                    return headers;
                case DELIVERY_REPORT:
                case PRIORITY:
                case READ_REPORT:
                case REPORT_ALLOWED:
                case RESPONSE_STATUS:
                case SENDER_VISIBILITY:
                case STATUS:
                case RETRIEVE_STATUS:
                case READ_STATUS:
                case REPLY_CHARGING:
                case STORE:
                case MM_STATE:
                case STORE_STATUS:
                case STORED:
                case TOTALS:
                case QUOTAS:
                case DISTRIBUTION_INDICATOR:
                case RECOMMENDED_RETRIEVAL_MODE:
                case CONTENT_CLASS:
                case DRM_CONTENT:
                case ADAPTATION_ALLOWED:
                case CANCEL_STATUS:
                    reader.readByte();
                    break;
                default:
                    throw new PduException();
            }
        }
        return headers;
    }

    private static String parseFrom(Reader reader) throws PduException {
        reader.readValueLength();
        int token = reader.readByte();
        if (token == 0x80) {
            return stripAddressSuffix(reader.readEncodedString());
        }
        if (token == 0x81) return "";
        throw new PduException();
    }

    private static long readTimeValue(Reader reader, long nowMs) throws PduException {
        reader.readValueLength();
        int token = reader.readByte();
        long value = reader.readLongInteger();
        if (value < 0L) return -1L;
        if (token == 0x80) return value; // absolute seconds
        if (token == 0x81) { // relative delta seconds
            long nowSeconds = Math.max(0L, nowMs / 1000L);
            if (value > Long.MAX_VALUE - nowSeconds) return Long.MAX_VALUE;
            return nowSeconds + value;
        }
        return -1L;
    }

    // ---- Content-Type / parts ----

    private static ContentType parseContentType(Reader reader, boolean parameters)
            throws PduException {
        ContentType result = new ContentType();
        int first = reader.peekByte();
        if (first < 32) {
            int totalLength = reader.readValueLength();
            if (totalLength <= 0 || totalLength > reader.remaining()) throw new PduException();
            int start = reader.pos;
            int innerEnd = start + totalLength;
            int kind = reader.peekByte();
            if (kind >= 32 && kind <= 127) {
                result.mime = utf8(reader.readTextString());
            } else if (kind > 127) {
                int index = reader.readShortInteger();
                result.mime = wellKnownType(index);
            } else {
                throw new PduException();
            }
            int consumed = reader.pos - start;
            if (consumed <= 0 || consumed > totalLength) throw new PduException();
            byte[] params = reader.readBytes(totalLength - consumed);
            if (parameters && params.length > 0) {
                parseContentTypeParams(new Reader(params), result);
            }
            if (reader.pos > innerEnd) throw new PduException();
        } else if (first <= 127) {
            result.mime = utf8(reader.readTextString());
        } else {
            result.mime = wellKnownType(reader.readShortInteger());
        }
        result.mime = result.mime == null ? "*/*" : result.mime.trim();
        if (result.mime.length() == 0) result.mime = "*/*";
        return result;
    }

    private static void parseContentTypeParams(Reader params, ContentType out)
            throws PduException {
        while (params.remaining() > 0) {
            int id = params.readByte();
            switch (id) {
                case PARAM_TYPE:
                case PARAM_CT_MR_TYPE: {
                    int first = params.peekByte();
                    if (first > 127) out.typeParam = wellKnownType(params.readShortInteger());
                    else out.typeParam = utf8(params.readTextString());
                    break;
                }
                case PARAM_START:
                case PARAM_DEP_START:
                    out.startParam = utf8(params.readTextString());
                    break;
                case PARAM_CHARSET: {
                    int first = params.peekByte();
                    if (first == 0 || (first > 32 && first < 127)) {
                        String name = ascii(params.readTextString()).trim();
                        if (name.length() > 0) {
                            out.charsetName = name;
                            out.charsetMib = mibForName(name);
                        }
                    } else {
                        out.charsetMib = (int) params.readIntegerValue();
                        out.charsetName = nameForMib(out.charsetMib);
                    }
                    break;
                }
                case PARAM_NAME:
                case PARAM_DEP_NAME:
                    out.name = truncate(utf8(params.readTextString()), 255);
                    break;
                case PARAM_FILENAME:
                case PARAM_DEP_FILENAME:
                    out.filename = truncate(utf8(params.readTextString()), 255);
                    break;
                default:
                    return; // Unknown parameter: the rest of the bounded slice is ignored.
            }
        }
    }

    private static List<Part> parseParts(Reader reader, int depth) throws PduException {
        if (depth > 2) throw new PduException();
        int count = reader.readUnsignedInt();
        if (count < 0 || count > MAX_PARTS) throw new PduException();
        List<Part> parts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int headerLength = reader.readUnsignedInt();
            int dataLength = reader.readUnsignedInt();
            if (headerLength <= 0 || dataLength < 0 || dataLength > MAX_PDU_BYTES) {
                throw new PduException();
            }
            if (headerLength > reader.remaining()) throw new PduException();
            byte[] headerBytes = reader.readBytes(headerLength);
            if (dataLength > reader.remaining()) throw new PduException();
            byte[] data = reader.readBytes(dataLength);

            Reader headers = new Reader(headerBytes);
            ContentType ct = parseContentType(headers, true);
            String contentLocation = "";
            String contentId = "";
            String filename = ct.filename;
            String transferEncoding = "";
            while (headers.remaining() > 0) {
                int header = headers.readByte();
                if (header == PART_CONTENT_LOCATION) {
                    contentLocation = headers.readTextStringUtf8();
                } else if (header == PART_CONTENT_ID) {
                    contentId = utf8(headers.readQuotedString());
                } else if (header == PART_CONTENT_DISPOSITION
                        || header == PART_DEP_CONTENT_DISPOSITION) {
                    String dispositionFilename = parseDisposition(headers);
                    if (dispositionFilename.length() > 0) filename = dispositionFilename;
                } else if (header == PART_CONTENT_TRANSFER_ENCODING) {
                    transferEncoding = ascii(headers.readTextString()).trim();
                } else if (header >= 32 && header <= 127) {
                    // Unassigned header: the token byte starts the text-string header name.
                    headers.pos--;
                    String name = utf8(headers.readTextString());
                    String value = utf8(headers.readTextString());
                    if ("Content-Transfer-Encoding".equalsIgnoreCase(name)) {
                        transferEncoding = value.trim();
                    }
                } else {
                    // Unknown assigned part header: cannot know its value length; stop parsing
                    // headers for this part. The part data boundary is still exact.
                    break;
                }
            }
            String transfer = transferEncoding;
            if (transfer.length() > 0) {
                if ("base64".equalsIgnoreCase(transfer)) data = decodeBase64(data);
                else if ("quoted-printable".equalsIgnoreCase(transfer)) {
                    data = decodeQuotedPrintable(data);
                }
            }

            if (ct.mime.toLowerCase(Locale.US).contains("multipart")
                    && ct.mime.toLowerCase(Locale.US).contains("alternative")
                    && depth < 2 && data.length > 0) {
                try {
                    List<Part> nested = parseParts(new Reader(data), depth + 1);
                    if (!nested.isEmpty()) {
                        parts.add(nested.get(0));
                        continue;
                    }
                } catch (PduException ignored) {
                    // Fall back to storing the raw part below.
                }
            }

            String text = null;
            String mime = ct.mime.toLowerCase(Locale.US);
            if ("text/plain".equals(mime) || "text/html".equals(mime)
                    || "application/smil".equals(mime)) {
                text = decodeText(data, ct.charsetName);
            }
            parts.add(new Part(ct.mime, ct.name, filename, contentId, contentLocation,
                    ct.charsetName, ct.charsetMib, transfer, data, text));
        }
        return parts;
    }

    private static String parseDisposition(Reader headers) throws PduException {
        int length = headers.readValueLength();
        if (length < 0 || length > headers.remaining()) throw new PduException();
        byte[] slice = headers.readBytes(length);
        Reader dr = new Reader(slice);
        if (dr.remaining() == 0) return "";
        int first = dr.peekByte();
        if (first >= 0x80) dr.readByte();
        else dr.readTextString(); // token text disposition
        String filename = "";
        while (dr.remaining() > 0) {
            int param = dr.readByte();
            if (param == PARAM_FILENAME || param == PARAM_NAME) {
                String value = utf8(dr.readTextString());
                if (filename.length() == 0) filename = truncate(value, 255);
            } else {
                break;
            }
        }
        return filename;
    }

    private static String wellKnownType(int index) throws PduException {
        if (index < 0 || index >= CONTENT_TYPES.length) throw new PduException();
        return CONTENT_TYPES[index];
    }

    // ---- Encoding helpers ----

    private static String decodeText(byte[] data, String charsetName) {
        String name = charsetName == null || charsetName.trim().length() == 0
                ? "UTF-8" : charsetName.trim();
        try {
            return new String(data, Charset.forName(name));
        } catch (RuntimeException ignored) {
            return new String(data, UTF8);
        }
    }

    private static String utf8(byte[] data) {
        return new String(data, UTF8);
    }

    private static String ascii(byte[] data) {
        return new String(data, ASCII);
    }

    private static String nameForMib(int mib) {
        switch (mib) {
            case 3: return "US-ASCII";
            case 4: return "ISO-8859-1";
            case 106: return "UTF-8";
            case 1000: return "UTF-16BE";
            case 1013: return "UTF-16BE";
            case 1014: return "UTF-16LE";
            case 1251: return "windows-1251";
            case 1252: return "windows-1252";
            case 2251: return "ISO-8859-5";
            default: return "UTF-8";
        }
    }

    private static int mibForName(String name) {
        String lower = name.toLowerCase(Locale.US);
        if ("us-ascii".equals(lower) || "ascii".equals(lower)) return 3;
        if ("iso-8859-1".equals(lower) || "latin1".equals(lower)) return 4;
        if ("utf-8".equals(lower)) return 106;
        if ("utf-16be".equals(lower)) return 1013;
        if ("utf-16le".equals(lower)) return 1014;
        if ("windows-1251".equals(lower) || "cp1251".equals(lower)) return 1251;
        if ("windows-1252".equals(lower) || "cp1252".equals(lower)) return 1252;
        if ("iso-8859-5".equals(lower)) return 2251;
        return 0;
    }

    private static byte[] decodeBase64(byte[] input) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(input.length * 3 / 4);
        int buffer = 0;
        int bits = 0;
        boolean sawPad = false;
        for (byte raw : input) {
            int c = raw & 0xff;
            if (c == ' ' || c == '\r' || c == '\n' || c == '\t') continue;
            if (c == '=') {
                sawPad = true;
                continue;
            }
            if (sawPad) return input;
            int value;
            if (c >= 'A' && c <= 'Z') value = c - 'A';
            else if (c >= 'a' && c <= 'z') value = c - 'a' + 26;
            else if (c >= '0' && c <= '9') value = c - '0' + 52;
            else if (c == '+') value = 62;
            else if (c == '/') value = 63;
            else return input;
            buffer = (buffer << 6) | value;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buffer >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }

    private static byte[] decodeQuotedPrintable(byte[] input) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(input.length);
        for (int i = 0; i < input.length; i++) {
            int c = input[i] & 0xff;
            if (c != '=') {
                out.write(c);
                continue;
            }
            if (i + 1 < input.length && input[i + 1] == '\r'
                    && i + 2 < input.length && input[i + 2] == '\n') {
                i += 2;
                continue;
            }
            if (i + 1 < input.length && input[i + 1] == '\n') {
                i += 1;
                continue;
            }
            if (i + 2 < input.length) {
                int hi = hexValue(input[i + 1] & 0xff);
                int lo = hexValue(input[i + 2] & 0xff);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            out.write(c);
        }
        return out.toByteArray();
    }

    private static int hexValue(int c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }

    // ---- General helpers ----

    private static String stripAddressSuffix(String address) {
        if (address == null) return "";
        String value = address.trim();
        int slash = value.indexOf('/');
        if (slash > 0) value = value.substring(0, slash).trim();
        return sanitizeDisplay(value);
    }

    private static String sanitizeAddress(String address) {
        return stripAddressSuffix(address);
    }

    private static String sanitizeDisplay(String raw) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder(Math.min(raw.length(), 512));
        for (int i = 0; i < raw.length() && out.length() < 512; i++) {
            char c = raw.charAt(i);
            if (c == '\r') continue;
            if (c == '\n' || c == '\t' || c >= 0x20) out.append(c);
        }
        return out.toString().trim();
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        if (value.length() <= max) return value;
        return value.substring(0, max);
    }

    private static long secondsToMillis(long seconds) {
        if (seconds <= 0L) return 0L;
        if (seconds > Long.MAX_VALUE / 1000L) return Long.MAX_VALUE;
        return seconds * 1000L;
    }

    private static final class PduException extends Exception {
        PduException() {
            super();
        }

        @Override
        public Throwable fillInStackTrace() {
            // Parsing rejects untrusted input; avoid the cost of capturing stack traces.
            return this;
        }
    }

    private static final class Reader {
        final byte[] data;
        final int end;
        int pos;

        Reader(byte[] data) {
            this.data = data == null ? new byte[0] : data;
            this.end = this.data.length;
            this.pos = 0;
        }

        int remaining() {
            return end - pos;
        }

        int peekByte() throws PduException {
            if (pos >= end) throw new PduException();
            return data[pos] & 0xff;
        }

        int readByte() throws PduException {
            if (pos >= end) throw new PduException();
            return data[pos++] & 0xff;
        }

        byte[] readBytes(int count) throws PduException {
            if (count < 0 || count > remaining()) throw new PduException();
            byte[] result = new byte[count];
            System.arraycopy(data, pos, result, 0, count);
            pos += count;
            return result;
        }

        int readUnsignedInt() throws PduException {
            int result = 0;
            for (int i = 0; i < 5; i++) {
                int temp = readByte();
                if ((result & 0xfe000000) != 0) throw new PduException();
                result = (result << 7) | (temp & 0x7f);
                if ((temp & 0x80) == 0) return result;
            }
            throw new PduException();
        }

        int readValueLength() throws PduException {
            int first = readByte();
            if (first <= 30) return first;
            if (first == 31) return readUnsignedInt();
            throw new PduException();
        }

        int readShortInteger() throws PduException {
            return readByte() & 0x7f;
        }

        long readLongInteger() throws PduException {
            int count = readByte();
            if (count > 8 || count > remaining()) throw new PduException();
            long result = 0L;
            for (int i = 0; i < count; i++) {
                result = (result << 8) | (long) readByte();
            }
            return result;
        }

        long readIntegerValue() throws PduException {
            int first = peekByte();
            if (first > 127) return readShortInteger();
            return readLongInteger();
        }

        byte[] readTextString() throws PduException {
            return readWapString(false);
        }

        String readTextStringUtf8() throws PduException {
            return utf8(readTextString());
        }

        byte[] readQuotedString() throws PduException {
            return readWapString(true);
        }

        private byte[] readWapString(boolean quoted) throws PduException {
            int first = peekByte();
            if (quoted && first == 34) {
                readByte();
            } else if (!quoted && first == 127) {
                readByte();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            while (true) {
                int b = readByte();
                if (b == 0) break;
                if (out.size() >= MAX_STRING_BYTES) throw new PduException();
                out.write(b);
            }
            return out.toByteArray();
        }

        String readEncodedString() throws PduException {
            int first = peekByte();
            if (first == 0) {
                readByte();
                return "";
            }
            int charset = 0;
            if (first < 32) {
                readValueLength();
                charset = readShortInteger();
            }
            byte[] text = readTextString();
            String charsetName = charset == 0 ? "UTF-8" : nameForMib(charset);
            return decodeText(text, charsetName);
        }
    }
}
