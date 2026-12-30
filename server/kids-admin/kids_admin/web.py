"""Web UI for the KidsHome admin cabinet (kids-admin): stdlib only."""

import hmac
import json
import logging
import os
import re
import secrets
from dataclasses import dataclass
from datetime import timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

from . import __version__, templates
from .api_client import KidsApiClient, KidsApiError
from .passwords import generate_password, hash_password, password_problem, verify_password
from .state import StateStore, parse_iso, to_iso, utc_now
from .totp import generate_secret, otpauth_uri, verify_totp

logger = logging.getLogger("kids_admin")

LOGIN_RE = re.compile(r"^[A-Za-z0-9._@-]{2,64}$")
ALLOWED_ROLES = ("superadmin", "support")
SESSION_COOKIE = "kids_admin_session"
LOGIN_CSRF_COOKIE = "kids_admin_login_csrf"
MAX_FORM_BYTES = 32 * 1024

OK_MESSAGES = {
    "login": "Вы вошли в кабинет.",
    "logout": "Вы вышли из кабинета.",
    "approved": "Заявка одобрена.",
    "rejected": "Заявка отклонена.",
    "family_created": "Семья создана.",
    "child_created": "Ребёнок добавлен.",
    "child_renamed": "Имя ребёнка изменено.",
    "parent_created": "Родитель добавлен.",
    "device_renamed": "Имя устройства изменено.",
    "device_revoked": "Устройство отозвано.",
    "admin_updated": "Изменения сохранены.",
    "password_changed": "Пароль изменён; остальные сессии завершены.",
}

ERR_MESSAGES = {
    "session_expired": "Сессия истекла — войдите снова.",
    "account_disabled": "Учётная запись отключена.",
    "account_removed": "Учётная запись не найдена.",
    "already_decided": "Заявка уже обработана.",
    "not_found": "Запись не найдена.",
    "family_name": "Укажите название семьи (до 120 символов).",
    "family_missing": "Выбранная семья не найдена.",
    "child_name": "Укажите имя ребёнка (до 120 символов).",
    "parent_exists": "Родитель с таким MAX user ID уже есть.",
    "parent_data": "Укажите MAX user ID (до 64 символов).",
    "device_name": "Название устройства слишком длинное.",
    "login_exists": "Администратор с таким логином уже существует.",
    "login_format": "Логин: 2–64 символа (латиница, цифры, . _ @ -).",
    "role_invalid": "Недопустимая роль.",
    "use_account": "Свой пароль меняйте в разделе «Аккаунт».",
    "last_superadmin": "Нельзя оставить систему без активного суперадминистратора.",
    "bad_password": "Неверный логин, пароль или код.",
}

TOTP_RE = re.compile(r"^[0-9]{6}$")


@dataclass
class Config:
    state_path: str = "/opt/kids-admin/data/admin.sqlite3"
    kids_api_url: str = "http://127.0.0.1:8094"
    admin_token: str = ""
    session_ttl_seconds: int = 12 * 3600
    session_idle_seconds: int = 60 * 60
    login_window_seconds: int = 15 * 60
    login_max_per_login: int = 5
    login_max_per_ip: int = 20
    totp_window: int = 1
    static_dir: str = os.path.join(os.path.dirname(os.path.abspath(__file__)), "static")


class WebError(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status
        self.message = message


class Forbidden(Exception):
    pass


def _safe_next(value):
    if not value or not isinstance(value, str):
        return "/"
    value = value.strip()
    if len(value) > 200 or not value.startswith("/") or value.startswith("//") or "\\" in value:
        return "/"
    return value


def _cookie_header(name, value, max_age, path="/"):
    return "%s=%s; Path=%s; HttpOnly; Secure; SameSite=Strict; Max-Age=%d" % (
        name, value, path, max_age
    )


class Handler(BaseHTTPRequestHandler):
    server_version = "kids-admin"
    sys_version = ""

    def do_GET(self):
        self._dispatch("GET")

    def do_HEAD(self):
        # Serve HEAD through GET routing; response writers skip the body for HEAD.
        self._dispatch("GET")

    def do_POST(self):
        self._dispatch("POST")

    def log_message(self, fmt, *args):
        logger.info("%s - %s", self.address_string(), fmt % args)

    # ---- plumbing ----

    def _dispatch(self, method):
        self.session = None
        self.admin = None
        self._query = {}
        try:
            parsed = urlparse(self.path)
            path = parsed.path or "/"
            if len(path) > 1 and path.endswith("/"):
                path = path[:-1]
            self._query = parse_qs(parsed.query)
            self.client_ip = self._client_ip()
            matched_path = False
            for route_method, pattern, handler_name, auth in ROUTES:
                match = pattern.fullmatch(path)
                if not match:
                    continue
                matched_path = True
                if route_method != method:
                    continue
                if auth in ("session", "superadmin"):
                    if not self._load_session():
                        return
                if auth == "superadmin" and self.admin["role"] != "superadmin":
                    raise Forbidden()
                getattr(self, handler_name)(match, self._query)
                return
            if matched_path:
                raise WebError(405, "Метод не поддерживается")
            raise WebError(404, "Страница не найдена")
        except Forbidden:
            self._send_html(403, templates.error_page("Доступ запрещён", "Недостаточно прав для этого раздела."))
        except WebError as exc:
            self._send_html(exc.status, templates.error_page("Ошибка", exc.message))
        except KidsApiError as exc:
            logger.warning("kids-api error on %s %s: HTTP %s %s",
                           method, urlparse(self.path).path, exc.status, exc.code)
            status = 502 if exc.status >= 500 else exc.status
            message = exc.message if exc.status < 500 else "Сервис kids-api временно недоступен, повторите позже."
            self._send_html(status, templates.error_page("Ошибка сервиса", message))
        except Exception:
            logger.exception("Unhandled error on %s %s", method, urlparse(self.path).path)
            self._send_html(500, templates.error_page("Ошибка", "Внутренняя ошибка сервиса."))

    def _client_ip(self):
        peer = self.client_address[0] if self.client_address else ""
        if peer in ("127.0.0.1", "::1", "::ffff:127.0.0.1"):
            real = (self.headers.get("X-Real-IP") or "").strip()
            if real and len(real) <= 64:
                return real
        return peer[:64]

    def _cookies(self):
        result = {}
        header = self.headers.get("Cookie") or ""
        for part in header.split(";"):
            if "=" not in part:
                continue
            key, value = part.split("=", 1)
            result[key.strip()] = value.strip()
        return result

    def _load_session(self):
        token = self._cookies().get(SESSION_COOKIE, "")
        session = self.server.state.get_session(token) if token else None
        if session is None:
            self._redirect("/login")
            return False
        if session["revoked_at"] is not None:
            self._redirect("/login", clear_session=True)
            return False
        now_dt = utc_now()
        expires = parse_iso(session["expires_at"])
        last_seen = parse_iso(session["last_seen_at"])
        idle_deadline = last_seen + timedelta(seconds=self.server.config.session_idle_seconds)
        if now_dt >= expires or now_dt >= idle_deadline:
            self.server.state.revoke_session(session["id"])
            self._redirect("/login?err=session_expired", clear_session=True)
            return False
        try:
            admin = self.server.api.admin_user(session["admin_id"])
        except KidsApiError as exc:
            if exc.status == 404:
                self.server.state.revoke_session(session["id"])
                self._redirect("/login?err=account_removed", clear_session=True)
                return False
            raise
        if admin.get("disabled"):
            self.server.state.revoke_session(session["id"])
            self._redirect("/login?err=account_disabled", clear_session=True)
            return False
        self.server.state.touch_session(session["id"], role=admin["role"])
        session["role"] = admin["role"]
        self.session = session
        self.admin = admin
        return True

    def _security_headers(self):
        self.send_header("Cache-Control", "no-store")
        self.send_header("Pragma", "no-cache")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header(
            "Content-Security-Policy",
            "default-src 'self'; style-src 'self'; img-src 'self'; form-action 'self'; "
            "base-uri 'none'; frame-ancestors 'none'",
        )
        self.send_header("Permissions-Policy", "geolocation=(), microphone=(), camera=(), payment=()")

    def _send_html(self, status, text, headers=None):
        body = text.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self._security_headers()
        for key, value in headers or []:
            self.send_header(key, value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _send_json(self, status, payload):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self._security_headers()
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _redirect(self, location, clear_session=False, headers=None):
        self.send_response(303)
        self.send_header("Location", location)
        self.send_header("Content-Length", "0")
        self._security_headers()
        for key, value in headers or []:
            self.send_header(key, value)
        if clear_session:
            self.send_header("Set-Cookie", _cookie_header(SESSION_COOKIE, "", 0))
        self.end_headers()

    def _form(self):
        length_header = self.headers.get("Content-Length")
        if length_header is None:
            return {}
        try:
            length = int(length_header)
        except ValueError:
            raise WebError(400, "Некорректный Content-Length")
        if length < 0 or length > MAX_FORM_BYTES:
            raise WebError(413, "Слишком большой запрос")
        raw = self.rfile.read(length) if length else b""
        if not raw:
            return {}
        try:
            text = raw.decode("utf-8")
        except UnicodeDecodeError:
            raise WebError(400, "Некорректная кодировка формы")
        parsed = parse_qs(text, keep_blank_values=True)
        return {key: (values[0] if values else "") for key, values in parsed.items()}

    def _check_csrf(self, form):
        token = form.get("csrf", "")
        expected = self.session["csrf_token"] if self.session else ""
        if not expected or not isinstance(token, str) or not hmac.compare_digest(token, expected):
            raise WebError(403, "CSRF-токен недействителен. Обновите страницу и повторите.")

    def _ok_msg(self, query):
        code = (query.get("ok") or [""])[0]
        return OK_MESSAGES.get(code, "")

    def _err_msg(self, query):
        code = (query.get("err") or [""])[0]
        return ERR_MESSAGES.get(code, "")

    def _audit(self, actor_id, action, family_id=None, entity=None, entity_id=None, metadata=None):
        try:
            self.server.api.post_audit(
                actor_id, action, family_id=family_id, entity=entity,
                entity_id=entity_id, metadata=metadata or {},
            )
        except Exception:
            logger.warning("audit write failed: %s", action, exc_info=True)

    # ---- public ----

    def h_healthz(self, match, query):
        self._send_json(200, {"status": "ok", "service": "kids-admin", "version": __version__})

    def h_static(self, match, query):
        path = os.path.join(self.server.config.static_dir, "admin.css")
        try:
            with open(path, "rb") as handle:
                data = handle.read()
        except OSError:
            raise WebError(404, "Файл не найден")
        self.send_response(200)
        self.send_header("Content-Type", "text/css; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "public, max-age=3600")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    # ---- login / logout ----

    def h_login_get(self, match, query):
        csrf = secrets.token_urlsafe(24)
        next_url = _safe_next((query.get("next") or ["/"])[0])
        html_text = templates.login_page(
            csrf, next_url=next_url, error=self._err_msg(query), ok=self._ok_msg(query)
        )
        self._send_html(200, html_text, headers=[
            ("Set-Cookie", _cookie_header(LOGIN_CSRF_COOKIE, csrf, 3600, path="/login"))
        ])

    def h_login_post(self, match, query):
        form = self._form()
        cookies = self._cookies()
        cookie_csrf = cookies.get(LOGIN_CSRF_COOKIE, "")
        form_csrf = form.get("csrf", "")
        if not cookie_csrf or not hmac.compare_digest(cookie_csrf, form_csrf):
            raise WebError(403, "Форма устарела. Обновите страницу входа и повторите.")
        login = (form.get("login") or "").strip()
        password = form.get("password") or ""
        totp_code = (form.get("totp") or "").strip().replace(" ", "")
        next_url = _safe_next(form.get("next"))
        new_csrf = secrets.token_urlsafe(24)

        def fail(status, message, audit_reason=None):
            if audit_reason:
                self._audit(login[:64] or "unknown", "admin_ui.login_failed",
                            metadata={"reason": audit_reason})
            self._send_html(status, templates.login_page(
                new_csrf, next_url=next_url, error=message
            ), headers=[("Set-Cookie", _cookie_header(LOGIN_CSRF_COOKIE, new_csrf, 3600, path="/login"))])

        if not LOGIN_RE.fullmatch(login) or not password or len(password) > 200:
            return fail(400, ERR_MESSAGES["bad_password"])
        if not TOTP_RE.fullmatch(totp_code):
            self.server.state.record_login_failure(login, self.client_ip)
            return fail(401, ERR_MESSAGES["bad_password"], "bad_totp_format")
        cfg = self.server.config
        state = self.server.state
        since = to_iso(utc_now() - timedelta(seconds=cfg.login_window_seconds))
        if (state.count_login_failures(login, since) >= cfg.login_max_per_login or
                state.count_ip_failures(self.client_ip, since) >= cfg.login_max_per_ip):
            self._audit(login, "admin_ui.login_locked", metadata={"ip": self.client_ip})
            return fail(429, "Слишком много неудачных попыток входа. Повторите попытку через 15 минут.")
        try:
            record = self.server.api.lookup_credentials(login)
        except KidsApiError as exc:
            if exc.status == 404:
                verify_password(password, self.server.dummy_hash)
                state.record_login_failure(login, self.client_ip)
                return fail(401, ERR_MESSAGES["bad_password"], "unknown_login")
            raise
        password_ok = verify_password(password, record.get("password_hash") or "")
        totp_ok = bool(record.get("totp_secret")) and verify_totp(
            record["totp_secret"], totp_code, window=cfg.totp_window
        )
        if not password_ok:
            state.record_login_failure(login, self.client_ip)
            return fail(401, ERR_MESSAGES["bad_password"], "bad_password")
        if not totp_ok:
            state.record_login_failure(login, self.client_ip)
            return fail(401, ERR_MESSAGES["bad_password"], "bad_totp")
        if record.get("disabled"):
            state.record_login_failure(login, self.client_ip)
            return fail(401, ERR_MESSAGES["bad_password"], "disabled")
        state.clear_login_failures(login)
        state.cleanup_sessions()
        state.cleanup_login_failures()
        created = state.create_session(
            record["id"], record["login"], record["role"], cfg.session_ttl_seconds,
            ip=self.client_ip, user_agent=self.headers.get("User-Agent") or "",
        )
        self._audit(record["login"], "admin_ui.login", entity="admin_user",
                    entity_id=record["id"], metadata={"ip": self.client_ip})
        target = next_url if next_url != "/login" else "/dashboard"
        self._redirect(target, headers=[
            ("Set-Cookie", _cookie_header(SESSION_COOKIE, created["token"], cfg.session_ttl_seconds))
        ])

    def h_logout(self, match, query):
        form = self._form()
        self._check_csrf(form)
        self._audit(self.admin["login"], "admin_ui.logout", entity="admin_user",
                    entity_id=self.admin["id"])
        self.server.state.revoke_session(self.session["id"])
        self._redirect("/login?ok=logout", clear_session=True)

    # ---- pages ----

    def h_dashboard(self, match, query):
        api = self.server.api
        pending = api.parent_requests(status="pending")
        families = api.families()
        devices_count = 0
        for family in families:
            devices_count += len(api.devices(family["id"]))
        recent = api.list_audit(limit=10)
        events_24h = 0
        since = to_iso(utc_now() - timedelta(days=1))
        for item in api.list_audit(limit=200):
            if (item.get("created_at") or "") >= since:
                events_24h += 1
        stats = {
            "pending": len(pending), "families": len(families),
            "devices": devices_count, "events_24h": events_24h,
        }
        html_text = templates.dashboard_page(stats, recent, self.admin, self.session["csrf_token"])
        self._send_html(200, html_text)

    def h_requests_get(self, match, query):
        api = self.server.api
        pending = api.parent_requests(status="pending")
        decided = [r for r in api.parent_requests(status=None) if r.get("status") != "pending"]
        families = api.families()
        html_text = templates.requests_page(
            pending, decided, families, self.admin, self.session["csrf_token"],
            ok=self._ok_msg(query), err=self._err_msg(query),
        )
        self._send_html(200, html_text)

    def h_request_decide(self, match, query):
        form = self._form()
        self._check_csrf(form)
        request_id = int(match.group(1))
        decision = form.get("decision", "")
        note = (form.get("note") or "").strip()[:500]
        if decision not in ("approved", "rejected"):
            raise WebError(400, "Некорректное решение")
        family_id = None
        if decision == "approved":
            choice = (form.get("family_choice") or "new").strip()
            if choice and choice != "new":
                if not choice.isdigit():
                    raise WebError(400, "Некорректный выбор семьи")
                family_id = int(choice)
        try:
            self.server.api.decide_parent_request(
                request_id, decision, family_id=family_id, note=note,
                actor_id=self.admin["login"],
            )
        except KidsApiError as exc:
            if exc.status == 409:
                self._redirect("/requests?err=already_decided")
                return
            if exc.status == 404:
                self._redirect("/requests?err=not_found")
                return
            raise
        self._redirect("/requests?ok=%s" % decision)

    def h_families_get(self, match, query):
        families = self.server.api.families()
        html_text = templates.families_page(
            families, self.admin, self.session["csrf_token"],
            ok=self._ok_msg(query), err=self._err_msg(query),
        )
        self._send_html(200, html_text)

    def h_families_post(self, match, query):
        form = self._form()
        self._check_csrf(form)
        name = (form.get("name") or "").strip()
        if not name or len(name) > 120:
            self._redirect("/families?err=family_name")
            return
        self.server.api.create_family(name)
        self._redirect("/families?ok=family_created")

    def _render_family(self, family_id, ok="", err="", new_code=None, status=200):
        api = self.server.api
        family = api.family(family_id)
        if family is None:
            raise WebError(404, "Семья не найдена")
        parents = api.parents(family_id)
        children = api.children(family_id)
        devices = api.devices(family_id)
        codes = api.pairing_codes(family_id)
        time_requests = api.time_requests(family_id=family_id, limit=50)
        html_text = templates.family_page(
            family, parents, children, devices, codes, time_requests, new_code,
            self.admin, self.session["csrf_token"], ok=ok, err=err,
        )
        self._send_html(status, html_text)

    def h_family_get(self, match, query):
        self._render_family(int(match.group(1)), ok=self._ok_msg(query), err=self._err_msg(query))

    def h_family_child_create(self, match, query):
        form = self._form()
        self._check_csrf(form)
        family_id = int(match.group(1))
        name = (form.get("name") or "").strip()
        if not name or len(name) > 120:
            self._redirect("/families/%d?err=child_name" % family_id)
            return
        try:
            self.server.api.create_child(family_id, name)
        except KidsApiError as exc:
            if exc.status == 404:
                self._redirect("/families?err=family_missing")
                return
            raise
        self._redirect("/families/%d?ok=child_created" % family_id)

    def h_child_rename(self, match, query):
        form = self._form()
        self._check_csrf(form)
        child_id = int(match.group(1))
        name = (form.get("name") or "").strip()
        if not name or len(name) > 120:
            raise WebError(400, "Укажите имя ребёнка (до 120 символов)")
        updated = self.server.api.rename_child(child_id, name)
        family_id = updated.get("family_id")
        if family_id is None:
            self._redirect("/families")
            return
        self._redirect("/families/%d?ok=child_renamed" % family_id)

    def h_family_parent_create(self, match, query):
        form = self._form()
        self._check_csrf(form)
        family_id = int(match.group(1))
        max_user_id = (form.get("max_user_id") or "").strip()
        display_name = (form.get("display_name") or "").strip()[:120]
        if not max_user_id or len(max_user_id) > 64:
            self._redirect("/families/%d?err=parent_data" % family_id)
            return
        try:
            self.server.api.create_parent(family_id, max_user_id, display_name)
        except KidsApiError as exc:
            if exc.status == 409:
                self._redirect("/families/%d?err=parent_exists" % family_id)
                return
            if exc.status == 404:
                self._redirect("/families?err=family_missing")
                return
            raise
        self._redirect("/families/%d?ok=parent_created" % family_id)

    def h_family_code_create(self, match, query):
        form = self._form()
        self._check_csrf(form)
        family_id = int(match.group(1))
        child_raw = (form.get("child_id") or "").strip()
        child_id = None
        if child_raw:
            if not child_raw.isdigit():
                raise WebError(400, "Некорректный выбор ребёнка")
            child_id = int(child_raw)
        device_name = (form.get("device_name") or "").strip()[:120]
        try:
            code = self.server.api.create_pairing_code(
                family_id, child_id=child_id, device_name=device_name
            )
        except KidsApiError as exc:
            if exc.status == 400:
                self._render_family(family_id, err="Ребёнок не найден в этой семье.",
                                    status=400)
                return
            raise
        self._render_family(family_id, new_code=code, status=200)

    def h_device_get(self, match, query):
        api = self.server.api
        device_id = int(match.group(1))
        device = api.device(device_id)
        family = api.family(device["family_id"])
        policy = api.policy(device_id)
        html_text = templates.device_page(
            device, family, policy, self.admin, self.session["csrf_token"],
            ok=self._ok_msg(query), err=self._err_msg(query),
        )
        self._send_html(200, html_text)

    def h_device_rename(self, match, query):
        form = self._form()
        self._check_csrf(form)
        device_id = int(match.group(1))
        name = (form.get("name") or "").strip()
        if len(name) > 120:
            self._redirect("/devices/%d?err=device_name" % device_id)
            return
        self.server.api.rename_device(device_id, name)
        self._redirect("/devices/%d?ok=device_renamed" % device_id)

    def h_device_revoke(self, match, query):
        form = self._form()
        self._check_csrf(form)
        device_id = int(match.group(1))
        self.server.api.revoke_device(device_id)
        self._redirect("/devices/%d?ok=device_revoked" % device_id)

    # ---- admin users (superadmin) ----

    def _render_admins(self, ok="", err="", created=None, reset=None):
        api = self.server.api
        users = api.admin_users()
        html_text = templates.admins_page(
            users, self.admin["id"], self.admin, self.session["csrf_token"],
            ok=ok, err=err, created=created, reset=reset,
        )
        self._send_html(200, html_text)

    def h_admins_get(self, match, query):
        self._render_admins(ok=self._ok_msg(query), err=self._err_msg(query))

    def h_admins_post(self, match, query):
        form = self._form()
        self._check_csrf(form)
        login = (form.get("login") or "").strip()
        role = form.get("role", "")
        if not LOGIN_RE.fullmatch(login):
            self._render_admins(err=ERR_MESSAGES["login_format"])
            return
        if role not in ALLOWED_ROLES:
            self._render_admins(err=ERR_MESSAGES["role_invalid"])
            return
        password = generate_password()
        secret = generate_secret()
        try:
            self.server.api.create_admin_user(login, hash_password(password), secret, role)
        except KidsApiError as exc:
            if exc.status == 409:
                self._redirect("/admins?err=login_exists")
                return
            raise
        self._audit(self.admin["login"], "admin_ui.admin_created", entity="admin_user",
                    entity_id=login, metadata={"login": login, "role": role})
        self._render_admins(created={
            "login": login, "role": role, "password": password,
            "totp_secret": secret, "otpauth_uri": otpauth_uri(secret, login),
        })

    def h_admin_action(self, match, query):
        form = self._form()
        self._check_csrf(form)
        target_id = int(match.group(1))
        action = form.get("action", "")
        api = self.server.api
        users = api.admin_users()
        target = next((u for u in users if u["id"] == target_id), None)
        if target is None:
            self._redirect("/admins?err=not_found")
            return

        def other_superadmins():
            return [u for u in users if u["id"] != target_id and u["role"] == "superadmin"
                    and not u.get("disabled")]

        if action == "disable":
            if target_id == self.admin["id"]:
                self._render_admins(err="Нельзя отключить собственную учётную запись.")
                return
            if target["role"] == "superadmin" and not other_superadmins():
                self._render_admins(err=ERR_MESSAGES["last_superadmin"])
                return
            api.patch_admin_user(target_id, {"disabled": True})
            self.server.state.revoke_admin_sessions(target_id)
            self._audit(self.admin["login"], "admin_ui.admin_disabled", entity="admin_user",
                        entity_id=target_id, metadata={"login": target["login"]})
            self._redirect("/admins?ok=admin_updated")
        elif action == "enable":
            api.patch_admin_user(target_id, {"disabled": False})
            self._audit(self.admin["login"], "admin_ui.admin_enabled", entity="admin_user",
                        entity_id=target_id, metadata={"login": target["login"]})
            self._redirect("/admins?ok=admin_updated")
        elif action == "role":
            new_role = form.get("role", "")
            if new_role not in ALLOWED_ROLES:
                self._render_admins(err=ERR_MESSAGES["role_invalid"])
                return
            if target_id == self.admin["id"]:
                self._render_admins(err="Нельзя менять роль собственной учётной записи.")
                return
            if target["role"] == "superadmin" and new_role != "superadmin" and not other_superadmins():
                self._render_admins(err=ERR_MESSAGES["last_superadmin"])
                return
            api.patch_admin_user(target_id, {"role": new_role})
            self._audit(self.admin["login"], "admin_ui.admin_role_changed", entity="admin_user",
                        entity_id=target_id,
                        metadata={"login": target["login"], "role": new_role})
            self._redirect("/admins?ok=admin_updated")
        elif action == "reset_password":
            if target_id == self.admin["id"]:
                self._render_admins(err=ERR_MESSAGES["use_account"])
                return
            password = generate_password()
            api.patch_admin_user(target_id, {"password_hash": hash_password(password)})
            self.server.state.revoke_admin_sessions(target_id)
            self._audit(self.admin["login"], "admin_ui.admin_password_reset",
                        entity="admin_user", entity_id=target_id,
                        metadata={"login": target["login"]})
            self._render_admins(reset={"login": target["login"], "kind": "password",
                                       "password": password})
        elif action == "reset_totp":
            if target_id == self.admin["id"]:
                self._render_admins(err=ERR_MESSAGES["use_account"])
                return
            secret = generate_secret()
            api.patch_admin_user(target_id, {"totp_secret": secret})
            self.server.state.revoke_admin_sessions(target_id)
            self._audit(self.admin["login"], "admin_ui.admin_totp_reset",
                        entity="admin_user", entity_id=target_id,
                        metadata={"login": target["login"]})
            self._render_admins(reset={
                "login": target["login"], "kind": "totp",
                "totp_secret": secret, "otpauth_uri": otpauth_uri(secret, target["login"]),
            })
        else:
            raise WebError(400, "Неизвестное действие")

    # ---- audit ----

    def h_audit_get(self, match, query):
        family_raw = (query.get("family_id") or [""])[0].strip()
        action = (query.get("action") or [""])[0].strip()[:64]
        limit_raw = (query.get("limit") or ["50"])[0]
        family_id = None
        if family_raw:
            if not family_raw.isdigit():
                raise WebError(400, "ID семьи должен быть числом")
            family_id = int(family_raw)
        limit = int(limit_raw) if limit_raw.isdigit() and int(limit_raw) in (50, 100, 200) else 50
        items = self.server.api.list_audit(limit=limit, family_id=family_id, action=action or None)
        filters = {"family_id": family_raw, "action": action, "limit": limit}
        html_text = templates.audit_page(
            items, filters, self.admin, self.session["csrf_token"],
            ok=self._ok_msg(query), err=self._err_msg(query),
        )
        self._send_html(200, html_text)

    # ---- account ----

    def h_account_get(self, match, query):
        html_text = templates.account_page(
            self.admin, self.session["csrf_token"],
            ok=self._ok_msg(query), err=self._err_msg(query),
        )
        self._send_html(200, html_text)

    def h_account_password_post(self, match, query):
        form = self._form()
        self._check_csrf(form)
        current = form.get("current_password") or ""
        new_password = form.get("new_password") or ""
        new_password2 = form.get("new_password2") or ""
        record = self.server.api.lookup_credentials(self.admin["login"])
        if not verify_password(current, record.get("password_hash") or ""):
            self._send_html(400, templates.account_page(
                self.admin, self.session["csrf_token"],
                err="Текущий пароль указан неверно.",
            ))
            return
        if new_password != new_password2:
            self._send_html(400, templates.account_page(
                self.admin, self.session["csrf_token"],
                err="Новые пароли не совпадают.",
            ))
            return
        problem = password_problem(new_password)
        if problem:
            self._send_html(400, templates.account_page(
                self.admin, self.session["csrf_token"], err=problem,
            ))
            return
        if new_password == current:
            self._send_html(400, templates.account_page(
                self.admin, self.session["csrf_token"],
                err="Новый пароль совпадает с текущим.",
            ))
            return
        self.server.api.patch_admin_user(
            self.admin["id"], {"password_hash": hash_password(new_password)}
        )
        self.server.state.revoke_admin_sessions(self.admin["id"], except_session_id=self.session["id"])
        self._audit(self.admin["login"], "admin_ui.password_changed", entity="admin_user",
                    entity_id=self.admin["id"])
        self._redirect("/account?ok=password_changed")


ROUTES = [
    ("GET", re.compile(r"/healthz"), "h_healthz", "none"),
    ("GET", re.compile(r"/static/admin\.css"), "h_static", "none"),
    ("GET", re.compile(r"/login"), "h_login_get", "none"),
    ("POST", re.compile(r"/login"), "h_login_post", "none"),
    ("POST", re.compile(r"/logout"), "h_logout", "session"),
    ("GET", re.compile(r"/"), "h_dashboard", "session"),
    ("GET", re.compile(r"/dashboard"), "h_dashboard", "session"),
    ("GET", re.compile(r"/requests"), "h_requests_get", "session"),
    ("POST", re.compile(r"/requests/(\d+)/decide"), "h_request_decide", "session"),
    ("GET", re.compile(r"/families"), "h_families_get", "session"),
    ("POST", re.compile(r"/families"), "h_families_post", "session"),
    ("GET", re.compile(r"/families/(\d+)"), "h_family_get", "session"),
    ("POST", re.compile(r"/families/(\d+)/children"), "h_family_child_create", "session"),
    ("POST", re.compile(r"/children/(\d+)/rename"), "h_child_rename", "session"),
    ("POST", re.compile(r"/families/(\d+)/parents"), "h_family_parent_create", "session"),
    ("POST", re.compile(r"/families/(\d+)/pairing-codes"), "h_family_code_create", "session"),
    ("GET", re.compile(r"/devices/(\d+)"), "h_device_get", "session"),
    ("POST", re.compile(r"/devices/(\d+)/rename"), "h_device_rename", "session"),
    ("POST", re.compile(r"/devices/(\d+)/revoke"), "h_device_revoke", "session"),
    ("GET", re.compile(r"/admins"), "h_admins_get", "superadmin"),
    ("POST", re.compile(r"/admins"), "h_admins_post", "superadmin"),
    ("POST", re.compile(r"/admins/(\d+)/action"), "h_admin_action", "superadmin"),
    ("GET", re.compile(r"/audit"), "h_audit_get", "session"),
    ("GET", re.compile(r"/account"), "h_account_get", "session"),
    ("POST", re.compile(r"/account/password"), "h_account_password_post", "session"),
]


class KidsAdminServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, server_address, config, api=None):
        self.config = config
        self.state = StateStore(config.state_path)
        self.api = api or KidsApiClient(config.kids_api_url, config.admin_token)
        self.dummy_hash = hash_password("timing-equalisation-dummy-password")
        super().__init__(server_address, Handler)


def create_server(config, host="127.0.0.1", port=8097, api=None):
    return KidsAdminServer((host, port), config, api=api)
