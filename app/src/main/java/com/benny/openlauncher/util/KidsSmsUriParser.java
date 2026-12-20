package com.benny.openlauncher.util;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;

/**
 * Strict parser for external SMS/MMS intents ({@code sms:}, {@code smsto:}, {@code mms:},
 * {@code mmsto:}). It is pure Java so it can be unit-tested without Android stubs.
 *
 * <p>All input is untrusted: only a single valid destination is accepted, body length is capped,
 * and MMS send requests are explicitly reported as unsupported instead of being dropped.</p>
 */
public final class KidsSmsUriParser {
    public static final int KIND_NONE = 0;
    public static final int KIND_SMS = 1;
    public static final int KIND_MMS = 2;

    public static final int ERROR_NONE = 0;
    public static final int ERROR_UNSUPPORTED_URI = 1;
    public static final int ERROR_INVALID_ADDRESS = 2;
    public static final int ERROR_BODY_TOO_LONG = 3;
    public static final int ERROR_MULTIPLE_RECIPIENTS = 4;

    public static final int MAX_BODY_LENGTH = 1000;
    public static final int MAX_URI_LENGTH = 16384;

    public static final class Result {
        public final int kind;
        public final int error;
        public final String destination;
        public final String body;

        Result(int kind, int error, String destination, String body) {
            this.kind = kind;
            this.error = error;
            this.destination = destination == null ? "" : destination;
            this.body = body == null ? "" : body;
        }

        public boolean isMms() {
            return kind == KIND_MMS;
        }

        public boolean isSuccess() {
            return error == ERROR_NONE && kind == KIND_SMS
                    && KidsCommunicationPolicy.isValidNumber(destination);
        }
    }

    private KidsSmsUriParser() { }

    /**
     * @param rawUri untrusted URI string
     * @param bodyCandidates optional body extras in priority order (nulls are ignored)
     */
    public static Result parse(String rawUri, String... bodyCandidates) {
        if (rawUri == null || rawUri.length() > MAX_URI_LENGTH) {
            return new Result(KIND_NONE, ERROR_UNSUPPORTED_URI, "", "");
        }
        String trimmed = rawUri.trim();
        int colon = trimmed.indexOf(':');
        if (colon <= 0) return new Result(KIND_NONE, ERROR_UNSUPPORTED_URI, "", "");
        String scheme = trimmed.substring(0, colon).toLowerCase(java.util.Locale.US);
        boolean sms = "sms".equals(scheme) || "smsto".equals(scheme);
        boolean mms = "mms".equals(scheme) || "mmsto".equals(scheme);
        if (!sms && !mms) return new Result(KIND_NONE, ERROR_UNSUPPORTED_URI, "", "");

        String rest = trimmed.substring(colon + 1);
        if (rest.startsWith("//")) rest = rest.substring(2);
        String addressPart = rest;
        String query = "";
        int question = rest.indexOf('?');
        if (question >= 0) {
            addressPart = rest.substring(0, question);
            query = rest.substring(question + 1);
        }
        String decodedAddress = decode(addressPart, false).trim();
        if (decodedAddress.indexOf(',') >= 0 || decodedAddress.indexOf(';') >= 0) {
            return new Result(mms ? KIND_MMS : KIND_SMS, ERROR_MULTIPLE_RECIPIENTS, "", "");
        }

        String uriBody = queryParameter(query, "body");
        String body = null;
        if (bodyCandidates != null) {
            for (String candidate : bodyCandidates) {
                if (candidate != null) {
                    body = candidate;
                    break;
                }
            }
        }
        if (body == null && uriBody != null) body = uriBody;
        if (body == null) body = "";

        if (mms) {
            return new Result(KIND_MMS, ERROR_NONE, decodedAddress,
                    body.length() > MAX_BODY_LENGTH ? body.substring(0, MAX_BODY_LENGTH) : body);
        }
        if (!KidsCommunicationPolicy.isValidNumber(decodedAddress)) {
            return new Result(KIND_SMS, ERROR_INVALID_ADDRESS, decodedAddress, body);
        }
        if (body.length() > MAX_BODY_LENGTH) {
            return new Result(KIND_SMS, ERROR_BODY_TOO_LONG, decodedAddress, "");
        }
        return new Result(KIND_SMS, ERROR_NONE, decodedAddress, body);
    }

    private static String queryParameter(String query, String key) {
        if (query == null || query.length() == 0) return null;
        String[] pairs = query.split("&");
        for (String pair : pairs) {
            if (pair == null || pair.length() == 0) continue;
            int equals = pair.indexOf('=');
            String rawKey = equals < 0 ? pair : pair.substring(0, equals);
            if (!key.equals(decode(rawKey, true))) continue;
            return equals < 0 ? "" : decode(pair.substring(equals + 1), true);
        }
        return null;
    }

    /**
     * Decodes percent-escapes without throwing on malformed input. A raw '+' is kept
     * literally for phone numbers and only treated as a space in query values.
     */
    private static String decode(String value, boolean plusAsSpace) {
        if (value == null) return "";
        try {
            String prepared = plusAsSpace ? value : value.replace("+", "%2B");
            return URLDecoder.decode(prepared, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException ignored) {
            return value;
        }
    }
}
