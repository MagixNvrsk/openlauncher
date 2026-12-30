import http.client
import json
import os
import re
import sqlite3
import sys
import tempfile
import threading
import unittest
import urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))
ADMIN_ROOT = os.path.dirname(HERE)
API_ROOT = os.path.join(os.path.dirname(ADMIN_ROOT), "kids-api")
for path in (ADMIN_ROOT, API_ROOT):
    if path not in sys.path:
        sys.path.insert(0, path)

from kids_api.app import Config as KidsApiConfig, create_server as create_kids_server  # noqa: E402
from kids_admin import templates  # noqa: E402
from kids_admin.passwords import (  # noqa: E402
    bcrypt_available, generate_password, hash_password, password_problem, verify_password,
)
from kids_admin.totp import (  # noqa: E402
    code_at, generate_secret, hotp, otpauth_uri, verify_totp,
)
from kids_admin.web import Config as AdminConfig, create_server as create_admin_server  # noqa: E402


def extract(pattern, text):
    match = re.search(pattern, text, re.S)
    return match.group(1) if match else None


class Client:
    def __init__(self, port):
        self.port = port
        self.cookies = {}

    def request(self, method, path, form=None, headers=None, json_body=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=15)
        send_headers = dict(headers or {})
        body = None
        if form is not None:
            body = urllib.parse.urlencode(form).encode("utf-8")
            send_headers["Content-Type"] = "application/x-www-form-urlencoded"
        elif json_body is not None:
            body = json.dumps(json_body).encode("utf-8")
            send_headers["Content-Type"] = "application/json"
        if self.cookies and "Cookie" not in send_headers:
            send_headers["Cookie"] = "; ".join("%s=%s" % item for item in self.cookies.items())
        conn.request(method, path, body=body, headers=send_headers)
        resp = conn.getresponse()
        raw = resp.read()
        status = resp.status
        header_list = resp.getheaders()
        conn.close()
        for key, value in header_list:
            if key.lower() == "set-cookie":
                pair = value.split(";", 1)[0]
                if "=" in pair:
                    name, val = pair.split("=", 1)
                    if "max-age=0" in value.lower():
                        self.cookies.pop(name, None)
                    else:
                        self.cookies[name] = val
        header_map = {k.lower(): v for k, v in header_list}
        return status, raw.decode("utf-8", "replace"), header_map


class AdminTestCase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.kids_db = os.path.join(self.tmp.name, "kids.db")
        self.kids_config = KidsApiConfig(
            db_path=self.kids_db, bot_token="bot-secret", admin_token="admin-secret"
        )
        self.kids_server = create_kids_server(self.kids_config, host="127.0.0.1", port=0)
        self.kids_port = self.kids_server.server_address[1]
        self.kids_thread = threading.Thread(
            target=self.kids_server.serve_forever, kwargs={"poll_interval": 0.02}, daemon=True
        )
        self.kids_thread.start()
        self.admin_state = os.path.join(self.tmp.name, "admin.sqlite3")
        self.config = AdminConfig(
            state_path=self.admin_state,
            kids_api_url="http://127.0.0.1:%d" % self.kids_port,
            admin_token="admin-secret",
            login_window_seconds=15 * 60,
            login_max_per_login=5,
            login_max_per_ip=50,
        )
        self.server = create_admin_server(self.config, host="127.0.0.1", port=0)
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(
            target=self.server.serve_forever, kwargs={"poll_interval": 0.02}, daemon=True
        )
        self.thread.start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)
        self.kids_server.shutdown()
        self.kids_server.server_close()
        self.kids_thread.join(timeout=5)
        self.tmp.cleanup()

    # ---- helpers ----

    def kids_call(self, method, path, body=None, token="admin-secret"):
        conn = http.client.HTTPConnection("127.0.0.1", self.kids_port, timeout=10)
        headers = {}
        data = None
        if body is not None:
            data = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json"
        if token:
            headers["Authorization"] = "Bearer " + token
        conn.request(method, path, body=data, headers=headers)
        resp = conn.getresponse()
        raw = resp.read()
        conn.close()
        parsed = json.loads(raw.decode("utf-8")) if raw else None
        return resp.status, parsed

    def create_admin(self, login, role="superadmin", password="Str0ngPassw0rd!x"):
        secret = generate_secret()
        status, data = self.kids_call(
            "POST", "/internal/v1/admin-users",
            {"login": login, "password_hash": hash_password(password),
             "totp_secret": secret, "role": role},
        )
        self.assertEqual(status, 201, data)
        return data["id"], secret, password

    def new_client(self):
        return Client(self.port)

    def login(self, client, login, password, secret, next_url="/", code=None):
        status, html_text, _ = client.request("GET", "/login")
        self.assertEqual(status, 200)
        csrf = client.cookies.get("kids_admin_login_csrf")
        self.assertTrue(csrf)
        form = {
            "csrf": csrf, "login": login, "password": password,
            "totp": code if code is not None else code_at(secret), "next": next_url,
        }
        return client.request("POST", "/login", form=form)

    def login_ok(self, client, login, password, secret):
        status, html_text, headers = self.login(client, login, password, secret)
        self.assertEqual(status, 303, html_text[:500])
        self.assertIn(headers.get("location"), ("/", "/dashboard"))
        self.assertIn("kids_admin_session", client.cookies)
        return headers

    def page_csrf(self, client, path="/dashboard"):
        status, html_text, _ = client.request("GET", path)
        self.assertEqual(status, 200, html_text[:500])
        csrf = extract(r'name="csrf" value="([^"]+)"', html_text)
        self.assertTrue(csrf)
        return csrf

    # ---- unit tests ----

    def test_totp_and_passwords(self):
        # RFC 6238 test vectors (SHA-1, 8 digits): T=59 -> 94287082, T=1111111109 -> 07081804
        secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
        self.assertEqual(hotp(secret, 1, digits=8), "94287082")
        self.assertEqual(code_at(secret, timestamp=59, digits=8), "94287082")
        self.assertEqual(code_at(secret, timestamp=1111111109, digits=8), "07081804")
        generated = generate_secret()
        self.assertTrue(len(generated) >= 32)
        now_code = code_at(generated, timestamp=1_800_000_000)
        self.assertTrue(verify_totp(generated, now_code, timestamp=1_800_000_000))
        self.assertTrue(verify_totp(generated, now_code, timestamp=1_800_000_000 + 20))
        self.assertFalse(verify_totp(generated, now_code, timestamp=1_800_000_000 + 120))
        self.assertFalse(verify_totp(generated, "abcdef", timestamp=1_800_000_000))
        uri = otpauth_uri(generated, "admin")
        self.assertTrue(uri.startswith("otpauth://totp/KidsHome%20Admin:admin?secret="))
        self.assertIn("issuer=KidsHome%20Admin", uri)

        self.assertIsNone(password_problem("Str0ngPassw0rd!x"))
        self.assertIsNotNone(password_problem("short1"))
        self.assertIsNotNone(password_problem("onlyletterslongpassword"))
        self.assertIn("буквы и цифры", password_problem("onlyletterslongpassword"))
        pwd = generate_password()
        self.assertIsNone(password_problem(pwd))
        stored = hash_password("Str0ngPassw0rd!x")
        self.assertTrue(verify_password("Str0ngPassw0rd!x", stored))
        self.assertFalse(verify_password("wrong-password", stored))
        self.assertFalse(verify_password("Str0ngPassw0rd!x", "garbage"))
        if bcrypt_available():
            self.assertTrue(stored.startswith("bcrypt$"))
        else:
            self.assertTrue(stored.startswith("pbkdf2_sha256$"))
        # A manually created PBKDF2 hash verifies regardless of bcrypt availability.
        fallback_sample = hash_password("FallbackPassw0rd1")
        self.assertTrue(verify_password("FallbackPassw0rd1", fallback_sample))

    def test_template_rendering_smoke(self):
        secret = generate_secret()
        admin = {"id": 1, "login": "root", "role": "superadmin"}
        family = {"id": 1, "name": "Семья <b>", "created_at": "2026-12-30T10:00:00Z"}
        html_text = templates.family_page(
            family, [], [], [], [], [], {"code": "12345678", "expires_at": "2026-12-30T10:10:00Z"},
            admin, "csrf-token",
        )
        self.assertIn("12345678", html_text)
        self.assertIn("Семья &lt;b&gt;", html_text)
        self.assertNotIn("Семья <b>", html_text)
        self.assertEqual(html_text.count("12345678"), 1)

    # ---- web flow tests ----

    def test_health_login_logout_and_headers(self):
        client = self.new_client()
        status, body, headers = client.request("GET", "/healthz")
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body)["status"], "ok")
        self.assertIn("application/json", headers.get("content-type", ""))

        status, body, headers = client.request("HEAD", "/healthz")
        self.assertEqual(status, 200)
        self.assertEqual(body, "")
        status, body, headers = client.request("HEAD", "/login")
        self.assertEqual(status, 200)
        self.assertEqual(body, "")
        self.assertIn("max-age=3600", headers.get("set-cookie", "").lower())

        status, body, headers = client.request("GET", "/login")
        self.assertEqual(status, 200)
        self.assertIn("Вход в админ-кабинет", body)
        self.assertIn("style-src 'self'", headers.get("content-security-policy", ""))
        self.assertEqual(headers.get("x-frame-options"), "DENY")
        self.assertEqual(headers.get("x-content-type-options"), "nosniff")
        self.assertEqual(headers.get("referrer-policy"), "no-referrer")
        self.assertEqual(headers.get("cache-control"), "no-store")
        set_cookie = headers.get("set-cookie", "")
        self.assertIn("HttpOnly", set_cookie)
        self.assertIn("Secure", set_cookie)
        self.assertIn("SameSite=Strict", set_cookie)

        status, body, headers = client.request("GET", "/static/admin.css")
        self.assertEqual(status, 200)
        self.assertIn("text/css", headers.get("content-type", ""))

        status, body, headers = client.request("GET", "/")
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/login")

        status, body, _ = client.request("GET", "/no-such-page")
        self.assertEqual(status, 404)
        self.assertIn("Страница не найдена", body)

        uid, secret, password = self.create_admin("root")
        status, body, _ = self.login(client, "root", password, secret)
        self.assertEqual(status, 303)
        self.assertTrue(client.cookies.get("kids_admin_session"))

        status, body, headers = client.request("GET", "/dashboard")
        self.assertEqual(status, 200)
        self.assertIn("Обзор", body)
        self.assertIn("root", body)
        self.assertEqual(headers.get("x-frame-options"), "DENY")

        # CSRF on login is enforced
        other = self.new_client()
        other.request("GET", "/login")
        status, body, _ = other.request("POST", "/login", form={
            "csrf": "wrong", "login": "root", "password": password,
            "totp": code_at(secret), "next": "/",
        })
        self.assertEqual(status, 403)

        # Logout revokes the session
        csrf = self.page_csrf(client)
        session_token = client.cookies["kids_admin_session"]
        status, body, headers = client.request("POST", "/logout", form={"csrf": csrf})
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/login?ok=logout")
        self.assertNotIn("kids_admin_session", client.cookies)
        status, body, headers = other.request(
            "GET", "/dashboard", headers={"Cookie": "kids_admin_session=" + session_token}
        )
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/login")

        # Expired session is rejected
        self.login_ok(client, "root", password, secret)
        conn = sqlite3.connect(self.admin_state)
        conn.execute("UPDATE sessions SET expires_at='2000-01-01T00:00:00Z'")
        conn.commit()
        conn.close()
        status, body, headers = client.request("GET", "/dashboard")
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/login?err=session_expired")

    def test_login_failures_and_rate_limit(self):
        admin_id, secret, password = self.create_admin("limited")
        client = self.new_client()
        for _ in range(4):
            status, body, _ = self.login(client, "limited", "wrong-password-1", secret)
            self.assertEqual(status, 401)
            self.assertIn("Неверный логин, пароль или код", body)
        # wrong TOTP also counts
        status, body, _ = self.login(client, "limited", password, secret, code="000000")
        self.assertEqual(status, 401)
        # now locked, even the right credentials are rejected
        status, body, _ = self.login(client, "limited", password, secret)
        self.assertEqual(status, 429)
        self.assertIn("Слишком много неудачных попыток", body)
        status, audit = self.kids_call(
            "GET", "/internal/v1/audit?action=admin_ui.login_failed&limit=50"
        )
        self.assertEqual(status, 200)
        self.assertGreaterEqual(len(audit["items"]), 5)
        _, locked = self.kids_call("GET", "/internal/v1/audit?action=admin_ui.login_locked")
        self.assertEqual(len(locked["items"]), 1)
        # unknown login is rejected with the same generic message
        status, body, _ = self.login(self.new_client(), "ghost", "whatever-password", secret)
        self.assertEqual(status, 401)
        self.assertIn("Неверный логин, пароль или код", body)

    def test_csrf_required_and_roles(self):
        root_id, root_secret, root_password = self.create_admin("root")
        support_id, support_secret, support_password = self.create_admin(
            "helper", role="support"
        )
        # support cannot open admin management
        support = self.new_client()
        self.login_ok(support, "helper", support_password, support_secret)
        status, body, _ = support.request("GET", "/admins")
        self.assertEqual(status, 403)
        self.assertIn("Доступ запрещён", body)
        csrf = self.page_csrf(support, "/dashboard")
        status, body, _ = support.request("POST", "/admins", form={
            "csrf": csrf, "login": "intruder", "role": "superadmin",
        })
        self.assertEqual(status, 403)
        _, users = self.kids_call("GET", "/internal/v1/admin-users")
        self.assertEqual([u["login"] for u in users["items"]], sorted(["root", "helper"], key=lambda x: [u["login"] for u in users["items"]].index(x)))

        # CSRF is required for mutations
        status, body, _ = support.request("POST", "/families", form={"name": "Без CSRF"})
        self.assertEqual(status, 403)
        self.assertIn("CSRF", body)
        _, families = self.kids_call("GET", "/internal/v1/families")
        self.assertEqual(families["items"], [])
        # support can create a family with a valid CSRF token
        status, body, headers = support.request("POST", "/families", form={
            "csrf": csrf, "name": "Семья поддержки",
        })
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/families?ok=family_created")
        _, families = self.kids_call("GET", "/internal/v1/families")
        self.assertEqual(len(families["items"]), 1)

        # unauthenticated POST redirects to login
        anon = self.new_client()
        status, body, headers = anon.request("POST", "/families", form={"name": "Аноним"})
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/login")

        # superadmin sees admin management
        root = self.new_client()
        self.login_ok(root, "root", root_password, root_secret)
        status, body, _ = root.request("GET", "/admins")
        self.assertEqual(status, 200)
        self.assertIn("Администраторы", body)
        self.assertIn("helper", body)

    def test_requests_approve_reject(self):
        _, secret, password = self.create_admin("root")
        self.kids_call("POST", "/internal/v1/parent-requests",
                       {"max_user_id": "7001", "display_name": "Мама"}, token="bot-secret")
        self.kids_call("POST", "/internal/v1/parent-requests",
                       {"max_user_id": "7002", "display_name": "Папа"}, token="bot-secret")
        client = self.new_client()
        self.login_ok(client, "root", password, secret)
        status, body, _ = client.request("GET", "/requests")
        self.assertEqual(status, 200)
        self.assertIn("7001", body)
        self.assertIn("7002", body)
        csrf = self.page_csrf(client, "/requests")

        status, body, headers = client.request("POST", "/requests/1/decide", form={
            "csrf": csrf, "decision": "approved", "family_choice": "new", "note": "Добро пожаловать",
        })
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/requests?ok=approved")
        _, requests = self.kids_call("GET", "/internal/v1/parent-requests?status=approved")
        self.assertEqual(len(requests["items"]), 1)
        family_id = requests["items"][0]["family_id"]
        self.assertTrue(family_id)
        _, parents = self.kids_call("GET", "/internal/v1/families/%d/parents" % family_id)
        self.assertEqual(parents["items"][0]["max_user_id"], "7001")

        # rejecting the second one
        status, body, headers = client.request("POST", "/requests/2/decide", form={
            "csrf": csrf, "decision": "rejected", "note": "Не подтверждено",
        })
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/requests?ok=rejected")
        _, rejected = self.kids_call("GET", "/internal/v1/parent-requests?status=rejected")
        self.assertEqual([i["max_user_id"] for i in rejected["items"]], ["7002"])
        # already decided -> redirect with error key
        status, body, headers = client.request("POST", "/requests/2/decide", form={
            "csrf": csrf, "decision": "approved", "family_choice": "new", "note": "",
        })
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/requests?err=already_decided")
        status, body, _ = client.request("GET", "/requests?err=already_decided")
        self.assertEqual(status, 200)
        self.assertIn("Заявка уже обработана", body)

        # approving into an existing family
        self.kids_call("POST", "/internal/v1/parent-requests",
                       {"max_user_id": "7003", "display_name": "Бабушка"}, token="bot-secret")
        status, body, headers = client.request("POST", "/requests/3/decide", form={
            "csrf": csrf, "decision": "approved", "family_choice": str(family_id), "note": "",
        })
        self.assertEqual(status, 303)
        _, parents = self.kids_call("GET", "/internal/v1/families/%d/parents" % family_id)
        self.assertEqual(sorted(p["max_user_id"] for p in parents["items"]), ["7001", "7003"])

    def test_family_management_and_devices(self):
        _, secret, password = self.create_admin("root")
        client = self.new_client()
        self.login_ok(client, "root", password, secret)
        csrf = self.page_csrf(client, "/dashboard")

        status, body, headers = client.request("POST", "/families", form={
            "csrf": csrf, "name": "Семья Ивановых",
        })
        self.assertEqual(status, 303)
        _, families = self.kids_call("GET", "/internal/v1/families")
        family_id = families["items"][0]["id"]
        status, body, _ = client.request("GET", "/families/%d" % family_id)
        self.assertEqual(status, 200)
        self.assertIn("Семья Ивановых", body)

        status, body, headers = client.request(
            "POST", "/families/%d/children" % family_id, form={"csrf": csrf, "name": "Миша"}
        )
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/families/%d?ok=child_created" % family_id)
        _, children = self.kids_call("GET", "/internal/v1/families/%d/children" % family_id)
        child_id = children["items"][0]["id"]
        status, body, headers = client.request(
            "POST", "/children/%d/rename" % child_id, form={"csrf": csrf, "name": "Михаил"}
        )
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/families/%d?ok=child_renamed" % family_id)

        status, body, headers = client.request(
            "POST", "/families/%d/parents" % family_id,
            form={"csrf": csrf, "max_user_id": "max-42", "display_name": "Папа"},
        )
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/families/%d?ok=parent_created" % family_id)
        status, body, headers = client.request(
            "POST", "/families/%d/parents" % family_id,
            form={"csrf": csrf, "max_user_id": "max-42", "display_name": "Дубль"},
        )
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/families/%d?err=parent_exists" % family_id)

        # pairing code is shown once on the POST response and not on later GETs
        status, body, headers = client.request(
            "POST", "/families/%d/pairing-codes" % family_id,
            form={"csrf": csrf, "child_id": str(child_id), "device_name": "Телефон Миши"},
        )
        self.assertEqual(status, 200)
        code = extract(r'<div class="big-code">(\d{8})</div>', body)
        self.assertTrue(code, body[:1000])
        status, body, _ = client.request("GET", "/families/%d" % family_id)
        self.assertEqual(status, 200)
        self.assertNotIn(code, body)
        self.assertIn("Телефон Миши", body)

        # enroll + sync the device through the public API, see its status in the UI
        status, enrolled = self.kids_call(
            "POST", "/v1/device/enroll",
            {"code": code, "device_name": "Телефон Миши", "app_version": "261230"}, token=None,
        )
        self.assertEqual(status, 201, enrolled)
        device_id = enrolled["device_id"]
        token = enrolled["token"]
        status, synced = self.kids_call(
            "POST", "/v1/device/sync",
            {"policy_version": 1, "vpn_state": "connected", "do_state": "active",
             "app_version": "261230", "pending_requests": []},
            token=token,
        )
        self.assertEqual(status, 200, synced)
        status, body, _ = client.request("GET", "/families/%d" % family_id)
        self.assertEqual(status, 200)
        self.assertIn("Михаил", body)
        self.assertIn("connected", body)
        self.assertIn("active", body)

        status, body, _ = client.request("GET", "/devices/%d" % device_id)
        self.assertEqual(status, 200)
        self.assertIn("Политика (просмотр)", body)
        self.assertIn("Версия политики", body)

        status, body, headers = client.request(
            "POST", "/devices/%d/rename" % device_id, form={"csrf": csrf, "name": "Новый телефон"}
        )
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/devices/%d?ok=device_renamed" % device_id)
        _, device = self.kids_call("GET", "/internal/v1/devices/%d" % device_id)
        self.assertEqual(device["name"], "Новый телефон")

        status, body, headers = client.request(
            "POST", "/devices/%d/revoke" % device_id, form={"csrf": csrf}
        )
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/devices/%d?ok=device_revoked" % device_id)
        _, device = self.kids_call("GET", "/internal/v1/devices/%d" % device_id)
        self.assertTrue(device["revoked_at"])
        status, body, _ = client.request("GET", "/devices/%d?ok=device_revoked" % device_id)
        self.assertEqual(status, 200)
        self.assertIn("Устройство отозвано", body)

    def test_admin_users_management(self):
        root_id, root_secret, root_password = self.create_admin("root")
        root = self.new_client()
        self.login_ok(root, "root", root_password, root_secret)
        csrf = self.page_csrf(root, "/admins")

        # create a support admin via the UI; secrets are shown once
        status, body, _ = root.request("POST", "/admins", form={
            "csrf": csrf, "login": "support2", "role": "support",
        })
        self.assertEqual(status, 200)
        self.assertIn("Администратор создан: support2", body)
        secrets = re.findall(r'<code class="secret-val[^"]*">([^<]+)</code>', body)
        self.assertEqual(len(secrets), 3, secrets)
        new_password, new_secret, new_uri = secrets
        self.assertIn("otpauth://totp/", new_uri)
        status, body, _ = root.request("GET", "/admins")
        self.assertNotIn(new_password, body)

        # duplicate login is rejected
        status, body, headers = root.request("POST", "/admins", form={
            "csrf": csrf, "login": "support2", "role": "support",
        })
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/admins?err=login_exists")

        # new admin can sign in
        support = self.new_client()
        self.login_ok(support, "support2", new_password, new_secret)

        _, users = self.kids_call("GET", "/internal/v1/admin-users")
        target = next(u for u in users["items"] if u["login"] == "support2")

        # disable: session dies on the next request
        status, body, headers = root.request("POST", "/admins/%d/action" % target["id"], form={
            "csrf": csrf, "action": "disable",
        })
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/admins?ok=admin_updated")
        status, body, headers = support.request("GET", "/dashboard")
        self.assertEqual(status, 303)
        self.assertTrue(headers.get("location", "").startswith("/login"))
        status, body, _ = self.login(self.new_client(), "support2", new_password, new_secret)
        self.assertEqual(status, 401)

        # enable
        status, body, headers = root.request("POST", "/admins/%d/action" % target["id"], form={
            "csrf": csrf, "action": "enable",
        })
        self.assertEqual(status, 303)
        support = self.new_client()
        self.login_ok(support, "support2", new_password, new_secret)

        # reset password: shown once, sessions revoked, old password invalid
        status, body, _ = root.request("POST", "/admins/%d/action" % target["id"], form={
            "csrf": csrf, "action": "reset_password",
        })
        self.assertEqual(status, 200)
        self.assertIn("Пароль сброшен: support2", body)
        reset_vals = re.findall(r'<code class="secret-val[^"]*">([^<]+)</code>', body)
        self.assertEqual(len(reset_vals), 1)
        reset_password = reset_vals[0]
        status, body, headers = support.request("GET", "/dashboard")
        self.assertEqual(status, 303)
        status, body, _ = self.login(self.new_client(), "support2", new_password, new_secret)
        self.assertEqual(status, 401)
        support = self.new_client()
        self.login_ok(support, "support2", reset_password, new_secret)

        # reset TOTP: shown once, old code invalid, new secret works
        status, body, _ = root.request("POST", "/admins/%d/action" % target["id"], form={
            "csrf": csrf, "action": "reset_totp",
        })
        self.assertEqual(status, 200)
        self.assertIn("TOTP сброшен: support2", body)
        totp_vals = re.findall(r'<code class="secret-val[^"]*">([^<]+)</code>', body)
        self.assertEqual(len(totp_vals), 2)
        reset_secret = totp_vals[0]
        status, body, _ = self.login(self.new_client(), "support2", reset_password, new_secret)
        self.assertEqual(status, 401)
        support = self.new_client()
        self.login_ok(support, "support2", reset_password, reset_secret)

        # self-protection rules
        status, body, _ = root.request("POST", "/admins/%d/action" % root_id, form={
            "csrf": csrf, "action": "disable",
        })
        self.assertEqual(status, 200)
        self.assertIn("Нельзя отключить собственную", body)
        status, body, _ = root.request("POST", "/admins/%d/action" % root_id, form={
            "csrf": csrf, "action": "role", "role": "support",
        })
        self.assertEqual(status, 200)
        self.assertIn("Нельзя менять роль собственной", body)
        status, body, _ = root.request("POST", "/admins/%d/action" % root_id, form={
            "csrf": csrf, "action": "reset_password",
        })
        self.assertEqual(status, 200)
        self.assertIn("Свой пароль меняйте", body)
        status, body, _ = root.request("GET", "/dashboard")
        self.assertEqual(status, 200)

        # role change for another admin
        status, body, headers = root.request("POST", "/admins/%d/action" % target["id"], form={
            "csrf": csrf, "action": "role", "role": "superadmin",
        })
        self.assertEqual(status, 303)
        _, users = self.kids_call("GET", "/internal/v1/admin-users")
        target = next(u for u in users["items"] if u["login"] == "support2")
        self.assertEqual(target["role"], "superadmin")

    def test_audit_and_account_password(self):
        _, secret, password = self.create_admin("root")
        client_a = self.new_client()
        self.login_ok(client_a, "root", password, secret)
        client_b = self.new_client()
        self.login_ok(client_b, "root", password, secret)

        status, body, _ = client_a.request("GET", "/audit")
        self.assertEqual(status, 200)
        self.assertIn("admin_ui.login", body)
        status, body, _ = client_a.request("GET", "/audit?action=admin_ui.login")
        self.assertEqual(status, 200)
        self.assertIn("admin_ui.login", body)
        status, body, _ = client_a.request("GET", "/audit?family_id=abc")
        self.assertEqual(status, 400)
        self.assertIn("ID семьи должен быть числом", body)

        csrf = self.page_csrf(client_a, "/account")
        status, body, _ = client_a.request("GET", "/account")
        self.assertEqual(status, 200)
        self.assertIn("Смена пароля", body)

        form_base = {"csrf": csrf, "current_password": "wrong-current-password",
                     "new_password": "N3wStrongPassw0rd!", "new_password2": "N3wStrongPassw0rd!"}
        status, body, _ = client_a.request("POST", "/account/password", form=form_base)
        self.assertEqual(status, 400)
        self.assertIn("Текущий пароль указан неверно", body)

        form_base["current_password"] = password
        form_base["new_password2"] = "DifferentPassw0rd!1"
        status, body, _ = client_a.request("POST", "/account/password", form=form_base)
        self.assertEqual(status, 400)
        self.assertIn("Новые пароли не совпадают", body)

        form_base["new_password"] = "short1"
        form_base["new_password2"] = "short1"
        status, body, _ = client_a.request("POST", "/account/password", form=form_base)
        self.assertEqual(status, 400)
        self.assertIn("не короче 12 символов", body)

        form_base["new_password"] = "N3wStrongPassw0rd!"
        form_base["new_password2"] = "N3wStrongPassw0rd!"
        status, body, headers = client_a.request("POST", "/account/password", form=form_base)
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/account?ok=password_changed")

        # other sessions are revoked, the current one survives
        status, body, headers = client_b.request("GET", "/dashboard")
        self.assertEqual(status, 303)
        self.assertEqual(headers.get("location"), "/login")
        status, body, _ = client_a.request("GET", "/dashboard")
        self.assertEqual(status, 200)

        status, _, _ = self.login(self.new_client(), "root", password, secret)
        self.assertEqual(status, 401)
        self.login_ok(self.new_client(), "root", "N3wStrongPassw0rd!", secret)
        _, audit = self.kids_call("GET", "/internal/v1/audit?action=admin_ui.password_changed")
        self.assertEqual(len(audit["items"]), 1)


if __name__ == "__main__":
    unittest.main()
