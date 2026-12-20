package com.benny.openlauncher.util;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.Base64;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class KidsMmsPduTest {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Charset UTF16BE = Charset.forName("UTF-16BE");
    private static final long PDU_DATE_SECONDS = 1700000000L;

    // ---- Notification Indication PDUs ----

    @Test public void validNotificationIsParsed() {
        byte[] pdu = concat(
                bytes(0x8C, 0x82), // Message-Type: m-notification-ind
                bytes(0x8D, 0x90), // MMS-Version: 1.0
                bytes(0x89), withLength(fromValue("+71234567890/TYPE=PLMN", true)),
                bytes(0x85), longIntBytes(PDU_DATE_SECONDS),
                bytes(0x88), timeValue(0x80, PDU_DATE_SECONDS + 3600L),
                bytes(0x8E), longIntBytes(12345L),
                bytes(0x96), encodedStringBytes("Привет, MMS", true),
                bytes(0x98), textString("tx-123"),
                bytes(0x83), textString("http://mmsc.example/msg?id=42"),
                bytes(0x00));

        KidsMmsPdu.Notification n = KidsMmsPdu.parseNotification(pdu, 123L);
        assertTrue(n.valid);
        assertEquals("+71234567890", n.sender);
        assertEquals("Привет, MMS", n.subject);
        assertEquals("http://mmsc.example/msg?id=42", n.contentLocation);
        assertEquals("tx-123", n.transactionId);
        assertEquals(PDU_DATE_SECONDS * 1000L, n.dateMs);
        assertEquals((PDU_DATE_SECONDS + 3600L) * 1000L, n.expiryMs);
        assertEquals(12345L, n.sizeBytes);
    }

    @Test public void notificationSupportsRelativeExpiryAndInsertAddress() {
        long nowMs = 1700000000000L;
        byte[] pdu = concat(
                bytes(0x8C, 0x82),
                bytes(0x8D, 0x90),
                bytes(0x89, 0x01, 0x81), // From: insert-address-token
                bytes(0x88), timeValue(0x81, 3600L), // relative expiry +1h
                bytes(0x8E), longIntBytes(999L),
                bytes(0x83), textString("http://mmsc.example/rel"));

        KidsMmsPdu.Notification n = KidsMmsPdu.parseNotification(pdu, nowMs);
        assertTrue(n.valid);
        assertEquals("", n.sender);
        assertEquals(nowMs, n.dateMs);
        assertEquals((nowMs / 1000L + 3600L) * 1000L, n.expiryMs);
        assertEquals(999L, n.sizeBytes);
    }

    @Test public void notificationRejectsMalformedInput() {
        byte[] valid = concat(
                bytes(0x8C, 0x82),
                bytes(0x8D, 0x90),
                bytes(0x89), withLength(fromValue("+71234567890/TYPE=PLMN", false)),
                bytes(0x96), textString("Subject"),
                bytes(0x83), textString("http://mmsc.example/ok"));
        assertTrue(KidsMmsPdu.parseNotification(valid).valid);

        assertFalse(KidsMmsPdu.parseNotification(null).valid);
        assertFalse(KidsMmsPdu.parseNotification(new byte[0]).valid);
        for (int length = 0; length < valid.length; length++) {
            assertFalse("prefix length " + length,
                    KidsMmsPdu.parseNotification(
                            Arrays.copyOf(valid, length)).valid);
        }

        // Wrong message type (retrieve instead of notification).
        assertFalse(KidsMmsPdu.parseNotification(concat(
                bytes(0x8C, 0x84), bytes(0x8D, 0x90),
                bytes(0x83), textString("http://mmsc.example/x"))).valid);

        // Missing MMS version.
        assertFalse(KidsMmsPdu.parseNotification(concat(
                bytes(0x8C, 0x82),
                bytes(0x83), textString("http://mmsc.example/x"))).valid);

        // Missing or empty content location.
        assertFalse(KidsMmsPdu.parseNotification(concat(
                bytes(0x8C, 0x82), bytes(0x8D, 0x90))).valid);
        assertFalse(KidsMmsPdu.parseNotification(concat(
                bytes(0x8C, 0x82), bytes(0x8D, 0x90),
                bytes(0x83), textString(""))).valid);

        // Unknown/unsupported header field.
        assertFalse(KidsMmsPdu.parseNotification(concat(
                bytes(0x8C, 0x82), bytes(0x8D, 0x90),
                bytes(0x01, 0x02),
                bytes(0x83), textString("http://mmsc.example/x"))).valid);

        // Invalid expiry value token.
        assertFalse(KidsMmsPdu.parseNotification(concat(
                bytes(0x8C, 0x82), bytes(0x8D, 0x90),
                bytes(0x88), timeValue(0x82, 10L),
                bytes(0x83), textString("http://mmsc.example/x"))).valid);

        // Oversized PDU is rejected before any parsing.
        assertFalse(KidsMmsPdu.parseNotification(
                new byte[8 * 1024 * 1024 + 1]).valid);
    }

    // ---- Retrieve Conf PDUs (multipart related) ----

    @Test public void multipartRetrieveWithTextAndImageIsParsed() {
        byte[] imageBytes = new byte[]{
                (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x01, 0x02, (byte) 0xFE
        };
        byte[] smilData = "<smil><body><text src=\"text.txt\"/>"
                .concat("<img src=\"image.jpg\"/></body></smil>").getBytes(UTF8);
        byte[] textData = "Привет из MMS".getBytes(UTF8);
        byte[] imageBase64 = Base64.getEncoder().encodeToString(imageBytes).getBytes(UTF8);

        byte[] smilPart = part(concat(
                textContentTypeBytes("application/smil", nameParam("smil.xml")),
                bytes(0x8E), textString("smil.xml")), smilData);
        byte[] textPart = part(concat(
                contentTypeBytes(0x03, charsetParam(106), nameParam("text.txt")),
                bytes(0xC0), quotedString("<text1>"),
                bytes(0x8E), textString("text.txt")), textData);
        byte[] imageDisposition = concat(
                bytes(0x81), bytes(0x98), textString("photo.jpg"));
        byte[] imagePart = part(concat(
                contentTypeBytes(0x1E, nameParam("image.jpg")),
                bytes(0xC0), quotedString("<img1>"),
                bytes(0x8E), textString("image.jpg"),
                bytes(0xC5), withLength(imageDisposition),
                // Unassigned part header encoded as token-text name + text value.
                textString("Content-Transfer-Encoding"), textString("base64")),
                imageBase64);

        byte[] pdu = concat(
                retrieveHeaders("Фото", startParam("<smil>")),
                body(smilPart, textPart, imagePart));

        KidsMmsPdu.Message message = KidsMmsPdu.parseRetrieve(pdu);
        assertTrue(message.valid);
        assertEquals("+79990001122", message.sender);
        assertEquals("Фото", message.subject);
        assertEquals(PDU_DATE_SECONDS * 1000L, message.dateMs);
        assertEquals("application/vnd.wap.multipart.related", message.contentType);
        assertEquals("<smil>", message.startContentId);
        assertEquals(pdu.length, message.rawSize);
        assertEquals(3, message.parts.size());

        KidsMmsPdu.Part smil = message.parts.get(0);
        assertEquals("application/smil", smil.contentType);
        assertEquals("smil.xml", smil.name);
        assertEquals("smil.xml", smil.contentLocation);
        assertTrue(smil.storesAsText());
        assertTrue(smil.text.startsWith("<smil>"));

        KidsMmsPdu.Part text = message.parts.get(1);
        assertEquals("text/plain", text.contentType);
        assertEquals("text.txt", text.name);
        assertEquals("<text1>", text.contentId);
        assertEquals("text.txt", text.contentLocation);
        assertEquals("UTF-8", text.charsetName);
        assertEquals(106, text.charset);
        assertEquals("Привет из MMS", text.text);
        assertArrayEquals(textData, text.data);
        assertTrue(text.storesAsText());

        KidsMmsPdu.Part image = message.parts.get(2);
        assertEquals("image/jpeg", image.contentType);
        assertEquals("photo.jpg", image.filename);
        assertEquals("<img1>", image.contentId);
        assertEquals("image.jpg", image.contentLocation);
        assertEquals("base64", image.transferEncoding);
        assertArrayEquals(imageBytes, image.data);
        assertNull(image.text);
        assertFalse(image.storesAsText());

        assertEquals("Привет из MMS", message.plainText());
        assertEquals("Привет из MMS", message.previewText());
        assertFalse(message.isTextOnly());
        assertTrue(message.hasDownloadableAttachment());
    }

    @Test public void textOnlyMultipartHasNoAttachment() {
        byte[] smilPart = part(
                textContentTypeBytes("application/smil"),
                "<smil/>".getBytes(UTF8));
        byte[] textPart = part(
                contentTypeBytes(0x03, charsetParam(106)),
                "Только текст".getBytes(UTF8));
        byte[] pdu = concat(
                retrieveHeaders("Тема", null),
                body(smilPart, textPart));

        KidsMmsPdu.Message message = KidsMmsPdu.parseRetrieve(pdu);
        assertTrue(message.valid);
        assertEquals(2, message.parts.size());
        assertTrue(message.isTextOnly());
        assertFalse(message.hasDownloadableAttachment());
        assertEquals("Только текст", message.plainText());
        assertEquals("Только текст", message.previewText());
    }

    @Test public void subjectIsPreviewFallbackWhenNoPlainText() {
        byte[] imagePart = part(
                contentTypeBytes(0x1E),
                new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
        byte[] pdu = concat(
                retrieveHeaders("Только фото", null),
                body(imagePart));

        KidsMmsPdu.Message message = KidsMmsPdu.parseRetrieve(pdu);
        assertTrue(message.valid);
        assertEquals("", message.plainText());
        assertEquals("Только фото", message.previewText());
        assertFalse(message.isTextOnly());
        assertTrue(message.hasDownloadableAttachment());
    }

    @Test public void previewFallsBackToGenericLabel() {
        byte[] pdu = concat(
                bytes(0x8C, 0x84),
                bytes(0x8D, 0x90),
                bytes(0x84), contentTypeBytes(0x33),
                body(part(contentTypeBytes(0x1E), new byte[]{1, 2, 3})));

        KidsMmsPdu.Message message = KidsMmsPdu.parseRetrieve(pdu);
        assertTrue(message.valid);
        assertEquals("", message.subject);
        assertEquals("", message.plainText());
        assertEquals("MMS-сообщение", message.previewText());
    }

    @Test public void multipartAlternativeUsesFirstNestedPart() {
        byte[] nestedText = part(
                contentTypeBytes(0x03, charsetParam(106)),
                "Вариант 1".getBytes(UTF8));
        byte[] nestedHtml = part(
                contentTypeBytes(0x02, charsetParam(106)),
                "<b>Вариант 1</b>".getBytes(UTF8));
        byte[] alternativeData = body(nestedText, nestedHtml);
        byte[] outerPart = part(contentTypeBytes(0x0F), alternativeData);
        byte[] pdu = concat(
                retrieveHeaders("Альтернатива", null),
                body(outerPart));

        KidsMmsPdu.Message message = KidsMmsPdu.parseRetrieve(pdu);
        assertTrue(message.valid);
        assertEquals(1, message.parts.size());
        KidsMmsPdu.Part chosen = message.parts.get(0);
        assertEquals("text/plain", chosen.contentType);
        assertEquals("Вариант 1", chosen.text);
        assertTrue(message.isTextOnly());
        assertEquals("Вариант 1", message.previewText());
    }

    @Test public void singlePartTextUsesCharsetFromContentType() {
        byte[] textData = "Привет".getBytes(UTF16BE);
        byte[] pdu = concat(
                bytes(0x8C, 0x84),
                bytes(0x8D, 0x90),
                bytes(0x85), longIntBytes(PDU_DATE_SECONDS),
                bytes(0x96), encodedStringBytes("Тема", true),
                bytes(0x84), contentTypeBytes(0x03, charsetParam(1000)),
                textData);

        KidsMmsPdu.Message message = KidsMmsPdu.parseRetrieve(pdu);
        assertTrue(message.valid);
        assertEquals("Тема", message.subject);
        assertEquals("text/plain", message.contentType);
        assertEquals(1, message.parts.size());
        KidsMmsPdu.Part text = message.parts.get(0);
        assertEquals("text/plain", text.contentType);
        assertEquals("UTF-16BE", text.charsetName);
        assertEquals(1000, text.charset);
        assertEquals("Привет", text.text);
        assertArrayEquals(textData, text.data);
        assertEquals("Привет", message.previewText());
        assertTrue(message.isTextOnly());
        assertFalse(message.hasDownloadableAttachment());
    }

    @Test public void quotedPrintableAndWindows1251AreDecoded() {
        byte[] partHeaders = concat(
                contentTypeBytes(0x03, charsetParam(1251)),
                bytes(0xC8), textString("quoted-printable"));
        byte[] pdu = concat(
                retrieveHeaders("Кодировка", null),
                body(part(partHeaders, "=CF=F0=E8=E2=E5=F2".getBytes(UTF8))));

        KidsMmsPdu.Message message = KidsMmsPdu.parseRetrieve(pdu);
        assertTrue(message.valid);
        KidsMmsPdu.Part text = message.parts.get(0);
        assertEquals("windows-1251", text.charsetName);
        assertEquals(1251, text.charset);
        assertEquals("quoted-printable", text.transferEncoding);
        assertArrayEquals(new byte[]{
                (byte) 0xCF, (byte) 0xF0, (byte) 0xE8, (byte) 0xE2, (byte) 0xE5, (byte) 0xF2
        }, text.data);
        assertEquals("Привет", text.text);
        assertEquals("Привет", message.previewText());
    }

    @Test public void windows1251RawTextIsDecoded() {
        byte[] partHeaders = contentTypeBytes(0x03, charsetParam(1251));
        byte[] pdu = concat(
                retrieveHeaders("Raw", null),
                body(part(partHeaders, new byte[]{(byte) 0xCC, (byte) 0xE8, (byte) 0xF0})));

        KidsMmsPdu.Message message = KidsMmsPdu.parseRetrieve(pdu);
        assertTrue(message.valid);
        assertEquals("Мир", message.plainText());
    }

    @Test public void malformedPartStructuresAreRejected() {
        byte[] headers = retrieveHeaders("Bad", null);
        byte[] goodHeaders = contentTypeBytes(0x03);

        // Zero header length.
        assertFalse(KidsMmsPdu.parseRetrieve(concat(
                headers, bytes(0x01, 0x00, 0x00))).valid);

        // Declared part data is truncated.
        assertFalse(KidsMmsPdu.parseRetrieve(concat(
                headers, bytes(0x01), uintBytes(goodHeaders.length), bytes(0x0A),
                goodHeaders, bytes(0x41, 0x42))).valid);

        // More parts than allowed.
        assertFalse(KidsMmsPdu.parseRetrieve(concat(
                headers, bytes(65))).valid);

        // Data length larger than the allowed PDU size.
        assertFalse(KidsMmsPdu.parseRetrieve(concat(
                headers, bytes(0x01), uintBytes(goodHeaders.length),
                uintBytes(8 * 1024 * 1024 + 1), goodHeaders)).valid);

        // Part count varint longer than five octets.
        assertFalse(KidsMmsPdu.parseRetrieve(concat(
                headers, bytes(0x81, 0x81, 0x81, 0x81, 0x81, 0x01))).valid);

        // Part with no data at all matches a truncated structure.
        assertFalse(KidsMmsPdu.parseRetrieve(concat(
                headers, bytes(0x01), uintBytes(goodHeaders.length), bytes(0x10),
                goodHeaders)).valid);

        // Wrong message type / missing mandatory fields / oversize.
        assertFalse(KidsMmsPdu.parseRetrieve(concat(
                bytes(0x8C, 0x82), bytes(0x8D, 0x90),
                bytes(0x84), contentTypeBytes(0x33))).valid);
        assertFalse(KidsMmsPdu.parseRetrieve(concat(
                bytes(0x8C, 0x84), bytes(0x8D, 0x90))).valid);
        assertFalse(KidsMmsPdu.parseRetrieve(null).valid);
        assertFalse(KidsMmsPdu.parseRetrieve(new byte[0]).valid);
        assertFalse(KidsMmsPdu.parseRetrieve(new byte[8 * 1024 * 1024 + 1]).valid);
    }

    @Test public void everyTruncatedPrefixOfMultipartPduIsRejected() {
        byte[] smilPart = part(textContentTypeBytes("application/smil"),
                "<smil/>".getBytes(UTF8));
        byte[] textPart = part(contentTypeBytes(0x03, charsetParam(106)),
                "Обрыв".getBytes(UTF8));
        byte[] pdu = concat(retrieveHeaders("Truncated", null), body(smilPart, textPart));
        assertTrue(KidsMmsPdu.parseRetrieve(pdu).valid);
        for (int length = 0; length < pdu.length; length++) {
            assertFalse("prefix length " + length,
                    KidsMmsPdu.parseRetrieve(Arrays.copyOf(pdu, length)).valid);
        }
    }

    // ---- PDU construction helpers ----

    private static byte[] retrieveHeaders(String subject, byte[] topLevelParam) {
        return concat(
                bytes(0x8C, 0x84), // Message-Type: m-retrieve-conf
                bytes(0x8D, 0x90), // MMS-Version: 1.0
                bytes(0x85), longIntBytes(PDU_DATE_SECONDS),
                bytes(0x89), withLength(fromValue("+79990001122/TYPE=PLMN", true)),
                bytes(0x96), encodedStringBytes(subject, true),
                bytes(0x84), topLevelParam == null
                        ? contentTypeBytes(0x33)
                        : contentTypeBytes(0x33, topLevelParam));
    }

    private static byte[] fromValue(String address, boolean explicitUtf8) {
        return concat(bytes(0x80), encodedStringBytes(address, explicitUtf8));
    }

    private static byte[] encodedStringBytes(String value, boolean explicitUtf8) {
        byte[] text = textString(value);
        if (!explicitUtf8) return text;
        // Value-length Charset(106 = UTF-8) Text-string
        byte[] payload = concat(bytes(0x80 | 106), text);
        return concat(withLengthBytes(payload), payload);
    }

    private static byte[] timeValue(int token, long value) {
        byte[] payload = concat(bytes(token), longIntBytes(value));
        return concat(withLengthBytes(payload), payload);
    }

    private static byte[] withLength(byte[] payload) {
        return concat(withLengthBytes(payload), payload);
    }

    private static byte[] withLengthBytes(byte[] payload) {
        return valueLengthBytes(payload.length);
    }

    private static byte[] body(byte[]... parts) {
        return concat(uintBytes(parts.length), concat(parts));
    }

    private static byte[] part(byte[] headerBytes, byte[] data) {
        return concat(uintBytes(headerBytes.length), uintBytes(data.length),
                headerBytes, data);
    }

    private static byte[] contentTypeBytes(int wellKnownIndex, byte[]... params) {
        byte[] type = bytes(0x80 | (wellKnownIndex & 0x7f));
        if (params == null || params.length == 0) return type;
        byte[] payload = concat(type, concat(params));
        return withLength(payload);
    }

    private static byte[] textContentTypeBytes(String mime, byte[]... params) {
        byte[] payload = concat(textString(mime),
                params == null ? new byte[0] : concat(params));
        return withLength(payload);
    }

    private static byte[] charsetParam(int mib) {
        return concat(bytes(0x81), mib < 128
                ? bytes(0x80 | mib) : longIntBytes(mib));
    }

    private static byte[] nameParam(String name) {
        return concat(bytes(0x97), textString(name));
    }

    private static byte[] startParam(String contentId) {
        return concat(bytes(0x8A), textString(contentId));
    }

    private static byte[] textString(String value) {
        byte[] raw = value.getBytes(UTF8);
        if (raw.length > 0 && (raw[0] & 0x80) != 0) {
            return concat(bytes(127), raw, bytes(0));
        }
        return concat(raw, bytes(0));
    }

    private static byte[] quotedString(String value) {
        return concat(bytes(34), value.getBytes(UTF8), bytes(0));
    }

    private static byte[] longIntBytes(long value) {
        int length = 0;
        long cursor = value;
        while (cursor != 0L) {
            length++;
            cursor >>>= 8;
        }
        if (length > 8) length = 8;
        byte[] out = new byte[1 + length];
        out[0] = (byte) length;
        for (int i = 0; i < length; i++) {
            out[1 + i] = (byte) (value >>> (8 * (length - 1 - i)));
        }
        return out;
    }

    private static byte[] valueLengthBytes(int length) {
        if (length <= 30) return bytes(length);
        return concat(bytes(31), uintBytes(length));
    }

    private static byte[] uintBytes(int value) {
        int shift = 0;
        while ((value >>> (shift + 7)) != 0) shift += 7;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = shift; i > 0; i -= 7) {
            out.write(((value >>> i) & 0x7f) | 0x80);
        }
        out.write(value & 0x7f);
        return out.toByteArray();
    }

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) out[i] = (byte) values[i];
        return out;
    }

    private static byte[] concat(byte[]... arrays) {
        int total = 0;
        for (byte[] array : arrays) total += array.length;
        byte[] out = new byte[total];
        int position = 0;
        for (byte[] array : arrays) {
            System.arraycopy(array, 0, out, position, array.length);
            position += array.length;
        }
        return out;
    }
}
