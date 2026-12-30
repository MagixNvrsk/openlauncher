import http.client
import http.server
import json
import os
import re
import sys
import tempfile
import threading
import unittest
import urllib.parse

KIDS_API_DIR = os.path.abspath(
    os.path.join(os.path.dirname(__file__), "..", "..", "kids-api")
)
if KIDS_API_DIR not in sys.path:
    sys.path.insert(0, KIDS_API_DIR)

from kids_api.app import Config as KidsApiConfig, create_server  # noqa: E402

from kids_bot.bot import KidsBot  # noqa: E402
from kids_bot.kids_api_client import KidsApiClient  # noqa: E402
from kids_bot.max_api import MaxClient  # noqa: E402
from kids_bot.state import StateStore  # noqa: E402


class FakeMaxState:
    def __init__(self):
        self.messages = []
        self.answers = []
        self.commands = []
        self.updates = []
        self.me = {"user_id": 1, "name": "kids-bot-test", "username": "kids_bot_test"}
        self.lock = threading.Lock()
        self.mid_counter = 0


class FakeMaxHandler(http.server.BaseHTTPRequestHandler):
    server_version = "FakeMAX"

    def log_message(self, fmt, *args):
        pass

    def _send(self, status, payload):
        raw = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def _body(self):
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b""
        return json.loads(raw.decode("utf-8")) if raw else {}

    def _query(self):
        return urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)

    def do_GET(self):
        path = urllib.parse.urlparse(self.path).path
        st = self.server.state
        if path == "/me":
            return self._send(200, st.me)
        if path == "/updates":
            with st.lock:
                updates = list(st.updates)
                st.updates.clear()
            return self._send(200, {"updates": updates, "marker": 1})
        return self._send(404, {"success": False})

    def do_POST(self):
        path = urllib.parse.urlparse(self.path).path
        st = self.server.state
        query = self._query()
        body = self._body()
        if path == "/messages":
            user_id = None
            if "user_id" in query:
                user_id = int(query["user_id"][0])
            with st.lock:
                st.mid_counter += 1
                mid = "m%d" % st.mid_counter
                st.messages.append({
                    "user_id": user_id,
                    "body": body,
                    "auth": self.headers.get("Authorization"),
                    "mid": mid,
                })
            return self._send(200, {"success": True, "message": {"body": {"mid": mid}}})
        if path == "/answers":
            with st.lock:
                st.answers.append({
                    "callback_id": query.get("callback_id", [""])[0],
                    "body": body,
                })
            return self._send(200, {"success": True})
        return self._send(404, {"success": False})

    def do_PATCH(self):
        path = urllib.parse.urlparse(self.path).path
        body = self._body()
        if path == "/me/commands":
            with self.server.state.lock:
                self.server.state.commands.append(body)
            return self._send(200, {"success": True})
        return self._send(404, {"success": False})


class FakeMaxServer(http.server.ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, addr):
        self.state = FakeMaxState()
        super().__init__(addr, FakeMaxHandler)


class BotTestCase(unittest.TestCase):
    ADMIN_ID = 900

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.kids_config = KidsApiConfig(
            db_path=os.path.join(self.tmp.name, "kids.db"),
            bot_token="bot-secret",
            admin_token="admin-secret",
        )
        self.kids_server = create_server(self.kids_config, host="127.0.0.1", port=0)
        self.kids_port = self.kids_server.server_address[1]
        self.kids_thread = threading.Thread(
            target=self.kids_server.serve_forever,
            kwargs={"poll_interval": 0.02},
            daemon=True,
        )
        self.kids_thread.start()
        self.kids_url = "http://127.0.0.1:%d" % self.kids_port
        self.fake = FakeMaxServer(("127.0.0.1", 0))
        self.max_port = self.fake.server_address[1]
        self.fake_thread = threading.Thread(
            target=self.fake.serve_forever,
            kwargs={"poll_interval": 0.02},
            daemon=True,
        )
        self.fake_thread.start()
        self.max_client = MaxClient("http://127.0.0.1:%d" % self.max_port, "max-test-token")
        self.api = KidsApiClient(self.kids_url, "bot-secret")
        self.admin_api = KidsApiClient(self.kids_url, "admin-secret")
        self.state = StateStore(os.path.join(self.tmp.name, "state.sqlite3"))
        self.bot = KidsBot(self.max_client, self.api, self.state,
                           admin_ids=[self.ADMIN_ID])
        self._mid = 0
        self._cb = 0

    def tearDown(self):
        self.state.close()
        for srv, thread in ((self.fake, self.fake_thread),
                            (self.kids_server, self.kids_thread)):
            srv.shutdown()
            srv.server_close()
            thread.join(timeout=5)
        self.tmp.cleanup()

    # ---- helpers ----

    def _next_mid(self):
        self._mid += 1
        return "mid-%d" % self._mid

    def text_update(self, user_id, text, mid=None):
        return {
            "update_type": "message_created",
            "message": {
                "sender": {"user_id": user_id, "name": "User %s" % user_id},
                "recipient": {"chat_type": "dialog", "chat_id": user_id},
                "body": {"mid": mid or self._next_mid(), "text": text},
            },
        }

    def callback_update(self, user_id, payload):
        self._cb += 1
        return {
            "update_type": "message_callback",
            "callback": {
                "callback_id": "cb-%d" % self._cb,
                "payload": payload,
                "user": {"user_id": user_id},
            },
            "message": {
                "recipient": {"chat_type": "dialog", "chat_id": user_id},
                "sender": {"user_id": 1, "is_bot": True},
                "body": {"mid": "menu-mid"},
            },
        }

    def start_update(self, user_id):
        return {
            "update_type": "bot_started",
            "chat_id": user_id,
            "user": {"user_id": user_id, "name": "User %s" % user_id},
        }

    def handle(self, upd):
        self.bot.handle_update(upd)

    def sent(self):
        with self.fake.state.lock:
            return list(self.fake.state.messages)

    def last_message(self, user_id=None):
        messages = [m for m in self.sent() if user_id is None or m["user_id"] == user_id]
        self.assertTrue(messages, "no messages sent")
        return messages[-1]

    def clear_messages(self):
        with self.fake.state.lock:
            self.fake.state.messages.clear()

    @staticmethod
    def buttons(message):
        result = []
        for attachment in message["body"].get("attachments") or []:
            payload = attachment.get("payload") or {}
            for row in payload.get("buttons") or []:
                for button in row:
                    result.append((button.get("text"), button.get("payload")))
        return result

    def button_payloads(self, message):
        return [payload for _, payload in self.buttons(message)]

    def make_parent(self, max_user_id, family_name="Семья"):
        family = self.admin_api.request(
            "POST", "/internal/v1/families", body={"name": family_name}
        )
        parent = self.admin_api.request(
            "POST", "/internal/v1/families/%d/parents" % family["id"],
            body={"max_user_id": str(max_user_id), "display_name": "Родитель"},
        )
        return family, parent

    def enroll_device(self, family_id, device_name="Телефон", child_id=None):
        body = {"device_name": device_name}
        if child_id is not None:
            body["child_id"] = child_id
        code = self.admin_api.request(
            "POST", "/internal/v1/families/%d/pairing-codes" % family_id, body=body
        )
        status, data = self.http_json("POST", "/v1/device/enroll", {"code": code["code"]})
        self.assertEqual(status, 201, data)
        return data

    def http_json(self, method, path, body=None, token=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.kids_port, timeout=5)
        headers = {}
        payload = None
        if body is not None:
            payload = json.dumps(body).encode("utf-8")
            headers["Content-Type"] = "application/json"
        if token:
            headers["Authorization"] = "Bearer " + token
        conn.request(method, path, body=payload, headers=headers)
        resp = conn.getresponse()
        raw = resp.read()
        status = resp.status
        conn.close()
        data = json.loads(raw.decode("utf-8")) if raw else None
        return status, data

    # ---- tests ----

    def test_unknown_user_request_flow(self):
        self.handle(self.text_update(1001, "Привет"))
        self.assertIn("Заявка отправлена администратору",
                      self.last_message(1001)["body"]["text"])
        pending = self.admin_api.request(
            "GET", "/internal/v1/parent-requests",
            query={"status": "pending", "max_user_id": "1001"},
        )
        self.assertEqual(len(pending["items"]), 1)
        self.clear_messages()
        self.handle(self.text_update(1001, "ещё раз"))
        self.assertIn("уже ожидает", self.last_message(1001)["body"]["text"])
        pending = self.admin_api.request(
            "GET", "/internal/v1/parent-requests",
            query={"status": "pending", "max_user_id": "1001"},
        )
        self.assertEqual(len(pending["items"]), 1)
        self.clear_messages()
        self.handle(self.start_update(1001))
        self.assertIn("уже ожидает", self.last_message(1001)["body"]["text"])

    def test_admin_approve_flow(self):
        self.handle(self.text_update(1002, "Хочу пользоваться"))
        self.clear_messages()
        self.handle(self.text_update(self.ADMIN_ID, "/start"))
        msg = self.last_message(self.ADMIN_ID)
        self.assertIn("Заявки (1)", [label for label, _ in self.buttons(msg)])
        self.assertIn("a:reqs", self.button_payloads(msg))
        self.clear_messages()
        self.handle(self.callback_update(self.ADMIN_ID, "a:reqs"))
        msg = self.last_message(self.ADMIN_ID)
        req_payload = [p for p in self.button_payloads(msg) if p.startswith("a:req:v:")][0]
        req_id = req_payload.split(":")[-1]
        self.clear_messages()
        self.handle(self.callback_update(self.ADMIN_ID, req_payload))
        msg = self.last_message(self.ADMIN_ID)
        self.assertIn("Заявка #%s" % req_id, msg["body"]["text"])
        self.assertIn("a:req:ok:%s" % req_id, self.button_payloads(msg))
        self.assertIn("a:req:rej:%s" % req_id, self.button_payloads(msg))
        self.clear_messages()
        self.handle(self.callback_update(self.ADMIN_ID, "a:req:ok:%s" % req_id))
        self.assertIn("одобрена", self.last_message(self.ADMIN_ID)["body"]["text"])
        self.assertIn("одобрена", self.last_message(1002)["body"]["text"])
        parent = self.api.lookup_parent("1002")
        self.assertIsNotNone(parent)
        self.clear_messages()
        self.handle(self.text_update(1002, "/start"))
        msg = self.last_message(1002)
        self.assertIn("Кабинет родителя", msg["body"]["text"])
        payloads = self.button_payloads(msg)
        for expected in ("p:children", "p:devices", "p:time", "p:pair", "p:notify"):
            self.assertIn(expected, payloads)

    def test_admin_reject_and_existing_family(self):
        self.handle(self.text_update(1003, "Привет"))
        req = self.api.list_parent_requests(
            status="pending", max_user_id="1003")["items"][0]
        self.clear_messages()
        self.handle(self.callback_update(self.ADMIN_ID, "a:req:rej:%s" % req["id"]))
        self.assertIn("отклонена", self.last_message(self.ADMIN_ID)["body"]["text"])
        self.assertIn("отклонена", self.last_message(1003)["body"]["text"])
        rejected = self.api.list_parent_requests(max_user_id="1003")["items"]
        self.assertEqual(rejected[0]["status"], "rejected")
        family, _parent = self.make_parent(1004, "Семья А")
        self.handle(self.text_update(1005, "Привет"))
        req2 = self.api.list_parent_requests(
            status="pending", max_user_id="1005")["items"][0]
        self.clear_messages()
        self.handle(self.callback_update(self.ADMIN_ID, "a:req:fam:%s" % req2["id"]))
        msg = self.last_message(self.ADMIN_ID)
        self.assertIn("a:req:okf:%s:%s" % (req2["id"], family["id"]),
                      self.button_payloads(msg))
        self.clear_messages()
        self.handle(self.callback_update(
            self.ADMIN_ID, "a:req:okf:%s:%s" % (req2["id"], family["id"])))
        self.assertIn("в семью #%s" % family["id"],
                      self.last_message(self.ADMIN_ID)["body"]["text"])
        parent = self.api.lookup_parent("1005")
        self.assertEqual(parent["family_id"], family["id"])

    def test_children_flow(self):
        family, _parent = self.make_parent(1010, "Семья")
        self.handle(self.callback_update(1010, "p:children"))
        self.assertIn("Детей пока нет", self.last_message(1010)["body"]["text"])
        self.clear_messages()
        self.handle(self.callback_update(1010, "p:child:add"))
        self.assertIn("Введите имя", self.last_message(1010)["body"]["text"])
        self.clear_messages()
        self.handle(self.text_update(1010, "Маша"))
        self.assertIn("Маша", self.last_message(1010)["body"]["text"])
        children = self.api.list_children(family["id"])["items"]
        self.assertEqual([c["name"] for c in children], ["Маша"])
        child_id = children[0]["id"]
        self.clear_messages()
        self.handle(self.callback_update(1010, "p:children"))
        self.assertIn("p:child:v:%s" % child_id,
                      self.button_payloads(self.last_message(1010)))
        self.clear_messages()
        self.handle(self.callback_update(1010, "p:child:ren:%s" % child_id))
        self.assertIn("новое имя", self.last_message(1010)["body"]["text"])
        self.handle(self.text_update(1010, "Мария"))
        self.assertEqual(self.api.list_children(family["id"])["items"][0]["name"], "Мария")

    def test_pairing_code_device_card(self):
        family, _parent = self.make_parent(1011, "Семья")
        child = self.admin_api.request(
            "POST", "/internal/v1/families/%d/children" % family["id"],
            body={"name": "Петя"},
        )
        self.handle(self.callback_update(1011, "p:pair"))
        text = self.last_message(1011)["body"]["text"]
        match = re.search(r"(\d{8})", text)
        self.assertTrue(match, text)
        code = match.group(1)
        status, enrolled = self.http_json(
            "POST", "/v1/device/enroll", {"code": code, "device_name": "Телефон"})
        self.assertEqual(status, 201, enrolled)
        device_id = enrolled["device_id"]
        self.clear_messages()
        self.handle(self.callback_update(1011, "p:devices"))
        self.assertIn("p:dev:%s" % device_id,
                      self.button_payloads(self.last_message(1011)))
        self.clear_messages()
        self.handle(self.callback_update(1011, "p:dev:%s" % device_id))
        msg = self.last_message(1011)
        self.assertIn("Устройство: Телефон", msg["body"]["text"])
        self.assertIn("p:pol:%s" % device_id, self.button_payloads(msg))
        self.assertIn("p:dev:revokec:%s" % device_id, self.button_payloads(msg))
        self.clear_messages()
        self.handle(self.callback_update(1011, "p:dev:ren:%s" % device_id))
        self.handle(self.text_update(1011, "Планшет"))
        self.assertEqual(self.api.get_device(device_id)["name"], "Планшет")
        self.handle(self.callback_update(1011, "p:dev:child:%s" % device_id))
        self.assertIn("p:dev:setchild:%s:%s" % (device_id, child["id"]),
                      self.button_payloads(self.last_message(1011)))
        self.handle(self.callback_update(
            1011, "p:dev:setchild:%s:%s" % (device_id, child["id"])))
        self.assertEqual(self.api.get_device(device_id)["child_id"], child["id"])
        self.handle(self.callback_update(1011, "p:dev:setchild:%s:0" % device_id))
        self.assertIsNone(self.api.get_device(device_id)["child_id"])

    def test_policy_online_interval(self):
        family, _parent = self.make_parent(1012, "Семья")
        dev_id = self.enroll_device(family["id"])["device_id"]
        self.handle(self.callback_update(1012, "p:pol:%s" % dev_id))
        self.assertIn("выключен", self.last_message(1012)["body"]["text"])
        self.clear_messages()
        self.handle(self.callback_update(1012, "p:pol:online:%s" % dev_id))
        self.assertIn("включён", self.last_message(1012)["body"]["text"])
        self.assertTrue(self.api.get_policy(dev_id)["payload"]["online_access_enabled"])
        self.assertEqual(self.api.get_device(dev_id)["online_access_enabled"], 1)
        self.clear_messages()
        self.handle(self.callback_update(1012, "p:pol:interval:%s" % dev_id))
        msg = self.last_message(1012)
        self.assertIn("p:pol:setint:%s:60" % dev_id, self.button_payloads(msg))
        self.clear_messages()
        self.handle(self.callback_update(1012, "p:pol:setint:%s:60" % dev_id))
        self.assertEqual(self.api.get_device(dev_id)["sync_interval_minutes"], 60)
        self.assertEqual(self.api.get_policy(dev_id)["payload"]["sync_interval_minutes"], 60)

    def test_policy_apps_flow(self):
        family, _parent = self.make_parent(1013, "Семья")
        dev_id = self.enroll_device(family["id"])["device_id"]
        self.handle(self.callback_update(1013, "p:pol:appadd:%s" % dev_id))
        self.assertIn("пакета", self.last_message(1013)["body"]["text"])
        self.clear_messages()
        self.handle(self.text_update(1013, "com.android.camera"))
        apps = self.api.get_policy(dev_id)["payload"]["apps"]
        self.assertEqual(len(apps), 1)
        self.assertEqual(apps[0]["package_name"], "com.android.camera")
        self.assertTrue(apps[0]["approved"])
        self.assertFalse(apps[0]["internet_allowed"])
        self.assertEqual(apps[0]["time_mode"], "not_configured")
        self.clear_messages()
        self.handle(self.callback_update(1013, "p:pol:appadd:%s" % dev_id))
        self.handle(self.text_update(1013, "com.android.camera"))
        self.assertIn("уже есть", self.last_message(1013)["body"]["text"])
        self.assertEqual(len(self.api.get_policy(dev_id)["payload"]["apps"]), 1)
        self.clear_messages()
        self.handle(self.callback_update(1013, "p:pol:apps:%s" % dev_id))
        self.assertIn("p:app:%s:0" % dev_id, self.button_payloads(self.last_message(1013)))
        self.handle(self.callback_update(1013, "p:app:%s:0" % dev_id))
        self.assertIn("com.android.camera", self.last_message(1013)["body"]["text"])
        self.handle(self.callback_update(1013, "p:app:internet:%s:0" % dev_id))
        self.assertTrue(self.api.get_policy(dev_id)["payload"]["apps"][0]["internet_allowed"])
        self.handle(self.callback_update(1013, "p:app:approved:%s:0" % dev_id))
        self.assertFalse(self.api.get_policy(dev_id)["payload"]["apps"][0]["approved"])
        self.handle(self.callback_update(1013, "p:app:mode:%s:0" % dev_id))
        self.assertIn("p:app:setmode:%s:0:unlimited" % dev_id,
                      self.button_payloads(self.last_message(1013)))
        self.handle(self.callback_update(1013, "p:app:setmode:%s:0:unlimited" % dev_id))
        self.assertEqual(self.api.get_policy(dev_id)["payload"]["apps"][0]["time_mode"],
                         "unlimited")
        self.clear_messages()
        self.handle(self.callback_update(1013, "p:app:setlimited:%s:0" % dev_id))
        self.assertIn("лимит", self.last_message(1013)["body"]["text"])
        self.clear_messages()
        self.handle(self.text_update(1013, "abc"))
        self.assertIn("от 1 до 1440", self.last_message(1013)["body"]["text"])
        self.handle(self.text_update(1013, "45"))
        app = self.api.get_policy(dev_id)["payload"]["apps"][0]
        self.assertEqual(app["time_mode"], "limited")
        self.assertEqual(app["daily_minutes"], 45)
        self.handle(self.callback_update(1013, "p:app:del:%s:0" % dev_id))
        self.assertEqual(self.api.get_policy(dev_id)["payload"]["apps"], [])

    def test_time_requests_notifications_decisions(self):
        family, _parent = self.make_parent(1014, "Семья")
        device = self.enroll_device(family["id"])
        token = device["token"]
        status, synced = self.http_json("POST", "/v1/device/sync", {
            "policy_version": 1,
            "pending_requests": [{
                "client_uuid": "req-1001",
                "package_name": "com.android.camera",
                "minutes": 20,
                "message": "Хочу ещё",
            }],
        }, token=token)
        self.assertEqual(status, 200, synced)
        self.clear_messages()
        sent = self.bot.check_time_requests()
        self.assertEqual(sent, 1)
        msg = self.last_message(1014)
        self.assertIn("запрос", msg["body"]["text"].lower())
        self.assertIn("20 мин", msg["body"]["text"])
        self.assertIn("Открыть запросы", [t for t, _ in self.buttons(msg)])
        self.clear_messages()
        self.assertEqual(self.bot.check_time_requests(), 0)
        self.assertEqual(self.sent(), [])
        req = self.api.list_time_requests(
            status="pending", family_id=family["id"])["items"][0]
        req_id = req["id"]
        self.clear_messages()
        self.handle(self.callback_update(1014, "p:time"))
        self.assertIn("p:tr:v:%s" % req_id, self.button_payloads(self.last_message(1014)))
        self.clear_messages()
        self.handle(self.callback_update(1014, "p:tr:v:%s" % req_id))
        msg = self.last_message(1014)
        self.assertIn("Запрос времени #%s" % req_id, msg["body"]["text"])
        self.assertIn("p:tr:ok:%s:20" % req_id, self.button_payloads(msg))
        self.assertIn("p:tr:rej:%s" % req_id, self.button_payloads(msg))
        self.clear_messages()
        self.handle(self.callback_update(1014, "p:tr:ok:%s:20" % req_id))
        self.assertIn("одобрен", self.last_message(1014)["body"]["text"])
        decided = self.api.list_time_requests(
            status="approved", family_id=family["id"])["items"][0]
        self.assertEqual(decided["granted_minutes"], 20)
        status, synced = self.http_json("POST", "/v1/device/sync", {
            "pending_requests": [{
                "client_uuid": "req-1001",
                "package_name": "com.android.camera",
                "minutes": 20,
            }],
        }, token=token)
        self.assertEqual(synced["decisions"][0]["status"], "approved")
        self.http_json("POST", "/v1/device/sync", {
            "pending_requests": [{
                "client_uuid": "req-1002",
                "package_name": "org.example.game",
                "minutes": 30,
            }],
        }, token=token)
        req2 = [r for r in self.api.list_time_requests(
            status="pending", family_id=family["id"])["items"]
            if r["client_uuid"] == "req-1002"][0]
        self.clear_messages()
        self.handle(self.callback_update(1014, "p:tr:rej:%s" % req2["id"]))
        self.assertIn("отклонён", self.last_message(1014)["body"]["text"])
        self.assertEqual(
            self.api.list_time_requests(status="rejected", family_id=family["id"])["items"][0]["id"],
            req2["id"],
        )

    def test_time_request_tenant_isolation(self):
        fam_a, _parent = self.make_parent(1015, "A")
        fam_b, _parent = self.make_parent(1016, "B")
        dev_b = self.enroll_device(fam_b["id"])
        self.http_json("POST", "/v1/device/sync", {
            "pending_requests": [{
                "client_uuid": "req-b-01",
                "package_name": "p",
                "minutes": 5,
            }],
        }, token=dev_b["token"])
        req_b = self.api.list_time_requests(
            status="pending", family_id=fam_b["id"])["items"][0]
        self.clear_messages()
        self.handle(self.callback_update(1015, "p:tr:ok:%s:10" % req_b["id"]))
        self.assertIn("не найден", self.last_message(1015)["body"]["text"])
        still = self.api.list_time_requests(status="pending", family_id=fam_b["id"])["items"]
        self.assertEqual(len(still), 1)
        self.clear_messages()
        self.handle(self.callback_update(1015, "p:dev:%s" % dev_b["device_id"]))
        self.assertIn("не найдено", self.last_message(1015)["body"]["text"])
        self.clear_messages()
        self.handle(self.callback_update(1015, "p:pol:online:%s" % dev_b["device_id"]))
        self.assertIn("не найдено", self.last_message(1015)["body"]["text"])
        self.assertFalse(
            self.api.get_policy(dev_b["device_id"])["payload"]["online_access_enabled"])

    def test_notifications_toggle(self):
        family, _parent = self.make_parent(1017, "Семья")
        device = self.enroll_device(family["id"])
        self.handle(self.callback_update(1017, "p:notify"))
        self.assertIn("выключены", self.last_message(1017)["body"]["text"])
        self.http_json("POST", "/v1/device/sync", {
            "pending_requests": [{
                "client_uuid": "req-2001",
                "package_name": "p",
                "minutes": 10,
            }],
        }, token=device["token"])
        self.clear_messages()
        self.assertEqual(self.bot.check_time_requests(), 0)
        self.assertEqual(self.sent(), [])
        self.handle(self.callback_update(1017, "p:notify"))
        self.assertIn("включены", self.last_message(1017)["body"]["text"])
        self.state.conn.execute("DELETE FROM notified_time_requests")
        self.state.conn.commit()
        self.clear_messages()
        self.assertEqual(self.bot.check_time_requests(), 1)
        self.assertIn("запрос", self.last_message(1017)["body"]["text"].lower())

    def test_revoke_device(self):
        family, _parent = self.make_parent(1018, "Семья")
        device = self.enroll_device(family["id"])
        dev_id = device["device_id"]
        self.handle(self.callback_update(1018, "p:dev:revokec:%s" % dev_id))
        msg = self.last_message(1018)
        self.assertIn("Отозвать устройство", msg["body"]["text"])
        self.assertIn("p:dev:revoke:%s" % dev_id, self.button_payloads(msg))
        self.clear_messages()
        self.handle(self.callback_update(1018, "p:dev:revoke:%s" % dev_id))
        self.assertIn("отозвано", self.last_message(1018)["body"]["text"])
        self.assertIsNotNone(self.api.get_device(dev_id)["revoked_at"])
        status, _ = self.http_json("POST", "/v1/device/sync", {}, token=device["token"])
        self.assertEqual(status, 401)

    def test_start_help_and_dedupe(self):
        self.make_parent(1019, "Семья")
        self.handle(self.start_update(1019))
        self.assertIn("Кабинет родителя", self.last_message(1019)["body"]["text"])
        self.clear_messages()
        self.handle(self.text_update(1019, "/help"))
        self.assertIn("Команды", self.last_message(1019)["body"]["text"])
        self.clear_messages()
        upd = self.text_update(1019, "Привет", mid="dup-mid-1")
        self.handle(upd)
        self.handle(upd)
        self.assertEqual(len(self.sent()), 1)
        self.clear_messages()
        self.handle(self.start_update(self.ADMIN_ID))
        self.assertIn("Меню администратора",
                      self.last_message(self.ADMIN_ID)["body"]["text"])
        self.clear_messages()
        self.handle(self.text_update(self.ADMIN_ID, "/id"))
        self.assertIn(str(self.ADMIN_ID), self.last_message(self.ADMIN_ID)["body"]["text"])

    def test_admin_families_and_unknown_callback(self):
        self.make_parent(1020, "Семьи Тест")
        self.handle(self.callback_update(self.ADMIN_ID, "a:families"))
        self.assertIn("Семьи Тест", self.last_message(self.ADMIN_ID)["body"]["text"])
        self.clear_messages()
        self.handle(self.callback_update(1021, "p:menu"))
        self.assertIn("Заявка отправлена",
                      self.last_message(1021)["body"]["text"])
        answers = list(self.fake.state.answers)
        self.assertTrue(answers)


if __name__ == "__main__":
    unittest.main()
