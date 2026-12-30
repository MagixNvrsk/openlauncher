"""HTTP client for kids-api internal endpoints (localhost + bot token)."""

import json
import urllib.error
import urllib.parse
import urllib.request


class KidsApiError(RuntimeError):
    def __init__(self, status, code, message):
        super().__init__("%s %s: %s" % (status, code, message))
        self.status = status
        self.code = code
        self.message = message


class KidsApiClient:
    def __init__(self, base_url, token, timeout=15):
        self.base_url = base_url.rstrip("/")
        self.token = token
        self.timeout = timeout

    def request(self, method, path, query=None, body=None):
        url = self.base_url + path
        if query:
            filtered = {k: v for k, v in query.items() if v is not None}
            if filtered:
                url += "?" + urllib.parse.urlencode(filtered)
        data = None
        headers = {"Authorization": "Bearer " + self.token, "Accept": "application/json"}
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                raw = resp.read()
        except urllib.error.HTTPError as exc:
            raw = exc.read()
            code = "http_%d" % exc.code
            message = ""
            try:
                payload = json.loads(raw.decode("utf-8"))
                error = payload.get("error") or {}
                code = error.get("code", code)
                message = error.get("message", "")
            except Exception:
                pass
            finally:
                try:
                    exc.close()
                except Exception:
                    pass
            raise KidsApiError(exc.code, code, message)
        except urllib.error.URLError as exc:
            raise KidsApiError(0, "network", str(exc.reason))
        if not raw:
            return {}
        try:
            return json.loads(raw.decode("utf-8"))
        except ValueError:
            raise KidsApiError(500, "invalid_json", "Invalid response from kids-api")

    # ---- helpers ----

    def lookup_parent(self, max_user_id):
        try:
            return self.request(
                "GET", "/internal/v1/parents/by-max-user",
                query={"max_user_id": str(max_user_id)},
            )
        except KidsApiError as exc:
            if exc.status == 404:
                return None
            raise

    def list_parent_requests(self, status=None, max_user_id=None, limit=None):
        return self.request(
            "GET", "/internal/v1/parent-requests",
            query={"status": status, "max_user_id": max_user_id, "limit": limit},
        )

    def create_parent_request(self, max_user_id, display_name=""):
        return self.request(
            "POST", "/internal/v1/parent-requests",
            body={"max_user_id": str(max_user_id), "display_name": display_name or ""},
        )

    def decide_parent_request(self, request_id, decision, family_id=None):
        body = {"decision": decision}
        if family_id is not None:
            body["family_id"] = family_id
        return self.request(
            "POST", "/internal/v1/parent-requests/%s/decide" % request_id, body=body
        )

    def list_families(self):
        return self.request("GET", "/internal/v1/families")

    def get_family(self, family_id):
        return self.request("GET", "/internal/v1/families/%s" % family_id)

    def list_parents(self, family_id):
        return self.request("GET", "/internal/v1/families/%s/parents" % family_id)

    def list_children(self, family_id):
        return self.request("GET", "/internal/v1/families/%s/children" % family_id)

    def create_child(self, family_id, name):
        return self.request(
            "POST", "/internal/v1/families/%s/children" % family_id, body={"name": name}
        )

    def patch_child(self, child_id, name):
        return self.request(
            "PATCH", "/internal/v1/children/%s" % child_id, body={"name": name}
        )

    def list_devices(self, family_id):
        return self.request("GET", "/internal/v1/families/%s/devices" % family_id)

    def get_device(self, device_id):
        return self.request("GET", "/internal/v1/devices/%s" % device_id)

    def patch_device(self, device_id, fields):
        return self.request("PATCH", "/internal/v1/devices/%s" % device_id, body=fields)

    def revoke_device(self, device_id):
        return self.request("POST", "/internal/v1/devices/%s/revoke" % device_id)

    def create_pairing_code(self, family_id, child_id=None, device_name=""):
        body = {"device_name": device_name or ""}
        if child_id is not None:
            body["child_id"] = child_id
        return self.request(
            "POST", "/internal/v1/families/%s/pairing-codes" % family_id, body=body
        )

    def get_policy(self, device_id):
        return self.request("GET", "/internal/v1/devices/%s/policy" % device_id)

    def put_policy(self, device_id, payload):
        return self.request(
            "PUT", "/internal/v1/devices/%s/policy" % device_id, body={"payload": payload}
        )

    def list_time_requests(self, status=None, family_id=None, device_id=None, limit=None):
        return self.request(
            "GET", "/internal/v1/time-requests",
            query={
                "status": status,
                "family_id": family_id,
                "device_id": device_id,
                "limit": limit,
            },
        )

    def decide_time_request(self, request_id, decision, granted_minutes=None):
        body = {"decision": decision}
        if granted_minutes is not None:
            body["granted_minutes"] = granted_minutes
        return self.request(
            "POST", "/internal/v1/time-requests/%s/decide" % request_id, body=body
        )
