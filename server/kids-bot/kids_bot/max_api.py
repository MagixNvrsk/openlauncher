"""Minimal MAX Bot API client (stdlib only)."""

import json
import urllib.error
import urllib.parse
import urllib.request

DEFAULT_API_BASE = "https://platform-api2.max.ru"


class MaxApiError(RuntimeError):
    pass


class MaxClient:
    def __init__(self, api_base, token, timeout=30):
        self.api_base = (api_base or DEFAULT_API_BASE).rstrip("/")
        self.token = token or ""
        self.timeout = timeout

    def _request(self, method, path, params=None, body=None, timeout=None):
        url = self.api_base + path
        if params:
            url += "?" + urllib.parse.urlencode(params)
        data = None
        headers = {"Authorization": self.token, "Accept": "application/json"}
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=timeout or self.timeout) as resp:
                raw = resp.read()
        except urllib.error.HTTPError as exc:
            raw = exc.read()
            try:
                detail = json.loads(raw.decode("utf-8", "replace"))
            except Exception:
                detail = raw[:300].decode("utf-8", "replace")
            try:
                exc.close()
            except Exception:
                pass
            raise MaxApiError(
                "MAX API %s %s: HTTP %s %s" % (method, path, exc.code, detail)
            )
        except urllib.error.URLError as exc:
            raise MaxApiError("MAX API %s %s: %s" % (method, path, exc.reason))
        if not raw:
            return {}
        try:
            payload = json.loads(raw.decode("utf-8"))
        except ValueError:
            raise MaxApiError("MAX API %s %s: invalid JSON" % (method, path))
        if isinstance(payload, dict) and payload.get("success") is False:
            raise MaxApiError("MAX API %s %s: %s" % (method, path, payload))
        return payload

    def get_me(self):
        return self._request("GET", "/me", timeout=20)

    def get_updates(self, marker=None, timeout=30, limit=100):
        params = {"timeout": int(timeout), "limit": int(limit)}
        if marker is not None:
            params["marker"] = marker
        return self._request("GET", "/updates", params=params, timeout=int(timeout) + 25)

    def send_message(self, user_id=None, chat_id=None, text="", buttons=None, notify=True):
        body = {"text": text, "notify": bool(notify)}
        if buttons:
            body["attachments"] = [{"type": "inline_keyboard", "payload": {"buttons": buttons}}]
        if chat_id is not None:
            params = {"chat_id": chat_id}
        else:
            params = {"user_id": user_id}
        return self._request("POST", "/messages", params=params, body=body, timeout=30)

    def answer_callback(self, callback_id, notification=""):
        body = {"notification": str(notification)[:200]}
        return self._request(
            "POST", "/answers", params={"callback_id": callback_id}, body=body, timeout=20
        )

    def set_commands(self, commands):
        return self._request("PATCH", "/me/commands", body={"commands": commands}, timeout=20)
