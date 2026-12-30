"""KidsHome MAX bot logic: access requests, parent cabinet, admin approval, notifications."""

import json
import logging
import time
from collections import OrderedDict
from datetime import datetime, timedelta, timezone

from .kids_api_client import KidsApiError

MSK = timezone(timedelta(hours=3))
SYNC_INTERVALS = (15, 30, 60, 120, 240)
TIME_MODE_LABELS = {
    "not_configured": "не настроено",
    "unlimited": "без ограничения",
    "limited": "лимит",
}
PARENT_HELP = (
    "Команды: /menu — главное меню, /help — помощь.\n"
    "В меню можно управлять детьми, устройствами, политикой приложений, "
    "запросами времени и уведомлениями."
)
ADMIN_HELP = (
    "Меню администратора: заявки на доступ (одобрить/отклонить), список семей.\n"
    "Команды: /menu — меню, /help — помощь, /id — ваш MAX user_id."
)


def fmt_ts(value):
    if not value:
        return "—"
    try:
        dt = datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
    except (TypeError, ValueError):
        return str(value)
    return dt.astimezone(MSK).strftime("%d.%m.%Y %H:%M")


def now_iso():
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


class KidsBot:
    def __init__(self, max_client, api, state, admin_ids=(), logger=None):
        self.max = max_client
        self.api = api
        self.state = state
        self.admin_ids = {int(x) for x in admin_ids}
        self.log = logger or logging.getLogger("kids_bot")
        self._seen_mids = OrderedDict()

    # ---- plumbing ----

    @staticmethod
    def _buttons(rows):
        result = []
        for row in rows or []:
            buttons = []
            for label, payload in row:
                buttons.append({
                    "type": "callback",
                    "text": str(label)[:60],
                    "payload": str(payload),
                })
            if buttons:
                result.append(buttons)
        return result

    def send(self, user_id, text, rows=None, notify=True):
        try:
            self.max.send_message(
                user_id=int(user_id),
                text=text[:3900],
                buttons=self._buttons(rows) if rows else None,
                notify=notify,
            )
        except Exception:
            self.log.exception("send_message failed for %s", user_id)

    def answer(self, callback_id, text=""):
        if not callback_id:
            return
        try:
            self.max.answer_callback(callback_id, text)
        except Exception:
            self.log.exception("answer_callback failed")

    def _remember_mid(self, mid):
        if not mid:
            return False
        if mid in self._seen_mids:
            return True
        self._seen_mids[mid] = True
        if len(self._seen_mids) > 500:
            self._seen_mids.popitem(last=False)
        return False

    @staticmethod
    def _to_int(value, default=None):
        try:
            return int(value)
        except (TypeError, ValueError):
            return default

    def _is_admin(self, user_id):
        return int(user_id) in self.admin_ids

    def _lookup_parent(self, user_id):
        try:
            return self.api.lookup_parent(str(user_id))
        except KidsApiError:
            self.log.exception("lookup_parent failed for %s", user_id)
            return None

    # ---- awaiting input ----

    def _awaiting_key(self, user_id):
        return "awaiting:%s" % user_id

    def _get_awaiting(self, user_id):
        raw = self.state.get_setting(self._awaiting_key(user_id))
        if not raw:
            return None
        try:
            return json.loads(raw)
        except ValueError:
            return None

    def _set_awaiting(self, user_id, action, data=None):
        self.state.set_setting(
            self._awaiting_key(user_id),
            json.dumps({"action": action, "data": data or {}}, ensure_ascii=False),
        )

    def _clear_awaiting(self, user_id):
        self.state.set_setting(self._awaiting_key(user_id), None)

    def _notify_enabled(self, user_id):
        return self.state.get_setting("notify_off:%s" % user_id) != "1"

    # ---- update dispatch ----

    def handle_update(self, upd):
        if not isinstance(upd, dict):
            return
        kind = upd.get("update_type")
        if kind == "message_created":
            self.on_message(upd)
        elif kind == "bot_started":
            self.on_bot_started(upd)
        elif kind == "message_callback":
            self.on_callback(upd)
        elif kind == "dialog_cleared":
            user = upd.get("user") or {}
            uid = user.get("user_id")
            if uid is None:
                uid = upd.get("chat_id")
            if uid is not None:
                self._clear_awaiting(int(uid))

    def on_message(self, upd):
        msg = upd.get("message") or {}
        body = msg.get("body") or {}
        if self._remember_mid(body.get("mid")):
            return
        sender = msg.get("sender") or {}
        if sender.get("is_bot"):
            return
        user_id = sender.get("user_id")
        if user_id is None:
            return
        user_id = int(user_id)
        recipient = msg.get("recipient") or {}
        if (recipient.get("chat_type") or "dialog") != "dialog":
            return
        text = (body.get("text") or "").strip()
        parts = []
        for key in ("name", "first_name", "last_name"):
            value = sender.get(key)
            if isinstance(value, str) and value.strip() and value.strip() not in parts:
                parts.append(value.strip())
        display_name = " ".join(parts)[:120]
        self.log.info("incoming user=%s text=%r", user_id, text[:80])
        self._route_text(user_id, text, display_name)

    def _route_text(self, user_id, text, display_name=""):
        low = text.strip().lower()
        if low in ("start", "начать", "/start"):
            text = "/start"
        elif low in ("menu", "меню", "/menu"):
            text = "/menu"
        elif low in ("help", "помощь", "/help"):
            text = "/help"
        if self._is_admin(user_id):
            if text in ("/start", "/menu"):
                self.send_admin_menu(user_id)
            elif text == "/help":
                self.send(user_id, ADMIN_HELP, [[("Меню", "a:menu")]])
            elif text == "/id":
                self.send(user_id, "Ваш MAX user_id: %s" % user_id)
            elif text.startswith("/"):
                self.send(user_id, "Неизвестная команда. Напишите /menu.",
                          [[("Меню", "a:menu")]])
            else:
                self.send_admin_menu(user_id)
            return
        parent = self._lookup_parent(user_id)
        if parent is None:
            self._handle_unknown(user_id, display_name)
            return
        awaiting = self._get_awaiting(user_id)
        if awaiting and not text.startswith("/"):
            self._process_awaiting(user_id, parent, awaiting, text)
            return
        if text.startswith("/"):
            self._clear_awaiting(user_id)
        if text in ("/start", "/menu"):
            self.send_parent_menu(user_id, parent)
        elif text == "/help":
            self.send(user_id, PARENT_HELP, [[("Меню", "p:menu")]])
        elif text.startswith("/"):
            self.send(user_id, "Неизвестная команда. Напишите /menu или /help.",
                      [[("Меню", "p:menu")]])
        else:
            self.send_parent_menu(user_id, parent)

    def on_bot_started(self, upd):
        user = upd.get("user") or {}
        user_id = user.get("user_id")
        if user_id is None:
            user_id = upd.get("chat_id")
        if user_id is None:
            return
        user_id = int(user_id)
        name = (user.get("name") or user.get("first_name") or "")[:120]
        if self._is_admin(user_id):
            self.send_admin_menu(user_id)
            return
        parent = self._lookup_parent(user_id)
        if parent is None:
            self._handle_unknown(user_id, name)
            return
        self.send_parent_menu(user_id, parent)

    def on_callback(self, upd):
        cb = upd.get("callback") or {}
        payload = str(cb.get("payload") or "")
        cb_id = cb.get("callback_id")
        user = cb.get("user") or {}
        user_id = user.get("user_id")
        if user_id is None:
            msg = upd.get("message") or {}
            user_id = (msg.get("sender") or {}).get("user_id")
        if user_id is None:
            return
        user_id = int(user_id)
        try:
            if self._is_admin(user_id):
                if payload.startswith("a:"):
                    self._clear_awaiting(user_id)
                    self._handle_admin_callback(user_id, payload.split(":"))
                else:
                    self.send_admin_menu(user_id)
                return
            parent = self._lookup_parent(user_id)
            if parent is None:
                self._handle_unknown(user_id)
                return
            if not payload.startswith("p:"):
                self.send_parent_menu(user_id, parent)
                return
            self._clear_awaiting(user_id)
            self._handle_parent_callback(user_id, parent, payload.split(":"))
        except KidsApiError as exc:
            self.log.warning("callback %s failed: %s", payload, exc)
            self.send(user_id, "Не удалось выполнить действие: %s" % (exc.message or exc.code))
        except Exception:
            self.log.exception("callback %s failed", payload)
            self.send(user_id, "Произошла ошибка. Попробуйте ещё раз.")
        finally:
            if cb_id:
                self.answer(cb_id)

    # ---- unknown users ----

    def _handle_unknown(self, user_id, display_name=""):
        try:
            pending = self.api.list_parent_requests(
                status="pending", max_user_id=str(user_id)
            )
        except KidsApiError:
            self.log.exception("lookup pending requests failed")
            self.send(user_id, "Сервис временно недоступен. Попробуйте позже.")
            return
        if pending.get("items"):
            self.send(user_id, "Ваша заявка уже ожидает решения администратора.")
            return
        try:
            self.api.create_parent_request(str(user_id), display_name or "")
        except KidsApiError:
            self.log.exception("create parent request failed")
            self.send(user_id, "Не удалось отправить заявку. Попробуйте позже.")
            return
        self.send(user_id, "Заявка отправлена администратору. Ожидайте решения.")

    # ---- parent menu ----

    def send_parent_menu(self, user_id, parent):
        family_id = parent["family_id"]
        family_name = parent.get("family_name") or ("Семья %s" % family_id)
        pending_count = 0
        try:
            items = self.api.list_time_requests(
                status="pending", family_id=family_id
            ).get("items", [])
            pending_count = len(items)
        except KidsApiError:
            self.log.exception("pending time count failed")
        time_label = "Запросы времени"
        if pending_count:
            time_label += " (%d)" % pending_count
        notify_label = "Уведомления: %s" % (
            "вкл" if self._notify_enabled(user_id) else "выкл"
        )
        rows = [
            [("Дети", "p:children"), ("Устройства", "p:devices")],
            [(time_label, "p:time")],
            [("Привязать устройство (код)", "p:pair")],
            [(notify_label, "p:notify")],
            [("Помощь", "p:help")],
        ]
        self.send(user_id, "Кабинет родителя: %s.\nВыберите раздел:" % family_name, rows)

    # ---- children ----

    def _find_child(self, family_id, child_id):
        for item in self.api.list_children(family_id).get("items", []):
            if int(item["id"]) == int(child_id):
                return item
        return None

    def _show_children(self, user_id, family_id):
        items = self.api.list_children(family_id).get("items", [])
        rows = []
        for child in items[:12]:
            label = "%s (#%s)" % (child["name"], child["id"])
            rows.append([(label[:60], "p:child:v:%s" % child["id"])])
        rows.append([("Добавить ребёнка", "p:child:add")])
        rows.append([("Назад", "p:menu")])
        text = "Дети:" if items else "Детей пока нет. Добавьте ребёнка."
        self.send(user_id, text, rows)

    def _handle_child_action(self, user_id, family_id, parts):
        sub = parts[0] if parts else ""
        if sub == "add":
            self._set_awaiting(user_id, "child_add")
            self.send(user_id, "Введите имя ребёнка одним сообщением.",
                      [[("Отмена", "p:children")]])
            return
        child_id = self._to_int(parts[1] if len(parts) > 1 else None)
        if child_id is None:
            self._show_children(user_id, family_id)
            return
        child = self._find_child(family_id, child_id)
        if child is None:
            self.send(user_id, "Ребёнок не найден.", [[("К детям", "p:children")]])
            return
        if sub == "v":
            text = "Ребёнок: %s (#%s)\nДобавлен: %s" % (
                child["name"], child["id"], fmt_ts(child.get("created_at"))
            )
            self.send(user_id, text, [[("Переименовать", "p:child:ren:%s" % child["id"])],
                                      [("Назад", "p:children")]])
        elif sub == "ren":
            self._set_awaiting(user_id, "child_rename", {"child_id": child_id})
            self.send(user_id, "Введите новое имя ребёнка.",
                      [[("Отмена", "p:children")]])

    # ---- devices ----

    def _get_family_device(self, family_id, device_id):
        if device_id is None:
            return None
        try:
            device = self.api.get_device(device_id)
        except KidsApiError as exc:
            if exc.status == 404:
                return None
            raise
        if int(device.get("family_id") or 0) != int(family_id):
            return None
        return device

    def _show_devices(self, user_id, family_id):
        items = self.api.list_devices(family_id).get("items", [])
        rows = []
        for dev in items[:12]:
            label = dev.get("name") or ("Устройство #%s" % dev["id"])
            if dev.get("revoked_at"):
                label += " (отозвано)"
            rows.append([(label[:60], "p:dev:%s" % dev["id"])])
        rows.append([("Привязать устройство (код)", "p:pair")])
        rows.append([("Назад", "p:menu")])
        if items:
            text = "Устройства (%d):" % len(items)
        else:
            text = "Устройств пока нет. Нажмите «Привязать устройство», чтобы получить код."
        self.send(user_id, text, rows)

    def _device_card_text(self, device, children_by_id):
        child_name = "—"
        cid = device.get("child_id")
        if cid is not None and int(cid) in children_by_id:
            child_name = children_by_id[int(cid)]
        status = "отозвано " + fmt_ts(device.get("revoked_at")) if device.get("revoked_at") else "активно"
        lines = [
            "Устройство: %s (#%s)" % (device.get("name") or "—", device["id"]),
            "Ребёнок: %s" % child_name,
            "Статус: %s" % status,
            "Последняя синхронизация: %s" % fmt_ts(device.get("last_sync_at")),
            "Версия политики: %s; интервал: %s мин" % (
                device.get("policy_version"), device.get("sync_interval_minutes")),
            "Онлайн-доступ: %s" % ("включён" if device.get("online_access_enabled") else "выключен"),
            "VPN: %s; Device Owner: %s" % (
                device.get("vpn_state") or "—", device.get("do_state") or "—"),
            "Версия приложения: %s" % (device.get("app_version") or "—"),
        ]
        return "\n".join(lines)

    def _send_device_card(self, user_id, family_id, device):
        children = {
            int(c["id"]): c["name"]
            for c in self.api.list_children(family_id).get("items", [])
        }
        dev_id = device["id"]
        online_label = ("Онлайн-доступ: выключить" if device.get("online_access_enabled")
                        else "Онлайн-доступ: включить")
        rows = [
            [("Политика", "p:pol:%s" % dev_id), ("Интервал", "p:pol:interval:%s" % dev_id)],
            [(online_label, "p:pol:online:%s" % dev_id)],
            [("Переименовать", "p:dev:ren:%s" % dev_id), ("Ребёнок", "p:dev:child:%s" % dev_id)],
        ]
        if not device.get("revoked_at"):
            rows.append([("Отозвать устройство", "p:dev:revokec:%s" % dev_id)])
        rows.append([("Назад", "p:devices"), ("Меню", "p:menu")])
        self.send(user_id, self._device_card_text(device, children), rows)

    def _handle_device_action(self, user_id, family_id, parts):
        if parts and parts[0].isdigit():
            parts = ["v"] + parts
        sub = parts[0] if parts else ""
        device_id = self._to_int(parts[1] if len(parts) > 1 else None)
        if device_id is None:
            self._show_devices(user_id, family_id)
            return
        device = self._get_family_device(family_id, device_id)
        if device is None:
            self.send(user_id, "Устройство не найдено.", [[("К устройствам", "p:devices")]])
            return
        if sub == "v":
            self._send_device_card(user_id, family_id, device)
        elif sub == "ren":
            self._set_awaiting(user_id, "dev_rename", {"device_id": device_id})
            self.send(user_id, "Введите новое имя устройства.",
                      [[("Отмена", "p:dev:%s" % device_id)]])
        elif sub == "child":
            items = self.api.list_children(family_id).get("items", [])
            rows = [[(c["name"][:50], "p:dev:setchild:%s:%s" % (device_id, c["id"]))]
                    for c in items[:12]]
            rows.append([("Без ребёнка", "p:dev:setchild:%s:0" % device_id)])
            rows.append([("Назад", "p:dev:%s" % device_id)])
            self.send(user_id, "Выберите ребёнка для устройства «%s»:" % (
                device.get("name") or ("#" + str(device_id))), rows)
        elif sub == "setchild":
            child_id = self._to_int(parts[2] if len(parts) > 2 else None, 0) or 0
            if child_id and self._find_child(family_id, child_id) is None:
                self.send(user_id, "Ребёнок не найден.", [[("Назад", "p:dev:%s" % device_id)]])
                return
            updated = self.api.patch_device(device_id, {"child_id": child_id or None})
            self._send_device_card(user_id, family_id, updated)
        elif sub == "revokec":
            name = device.get("name") or ("Устройство #%s" % device_id)
            self.send(user_id, "Отозвать устройство «%s»? Его токен перестанет работать, "
                      "синхронизация остановится." % name,
                      [[("Да, отозвать", "p:dev:revoke:%s" % device_id)],
                       [("Отмена", "p:dev:%s" % device_id)]])
        elif sub == "revoke":
            self.api.revoke_device(device_id)
            self.send(user_id, "Устройство отозвано.",
                      [[("К устройствам", "p:devices"), ("Меню", "p:menu")]])

    def _create_pairing_code(self, user_id, family_id, child_id=None, device_name=""):
        code = self.api.create_pairing_code(family_id, child_id=child_id,
                                            device_name=device_name)
        text = ("Код привязки: %s\nДействует %s мин, одноразовый.\n"
                "Введите его в KidsHome в PIN-разделе (синхронизация), чтобы привязать "
                "устройство к семье." % (code["code"], code.get("ttl_minutes", 10)))
        self.send(user_id, text, [[("Понятно", "p:menu")]])

    # ---- policy ----

    def _get_policy(self, device_id):
        data = self.api.get_policy(device_id)
        return data.get("version") or 0, (data.get("payload") or {})

    def _policy_text(self, device, payload):
        apps = payload.get("apps") or []
        return "\n".join([
            "Политика устройства «%s» (#%s):" % (device.get("name") or "—", device["id"]),
            "Онлайн-доступ: %s" % ("включён" if payload.get("online_access_enabled") else "выключен"),
            "Интервал синхронизации: %s мин" % payload.get("sync_interval_minutes"),
            "Приложений: %d" % len(apps),
        ])

    def _send_policy(self, user_id, family_id, device):
        _version, payload = self._get_policy(device["id"])
        online_label = ("Онлайн-доступ: выключить" if payload.get("online_access_enabled")
                        else "Онлайн-доступ: включить")
        rows = [
            [(online_label, "p:pol:online:%s" % device["id"])],
            [("Интервал", "p:pol:interval:%s" % device["id"]),
             ("Приложения", "p:pol:apps:%s" % device["id"])],
            [("Добавить приложение", "p:pol:appadd:%s" % device["id"])],
            [("Назад к устройству", "p:dev:%s" % device["id"]), ("Меню", "p:menu")],
        ]
        self.send(user_id, self._policy_text(device, payload), rows)

    def _handle_policy_action(self, user_id, family_id, parts):
        if not parts:
            parent = self._lookup_parent(user_id)
            if parent:
                self.send_parent_menu(user_id, parent)
            return
        if parts[0].isdigit():
            device = self._get_family_device(family_id, int(parts[0]))
            if device is None:
                self.send(user_id, "Устройство не найдено.", [[("К устройствам", "p:devices")]])
                return
            self._send_policy(user_id, family_id, device)
            return
        sub = parts[0]
        device_id = self._to_int(parts[1] if len(parts) > 1 else None)
        device = self._get_family_device(family_id, device_id)
        if device is None:
            self.send(user_id, "Устройство не найдено.", [[("К устройствам", "p:devices")]])
            return
        if sub == "online":
            _version, payload = self._get_policy(device_id)
            payload["online_access_enabled"] = not bool(payload.get("online_access_enabled"))
            self.api.put_policy(device_id, payload)
            self._send_policy(user_id, family_id, device)
        elif sub == "interval":
            current = device.get("sync_interval_minutes")
            rows = []
            for minutes in SYNC_INTERVALS:
                label = "%d мин%s" % (minutes, " (текущий)" if minutes == current else "")
                rows.append([(label, "p:pol:setint:%s:%s" % (device_id, minutes))])
            rows.append([("Назад", "p:pol:%s" % device_id)])
            self.send(user_id, "Интервал синхронизации:", rows)
        elif sub == "setint":
            minutes = self._to_int(parts[2] if len(parts) > 2 else None)
            if minutes not in SYNC_INTERVALS:
                self.send(user_id, "Недопустимый интервал.", [[("Назад", "p:pol:%s" % device_id)]])
                return
            updated = self.api.patch_device(device_id, {"sync_interval_minutes": minutes})
            self._send_policy(user_id, family_id, updated)
        elif sub == "apps":
            self._show_apps(user_id, family_id, device)
        elif sub == "appadd":
            self._set_awaiting(user_id, "app_add", {"device_id": device_id})
            self.send(user_id, "Введите имя пакета приложения (например, com.android.camera) "
                      "или «пакет/активность».",
                      [[("Отмена", "p:pol:apps:%s" % device_id)]])

    def _show_apps(self, user_id, family_id, device):
        _version, payload = self._get_policy(device["id"])
        apps = payload.get("apps") or []
        rows = []
        for idx, app in enumerate(apps[:20]):
            label = "%d. %s — %s, интернет %s" % (
                idx + 1,
                app.get("package_name", "?"),
                TIME_MODE_LABELS.get(app.get("time_mode"), app.get("time_mode") or "?"),
                "да" if app.get("internet_allowed") else "нет",
            )
            rows.append([(label[:60], "p:app:%s:%d" % (device["id"], idx))])
        rows.append([("Добавить приложение", "p:pol:appadd:%s" % device["id"])])
        rows.append([("Назад", "p:pol:%s" % device["id"]), ("Меню", "p:menu")])
        text = ("Приложения в политике (%d):" % len(apps) if apps
                else "Приложений в политике пока нет.")
        self.send(user_id, text, rows)

    def _send_app_card(self, user_id, family_id, device_id, idx):
        _version, payload = self._get_policy(device_id)
        apps = payload.get("apps") or []
        if idx is None or idx < 0 or idx >= len(apps):
            self.send(user_id, "Приложение не найдено.",
                      [[("К приложениям", "p:pol:apps:%s" % device_id)]])
            return
        app = apps[idx]
        lines = [
            "Приложение: %s" % app.get("package_name"),
            "Активность: %s" % (app.get("activity_name") or "—"),
            "Разрешено: %s" % ("да" if app.get("approved") else "нет"),
            "Интернет: %s" % ("разрешён" if app.get("internet_allowed") else "запрещён"),
            "Режим времени: %s" % TIME_MODE_LABELS.get(app.get("time_mode"),
                                                       app.get("time_mode") or "—"),
            "Дневной лимит: %s мин" % app.get("daily_minutes", 0),
        ]
        rows = [
            [("Разрешено: переключить", "p:app:approved:%s:%d" % (device_id, idx)),
             ("Интернет: переключить", "p:app:internet:%s:%d" % (device_id, idx))],
            [("Режим времени", "p:app:mode:%s:%d" % (device_id, idx))],
            [("Удалить приложение", "p:app:del:%s:%d" % (device_id, idx))],
            [("Назад к приложениям", "p:pol:apps:%s" % device_id), ("Меню", "p:menu")],
        ]
        self.send(user_id, "\n".join(lines), rows)

    def _handle_app_action(self, user_id, family_id, parts):
        if not parts:
            parent = self._lookup_parent(user_id)
            if parent:
                self.send_parent_menu(user_id, parent)
            return
        if parts[0].isdigit():
            device_id = self._to_int(parts[0])
            idx = self._to_int(parts[1] if len(parts) > 1 else None)
            self._send_app_card(user_id, family_id, device_id, idx)
            return
        sub = parts[0]
        device_id = self._to_int(parts[1] if len(parts) > 1 else None)
        idx = self._to_int(parts[2] if len(parts) > 2 else None)
        device = self._get_family_device(family_id, device_id)
        if device is None:
            self.send(user_id, "Устройство не найдено.", [[("К устройствам", "p:devices")]])
            return
        _version, payload = self._get_policy(device_id)
        apps = payload.get("apps") or []
        if idx is None or idx < 0 or idx >= len(apps):
            self.send(user_id, "Приложение не найдено (список изменился).",
                      [[("К приложениям", "p:pol:apps:%s" % device_id)]])
            return
        app = apps[idx]
        if sub == "approved":
            app["approved"] = not bool(app.get("approved"))
            self.api.put_policy(device_id, payload)
            self._send_app_card(user_id, family_id, device_id, idx)
        elif sub == "internet":
            app["internet_allowed"] = not bool(app.get("internet_allowed"))
            self.api.put_policy(device_id, payload)
            self._send_app_card(user_id, family_id, device_id, idx)
        elif sub == "mode":
            rows = [
                [("Не настроено (not_configured)",
                  "p:app:setmode:%s:%d:not_configured" % (device_id, idx))],
                [("Без ограничения (unlimited)",
                  "p:app:setmode:%s:%d:unlimited" % (device_id, idx))],
                [("Дневной лимит (limited)…", "p:app:setlimited:%s:%d" % (device_id, idx))],
                [("Назад", "p:app:%s:%d" % (device_id, idx))],
            ]
            self.send(user_id, "Режим времени для %s:" % app.get("package_name"), rows)
        elif sub == "setmode":
            mode = parts[3] if len(parts) > 3 else ""
            if mode not in ("not_configured", "unlimited"):
                self.send(user_id, "Недопустимый режим.",
                          [[("Назад", "p:app:%s:%d" % (device_id, idx))]])
                return
            app["time_mode"] = mode
            if mode != "limited":
                app["daily_minutes"] = 0
            self.api.put_policy(device_id, payload)
            self._send_app_card(user_id, family_id, device_id, idx)
        elif sub == "setlimited":
            self._set_awaiting(user_id, "app_limited", {"device_id": device_id, "idx": idx})
            self.send(user_id, "Введите дневной лимит в минутах (1–1440).",
                      [[("Отмена", "p:app:%s:%d" % (device_id, idx))]])
        elif sub == "del":
            apps.pop(idx)
            payload["apps"] = apps
            self.api.put_policy(device_id, payload)
            self._show_apps(user_id, family_id, device)
        else:
            self._send_app_card(user_id, family_id, device_id, idx)

    # ---- time requests ----

    def _show_time_requests(self, user_id, family_id):
        items = self.api.list_time_requests(
            status="pending", family_id=family_id
        ).get("items", [])
        rows = []
        for item in items[:10]:
            label = "#%s %s — %s мин" % (
                item["id"], item.get("package_name") or "?", item.get("minutes"))
            rows.append([(label[:60], "p:tr:v:%s" % item["id"])])
        rows.append([("Обновить", "p:time"), ("Меню", "p:menu")])
        text = ("Запросы времени (ожидают решения): %d" % len(items) if items
                else "Нет новых запросов времени.")
        self.send(user_id, text, rows)

    def _find_pending_time(self, family_id, request_id):
        if request_id is None:
            return None
        items = self.api.list_time_requests(
            status="pending", family_id=family_id
        ).get("items", [])
        for item in items:
            if int(item["id"]) == int(request_id):
                return item
        return None

    def _handle_time_action(self, user_id, family_id, parts):
        sub = parts[0] if parts else ""
        if sub == "v":
            req_id = self._to_int(parts[1] if len(parts) > 1 else None)
            item = self._find_pending_time(family_id, req_id)
            if item is None:
                self.send(user_id, "Запрос не найден или уже обработан.",
                          [[("К запросам", "p:time")]])
                return
            dev_name = "—"
            try:
                dev = self.api.get_device(item.get("device_id"))
                if int(dev.get("family_id") or 0) == int(family_id):
                    dev_name = dev.get("name") or ("Устройство #%s" % dev.get("id"))
            except KidsApiError:
                pass
            lines = [
                "Запрос времени #%s" % item["id"],
                "Устройство: %s" % dev_name,
                "Приложение: %s" % (item.get("package_name") or "—"),
                "Запрошено: %s мин" % item.get("minutes"),
                "Создан: %s" % fmt_ts(item.get("created_at")),
            ]
            if item.get("message"):
                lines.append("Сообщение: %s" % item["message"])
            req_minutes = int(item.get("minutes") or 0)
            rows = [
                [("Одобрить %d мин" % req_minutes,
                  "p:tr:ok:%s:%s" % (item["id"], req_minutes)),
                 ("+15 мин", "p:tr:ok:%s:15" % item["id"])],
                [("+30 мин", "p:tr:ok:%s:30" % item["id"]),
                 ("+60 мин", "p:tr:ok:%s:60" % item["id"])],
                [("Отклонить", "p:tr:rej:%s" % item["id"])],
                [("Назад", "p:time"), ("Меню", "p:menu")],
            ]
            self.send(user_id, "\n".join(lines), rows)
        elif sub == "ok":
            req_id = self._to_int(parts[1] if len(parts) > 1 else None)
            minutes = self._to_int(parts[2] if len(parts) > 2 else None)
            if req_id is None or minutes is None or minutes < 0 or minutes > 1440:
                self.send(user_id, "Некорректные данные запроса.", [[("К запросам", "p:time")]])
                return
            item = self._find_pending_time(family_id, req_id)
            if item is None:
                self.send(user_id, "Запрос не найден или уже обработан.",
                          [[("К запросам", "p:time")]])
                return
            decided = self.api.decide_time_request(req_id, "approved",
                                                   granted_minutes=minutes)
            self.send(user_id, "Запрос #%s одобрен: %s мин." % (
                req_id, decided.get("granted_minutes")),
                [[("К запросам", "p:time"), ("Меню", "p:menu")]])
        elif sub == "rej":
            req_id = self._to_int(parts[1] if len(parts) > 1 else None)
            item = self._find_pending_time(family_id, req_id)
            if item is None:
                self.send(user_id, "Запрос не найден или уже обработан.",
                          [[("К запросам", "p:time")]])
                return
            self.api.decide_time_request(req_id, "rejected")
            self.send(user_id, "Запрос #%s отклонён." % req_id,
                      [[("К запросам", "p:time"), ("Меню", "p:menu")]])
        else:
            self._show_time_requests(user_id, family_id)

    def _toggle_notifications(self, user_id):
        enabled = self._notify_enabled(user_id)
        self.state.set_setting("notify_off:%s" % user_id, "1" if enabled else None)
        self.send(user_id, "Уведомления о новых запросах времени: %s." % (
            "выключены" if enabled else "включены"), [[("Меню", "p:menu")]])

    # ---- awaiting text input ----

    def _process_awaiting(self, user_id, parent, awaiting, text):
        action = awaiting.get("action")
        data = awaiting.get("data") or {}
        family_id = parent["family_id"]
        value = text.strip()
        if action == "child_add":
            name = value[:120]
            if not name:
                self.send(user_id, "Имя не может быть пустым. Введите имя ребёнка.")
                return
            child = self.api.create_child(family_id, name)
            self._clear_awaiting(user_id)
            self.send(user_id, "Ребёнок «%s» добавлен (id %s)." % (child["name"], child["id"]),
                      [[("К детям", "p:children"), ("Меню", "p:menu")]])
        elif action == "child_rename":
            child_id = data.get("child_id")
            child = self._find_child(family_id, child_id) if child_id is not None else None
            if child is None:
                self._clear_awaiting(user_id)
                self.send(user_id, "Ребёнок не найден.", [[("К детям", "p:children")]])
                return
            name = value[:120]
            if not name:
                self.send(user_id, "Имя не может быть пустым. Введите новое имя ребёнка.")
                return
            self.api.patch_child(child_id, name)
            self._clear_awaiting(user_id)
            self.send(user_id, "Имя ребёнка изменено на «%s»." % name,
                      [[("К детям", "p:children"), ("Меню", "p:menu")]])
        elif action == "dev_rename":
            device_id = data.get("device_id")
            device = self._get_family_device(family_id, device_id)
            if device is None:
                self._clear_awaiting(user_id)
                self.send(user_id, "Устройство не найдено.", [[("К устройствам", "p:devices")]])
                return
            name = value[:120]
            if not name:
                self.send(user_id, "Имя не может быть пустым. Введите новое имя устройства.")
                return
            self.api.patch_device(device_id, {"name": name})
            self._clear_awaiting(user_id)
            self._send_device_card(user_id, family_id,
                                   self._get_family_device(family_id, device_id))
        elif action == "app_add":
            device_id = data.get("device_id")
            device = self._get_family_device(family_id, device_id)
            if device is None:
                self._clear_awaiting(user_id)
                self.send(user_id, "Устройство не найдено.", [[("К устройствам", "p:devices")]])
                return
            spec = value
            if "/" in spec:
                package_name, activity_name = spec.split("/", 1)
            else:
                package_name, activity_name = spec, ""
            package_name = package_name.strip()
            activity_name = activity_name.strip()
            if not package_name or len(package_name) > 255 or len(activity_name) > 255:
                self.send(user_id, "Некорректное имя пакета. Пример: com.android.camera")
                return
            _version, payload = self._get_policy(device_id)
            apps = payload.get("apps") or []
            if any(a.get("package_name") == package_name
                   and (a.get("activity_name") or "") == activity_name for a in apps):
                self.send(user_id, "Такое приложение уже есть в политике.")
                return
            apps.append({
                "package_name": package_name,
                "activity_name": activity_name,
                "approved": True,
                "internet_allowed": False,
                "time_mode": "not_configured",
                "daily_minutes": 0,
            })
            payload["apps"] = apps
            self.api.put_policy(device_id, payload)
            self._clear_awaiting(user_id)
            self._show_apps(user_id, family_id, device)
        elif action == "app_limited":
            device_id = data.get("device_id")
            idx = data.get("idx")
            device = self._get_family_device(family_id, device_id)
            if device is None:
                self._clear_awaiting(user_id)
                self.send(user_id, "Устройство не найдено.", [[("К устройствам", "p:devices")]])
                return
            try:
                minutes = int(value)
            except ValueError:
                minutes = -1
            if minutes < 1 or minutes > 1440:
                self.send(user_id, "Введите целое число минут от 1 до 1440.")
                return
            _version, payload = self._get_policy(device_id)
            apps = payload.get("apps") or []
            if idx is None or idx < 0 or idx >= len(apps):
                self._clear_awaiting(user_id)
                self.send(user_id, "Приложение не найдено (список изменился).",
                          [[("К приложениям", "p:pol:apps:%s" % device_id)]])
                return
            apps[idx]["time_mode"] = "limited"
            apps[idx]["daily_minutes"] = minutes
            self.api.put_policy(device_id, payload)
            self._clear_awaiting(user_id)
            self._send_app_card(user_id, family_id, device_id, idx)
        else:
            self._clear_awaiting(user_id)
            self.send_parent_menu(user_id, parent)

    # ---- parent callback dispatch ----

    def _handle_parent_callback(self, user_id, parent, parts):
        action = parts[1] if len(parts) > 1 else ""
        family_id = parent["family_id"]
        if action == "menu":
            self.send_parent_menu(user_id, parent)
        elif action == "help":
            self.send(user_id, PARENT_HELP, [[("Меню", "p:menu")]])
        elif action == "children":
            self._show_children(user_id, family_id)
        elif action == "child":
            self._handle_child_action(user_id, family_id, parts[2:])
        elif action == "devices":
            self._show_devices(user_id, family_id)
        elif action == "dev":
            self._handle_device_action(user_id, family_id, parts[2:])
        elif action == "pair":
            self._create_pairing_code(user_id, family_id)
        elif action == "pol":
            self._handle_policy_action(user_id, family_id, parts[2:])
        elif action == "app":
            self._handle_app_action(user_id, family_id, parts[2:])
        elif action == "time":
            self._show_time_requests(user_id, family_id)
        elif action == "tr":
            self._handle_time_action(user_id, family_id, parts[2:])
        elif action == "notify":
            self._toggle_notifications(user_id)
        else:
            self.send_parent_menu(user_id, parent)

    # ---- admin ----

    def send_admin_menu(self, user_id, title="Меню администратора kids-bot."):
        try:
            pending = self.api.list_parent_requests(status="pending").get("items", [])
        except KidsApiError:
            pending = []
        rows = [
            [("Заявки (%d)" % len(pending), "a:reqs")],
            [("Семьи", "a:families")],
            [("Обновить", "a:menu")],
        ]
        self.send(user_id, title, rows)

    def _handle_admin_callback(self, user_id, parts):
        action = parts[1] if len(parts) > 1 else ""
        if action == "menu":
            self.send_admin_menu(user_id)
        elif action == "reqs":
            self._admin_show_requests(user_id)
        elif action == "req":
            self._admin_request_action(user_id, parts[2:])
        elif action == "families":
            self._admin_show_families(user_id)
        else:
            self.send_admin_menu(user_id)

    def _admin_show_requests(self, user_id):
        items = self.api.list_parent_requests(status="pending").get("items", [])
        rows = []
        for item in items[:10]:
            label = "#%s %s (max_user_id %s)" % (
                item["id"], item.get("display_name") or "—", item.get("max_user_id"))
            rows.append([(label[:60], "a:req:v:%s" % item["id"])])
        rows.append([("Обновить", "a:reqs"), ("Меню", "a:menu")])
        text = ("Заявки на доступ (ожидают решения): %d" % len(items) if items
                else "Новых заявок нет.")
        self.send(user_id, text, rows)

    def _admin_find_request(self, req_id):
        if req_id is None:
            return None
        items = self.api.list_parent_requests(status="pending").get("items", [])
        for item in items:
            if int(item["id"]) == int(req_id):
                return item
        return None

    def _notify_user_about_decision(self, max_user_id, approved):
        uid = self._to_int(str(max_user_id))
        if uid is None:
            return
        if approved:
            self.send(uid, "Ваша заявка одобрена. Напишите /start, чтобы открыть меню.")
        else:
            self.send(uid, "Ваша заявка отклонена администратором.")

    def _admin_request_action(self, user_id, parts):
        sub = parts[0] if parts else ""
        req_id = self._to_int(parts[1] if len(parts) > 1 else None)
        if req_id is None:
            self._admin_show_requests(user_id)
            return
        item = self._admin_find_request(req_id)
        if item is None:
            self.send(user_id, "Заявка не найдена или уже обработана.",
                      [[("К заявкам", "a:reqs")]])
            return
        if sub == "v":
            text = "Заявка #%s\nmax_user_id: %s\nИмя: %s\nСоздана: %s" % (
                item["id"], item.get("max_user_id"), item.get("display_name") or "—",
                fmt_ts(item.get("created_at")))
            rows = [
                [("Одобрить (новая семья)", "a:req:ok:%s" % req_id)],
                [("Одобрить в существующую семью…", "a:req:fam:%s" % req_id)],
                [("Отклонить", "a:req:rej:%s" % req_id)],
                [("Назад", "a:reqs")],
            ]
            self.send(user_id, text, rows)
        elif sub == "ok":
            result = self.api.decide_parent_request(req_id, "approved")
            self._notify_user_about_decision(item.get("max_user_id"), True)
            self.send(user_id, "Заявка #%s одобрена: семья #%s, родитель #%s." % (
                req_id, result.get("family_id"), result.get("parent_id")),
                [[("К заявкам", "a:reqs"), ("Меню", "a:menu")]])
        elif sub == "fam":
            families = self.api.list_families().get("items", [])
            rows = []
            for fam in families[:10]:
                label = "#%s %s" % (fam["id"], fam.get("name") or "")
                rows.append([(label[:60], "a:req:okf:%s:%s" % (req_id, fam["id"]))])
            rows.append([("Новая семья", "a:req:ok:%s" % req_id),
                         ("Назад", "a:req:v:%s" % req_id)])
            self.send(user_id, "Выберите существующую семью для заявки #%s:" % req_id, rows)
        elif sub == "okf":
            family_id = self._to_int(parts[2] if len(parts) > 2 else None)
            if family_id is None:
                self.send(user_id, "Не указана семья.",
                          [[("К заявке", "a:req:v:%s" % req_id)]])
                return
            result = self.api.decide_parent_request(req_id, "approved", family_id=family_id)
            self._notify_user_about_decision(item.get("max_user_id"), True)
            self.send(user_id, "Заявка #%s одобрена в семью #%s (родитель #%s)." % (
                req_id, result.get("family_id"), result.get("parent_id")),
                [[("К заявкам", "a:reqs"), ("Меню", "a:menu")]])
        elif sub == "rej":
            self.api.decide_parent_request(req_id, "rejected")
            self._notify_user_about_decision(item.get("max_user_id"), False)
            self.send(user_id, "Заявка #%s отклонена." % req_id,
                      [[("К заявкам", "a:reqs"), ("Меню", "a:menu")]])
        else:
            self._admin_show_requests(user_id)

    def _admin_show_families(self, user_id):
        families = self.api.list_families().get("items", [])
        lines = ["Семьи (%d):" % len(families)]
        for fam in families[:20]:
            lines.append("#%s %s — создана %s" % (
                fam["id"], fam.get("name") or "—", fmt_ts(fam.get("created_at"))))
        rows = [[("Обновить", "a:families"), ("Меню", "a:menu")]]
        self.send(user_id, "\n".join(lines) if families else "Семей пока нет.", rows)

    # ---- notifications ----

    def check_time_requests(self):
        """Notify parents about new pending time requests once per request."""
        data = self.api.list_time_requests(status="pending", limit=100)
        sent = 0
        for item in data.get("items", []):
            rid = item.get("id")
            if rid is None or self.state.is_notified(rid):
                continue
            device_name = "—"
            try:
                dev = self.api.get_device(item.get("device_id"))
                device_name = dev.get("name") or ("Устройство #%s" % dev.get("id"))
            except KidsApiError:
                pass
            try:
                parents = self.api.list_parents(item.get("family_id")).get("items", [])
            except KidsApiError:
                parents = []
            lines = [
                "Новый запрос дополнительного времени.",
                "Устройство: %s" % device_name,
                "Приложение: %s" % (item.get("package_name") or "—"),
                "Запрошено: %s мин." % item.get("minutes"),
            ]
            if item.get("message"):
                lines.append("Сообщение: %s" % item["message"])
            rows = [[("Открыть запросы", "p:time")]]
            delivered = 0
            for parent in parents:
                uid = self._to_int(str(parent.get("max_user_id")))
                if uid is None or not self._notify_enabled(uid):
                    continue
                self.send(uid, "\n".join(lines), rows)
                delivered += 1
            self.state.mark_notified(rid, now_iso())
            sent += delivered
        return sent
