import hashlib
import http.client
import json
import os
import tempfile
import threading
import unittest
from datetime import datetime

from kids_api.app import Config, create_server
from kids_api.db import connect, prune_audit
from kids_api.policy import PolicyError, default_policy, validate_policy_payload


class ApiTestCase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.db_path = os.path.join(self.tmp.name, "kids.db")
        self.config = Config(
            db_path=self.db_path,
            bot_token="bot-secret",
            admin_token="admin-secret",
        )
        self.server = create_server(self.config, host="127.0.0.1", port=0)
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(
            target=self.server.serve_forever,
            kwargs={"poll_interval": 0.02},
            daemon=True,
        )
        self.thread.start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)
        self.tmp.cleanup()

    def call(self, method, path, body=None, token=None, raw_body=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        headers = {}
        data = None
        if raw_body is not None:
            data = raw_body
            headers["Content-Type"] = "application/json"
        elif body is not None:
            data = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json"
        if token:
            headers["Authorization"] = "Bearer " + token
        conn.request(method, path, body=data, headers=headers)
        resp = conn.getresponse()
        raw = resp.read()
        status = resp.status
        resp_headers = {k.lower(): v for k, v in resp.getheaders()}
        conn.close()
        parsed = None
        if raw:
            try:
                parsed = json.loads(raw.decode("utf-8"))
            except ValueError:
                parsed = raw
        return status, parsed, resp_headers, raw

    def admin(self, method, path, body=None):
        return self.call(method, path, body, token=self.config.admin_token)

    def bot(self, method, path, body=None):
        return self.call(method, path, body, token=self.config.bot_token)

    def db(self):
        return connect(self.db_path)

    def make_family(self, name="Семья"):
        status, data, _, _ = self.admin("POST", "/internal/v1/families", {"name": name})
        self.assertEqual(status, 201, data)
        return data

    def make_child(self, family_id, name="Ребёнок"):
        status, data, _, _ = self.admin(
            "POST", "/internal/v1/families/%d/children" % family_id, {"name": name}
        )
        self.assertEqual(status, 201, data)
        return data

    def make_code(self, family_id, child_id=None, device_name="Телефон"):
        body = {"device_name": device_name}
        if child_id is not None:
            body["child_id"] = child_id
        status, data, _, _ = self.admin(
            "POST", "/internal/v1/families/%d/pairing-codes" % family_id, body
        )
        self.assertEqual(status, 201, data)
        return data

    def enroll(self, family_id=None, child_id=None):
        if family_id is None:
            family_id = self.make_family()["id"]
        code = self.make_code(family_id, child_id)
        status, data, _, _ = self.call(
            "POST", "/v1/device/enroll", {"code": code["code"], "app_version": "261230"}
        )
        self.assertEqual(status, 201, data)
        return data

    # ---- tests ----

    def test_health(self):
        status, data, headers, _ = self.call("GET", "/healthz")
        self.assertEqual(status, 200)
        self.assertEqual(data["status"], "ok")
        self.assertEqual(headers.get("cache-control"), "no-store")
        self.assertEqual(headers.get("x-content-type-options"), "nosniff")
        status, data, _, _ = self.call("GET", "/v1/health")
        self.assertEqual(status, 200)
        self.assertEqual(data["service"], "kids-api")
        status, _, _, _ = self.call("GET", "/v1/health/")
        self.assertEqual(status, 200)

    def test_internal_requires_token(self):
        status, data, _, _ = self.call("GET", "/internal/v1/families")
        self.assertEqual(status, 401)
        self.assertEqual(data["error"]["code"], "unauthorized")
        status, _, _, _ = self.call("GET", "/internal/v1/families", token="wrong")
        self.assertEqual(status, 401)
        status, data, _, _ = self.bot("GET", "/internal/v1/families")
        self.assertEqual(status, 200)
        self.assertEqual(data["items"], [])
        status, _, _, _ = self.admin("GET", "/internal/v1/families")
        self.assertEqual(status, 200)
        device = self.enroll()
        status, _, _, _ = self.call("GET", "/internal/v1/families", token=device["token"])
        self.assertEqual(status, 401)

    def test_enroll_and_sync(self):
        family = self.make_family("Ивановы")
        child = self.make_child(family["id"], "Маша")
        code = self.make_code(family["id"], child["id"], "Планшет")
        self.assertEqual(code["ttl_minutes"], 10)
        self.assertEqual(len(code["code"]), 8)
        status, enrolled, _, _ = self.call("POST", "/v1/device/enroll", {"code": code["code"]})
        self.assertEqual(status, 201)
        self.assertEqual(enrolled["policy_version"], 1)
        self.assertEqual(enrolled["sync_interval_minutes"], 30)
        token = enrolled["token"]
        self.assertGreaterEqual(len(token), 40)
        conn = self.db()
        row = conn.execute(
            "SELECT * FROM devices WHERE id=?", (enrolled["device_id"],)
        ).fetchone()
        conn.close()
        self.assertEqual(row["family_id"], family["id"])
        self.assertEqual(row["child_id"], child["id"])
        self.assertEqual(row["name"], "Планшет")
        self.assertEqual(row["token_hash"], hashlib.sha256(token.encode()).hexdigest())
        self.assertNotEqual(row["token_hash"], token)
        status, synced, _, _ = self.call(
            "POST", "/v1/device/sync",
            {"policy_version": 0, "vpn_state": "on", "do_state": "active", "app_version": "261230"},
            token=token,
        )
        self.assertEqual(status, 200)
        self.assertEqual(synced["policy_version"], 1)
        self.assertEqual(synced["policy"]["online_access_enabled"], False)
        self.assertEqual(synced["policy"]["apps"], [])
        self.assertEqual(synced["decisions"], [])
        conn = self.db()
        row = conn.execute(
            "SELECT last_sync_at, vpn_state, do_state, app_version FROM devices WHERE id=?",
            (enrolled["device_id"],),
        ).fetchone()
        conn.close()
        self.assertIsNotNone(row["last_sync_at"])
        self.assertEqual(row["vpn_state"], "on")
        self.assertEqual(row["do_state"], "active")
        self.assertEqual(row["app_version"], "261230")

    def test_enroll_invalid_reused_expired(self):
        family = self.make_family()
        status, data, _, _ = self.call("POST", "/v1/device/enroll", {"code": "12345678"})
        self.assertEqual(status, 404)
        self.assertEqual(data["error"]["code"], "invalid_code")
        status, data, _, _ = self.call("POST", "/v1/device/enroll", {})
        self.assertEqual(status, 400)
        status, data, _, _ = self.call("POST", "/v1/device/enroll", {"code": "!"})
        self.assertEqual(status, 400)
        code = self.make_code(family["id"])
        status, _, _, _ = self.call("POST", "/v1/device/enroll", {"code": code["code"]})
        self.assertEqual(status, 201)
        status, _, _, _ = self.call("POST", "/v1/device/enroll", {"code": code["code"]})
        self.assertEqual(status, 404)
        code2 = self.make_code(family["id"])
        conn = self.db()
        conn.execute(
            "UPDATE pairing_codes SET expires_at=? WHERE id=?",
            ("2000-01-01T00:00:00Z", code2["id"]),
        )
        conn.close()
        status, data, _, _ = self.call("POST", "/v1/device/enroll", {"code": code2["code"]})
        self.assertEqual(status, 410)
        self.assertEqual(data["error"]["code"], "code_expired")

    def test_pairing_code_ttl_and_audit_has_no_code(self):
        family = self.make_family()
        code = self.make_code(family["id"])
        self.assertTrue(code["code"].isdigit())
        conn = self.db()
        row = conn.execute(
            "SELECT created_at, expires_at FROM pairing_codes WHERE id=?", (code["id"],)
        ).fetchone()
        audits = conn.execute(
            "SELECT metadata_json FROM audit_log WHERE action='pairing_code.created'"
        ).fetchall()
        conn.close()
        fmt = "%Y-%m-%dT%H:%M:%SZ"
        created = datetime.strptime(row["created_at"], fmt)
        expires = datetime.strptime(row["expires_at"], fmt)
        self.assertEqual((expires - created).total_seconds(), 600)
        self.assertTrue(audits)
        for audit_row in audits:
            self.assertNotIn(code["code"], audit_row["metadata_json"])
        status, data, _, _ = self.admin(
            "GET", "/internal/v1/families/%d/pairing-codes" % family["id"]
        )
        self.assertEqual(status, 200)
        self.assertEqual(len(data["items"]), 1)
        self.assertNotIn("code_hash", data["items"][0])
        self.assertNotIn("code", data["items"][0])

    def test_pairing_code_child_must_belong_to_family(self):
        f1 = self.make_family("A")
        f2 = self.make_family("B")
        c2 = self.make_child(f2["id"], "Чужой")
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/families/%d/pairing-codes" % f1["id"],
            {"child_id": c2["id"]},
        )
        self.assertEqual(status, 400)

    def test_device_auth_and_revoke(self):
        status, _, _, _ = self.call("POST", "/v1/device/sync", {"policy_version": 0})
        self.assertEqual(status, 401)
        status, _, _, _ = self.call(
            "POST", "/v1/device/sync", {"policy_version": 0}, token="nope"
        )
        self.assertEqual(status, 401)
        device = self.enroll()
        status, _, _, _ = self.call(
            "POST", "/v1/device/sync", {"policy_version": 0}, token=device["token"]
        )
        self.assertEqual(status, 200)
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/devices/%d/revoke" % device["device_id"]
        )
        self.assertEqual(status, 200)
        status, _, _, _ = self.call(
            "POST", "/v1/device/sync", {"policy_version": 0}, token=device["token"]
        )
        self.assertEqual(status, 401)
        status, _, _, _ = self.call(
            "POST", "/v1/device/unenroll", token=device["token"]
        )
        self.assertEqual(status, 401)
        device2 = self.enroll()
        status, _, _, _ = self.call(
            "POST", "/v1/device/unenroll", token=device2["token"]
        )
        self.assertEqual(status, 200)
        status, _, _, _ = self.call(
            "POST", "/v1/device/sync", {}, token=device2["token"]
        )
        self.assertEqual(status, 401)

    def test_policy_update_and_validation(self):
        device = self.enroll()
        device_id = device["device_id"]
        token = device["token"]
        payload = {
            "online_access_enabled": True,
            "sync_interval_minutes": 60,
            "apps": [
                {
                    "package_name": "com.android.camera",
                    "activity_name": "com.android.camera.Camera",
                    "approved": True,
                    "internet_allowed": True,
                    "time_mode": "unlimited",
                    "daily_minutes": 0,
                    "group_id": 1,
                    "schedule_json": {"mon": [["09:00", "20:00"]]},
                },
                {
                    "package_name": "org.example.game",
                    "approved": True,
                    "internet_allowed": False,
                    "time_mode": "limited",
                    "daily_minutes": 45,
                },
            ],
            "groups": [{"id": 1, "name": "Игры"}],
            "limits": {"daily_total_minutes": 120},
            "extra_time_grants": [{"package_name": "org.example.game", "minutes": 15}],
        }
        status, data, _, _ = self.admin(
            "PUT", "/internal/v1/devices/%d/policy" % device_id, {"payload": payload}
        )
        self.assertEqual(status, 200, data)
        self.assertEqual(data["version"], 2)
        status, data, _, _ = self.admin(
            "GET", "/internal/v1/devices/%d/policy" % device_id
        )
        self.assertEqual(status, 200)
        self.assertEqual(data["version"], 2)
        self.assertEqual(data["payload"]["apps"][1]["time_mode"], "limited")
        self.assertEqual(data["payload"]["apps"][1]["daily_minutes"], 45)
        self.assertFalse(data["payload"]["apps"][1]["internet_allowed"])
        status, synced, _, _ = self.call(
            "POST", "/v1/device/sync", {"policy_version": 1}, token=token
        )
        self.assertEqual(status, 200)
        self.assertEqual(synced["policy_version"], 2)
        self.assertEqual(synced["sync_interval_minutes"], 60)
        self.assertEqual(len(synced["policy"]["apps"]), 2)
        self.assertTrue(synced["policy"]["online_access_enabled"])
        bad_payloads = [
            {"online_access_enabled": "yes"},
            {"sync_interval_minutes": 5},
            {"apps": "nope"},
            {"apps": [{"package_name": "x", "time_mode": "bad"}]},
            {"apps": [{"package_name": "", "approved": True}]},
            {"apps": [{"package_name": "x", "daily_minutes": -5}]},
        ]
        for bad in bad_payloads:
            status, data, _, _ = self.admin(
                "PUT", "/internal/v1/devices/%d/policy" % device_id, {"payload": bad}
            )
            self.assertEqual(status, 400, bad)
            self.assertEqual(data["error"]["code"], "invalid_policy")
        status, _, _, _ = self.admin(
            "PUT", "/internal/v1/devices/%d/policy" % device_id, {}
        )
        self.assertEqual(status, 400)
        status, _, _, _ = self.admin(
            "PUT", "/internal/v1/devices/9999/policy", {"payload": {}}
        )
        self.assertEqual(status, 404)

    def test_policy_validation_defaults_and_errors(self):
        normalized = validate_policy_payload({})
        self.assertEqual(normalized["online_access_enabled"], False)
        self.assertEqual(normalized["sync_interval_minutes"], 30)
        self.assertEqual(normalized["apps"], [])
        self.assertEqual(normalized["groups"], [])
        self.assertEqual(normalized["limits"], {})
        self.assertEqual(normalized["extra_time_grants"], [])
        with self.assertRaises(PolicyError):
            validate_policy_payload([])
        with self.assertRaises(PolicyError):
            validate_policy_payload({"online_access_enabled": 1})
        with self.assertRaises(PolicyError):
            validate_policy_payload({"sync_interval_minutes": 10})
        default = default_policy(15)
        self.assertEqual(default["sync_interval_minutes"], 15)

    def test_device_patch_and_policy_bump(self):
        f1 = self.make_family("A")
        f2 = self.make_family("B")
        child1 = self.make_child(f1["id"])
        child2 = self.make_child(f2["id"])
        device = self.enroll(f1["id"], child1["id"])
        did = device["device_id"]
        status, data, _, _ = self.admin(
            "PATCH", "/internal/v1/devices/%d" % did,
            {"sync_interval_minutes": 120, "online_access_enabled": True, "name": "Новое имя"},
        )
        self.assertEqual(status, 200, data)
        self.assertEqual(data["sync_interval_minutes"], 120)
        self.assertEqual(data["online_access_enabled"], 1)
        self.assertEqual(data["name"], "Новое имя")
        self.assertEqual(data["policy_version"], 2)
        self.assertNotIn("token_hash", data)
        status, pol, _, _ = self.admin("GET", "/internal/v1/devices/%d/policy" % did)
        self.assertEqual(pol["version"], 2)
        self.assertEqual(pol["payload"]["sync_interval_minutes"], 120)
        self.assertTrue(pol["payload"]["online_access_enabled"])
        status, _, _, _ = self.admin(
            "PATCH", "/internal/v1/devices/%d" % did, {"sync_interval_minutes": 17}
        )
        self.assertEqual(status, 400)
        status, _, _, _ = self.admin(
            "PATCH", "/internal/v1/devices/%d" % did, {"child_id": child2["id"]}
        )
        self.assertEqual(status, 400)
        status, _, _, _ = self.admin("PATCH", "/internal/v1/devices/%d" % did, {})
        self.assertEqual(status, 400)
        status, _, _, _ = self.admin("PATCH", "/internal/v1/devices/9999", {"name": "x"})
        self.assertEqual(status, 404)
        status, data, _, _ = self.admin(
            "PATCH", "/internal/v1/devices/%d" % did, {"child_id": None}
        )
        self.assertEqual(status, 200)
        self.assertIsNone(data["child_id"])

    def test_time_requests_idempotent_and_decisions(self):
        device = self.enroll()
        token = device["token"]
        did = device["device_id"]
        pending = [
            {
                "client_uuid": "req-0001",
                "package_name": "com.android.camera",
                "activity_name": "com.android.camera.Camera",
                "minutes": 15,
                "message": "Хочу ещё",
            },
            {"client_uuid": "req-0002", "package_name": "org.example.game", "minutes": 30},
        ]
        status, data, _, _ = self.call(
            "POST", "/v1/device/sync",
            {"policy_version": 1, "pending_requests": pending},
            token=token,
        )
        self.assertEqual(status, 200, data)
        self.assertEqual(len(data["decisions"]), 2)
        self.assertTrue(all(d["status"] == "pending" for d in data["decisions"]))
        status, data, _, _ = self.call(
            "POST", "/v1/device/sync",
            {"policy_version": 1, "pending_requests": pending},
            token=token,
        )
        self.assertEqual(status, 200)
        conn = self.db()
        count = conn.execute(
            "SELECT COUNT(*) AS c FROM time_requests WHERE device_id=?", (did,)
        ).fetchone()["c"]
        conn.close()
        self.assertEqual(count, 2)
        status, data, _, _ = self.admin(
            "GET", "/internal/v1/time-requests?status=pending&device_id=%d" % did
        )
        self.assertEqual(status, 200)
        self.assertEqual(len(data["items"]), 2)
        req1 = [r for r in data["items"] if r["client_uuid"] == "req-0001"][0]
        req2 = [r for r in data["items"] if r["client_uuid"] == "req-0002"][0]
        status, decided, _, _ = self.admin(
            "POST", "/internal/v1/time-requests/%d/decide" % req1["id"],
            {"decision": "approved"},
        )
        self.assertEqual(status, 200)
        self.assertEqual(decided["status"], "approved")
        self.assertEqual(decided["granted_minutes"], 15)
        status, decided2, _, _ = self.admin(
            "POST", "/internal/v1/time-requests/%d/decide" % req2["id"],
            {"decision": "rejected"},
        )
        self.assertEqual(status, 200)
        self.assertEqual(decided2["status"], "rejected")
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/time-requests/%d/decide" % req1["id"],
            {"decision": "rejected"},
        )
        self.assertEqual(status, 409)
        status, data, _, _ = self.call(
            "POST", "/v1/device/sync",
            {"policy_version": 1, "pending_requests": pending},
            token=token,
        )
        self.assertEqual(status, 200)
        by_uuid = {d["client_uuid"]: d for d in data["decisions"]}
        self.assertEqual(by_uuid["req-0001"]["status"], "approved")
        self.assertEqual(by_uuid["req-0001"]["granted_minutes"], 15)
        self.assertIsNotNone(by_uuid["req-0001"]["decided_at"])
        self.assertEqual(by_uuid["req-0002"]["status"], "rejected")
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/time-requests/9999/decide", {"decision": "approved"}
        )
        self.assertEqual(status, 404)

    def test_tenant_isolation(self):
        f1 = self.make_family("A")
        f2 = self.make_family("B")
        d1 = self.enroll(f1["id"])
        d2 = self.enroll(f2["id"])
        pending = [{"client_uuid": "req-aaaa", "package_name": "p", "minutes": 10}]
        status, _, _, _ = self.call(
            "POST", "/v1/device/sync", {"pending_requests": pending}, token=d1["token"]
        )
        self.assertEqual(status, 200)
        status, data, _, _ = self.call(
            "POST", "/v1/device/sync", {"pending_requests": pending}, token=d2["token"]
        )
        self.assertEqual(status, 200)
        self.assertEqual(data["decisions"], [])
        status, data, _, _ = self.admin(
            "GET", "/internal/v1/time-requests?family_id=%d" % f2["id"]
        )
        self.assertEqual(status, 200)
        self.assertEqual(data["items"], [])
        status, data, _, _ = self.admin(
            "GET", "/internal/v1/families/%d/devices" % f2["id"]
        )
        self.assertEqual(status, 200)
        self.assertEqual([d["id"] for d in data["items"]], [d2["device_id"]])
        status, _, _, _ = self.admin("GET", "/internal/v1/families/9999/devices")
        self.assertEqual(status, 404)
        c1 = self.make_child(f1["id"])
        status, _, _, _ = self.admin(
            "PATCH", "/internal/v1/devices/%d" % d2["device_id"], {"child_id": c1["id"]}
        )
        self.assertEqual(status, 400)

    def test_parent_request_and_activation(self):
        status, data, _, _ = self.bot(
            "POST", "/internal/v1/parent-requests",
            {"max_user_id": "max-100", "display_name": "Анна"},
        )
        self.assertEqual(status, 201)
        req1 = data
        self.assertEqual(req1["status"], "pending")
        status, data, _, _ = self.bot(
            "POST", "/internal/v1/parent-requests", {"max_user_id": "max-100"}
        )
        self.assertEqual(status, 200)
        self.assertEqual(data["id"], req1["id"])
        status, data, _, _ = self.bot("GET", "/internal/v1/parent-requests?status=pending")
        self.assertEqual(status, 200)
        self.assertEqual(len(data["items"]), 1)
        status, data, _, _ = self.admin(
            "POST", "/internal/v1/parent-requests/%d/decide" % req1["id"],
            {"decision": "approved"},
        )
        self.assertEqual(status, 200, data)
        self.assertEqual(data["status"], "approved")
        family_id = data["family_id"]
        parent_id = data["parent_id"]
        self.assertIsNotNone(family_id)
        self.assertIsNotNone(parent_id)
        status, data, _, _ = self.admin("GET", "/internal/v1/families/%d/parents" % family_id)
        self.assertEqual(len(data["items"]), 1)
        self.assertEqual(data["items"][0]["max_user_id"], "max-100")
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/parent-requests/%d/decide" % req1["id"],
            {"decision": "approved"},
        )
        self.assertEqual(status, 409)
        status, data, _, _ = self.bot(
            "POST", "/internal/v1/parent-requests", {"max_user_id": "max-100"}
        )
        req2 = data
        status, data, _, _ = self.admin(
            "POST", "/internal/v1/parent-requests/%d/decide" % req2["id"],
            {"decision": "approved"},
        )
        self.assertEqual(status, 200)
        self.assertEqual(data["family_id"], family_id)
        self.assertEqual(data["parent_id"], parent_id)
        status, data, _, _ = self.bot(
            "POST", "/internal/v1/parent-requests", {"max_user_id": "max-200"}
        )
        req3 = data
        status, data, _, _ = self.admin(
            "POST", "/internal/v1/parent-requests/%d/decide" % req3["id"],
            {"decision": "rejected", "note": "нет"},
        )
        self.assertEqual(status, 200)
        self.assertEqual(data["status"], "rejected")
        status, data, _, _ = self.bot(
            "POST", "/internal/v1/parent-requests", {"max_user_id": "max-300"}
        )
        req4 = data
        status, data, _, _ = self.admin(
            "POST", "/internal/v1/parent-requests/%d/decide" % req4["id"],
            {"decision": "approved", "family_id": family_id},
        )
        self.assertEqual(status, 200)
        self.assertEqual(data["family_id"], family_id)
        status, data, _, _ = self.bot(
            "POST", "/internal/v1/parent-requests", {"max_user_id": "max-400"}
        )
        req5 = data
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/parent-requests/%d/decide" % req5["id"],
            {"decision": "approved", "family_id": 9999},
        )
        self.assertEqual(status, 404)
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/parent-requests/9999/decide", {"decision": "approved"}
        )
        self.assertEqual(status, 404)

    def test_family_parent_child_endpoints(self):
        family = self.make_family("Ивановы")
        fid = family["id"]
        status, parent, _, _ = self.admin(
            "POST", "/internal/v1/families/%d/parents" % fid,
            {"max_user_id": "m1", "display_name": "Папа"},
        )
        self.assertEqual(status, 201)
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/families/%d/parents" % fid, {"max_user_id": "m1"}
        )
        self.assertEqual(status, 409)
        status, data, _, _ = self.admin("GET", "/internal/v1/families/%d/parents" % fid)
        self.assertEqual(len(data["items"]), 1)
        status, child, _, _ = self.admin(
            "POST", "/internal/v1/families/%d/children" % fid, {"name": "Маша"}
        )
        self.assertEqual(status, 201)
        status, child2, _, _ = self.admin(
            "PATCH", "/internal/v1/children/%d" % child["id"], {"name": "Мария"}
        )
        self.assertEqual(status, 200)
        self.assertEqual(child2["name"], "Мария")
        status, _, _, _ = self.admin("PATCH", "/internal/v1/children/9999", {"name": "x"})
        self.assertEqual(status, 404)
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/families/%d/children" % fid, {"name": ""}
        )
        self.assertEqual(status, 400)
        status, _, _, _ = self.admin("GET", "/internal/v1/families/%d" % fid)
        self.assertEqual(status, 200)
        status, _, _, _ = self.admin("GET", "/internal/v1/families/9999")
        self.assertEqual(status, 404)
        status, _, _, _ = self.admin("POST", "/internal/v1/families", {"name": ""})
        self.assertEqual(status, 400)

    def test_admin_users(self):
        status, _, _, _ = self.bot("GET", "/internal/v1/admin-users")
        self.assertEqual(status, 403)
        status, data, _, _ = self.admin(
            "POST", "/internal/v1/admin-users",
            {
                "login": "root.admin",
                "password_hash": "pbkdf2$placeholder",
                "totp_secret": "JBSWY3DPEHPK3PXP",
                "role": "superadmin",
            },
        )
        self.assertEqual(status, 201, data)
        uid = data["id"]
        self.assertTrue(data["totp_enabled"])
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/admin-users",
            {"login": "root.admin", "password_hash": "x", "role": "support"},
        )
        self.assertEqual(status, 409)
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/admin-users",
            {"login": "x", "password_hash": "x", "role": "boss"},
        )
        self.assertEqual(status, 400)
        status, data, _, _ = self.admin("GET", "/internal/v1/admin-users")
        self.assertEqual(status, 200)
        item = data["items"][0]
        self.assertNotIn("password_hash", item)
        self.assertNotIn("totp_secret", item)
        self.assertTrue(item["totp_enabled"])
        status, data, _, _ = self.admin(
            "PATCH", "/internal/v1/admin-users/%d" % uid, {"disabled": True, "role": "support"}
        )
        self.assertEqual(status, 200)
        self.assertTrue(data["disabled"])
        self.assertEqual(data["role"], "support")
        status, data, _, _ = self.admin(
            "PATCH", "/internal/v1/admin-users/%d" % uid, {"totp_secret": None}
        )
        self.assertEqual(status, 200)
        self.assertFalse(data["totp_enabled"])
        status, _, _, _ = self.admin(
            "PATCH", "/internal/v1/admin-users/9999", {"disabled": True}
        )
        self.assertEqual(status, 404)

    def test_audit_list_and_prune(self):
        self.make_family("Семья")
        status, data, _, _ = self.admin("GET", "/internal/v1/audit?action=family.created")
        self.assertEqual(status, 200)
        self.assertEqual(len(data["items"]), 1)
        self.assertEqual(data["items"][0]["metadata"]["name"], "Семья")
        self.assertIsInstance(data["items"][0]["metadata"], dict)
        conn = self.db()
        conn.execute(
            "INSERT INTO audit_log(actor_type, action, created_at)"
            " VALUES('system','old.event','2000-01-01T00:00:00Z')"
        )
        removed = prune_audit(conn)
        conn.close()
        self.assertEqual(removed, 1)
        status, data, _, _ = self.admin("GET", "/internal/v1/audit")
        actions = [i["action"] for i in data["items"]]
        self.assertNotIn("old.event", actions)
        self.assertIn("family.created", actions)
        status, _, _, _ = self.admin("GET", "/internal/v1/audit?limit=0")
        self.assertEqual(status, 400)
        status, _, _, _ = self.admin("GET", "/internal/v1/audit?limit=1000")
        self.assertEqual(status, 400)

    def test_http_errors(self):
        status, data, headers, _ = self.call("GET", "/nope")
        self.assertEqual(status, 404)
        self.assertEqual(data["error"]["code"], "not_found")
        self.assertEqual(headers.get("content-type"), "application/json; charset=utf-8")
        status, data, _, _ = self.call(
            "PUT", "/internal/v1/families", {}, token=self.config.admin_token
        )
        self.assertEqual(status, 405)
        self.assertEqual(data["error"]["code"], "method_not_allowed")
        status, data, _, _ = self.call("POST", "/v1/device/enroll", raw_body=b"{bad json")
        self.assertEqual(status, 400)
        self.assertEqual(data["error"]["code"], "invalid_json")
        status, data, _, _ = self.call("POST", "/v1/device/enroll", raw_body=b"[1,2]")
        self.assertEqual(status, 400)
        big = b'{"x": "' + b"a" * 200000 + b'"}'
        status, data, _, _ = self.call("POST", "/v1/device/enroll", raw_body=big)
        self.assertEqual(status, 413)
        self.assertEqual(data["error"]["code"], "payload_too_large")

    def test_sync_validation(self):
        device = self.enroll()
        token = device["token"]
        status, _, _, _ = self.call(
            "POST", "/v1/device/sync", {"pending_requests": "nope"}, token=token
        )
        self.assertEqual(status, 400)
        status, _, _, _ = self.call(
            "POST", "/v1/device/sync",
            {"pending_requests": [{"client_uuid": "x", "package_name": "p"}]},
            token=token,
        )
        self.assertEqual(status, 400)
        status, _, _, _ = self.call(
            "POST", "/v1/device/sync",
            {"pending_requests": [
                {"client_uuid": "good-uuid", "package_name": "p", "minutes": -1}
            ]},
            token=token,
        )
        self.assertEqual(status, 400)
        status, data, _, _ = self.call(
            "POST", "/v1/device/sync",
            {"pending_requests": [
                {"client_uuid": "dup-uuid-1", "package_name": "p", "minutes": 5},
                {"client_uuid": "dup-uuid-1", "package_name": "p", "minutes": 5},
            ]},
            token=token,
        )
        self.assertEqual(status, 200)
        self.assertEqual(len(data["decisions"]), 1)
        conn = self.db()
        c = conn.execute(
            "SELECT COUNT(*) AS c FROM time_requests WHERE client_uuid='dup-uuid-1'"
        ).fetchone()["c"]
        conn.close()
        self.assertEqual(c, 1)


    def test_parent_lookup_and_request_filter(self):
        family = self.make_family("A")
        status, parent, _, _ = self.admin(
            "POST", "/internal/v1/families/%d/parents" % family["id"],
            {"max_user_id": "max-77", "display_name": "Папа"},
        )
        self.assertEqual(status, 201)
        status, data, _, _ = self.admin(
            "GET", "/internal/v1/parents/by-max-user?max_user_id=max-77"
        )
        self.assertEqual(status, 200)
        self.assertEqual(data["family_id"], family["id"])
        self.assertEqual(data["family_name"], "A")
        self.assertEqual(data["max_user_id"], "max-77")
        self.assertEqual(data["parent_id"], parent["id"])
        status, _, _, _ = self.admin(
            "GET", "/internal/v1/parents/by-max-user?max_user_id=missing"
        )
        self.assertEqual(status, 404)
        status, _, _, _ = self.admin("GET", "/internal/v1/parents/by-max-user")
        self.assertEqual(status, 400)
        self.bot("POST", "/internal/v1/parent-requests", {"max_user_id": "max-1"})
        self.bot("POST", "/internal/v1/parent-requests", {"max_user_id": "max-2"})
        status, data, _, _ = self.admin(
            "GET", "/internal/v1/parent-requests?max_user_id=max-2"
        )
        self.assertEqual(status, 200)
        self.assertEqual([i["max_user_id"] for i in data["items"]], ["max-2"])
        status, data, _, _ = self.admin(
            "GET", "/internal/v1/parent-requests?status=pending&max_user_id=max-1"
        )
        self.assertEqual(len(data["items"]), 1)

    def test_admin_user_get_and_credentials_lookup(self):
        status, created, _, _ = self.admin(
            "POST", "/internal/v1/admin-users",
            {
                "login": "support.one",
                "password_hash": "pbkdf2_sha256$1$salt$hash",
                "totp_secret": "JBSWY3DPEHPK3PXP",
                "role": "support",
            },
        )
        self.assertEqual(status, 201, created)
        uid = created["id"]
        status, data, _, _ = self.admin("GET", "/internal/v1/admin-users/%d" % uid)
        self.assertEqual(status, 200, data)
        self.assertEqual(data["login"], "support.one")
        self.assertEqual(data["role"], "support")
        self.assertFalse(data["disabled"])
        self.assertTrue(data["totp_enabled"])
        self.assertNotIn("password_hash", data)
        self.assertNotIn("totp_secret", data)
        status, _, _, _ = self.admin("GET", "/internal/v1/admin-users/9999")
        self.assertEqual(status, 404)
        status, _, _, _ = self.bot("GET", "/internal/v1/admin-users/%d" % uid)
        self.assertEqual(status, 403)
        status, data, _, _ = self.admin(
            "POST", "/internal/v1/admin-users/credentials-lookup",
            {"login": "support.one"},
        )
        self.assertEqual(status, 200, data)
        self.assertEqual(data["password_hash"], "pbkdf2_sha256$1$salt$hash")
        self.assertEqual(data["totp_secret"], "JBSWY3DPEHPK3PXP")
        self.assertEqual(data["role"], "support")
        self.assertFalse(data["disabled"])
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/admin-users/credentials-lookup", {"login": "missing"}
        )
        self.assertEqual(status, 404)
        status, _, _, _ = self.bot(
            "POST", "/internal/v1/admin-users/credentials-lookup",
            {"login": "support.one"},
        )
        self.assertEqual(status, 403)
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/admin-users/credentials-lookup", {}
        )
        self.assertEqual(status, 400)

    def test_audit_create(self):
        family = self.make_family("Аудит")
        status, data, _, _ = self.admin(
            "POST", "/internal/v1/audit",
            {
                "actor_id": "support.one",
                "action": "admin_ui.login_failed",
                "family_id": family["id"],
                "entity": "admin_user",
                "entity_id": "1",
                "metadata": {"reason": "bad_password"},
            },
        )
        self.assertEqual(status, 201, data)
        entry_id = data["id"]
        status, listing, _, _ = self.admin("GET", "/internal/v1/audit?action=admin_ui.")
        self.assertEqual(status, 200)
        item = [i for i in listing["items"] if i["id"] == entry_id][0]
        self.assertEqual(item["actor_type"], "admin")
        self.assertEqual(item["actor_id"], "support.one")
        self.assertEqual(item["family_id"], family["id"])
        self.assertEqual(item["metadata"]["reason"], "bad_password")
        status, _, _, _ = self.bot(
            "POST", "/internal/v1/audit",
            {"actor_id": "x", "action": "admin_ui.login"},
        )
        self.assertEqual(status, 403)
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/audit", {"actor_id": "x", "action": "BAD ACTION"}
        )
        self.assertEqual(status, 400)
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/audit",
            {"actor_id": "x", "action": "admin_ui.login", "family_id": 9999},
        )
        self.assertEqual(status, 404)
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/audit",
            {"actor_id": "x", "action": "admin_ui.login", "metadata": {"a": "x" * 5000}},
        )
        self.assertEqual(status, 400)
        status, _, _, _ = self.admin(
            "POST", "/internal/v1/audit",
            {"actor_id": "x", "action": "admin_ui.login", "metadata": ["not", "object"]},
        )
        self.assertEqual(status, 400)


if __name__ == "__main__":
    unittest.main()
