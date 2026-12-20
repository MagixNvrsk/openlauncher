package com.benny.openlauncher.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class KidsSmsUriParserTest {
    @Test public void plainSmstoIsParsed() {
        KidsSmsUriParser.Result result = KidsSmsUriParser.parse("sms:+71234567890");
        assertTrue(result.isSuccess());
        assertEquals(KidsSmsUriParser.KIND_SMS, result.kind);
        assertEquals(KidsSmsUriParser.ERROR_NONE, result.error);
        assertEquals("+71234567890", result.destination);
        assertEquals("", result.body);
        assertFalse(result.isMms());
    }

    @Test public void smstoWithQueryBodyIsParsed() {
        KidsSmsUriParser.Result result =
                KidsSmsUriParser.parse(" smsto:12345?body=hello+world%21 ");
        assertTrue(result.isSuccess());
        assertEquals("12345", result.destination);
        assertEquals("hello world!", result.body);
    }

    @Test public void schemeIsCaseInsensitiveAndDoubleSlashIsAccepted() {
        KidsSmsUriParser.Result upper = KidsSmsUriParser.parse("SMS:12345");
        assertTrue(upper.isSuccess());
        assertEquals("12345", upper.destination);
        KidsSmsUriParser.Result slashes =
                KidsSmsUriParser.parse("sms://12345?body=text");
        assertTrue(slashes.isSuccess());
        assertEquals("12345", slashes.destination);
        assertEquals("text", slashes.body);
    }

    @Test public void plusInAddressIsKeptLiterally() {
        KidsSmsUriParser.Result raw = KidsSmsUriParser.parse("sms:+7 900 123-45-67");
        assertTrue(raw.isSuccess());
        assertEquals("+7 900 123-45-67", raw.destination);
        KidsSmsUriParser.Result encoded = KidsSmsUriParser.parse("sms:%2B71234567890");
        assertTrue(encoded.isSuccess());
        assertEquals("+71234567890", encoded.destination);
    }

    @Test public void utf8QueryBodyIsDecoded() {
        KidsSmsUriParser.Result result = KidsSmsUriParser.parse(
                "sms:12345?body=%D0%9F%D1%80%D0%B8%D0%B2%D0%B5%D1%82");
        assertTrue(result.isSuccess());
        assertEquals("Привет", result.body);
    }

    @Test public void bodyCandidatesOverrideUriBodyInPriorityOrder() {
        KidsSmsUriParser.Result result = KidsSmsUriParser.parse(
                "sms:12345?body=fromuri", null, "fromextra", "third");
        assertTrue(result.isSuccess());
        assertEquals("fromextra", result.body);
        KidsSmsUriParser.Result empty = KidsSmsUriParser.parse(
                "sms:12345?body=fromuri", "");
        assertTrue(empty.isSuccess());
        assertEquals("", empty.body);
        KidsSmsUriParser.Result uriOnly = KidsSmsUriParser.parse(
                "sms:12345?body=fromuri", null, null);
        assertEquals("fromuri", uriOnly.body);
    }

    @Test public void queryWithoutBodyGivesEmptyBody() {
        assertEquals("", KidsSmsUriParser.parse("sms:12345").body);
        assertEquals("", KidsSmsUriParser.parse("sms:12345?foo=bar").body);
        assertEquals("", KidsSmsUriParser.parse("sms:12345?body").body);
        assertEquals("x", KidsSmsUriParser.parse("sms:12345?body=x").body);
    }

    @Test public void bodyLengthLimitIsEnforcedForSms() {
        String exact = repeat('a', KidsSmsUriParser.MAX_BODY_LENGTH);
        KidsSmsUriParser.Result ok = KidsSmsUriParser.parse("sms:12345", exact);
        assertTrue(ok.isSuccess());
        assertEquals(exact, ok.body);

        String tooLong = repeat('a', KidsSmsUriParser.MAX_BODY_LENGTH + 1);
        KidsSmsUriParser.Result rejected = KidsSmsUriParser.parse("sms:12345", tooLong);
        assertFalse(rejected.isSuccess());
        assertEquals(KidsSmsUriParser.ERROR_BODY_TOO_LONG, rejected.error);
        assertEquals("12345", rejected.destination);
        assertEquals("", rejected.body);
    }

    @Test public void invalidAddressesAreRejected() {
        KidsSmsUriParser.Result empty = KidsSmsUriParser.parse("sms:");
        assertFalse(empty.isSuccess());
        assertEquals(KidsSmsUriParser.ERROR_INVALID_ADDRESS, empty.error);
        KidsSmsUriParser.Result shortNumber = KidsSmsUriParser.parse("sms:12");
        assertFalse(shortNumber.isSuccess());
        assertEquals(KidsSmsUriParser.ERROR_INVALID_ADDRESS, shortNumber.error);
        KidsSmsUriParser.Result letters = KidsSmsUriParser.parse("sms:abc");
        assertFalse(letters.isSuccess());
        assertEquals(KidsSmsUriParser.ERROR_INVALID_ADDRESS, letters.error);
        assertFalse(KidsSmsUriParser.parse("sms:12").isSuccess());
    }

    @Test public void multipleRecipientsAreRejected() {
        KidsSmsUriParser.Result comma = KidsSmsUriParser.parse("sms:12345,67890");
        assertEquals(KidsSmsUriParser.KIND_SMS, comma.kind);
        assertEquals(KidsSmsUriParser.ERROR_MULTIPLE_RECIPIENTS, comma.error);
        assertFalse(comma.isSuccess());
        KidsSmsUriParser.Result semicolon = KidsSmsUriParser.parse("smsto:12345;67890");
        assertEquals(KidsSmsUriParser.ERROR_MULTIPLE_RECIPIENTS, semicolon.error);
        KidsSmsUriParser.Result mms = KidsSmsUriParser.parse("mms:12345,67890");
        assertTrue(mms.isMms());
        assertEquals(KidsSmsUriParser.ERROR_MULTIPLE_RECIPIENTS, mms.error);
        assertFalse(mms.isSuccess());
    }

    @Test public void mmsUrisAreReportedAsMmsAndNeverSucceed() {
        KidsSmsUriParser.Result mms = KidsSmsUriParser.parse(
                "mms:12345?body=%D0%A2%D0%B5%D1%81%D1%82");
        assertTrue(mms.isMms());
        assertEquals(KidsSmsUriParser.KIND_MMS, mms.kind);
        assertEquals(KidsSmsUriParser.ERROR_NONE, mms.error);
        assertEquals("12345", mms.destination);
        assertEquals("Тест", mms.body);
        assertFalse(mms.isSuccess());

        KidsSmsUriParser.Result mmsto = KidsSmsUriParser.parse("MMSTO:12345");
        assertTrue(mmsto.isMms());
        assertEquals(KidsSmsUriParser.ERROR_NONE, mmsto.error);

        String exact = repeat('b', KidsSmsUriParser.MAX_BODY_LENGTH);
        assertEquals(exact, KidsSmsUriParser.parse("mms:12345", exact).body);
        String longBody = repeat('b', KidsSmsUriParser.MAX_BODY_LENGTH + 100);
        KidsSmsUriParser.Result truncated = KidsSmsUriParser.parse("mms:12345", longBody);
        assertEquals(KidsSmsUriParser.MAX_BODY_LENGTH, truncated.body.length());
    }

    @Test public void unsupportedUrisAreRejected() {
        assertUnsupported(null);
        assertUnsupported("");
        assertUnsupported("   ");
        assertUnsupported("12345");
        assertUnsupported("http://example.com");
        assertUnsupported("mailto:user@example.com");
        assertUnsupported("tel:12345");
        assertUnsupported(":12345");
        assertUnsupported("sms");
    }

    @Test public void oversizedUriIsRejected() {
        String huge = "sms:12345?body=" + repeat('a', KidsSmsUriParser.MAX_URI_LENGTH);
        KidsSmsUriParser.Result result = KidsSmsUriParser.parse(huge);
        assertFalse(result.isSuccess());
        assertEquals(KidsSmsUriParser.KIND_NONE, result.kind);
        assertEquals(KidsSmsUriParser.ERROR_UNSUPPORTED_URI, result.error);
        String exact = "sms:12345";
        StringBuilder padded = new StringBuilder(exact);
        while (padded.length() < KidsSmsUriParser.MAX_URI_LENGTH) padded.append(' ');
        assertTrue(KidsSmsUriParser.parse(padded.toString()).isSuccess());
    }

    @Test public void trailingQueryWithoutBodyDoesNotAffectValidity() {
        KidsSmsUriParser.Result result = KidsSmsUriParser.parse("sms:12345?");
        assertTrue(result.isSuccess());
        assertEquals("12345", result.destination);
        assertEquals("", result.body);
    }

    private static void assertUnsupported(String uri) {
        KidsSmsUriParser.Result result = KidsSmsUriParser.parse(uri);
        assertEquals(KidsSmsUriParser.KIND_NONE, result.kind);
        assertEquals(KidsSmsUriParser.ERROR_UNSUPPORTED_URI, result.error);
        assertFalse(result.isSuccess());
        assertFalse(result.isMms());
    }

    private static String repeat(char value, int count) {
        StringBuilder out = new StringBuilder(count);
        for (int i = 0; i < count; i++) out.append(value);
        return out.toString();
    }
}
