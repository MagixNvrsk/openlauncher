package com.benny.openlauncher.util;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * HTTPS client for the kids-api device endpoints (stage 8). Standard HttpURLConnection and
 * org.json only: no third-party networking libraries.
 */
public final class KidsSyncApi {
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    public static final class ApiException extends Exception {
        public final int status;
        public final String code;

        public ApiException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    private KidsSyncApi() { }

    public static JSONObject enroll(String baseUrl, String code, String deviceName,
                                    String appVersion) throws ApiException {
        try {
            JSONObject body = new JSONObject();
            body.put("code", code);
            body.put("device_name", deviceName == null ? "" : deviceName);
            body.put("app_version", appVersion == null ? "" : appVersion);
            return request("POST", baseUrl + "/v1/device/enroll", null, body);
        } catch (JSONException e) {
            throw new ApiException(0, "bad_request", "Не удалось сформировать запрос привязки.");
        }
    }

    public static JSONObject sync(String baseUrl, String token, JSONObject payload)
            throws ApiException {
        return request("POST", baseUrl + "/v1/device/sync", token, payload);
    }

    public static void unenroll(String baseUrl, String token) throws ApiException {
        try {
            request("POST", baseUrl + "/v1/device/unenroll", token, new JSONObject());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(0, "bad_request", "Не удалось сформировать запрос отвязки.");
        }
    }

    private static JSONObject request(String method, String urlText, String bearer,
                                      JSONObject body) throws ApiException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(urlText).openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", "application/json");
            if (bearer != null && !bearer.isEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer " + bearer);
            }
            byte[] payload = body == null ? new byte[0]
                    : body.toString().getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setFixedLengthStreamingMode(payload.length);
            OutputStream out = connection.getOutputStream();
            try {
                out.write(payload);
            } finally {
                out.close();
            }
            int status = connection.getResponseCode();
            InputStream in = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            String text = readAll(in);
            if (status >= 200 && status < 300) {
                try {
                    return text.isEmpty() ? new JSONObject() : new JSONObject(text);
                } catch (JSONException e) {
                    throw new ApiException(status, "bad_response", "Некорректный ответ сервера.");
                }
            }
            String errorCode = "http_" + status;
            String errorMessage = "Ошибка сервера (" + status + ")";
            try {
                JSONObject error = new JSONObject(text).optJSONObject("error");
                if (error != null) {
                    errorCode = error.optString("code", errorCode);
                    errorMessage = error.optString("message", errorMessage);
                }
            } catch (JSONException ignored) {
                // Non-JSON error body: keep the generic message.
            }
            throw new ApiException(status, errorCode, errorMessage);
        } catch (ApiException e) {
            throw e;
        } catch (IOException e) {
            throw new ApiException(0, "network", "Нет соединения с сервером синхронизации.");
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }
}
