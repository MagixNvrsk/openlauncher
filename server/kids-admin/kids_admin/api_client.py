"""HTTP client for kids-api internal endpoints (loopback + admin token)."""

import json
import urllib.error
import urllib.parse
import urllib.request


class KidsApiError(Exception):
    def __init__(self, status, code, message):
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message


class KidsApiClient:
    def __init__(self, base_url, token, timeout=10):
        self.base_url = base_url.rstrip("/")
        self.token = token
        self.timeout = timeout

    def _request(self, method, path, body=None, query=None):
        url = self.base_url + path
        if query:
            clean = {k: v for k, v in query.items() if v not in (None, "")}
            if clean:
                url += "?" + urllib.parse.urlencode(clean)
        data = None
        headers = {"Authorization": "Bearer " + self.token, "Accept": "application/json"}
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                raw = resp.read()
                return resp.status, (json.loads(raw.decode("utf-8")) if raw else None)
        except urllib.error.HTTPError as exc:
            raw = exc.read()
            try:
                payload = json.loads(raw.decode("utf-8"))
                err = payload.get("error") or {}
                raise KidsApiError(
                    exc.code,
                    err.get("code") or "http_error",
                    err.get("message") or ("HTTP %d" % exc.code),
                )
            except ValueError:
                raise KidsApiError(exc.code, "http_error", "HTTP %d" % exc.code)
        except urllib.error.URLError as exc:
            raise KidsApiError(503, "unavailable", "kids-api недоступен: %s" % exc.reason)

    # ---- admin users ----

    def admin_users(self):
        return self._request("GET", "/internal/v1/admin-users")[1]["items"]

    def admin_user(self, user_id):
        return self._request("GET", "/internal/v1/admin-users/%d" % user_id)[1]

    def lookup_credentials(self, login):
        return self._request(
            "POST", "/internal/v1/admin-users/credentials-lookup", {"login": login}
        )[1]

    def create_admin_user(self, login, password_hash, totp_secret, role):
        return self._request(
            "POST", "/internal/v1/admin-users",
            {
                "login": login,
                "password_hash": password_hash,
                "totp_secret": totp_secret,
                "role": role,
            },
        )[1]

    def patch_admin_user(self, user_id, fields):
        return self._request("PATCH", "/internal/v1/admin-users/%d" % user_id, fields)[1]

    # ---- audit ----

    def post_audit(self, actor_id, action, family_id=None, entity=None, entity_id=None,
                   metadata=None):
        body = {"actor_id": actor_id, "action": action}
        if family_id is not None:
            body["family_id"] = family_id
        if entity:
            body["entity"] = entity
        if entity_id is not None:
            body["entity_id"] = str(entity_id)
        if metadata:
            body["metadata"] = metadata
        return self._request("POST", "/internal/v1/audit", body)[1]

    def list_audit(self, limit=50, family_id=None, action=None):
        _, data = self._request(
            "GET", "/internal/v1/audit",
            query={"limit": limit, "family_id": family_id, "action": action},
        )
        return data["items"]

    # ---- parent requests ----

    def parent_requests(self, status=None):
        _, data = self._request(
            "GET", "/internal/v1/parent-requests", query={"status": status, "limit": 200}
        )
        return data["items"]

    def decide_parent_request(self, request_id, decision, family_id=None, note="",
                              actor_id=""):
        body = {"decision": decision, "note": note}
        if family_id is not None:
            body["family_id"] = family_id
        if actor_id:
            body["actor_id"] = actor_id
        return self._request(
            "POST", "/internal/v1/parent-requests/%d/decide" % request_id, body
        )[1]

    # ---- families / parents / children ----

    def families(self):
        return self._request("GET", "/internal/v1/families")[1]["items"]

    def family(self, family_id):
        return self._request("GET", "/internal/v1/families/%d" % family_id)[1]

    def create_family(self, name):
        return self._request("POST", "/internal/v1/families", {"name": name})[1]

    def parents(self, family_id):
        return self._request("GET", "/internal/v1/families/%d/parents" % family_id)[1]["items"]

    def create_parent(self, family_id, max_user_id, display_name=""):
        return self._request(
            "POST", "/internal/v1/families/%d/parents" % family_id,
            {"max_user_id": max_user_id, "display_name": display_name},
        )[1]

    def children(self, family_id):
        return self._request("GET", "/internal/v1/families/%d/children" % family_id)[1]["items"]

    def create_child(self, family_id, name):
        return self._request(
            "POST", "/internal/v1/families/%d/children" % family_id, {"name": name}
        )[1]

    def rename_child(self, child_id, name):
        return self._request("PATCH", "/internal/v1/children/%d" % child_id, {"name": name})[1]

    # ---- devices / pairing / policy ----

    def devices(self, family_id):
        return self._request("GET", "/internal/v1/families/%d/devices" % family_id)[1]["items"]

    def device(self, device_id):
        return self._request("GET", "/internal/v1/devices/%d" % device_id)[1]

    def rename_device(self, device_id, name):
        return self._request("PATCH", "/internal/v1/devices/%d" % device_id, {"name": name})[1]

    def revoke_device(self, device_id):
        return self._request("POST", "/internal/v1/devices/%d/revoke" % device_id, {})[1]

    def create_pairing_code(self, family_id, child_id=None, device_name=""):
        body = {"device_name": device_name}
        if child_id is not None:
            body["child_id"] = child_id
        return self._request(
            "POST", "/internal/v1/families/%d/pairing-codes" % family_id, body
        )[1]

    def pairing_codes(self, family_id):
        return self._request(
            "GET", "/internal/v1/families/%d/pairing-codes" % family_id
        )[1]["items"]

    def policy(self, device_id):
        return self._request("GET", "/internal/v1/devices/%d/policy" % device_id)[1]

    def time_requests(self, family_id=None, limit=50):
        _, data = self._request(
            "GET", "/internal/v1/time-requests",
            query={"family_id": family_id, "limit": limit},
        )
        return data["items"]
