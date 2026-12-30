"""HTTP API for KidsHome remote (kids-api): stdlib only, one process."""

import hashlib
import hmac
import json
import logging
import re
import secrets
import sqlite3
import threading
import time
from dataclasses import dataclass
from datetime import timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

from . import __version__
from .db import (
    AUDIT_RETENTION_DAYS,
    DEFAULT_SYNC_INTERVAL,
    PAIRING_CODE_TTL_MINUTES,
    SYNC_INTERVALS,
    audit,
    connect,
    init_db,
    now_iso,
    prune_audit,
    to_iso,
    utc_now,
    write_tx,
)
from .policy import PolicyError, default_policy, validate_policy_payload

logger = logging.getLogger("kids_api")

MAX_STR = 255
CODE_RE = re.compile(r"^[A-Za-z0-9-]{4,64}$")
CLIENT_UUID_RE = re.compile(r"^[A-Za-z0-9._:-]{4,64}$")
LOGIN_RE = re.compile(r"^[A-Za-z0-9._@-]{2,64}$")
AUDIT_ACTION_RE = re.compile(r"^[a-z][a-z0-9_.]{2,63}$")
ALLOWED_ROLES = ("superadmin", "support")
ALLOWED_REQUEST_STATUSES = ("pending", "approved", "rejected")


@dataclass
class Config:
    db_path: str
    bot_token: str = ""
    admin_token: str = ""
    max_body_bytes: int = 128 * 1024
    pairing_code_ttl_minutes: int = PAIRING_CODE_TTL_MINUTES
    audit_retention_days: int = AUDIT_RETENTION_DAYS
    max_pending_requests: int = 50


class ApiError(Exception):
    def __init__(self, status, code, message):
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message


def hash_secret(value):
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


def req_str(data, key, max_len=MAX_STR, required=False, default=""):
    if key not in data or data[key] is None:
        if required:
            raise ApiError(400, "invalid_request", "%s is required" % key)
        return default
    value = data[key]
    if not isinstance(value, str):
        raise ApiError(400, "invalid_request", "%s must be a string" % key)
    if len(value) > max_len:
        raise ApiError(400, "invalid_request", "%s is too long" % key)
    if required and not value.strip():
        raise ApiError(400, "invalid_request", "%s must not be empty" % key)
    return value


def req_int(data, key, required=False, default=None, min_value=None, max_value=None):
    if key not in data or data[key] is None:
        if required:
            raise ApiError(400, "invalid_request", "%s is required" % key)
        return default
    value = data[key]
    if isinstance(value, bool) or not isinstance(value, int):
        raise ApiError(400, "invalid_request", "%s must be an integer" % key)
    if min_value is not None and value < min_value:
        raise ApiError(400, "invalid_request", "%s is out of range" % key)
    if max_value is not None and value > max_value:
        raise ApiError(400, "invalid_request", "%s is out of range" % key)
    return value


def req_bool(data, key, required=False, default=None):
    if key not in data or data[key] is None:
        if required:
            raise ApiError(400, "invalid_request", "%s is required" % key)
        return default
    value = data[key]
    if not isinstance(value, bool):
        raise ApiError(400, "invalid_request", "%s must be a boolean" % key)
    return value


def q_int(query, key, default=None, min_value=None, max_value=None):
    values = query.get(key)
    if not values:
        return default
    try:
        value = int(values[0])
    except (TypeError, ValueError):
        raise ApiError(400, "invalid_request", "%s must be an integer" % key)
    if min_value is not None and value < min_value:
        raise ApiError(400, "invalid_request", "%s is out of range" % key)
    if max_value is not None and value > max_value:
        raise ApiError(400, "invalid_request", "%s is out of range" % key)
    return value


def q_str(query, key, default=""):
    values = query.get(key)
    if not values:
        return default
    value = values[0]
    if len(value) > 128:
        raise ApiError(400, "invalid_request", "%s is too long" % key)
    return value


def device_public(row):
    data = dict(row)
    data.pop("token_hash", None)
    return data


class Handler(BaseHTTPRequestHandler):
    server_version = "kids-api"
    sys_version = ""

    def do_GET(self):
        self._dispatch("GET")

    def do_POST(self):
        self._dispatch("POST")

    def do_PUT(self):
        self._dispatch("PUT")

    def do_PATCH(self):
        self._dispatch("PATCH")

    def do_DELETE(self):
        self._dispatch("DELETE")

    def log_message(self, fmt, *args):
        logger.info("%s - %s", self.address_string(), fmt % args)

    # ---- plumbing ----

    def _dispatch(self, method):
        self._conn = None
        self.device = None
        self.actor_type = None
        try:
            self._maybe_prune()
            parsed = urlparse(self.path)
            path = parsed.path or "/"
            if len(path) > 1 and path.endswith("/"):
                path = path[:-1]
            query = parse_qs(parsed.query)
            matched_path = False
            for route_method, pattern, handler_name, auth, local_only in ROUTES:
                match = pattern.fullmatch(path)
                if not match:
                    continue
                matched_path = True
                if route_method != method:
                    continue
                self._authorize(auth, local_only)
                getattr(self, handler_name)(match, query)
                return
            if matched_path:
                raise ApiError(405, "method_not_allowed", "Method not allowed")
            raise ApiError(404, "not_found", "Not found")
        except ApiError as exc:
            self._send_error(exc.status, exc.code, exc.message)
        except Exception:
            logger.exception("Unhandled error on %s %s", method, urlparse(self.path).path)
            self._send_error(500, "internal_error", "Internal server error")
        finally:
            if self._conn is not None:
                try:
                    self._conn.close()
                except Exception:
                    pass

    def _maybe_prune(self):
        srv = self.server
        now = time.monotonic()
        if now - srv.last_prune < 3600:
            return
        with srv.prune_lock:
            if now - srv.last_prune < 3600:
                return
            srv.last_prune = now
        try:
            conn = connect(srv.config.db_path)
            try:
                prune_audit(conn, srv.config.audit_retention_days)
            finally:
                conn.close()
        except Exception:
            logger.exception("Audit prune failed")

    def _authorize(self, kind, local_only):
        if local_only and self.client_address[0] not in (
            "127.0.0.1", "::1", "::ffff:127.0.0.1"
        ):
            raise ApiError(403, "forbidden", "Available from localhost only")
        if kind == "none":
            return
        token = self._bearer_token()
        if kind == "device":
            if not token:
                raise ApiError(401, "unauthorized", "Bearer token required")
            row = self._db().execute(
                "SELECT * FROM devices WHERE token_hash = ? AND revoked_at IS NULL",
                (hash_secret(token),),
            ).fetchone()
            if row is None:
                raise ApiError(401, "unauthorized", "Invalid device token")
            self.device = dict(row)
            return
        if kind == "internal":
            if not token:
                raise ApiError(401, "unauthorized", "Bearer token required")
            cfg = self.server.config
            actor = None
            for name, expected in (("bot", cfg.bot_token), ("admin", cfg.admin_token)):
                if expected and self._token_matches(token, expected):
                    actor = name
                    break
            if actor is None:
                raise ApiError(401, "unauthorized", "Invalid internal token")
            self.actor_type = actor
            return
        raise ApiError(500, "internal_error", "Unknown auth mode")

    @staticmethod
    def _token_matches(token, expected):
        try:
            return hmac.compare_digest(token, expected)
        except TypeError:
            return False

    def _bearer_token(self):
        header = self.headers.get("Authorization") or ""
        parts = header.split(None, 1)
        if len(parts) == 2 and parts[0].lower() == "bearer":
            return parts[1].strip()
        return ""

    def _db(self):
        if self._conn is None:
            self._conn = connect(self.server.config.db_path)
        return self._conn

    def _read_json(self, required=True):
        length_header = self.headers.get("Content-Length")
        if length_header is None:
            if required:
                raise ApiError(400, "invalid_json", "Request body must be a JSON object")
            return {}
        try:
            length = int(length_header)
        except ValueError:
            raise ApiError(400, "invalid_json", "Invalid Content-Length")
        if length < 0:
            raise ApiError(400, "invalid_json", "Invalid Content-Length")
        if length > self.server.config.max_body_bytes:
            self.close_connection = True
            raise ApiError(413, "payload_too_large", "Request body is too large")
        raw = self.rfile.read(length) if length else b""
        if not raw.strip():
            if required:
                raise ApiError(400, "invalid_json", "Request body must be a JSON object")
            return {}
        try:
            data = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, ValueError):
            raise ApiError(400, "invalid_json", "Request body is not valid JSON")
        if not isinstance(data, dict):
            raise ApiError(400, "invalid_json", "JSON object expected")
        return data

    def _json(self, status, payload, headers=None):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        if headers:
            for key, value in headers.items():
                self.send_header(key, value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _send_error(self, status, code, message):
        try:
            self._json(status, {"error": {"code": code, "message": message}})
        except Exception:
            logger.exception("Failed to send error response")

    @staticmethod
    def _require_family(conn, family_id):
        row = conn.execute("SELECT id FROM families WHERE id=?", (family_id,)).fetchone()
        if row is None:
            raise ApiError(404, "not_found", "Family not found")
        return row

    def _require_admin_actor(self):
        if self.actor_type != "admin":
            raise ApiError(403, "forbidden", "Admin token required")

    # ---- public / device ----

    def h_healthz(self, match, query):
        self._json(200, {
            "status": "ok",
            "service": "kids-api",
            "version": __version__,
            "time": now_iso(),
        })

    def h_health(self, match, query):
        self._json(200, {"status": "ok", "service": "kids-api"})

    def h_enroll(self, match, query):
        data = self._read_json()
        code = req_str(data, "code", max_len=64, required=True).strip()
        if not CODE_RE.fullmatch(code):
            raise ApiError(400, "invalid_request", "code has invalid format")
        device_name = req_str(data, "device_name", max_len=120, required=False, default="")
        app_version = req_str(data, "app_version", max_len=64, required=False, default="")
        now = now_iso()
        code_hash = hash_secret(code)
        conn = self._db()
        with write_tx(conn):
            row = conn.execute(
                "SELECT * FROM pairing_codes WHERE code_hash = ?", (code_hash,)
            ).fetchone()
            if row is None or row["used_at"] is not None:
                raise ApiError(404, "invalid_code", "Pairing code not found or already used")
            if row["expires_at"] <= now:
                raise ApiError(410, "code_expired", "Pairing code has expired")
            token = secrets.token_urlsafe(32)
            name = device_name or row["device_name"] or ""
            cur = conn.execute(
                "INSERT INTO devices(family_id, child_id, name, token_hash, policy_version,"
                " online_access_enabled, sync_interval_minutes, app_version, created_at)"
                " VALUES(?,?,?,?,?,?,?,?,?)",
                (
                    row["family_id"], row["child_id"], name, hash_secret(token), 1, 0,
                    DEFAULT_SYNC_INTERVAL, app_version, now,
                ),
            )
            device_id = cur.lastrowid
            payload = default_policy(DEFAULT_SYNC_INTERVAL)
            conn.execute(
                "INSERT INTO policies(device_id, version, payload_json, created_at, created_by)"
                " VALUES(?,?,?,?,?)",
                (device_id, 1, json.dumps(payload, ensure_ascii=False, sort_keys=True), now, "system"),
            )
            conn.execute(
                "UPDATE pairing_codes SET used_at = ?, device_id = ? WHERE id = ?",
                (now, device_id, row["id"]),
            )
            audit(conn, "device", device_id, "device.enroll", row["family_id"], "device",
                  device_id, {"app_version": app_version, "pairing_code_id": row["id"]}, now)
        self._json(201, {
            "device_id": device_id,
            "token": token,
            "policy_version": 1,
            "sync_interval_minutes": DEFAULT_SYNC_INTERVAL,
            "server_time": now,
        })

    def h_sync(self, match, query):
        data = self._read_json()
        device = self.device
        req_int(data, "policy_version", required=False, default=0, min_value=0, max_value=10 ** 9)
        vpn_state = req_str(data, "vpn_state", max_len=64, required=False, default="")
        do_state = req_str(data, "do_state", max_len=64, required=False, default="")
        app_version = req_str(data, "app_version", max_len=64, required=False, default="")
        pending = data.get("pending_requests", [])
        if pending is None:
            pending = []
        if not isinstance(pending, list) or len(pending) > self.server.config.max_pending_requests:
            raise ApiError(
                400, "invalid_request",
                "pending_requests must be a list of at most %d items"
                % self.server.config.max_pending_requests,
            )
        normalized = []
        seen = set()
        for index, item in enumerate(pending):
            if not isinstance(item, dict):
                raise ApiError(400, "invalid_request", "pending_requests[%d] must be an object" % index)
            client_uuid = req_str(item, "client_uuid", max_len=64, required=True).strip()
            if not CLIENT_UUID_RE.fullmatch(client_uuid):
                raise ApiError(400, "invalid_request",
                               "pending_requests[%d].client_uuid has invalid format" % index)
            if client_uuid in seen:
                continue
            seen.add(client_uuid)
            package_name = req_str(item, "package_name", max_len=255, required=True).strip()
            activity_name = req_str(item, "activity_name", max_len=255, required=False, default="")
            minutes = req_int(item, "minutes", required=False, default=0, min_value=0, max_value=1440)
            message = req_str(item, "message", max_len=500, required=False, default="")
            normalized.append((client_uuid, package_name, activity_name, minutes, message))
        now = now_iso()
        conn = self._db()
        with write_tx(conn):
            conn.execute(
                "UPDATE devices SET last_sync_at=?, vpn_state=?, do_state=?,"
                " app_version=CASE WHEN ?!='' THEN ? ELSE app_version END WHERE id=?",
                (now, vpn_state, do_state, app_version, app_version, device["id"]),
            )
            for client_uuid, package_name, activity_name, minutes, message in normalized:
                existing = conn.execute(
                    "SELECT id FROM time_requests WHERE client_uuid=?", (client_uuid,)
                ).fetchone()
                if existing is None:
                    conn.execute(
                        "INSERT INTO time_requests(client_uuid, family_id, device_id, child_id,"
                        " package_name, activity_name, minutes, message, status, created_at)"
                        " VALUES(?,?,?,?,?,?,?,?, 'pending', ?)",
                        (client_uuid, device["family_id"], device["id"], device["child_id"],
                         package_name, activity_name, minutes, message, now),
                    )
            dev = conn.execute("SELECT * FROM devices WHERE id=?", (device["id"],)).fetchone()
            pol = conn.execute(
                "SELECT version, payload_json FROM policies WHERE device_id=?"
                " ORDER BY version DESC LIMIT 1", (device["id"],)
            ).fetchone()
            decisions = []
            for client_uuid, *_ in normalized:
                tr = conn.execute(
                    "SELECT client_uuid, status, granted_minutes, decided_at FROM time_requests"
                    " WHERE client_uuid=? AND device_id=?", (client_uuid, device["id"])
                ).fetchone()
                if tr is not None:
                    decisions.append({
                        "client_uuid": tr["client_uuid"],
                        "status": tr["status"],
                        "granted_minutes": tr["granted_minutes"],
                        "decided_at": tr["decided_at"],
                    })
            payload = json.loads(pol["payload_json"]) if pol is not None else None
            version = pol["version"] if pol is not None else 0
        self._json(200, {
            "policy_version": version,
            "policy": payload,
            "decisions": decisions,
            "sync_interval_minutes": dev["sync_interval_minutes"],
            "server_time": now,
        })

    def h_unenroll(self, match, query):
        self._read_json(required=False)
        device = self.device
        now = now_iso()
        conn = self._db()
        with write_tx(conn):
            conn.execute(
                "UPDATE devices SET revoked_at=? WHERE id=? AND revoked_at IS NULL",
                (now, device["id"]),
            )
            audit(conn, "device", device["id"], "device.unenroll", device["family_id"],
                  "device", device["id"], {}, now)
        self._json(200, {"status": "ok"})

    # ---- internal: parent requests ----

    def h_parent_request_create(self, match, query):
        data = self._read_json()
        max_user_id = req_str(data, "max_user_id", max_len=64, required=True).strip()
        display_name = req_str(data, "display_name", max_len=120, required=False, default="")
        now = now_iso()
        conn = self._db()
        created = False
        with write_tx(conn):
            existing = conn.execute(
                "SELECT * FROM parent_requests WHERE max_user_id=? AND status='pending'"
                " ORDER BY id DESC LIMIT 1", (max_user_id,)
            ).fetchone()
            if existing is not None:
                row = existing
            else:
                cur = conn.execute(
                    "INSERT INTO parent_requests(max_user_id, display_name, status, created_at)"
                    " VALUES(?,?, 'pending', ?)", (max_user_id, display_name, now)
                )
                request_id = cur.lastrowid
                audit(conn, self.actor_type, None, "parent_request.created", None,
                      "parent_request", request_id, {"max_user_id": max_user_id}, now)
                row = conn.execute(
                    "SELECT * FROM parent_requests WHERE id=?", (request_id,)
                ).fetchone()
                created = True
        self._json(201 if created else 200, dict(row))

    def h_parent_requests_list(self, match, query):
        status = q_str(query, "status", "")
        max_user_id = q_str(query, "max_user_id", "")
        limit = q_int(query, "limit", default=100, min_value=1, max_value=500)
        conditions = []
        params = []
        if status:
            if status not in ALLOWED_REQUEST_STATUSES:
                raise ApiError(400, "invalid_request", "status must be one of %s"
                               % (ALLOWED_REQUEST_STATUSES,))
            conditions.append("status=?")
            params.append(status)
        if max_user_id:
            conditions.append("max_user_id=?")
            params.append(max_user_id)
        sql = "SELECT * FROM parent_requests"
        if conditions:
            sql += " WHERE " + " AND ".join(conditions)
        sql += " ORDER BY id DESC LIMIT ?"
        params.append(limit)
        rows = self._db().execute(sql, params).fetchall()
        self._json(200, {"items": [dict(r) for r in rows]})

    def h_parent_request_decide(self, match, query):
        request_id = int(match.group(1))
        data = self._read_json()
        decision = req_str(data, "decision", max_len=16, required=True)
        if decision not in ("approved", "rejected"):
            raise ApiError(400, "invalid_request", "decision must be approved or rejected")
        family_id = req_int(data, "family_id", required=False, default=None, min_value=1)
        note = req_str(data, "note", max_len=500, required=False, default="")
        actor_id = req_str(data, "actor_id", max_len=128, required=False, default="") or None
        now = now_iso()
        conn = self._db()
        parent_id = None
        with write_tx(conn):
            req = conn.execute(
                "SELECT * FROM parent_requests WHERE id=?", (request_id,)
            ).fetchone()
            if req is None:
                raise ApiError(404, "not_found", "Parent request not found")
            if req["status"] != "pending":
                raise ApiError(409, "already_decided", "Parent request is already decided")
            if decision == "approved":
                existing_parent = conn.execute(
                    "SELECT id, family_id FROM parents WHERE max_user_id=?",
                    (req["max_user_id"],),
                ).fetchone()
                if family_id is not None:
                    self._require_family(conn, family_id)
                elif existing_parent is not None:
                    family_id = existing_parent["family_id"]
                else:
                    family_name = req["display_name"] or ("Семья " + req["max_user_id"])
                    cur = conn.execute(
                        "INSERT INTO families(name, created_at) VALUES(?,?)",
                        (family_name, now),
                    )
                    family_id = cur.lastrowid
                    audit(conn, self.actor_type, actor_id, "family.created", family_id,
                          "family", family_id, {"name": family_name}, now)
                if existing_parent is None:
                    cur = conn.execute(
                        "INSERT INTO parents(family_id, max_user_id, display_name, created_at)"
                        " VALUES(?,?,?,?)",
                        (family_id, req["max_user_id"], req["display_name"], now),
                    )
                    parent_id = cur.lastrowid
                    audit(conn, self.actor_type, actor_id, "parent.created", family_id,
                          "parent", parent_id, {"max_user_id": req["max_user_id"]}, now)
                else:
                    parent_id = existing_parent["id"]
                conn.execute(
                    "UPDATE parent_requests SET status='approved', family_id=?, decided_by=?,"
                    " decided_at=?, note=? WHERE id=?",
                    (family_id, actor_id or self.actor_type, now, note, request_id),
                )
            else:
                conn.execute(
                    "UPDATE parent_requests SET status='rejected', decided_by=?, decided_at=?,"
                    " note=? WHERE id=?",
                    (actor_id or self.actor_type, now, note, request_id),
                )
            audit(conn, self.actor_type, actor_id, "parent_request." + decision,
                  family_id if decision == "approved" else None, "parent_request",
                  request_id, {"max_user_id": req["max_user_id"]}, now)
            row = conn.execute(
                "SELECT * FROM parent_requests WHERE id=?", (request_id,)
            ).fetchone()
        self._json(200, {
            "id": row["id"],
            "status": row["status"],
            "family_id": row["family_id"],
            "parent_id": parent_id,
        })

    # ---- internal: families, parents, children ----

    def h_families_list(self, match, query):
        rows = self._db().execute("SELECT * FROM families ORDER BY id").fetchall()
        self._json(200, {"items": [dict(r) for r in rows]})

    def h_family_create(self, match, query):
        data = self._read_json()
        name = req_str(data, "name", max_len=120, required=True).strip()
        now = now_iso()
        conn = self._db()
        with write_tx(conn):
            cur = conn.execute(
                "INSERT INTO families(name, created_at) VALUES(?,?)", (name, now)
            )
            family_id = cur.lastrowid
            audit(conn, self.actor_type, None, "family.created", family_id, "family",
                  family_id, {"name": name}, now)
        self._json(201, {"id": family_id, "name": name, "created_at": now})

    def h_family_get(self, match, query):
        family_id = int(match.group(1))
        row = self._db().execute(
            "SELECT * FROM families WHERE id=?", (family_id,)
        ).fetchone()
        if row is None:
            raise ApiError(404, "not_found", "Family not found")
        self._json(200, dict(row))

    def h_parents_list(self, match, query):
        family_id = int(match.group(1))
        conn = self._db()
        self._require_family(conn, family_id)
        rows = conn.execute(
            "SELECT * FROM parents WHERE family_id=? ORDER BY id", (family_id,)
        ).fetchall()
        self._json(200, {"items": [dict(r) for r in rows]})

    def h_parent_by_max_user(self, match, query):
        max_user_id = q_str(query, "max_user_id", "").strip()
        if not max_user_id:
            raise ApiError(400, "invalid_request", "max_user_id is required")
        row = self._db().execute(
            "SELECT p.id AS parent_id, p.family_id, p.max_user_id, p.display_name,"
            " p.created_at AS parent_created_at, f.name AS family_name"
            " FROM parents p JOIN families f ON f.id = p.family_id"
            " WHERE p.max_user_id = ?", (max_user_id,)
        ).fetchone()
        if row is None:
            raise ApiError(404, "not_found", "Parent not found")
        self._json(200, dict(row))

    def h_parent_create(self, match, query):
        family_id = int(match.group(1))
        data = self._read_json()
        max_user_id = req_str(data, "max_user_id", max_len=64, required=True).strip()
        display_name = req_str(data, "display_name", max_len=120, required=False, default="")
        now = now_iso()
        conn = self._db()
        with write_tx(conn):
            self._require_family(conn, family_id)
            exists = conn.execute(
                "SELECT id FROM parents WHERE max_user_id=?", (max_user_id,)
            ).fetchone()
            if exists is not None:
                raise ApiError(409, "conflict", "Parent with this max_user_id already exists")
            cur = conn.execute(
                "INSERT INTO parents(family_id, max_user_id, display_name, created_at)"
                " VALUES(?,?,?,?)", (family_id, max_user_id, display_name, now)
            )
            parent_id = cur.lastrowid
            audit(conn, self.actor_type, None, "parent.created", family_id, "parent",
                  parent_id, {"max_user_id": max_user_id}, now)
        self._json(201, {
            "id": parent_id,
            "family_id": family_id,
            "max_user_id": max_user_id,
            "display_name": display_name,
            "created_at": now,
        })

    def h_children_list(self, match, query):
        family_id = int(match.group(1))
        conn = self._db()
        self._require_family(conn, family_id)
        rows = conn.execute(
            "SELECT * FROM children WHERE family_id=? ORDER BY id", (family_id,)
        ).fetchall()
        self._json(200, {"items": [dict(r) for r in rows]})

    def h_child_create(self, match, query):
        family_id = int(match.group(1))
        data = self._read_json()
        name = req_str(data, "name", max_len=120, required=True).strip()
        now = now_iso()
        conn = self._db()
        with write_tx(conn):
            self._require_family(conn, family_id)
            cur = conn.execute(
                "INSERT INTO children(family_id, name, created_at) VALUES(?,?,?)",
                (family_id, name, now),
            )
            child_id = cur.lastrowid
            audit(conn, self.actor_type, None, "child.created", family_id, "child",
                  child_id, {"name": name}, now)
        self._json(201, {
            "id": child_id,
            "family_id": family_id,
            "name": name,
            "created_at": now,
        })

    def h_child_patch(self, match, query):
        child_id = int(match.group(1))
        data = self._read_json()
        name = req_str(data, "name", max_len=120, required=True).strip()
        now = now_iso()
        conn = self._db()
        with write_tx(conn):
            row = conn.execute(
                "SELECT * FROM children WHERE id=?", (child_id,)
            ).fetchone()
            if row is None:
                raise ApiError(404, "not_found", "Child not found")
            conn.execute("UPDATE children SET name=? WHERE id=?", (name, child_id))
            audit(conn, self.actor_type, None, "child.updated", row["family_id"], "child",
                  child_id, {"name": name}, now)
        self._json(200, {
            "id": child_id,
            "family_id": row["family_id"],
            "name": name,
            "created_at": row["created_at"],
        })

    # ---- internal: devices ----

    def h_devices_list(self, match, query):
        family_id = int(match.group(1))
        conn = self._db()
        self._require_family(conn, family_id)
        rows = conn.execute(
            "SELECT * FROM devices WHERE family_id=? ORDER BY id", (family_id,)
        ).fetchall()
        self._json(200, {"items": [device_public(r) for r in rows]})

    def h_device_get(self, match, query):
        device_id = int(match.group(1))
        row = self._db().execute(
            "SELECT * FROM devices WHERE id=?", (device_id,)
        ).fetchone()
        if row is None:
            raise ApiError(404, "not_found", "Device not found")
        self._json(200, device_public(row))

    def h_device_patch(self, match, query):
        device_id = int(match.group(1))
        data = self._read_json()
        conn = self._db()
        now = now_iso()
        with write_tx(conn):
            row = conn.execute(
                "SELECT * FROM devices WHERE id=?", (device_id,)
            ).fetchone()
            if row is None:
                raise ApiError(404, "not_found", "Device not found")
            updates = {}
            if "name" in data:
                updates["name"] = req_str(data, "name", max_len=120, required=False, default="")
            if "child_id" in data:
                child_id = data.get("child_id")
                if child_id is not None:
                    if isinstance(child_id, bool) or not isinstance(child_id, int):
                        raise ApiError(400, "invalid_request",
                                       "child_id must be an integer or null")
                    child = conn.execute(
                        "SELECT id FROM children WHERE id=? AND family_id=?",
                        (child_id, row["family_id"]),
                    ).fetchone()
                    if child is None:
                        raise ApiError(400, "invalid_request",
                                       "child_id does not belong to the device family")
                updates["child_id"] = child_id
            if "sync_interval_minutes" in data:
                interval = req_int(data, "sync_interval_minutes", required=True,
                                   min_value=15, max_value=240)
                if interval not in SYNC_INTERVALS:
                    raise ApiError(400, "invalid_request",
                                   "sync_interval_minutes must be one of %s"
                                   % (SYNC_INTERVALS,))
                updates["sync_interval_minutes"] = interval
            if "online_access_enabled" in data:
                online = req_bool(data, "online_access_enabled", required=True)
                updates["online_access_enabled"] = 1 if online else 0
            if not updates:
                raise ApiError(400, "invalid_request", "No supported fields to update")
            policy_fields = {}
            if "sync_interval_minutes" in updates:
                policy_fields["sync_interval_minutes"] = updates["sync_interval_minutes"]
            if "online_access_enabled" in updates:
                policy_fields["online_access_enabled"] = bool(updates["online_access_enabled"])
            new_version = None
            if policy_fields:
                latest = conn.execute(
                    "SELECT version, payload_json FROM policies WHERE device_id=?"
                    " ORDER BY version DESC LIMIT 1", (device_id,)
                ).fetchone()
                if latest is not None:
                    payload = json.loads(latest["payload_json"])
                    payload.update(policy_fields)
                    new_version = latest["version"] + 1
                    conn.execute(
                        "INSERT INTO policies(device_id, version, payload_json, created_at,"
                        " created_by) VALUES(?,?,?,?,?)",
                        (device_id, new_version,
                         json.dumps(payload, ensure_ascii=False, sort_keys=True),
                         now, self.actor_type),
                    )
                    updates["policy_version"] = new_version
            columns = ", ".join("%s=?" % key for key in updates)
            conn.execute(
                "UPDATE devices SET %s WHERE id=?" % columns,
                list(updates.values()) + [device_id],
            )
            audit(conn, self.actor_type, None, "device.updated", row["family_id"], "device",
                  device_id, {"fields": sorted(updates.keys()), "policy_version": new_version},
                  now)
            row = conn.execute(
                "SELECT * FROM devices WHERE id=?", (device_id,)
            ).fetchone()
        self._json(200, device_public(row))

    def h_device_revoke(self, match, query):
        device_id = int(match.group(1))
        conn = self._db()
        now = now_iso()
        with write_tx(conn):
            row = conn.execute(
                "SELECT * FROM devices WHERE id=?", (device_id,)
            ).fetchone()
            if row is None:
                raise ApiError(404, "not_found", "Device not found")
            if row["revoked_at"] is None:
                conn.execute("UPDATE devices SET revoked_at=? WHERE id=?", (now, device_id))
                audit(conn, self.actor_type, None, "device.revoked", row["family_id"], "device",
                      device_id, {}, now)
        self._json(200, {
            "status": "ok",
            "device_id": device_id,
            "revoked_at": row["revoked_at"] or now,
        })

    # ---- internal: pairing codes ----

    def h_pairing_code_create(self, match, query):
        family_id = int(match.group(1))
        data = self._read_json()
        child_id = req_int(data, "child_id", required=False, default=None, min_value=1)
        device_name = req_str(data, "device_name", max_len=120, required=False, default="")
        conn = self._db()
        now_dt = utc_now()
        now = to_iso(now_dt)
        ttl = self.server.config.pairing_code_ttl_minutes
        expires_at = to_iso(now_dt + timedelta(minutes=ttl))
        with write_tx(conn):
            self._require_family(conn, family_id)
            if child_id is not None:
                child = conn.execute(
                    "SELECT id FROM children WHERE id=? AND family_id=?",
                    (child_id, family_id),
                ).fetchone()
                if child is None:
                    raise ApiError(400, "invalid_request",
                                   "child_id does not belong to this family")
            code = None
            code_id = None
            for _ in range(8):
                candidate = "%08d" % secrets.randbelow(10 ** 8)
                try:
                    cur = conn.execute(
                        "INSERT INTO pairing_codes(code_hash, family_id, child_id, device_name,"
                        " created_by, created_at, expires_at) VALUES(?,?,?,?,?,?,?)",
                        (hash_secret(candidate), family_id, child_id, device_name,
                         self.actor_type, now, expires_at),
                    )
                except sqlite3.IntegrityError:
                    continue
                code = candidate
                code_id = cur.lastrowid
                break
            if code is None:
                raise ApiError(500, "internal_error", "Could not allocate a pairing code")
            audit(conn, self.actor_type, None, "pairing_code.created", family_id,
                  "pairing_code", code_id,
                  {"device_name": device_name, "child_id": child_id}, now)
        self._json(201, {
            "id": code_id,
            "code": code,
            "expires_at": expires_at,
            "ttl_minutes": ttl,
        })

    def h_pairing_codes_list(self, match, query):
        family_id = int(match.group(1))
        conn = self._db()
        self._require_family(conn, family_id)
        rows = conn.execute(
            "SELECT id, family_id, child_id, device_name, created_by, created_at,"
            " expires_at, used_at, device_id FROM pairing_codes WHERE family_id=?"
            " ORDER BY id DESC LIMIT 200", (family_id,)
        ).fetchall()
        self._json(200, {"items": [dict(r) for r in rows]})

    # ---- internal: policies ----

    def h_policy_get(self, match, query):
        device_id = int(match.group(1))
        conn = self._db()
        device = conn.execute(
            "SELECT id FROM devices WHERE id=?", (device_id,)
        ).fetchone()
        if device is None:
            raise ApiError(404, "not_found", "Device not found")
        pol = conn.execute(
            "SELECT * FROM policies WHERE device_id=? ORDER BY version DESC LIMIT 1",
            (device_id,),
        ).fetchone()
        if pol is None:
            self._json(200, {
                "device_id": device_id, "version": 0, "payload": None,
                "created_at": None, "created_by": None,
            })
            return
        self._json(200, {
            "device_id": device_id,
            "version": pol["version"],
            "payload": json.loads(pol["payload_json"]),
            "created_at": pol["created_at"],
            "created_by": pol["created_by"],
        })

    def h_policy_put(self, match, query):
        device_id = int(match.group(1))
        data = self._read_json()
        payload = data.get("payload")
        if payload is None:
            raise ApiError(400, "invalid_request", "payload is required")
        conn = self._db()
        now = now_iso()
        with write_tx(conn):
            device = conn.execute(
                "SELECT * FROM devices WHERE id=?", (device_id,)
            ).fetchone()
            if device is None:
                raise ApiError(404, "not_found", "Device not found")
            try:
                normalized = validate_policy_payload(
                    payload, default_sync_interval=device["sync_interval_minutes"]
                )
            except PolicyError as error:
                raise ApiError(400, "invalid_policy", str(error))
            latest = conn.execute(
                "SELECT COALESCE(MAX(version), 0) AS v FROM policies WHERE device_id=?",
                (device_id,),
            ).fetchone()
            version = int(latest["v"]) + 1
            conn.execute(
                "INSERT INTO policies(device_id, version, payload_json, created_at, created_by)"
                " VALUES(?,?,?,?,?)",
                (device_id, version,
                 json.dumps(normalized, ensure_ascii=False, sort_keys=True), now,
                 self.actor_type),
            )
            conn.execute(
                "UPDATE devices SET policy_version=?, online_access_enabled=?,"
                " sync_interval_minutes=? WHERE id=?",
                (version, 1 if normalized["online_access_enabled"] else 0,
                 normalized["sync_interval_minutes"], device_id),
            )
            audit(conn, self.actor_type, None, "policy.updated", device["family_id"], "policy",
                  version, {"device_id": device_id, "version": version}, now)
        self._json(200, {"device_id": device_id, "version": version, "created_at": now})

    # ---- internal: time requests ----

    def h_time_requests_list(self, match, query):
        status = q_str(query, "status", "")
        family_id = q_int(query, "family_id", default=None, min_value=1)
        device_id = q_int(query, "device_id", default=None, min_value=1)
        limit = q_int(query, "limit", default=100, min_value=1, max_value=500)
        sql = "SELECT * FROM time_requests WHERE 1=1"
        params = []
        if status:
            if status not in ALLOWED_REQUEST_STATUSES:
                raise ApiError(400, "invalid_request",
                               "status must be one of %s" % (ALLOWED_REQUEST_STATUSES,))
            sql += " AND status=?"
            params.append(status)
        if family_id is not None:
            sql += " AND family_id=?"
            params.append(family_id)
        if device_id is not None:
            sql += " AND device_id=?"
            params.append(device_id)
        sql += " ORDER BY id DESC LIMIT ?"
        params.append(limit)
        rows = self._db().execute(sql, params).fetchall()
        self._json(200, {"items": [dict(r) for r in rows]})

    def h_time_request_decide(self, match, query):
        request_id = int(match.group(1))
        data = self._read_json()
        decision = req_str(data, "decision", max_len=16, required=True)
        if decision not in ("approved", "rejected"):
            raise ApiError(400, "invalid_request", "decision must be approved or rejected")
        actor_id = req_str(data, "actor_id", max_len=128, required=False, default="") or None
        conn = self._db()
        now = now_iso()
        with write_tx(conn):
            row = conn.execute(
                "SELECT * FROM time_requests WHERE id=?", (request_id,)
            ).fetchone()
            if row is None:
                raise ApiError(404, "not_found", "Time request not found")
            if row["status"] != "pending":
                raise ApiError(409, "already_decided", "Time request is already decided")
            granted = None
            if decision == "approved":
                granted = req_int(data, "granted_minutes", required=False,
                                  default=row["minutes"], min_value=0, max_value=1440)
            conn.execute(
                "UPDATE time_requests SET status=?, granted_minutes=?, decided_by=?,"
                " decided_at=? WHERE id=?",
                (decision, granted, actor_id or self.actor_type, now, request_id),
            )
            audit(conn, self.actor_type, actor_id, "time_request." + decision,
                  row["family_id"], "time_request", request_id,
                  {"client_uuid": row["client_uuid"], "granted_minutes": granted}, now)
            row = conn.execute(
                "SELECT * FROM time_requests WHERE id=?", (request_id,)
            ).fetchone()
        self._json(200, dict(row))

    # ---- internal: admin users ----

    def h_admin_user_get(self, match, query):
        self._require_admin_actor()
        user_id = int(match.group(1))
        row = self._db().execute(
            "SELECT id, login, role, disabled, created_at,"
            " (totp_secret IS NOT NULL AND totp_secret != '') AS totp_enabled"
            " FROM admin_users WHERE id=?", (user_id,)
        ).fetchone()
        if row is None:
            raise ApiError(404, "not_found", "Admin user not found")
        item = dict(row)
        item["disabled"] = bool(item["disabled"])
        item["totp_enabled"] = bool(item["totp_enabled"])
        self._json(200, item)

    def h_admin_credentials_lookup(self, match, query):
        self._require_admin_actor()
        data = self._read_json()
        login = req_str(data, "login", max_len=64, required=True).strip()
        row = self._db().execute(
            "SELECT id, login, role, disabled, password_hash, totp_secret, created_at"
            " FROM admin_users WHERE login=?", (login,)
        ).fetchone()
        if row is None:
            raise ApiError(404, "not_found", "Admin user not found")
        item = dict(row)
        item["disabled"] = bool(item["disabled"])
        self._json(200, item)

    def h_admin_users_list(self, match, query):
        self._require_admin_actor()
        rows = self._db().execute(
            "SELECT id, login, role, disabled, created_at,"
            " (totp_secret IS NOT NULL AND totp_secret != '') AS totp_enabled"
            " FROM admin_users ORDER BY id"
        ).fetchall()
        items = []
        for row in rows:
            item = dict(row)
            item["totp_enabled"] = bool(item["totp_enabled"])
            items.append(item)
        self._json(200, {"items": items})

    def h_admin_user_create(self, match, query):
        self._require_admin_actor()
        data = self._read_json()
        login = req_str(data, "login", max_len=64, required=True).strip()
        if not LOGIN_RE.fullmatch(login):
            raise ApiError(400, "invalid_request", "login has invalid format")
        password_hash = req_str(data, "password_hash", max_len=255, required=True)
        totp_secret = req_str(data, "totp_secret", max_len=255, required=False, default="") or None
        role = req_str(data, "role", max_len=16, required=True)
        if role not in ALLOWED_ROLES:
            raise ApiError(400, "invalid_request", "role must be one of %s" % (ALLOWED_ROLES,))
        conn = self._db()
        now = now_iso()
        with write_tx(conn):
            exists = conn.execute(
                "SELECT id FROM admin_users WHERE login=?", (login,)
            ).fetchone()
            if exists is not None:
                raise ApiError(409, "conflict", "Admin user already exists")
            cur = conn.execute(
                "INSERT INTO admin_users(login, password_hash, totp_secret, role, disabled,"
                " created_at) VALUES(?,?,?,?,0,?)",
                (login, password_hash, totp_secret, role, now),
            )
            user_id = cur.lastrowid
            audit(conn, self.actor_type, None, "admin_user.created", None, "admin_user",
                  user_id, {"login": login, "role": role}, now)
        self._json(201, {
            "id": user_id,
            "login": login,
            "role": role,
            "disabled": False,
            "totp_enabled": bool(totp_secret),
            "created_at": now,
        })

    def h_admin_user_patch(self, match, query):
        self._require_admin_actor()
        user_id = int(match.group(1))
        data = self._read_json()
        conn = self._db()
        now = now_iso()
        with write_tx(conn):
            row = conn.execute(
                "SELECT * FROM admin_users WHERE id=?", (user_id,)
            ).fetchone()
            if row is None:
                raise ApiError(404, "not_found", "Admin user not found")
            updates = {}
            if "role" in data:
                role = req_str(data, "role", max_len=16, required=True)
                if role not in ALLOWED_ROLES:
                    raise ApiError(400, "invalid_request",
                                   "role must be one of %s" % (ALLOWED_ROLES,))
                updates["role"] = role
            if "disabled" in data:
                updates["disabled"] = 1 if req_bool(data, "disabled", required=True) else 0
            if "password_hash" in data:
                updates["password_hash"] = req_str(data, "password_hash", max_len=255,
                                                   required=True)
            if "totp_secret" in data:
                secret = data.get("totp_secret")
                if secret is None:
                    updates["totp_secret"] = None
                else:
                    updates["totp_secret"] = req_str(data, "totp_secret", max_len=255,
                                                     required=False, default="")
            if not updates:
                raise ApiError(400, "invalid_request", "No supported fields to update")
            columns = ", ".join("%s=?" % key for key in updates)
            conn.execute(
                "UPDATE admin_users SET %s WHERE id=?" % columns,
                list(updates.values()) + [user_id],
            )
            audit(conn, self.actor_type, None, "admin_user.updated", None, "admin_user",
                  user_id, {"fields": sorted(updates.keys())}, now)
            row = conn.execute(
                "SELECT * FROM admin_users WHERE id=?", (user_id,)
            ).fetchone()
        self._json(200, {
            "id": row["id"],
            "login": row["login"],
            "role": row["role"],
            "disabled": bool(row["disabled"]),
            "totp_enabled": bool(row["totp_secret"]),
            "created_at": row["created_at"],
        })

    # ---- internal: audit ----

    def h_audit_list(self, match, query):
        limit = q_int(query, "limit", default=50, min_value=1, max_value=200)
        family_id = q_int(query, "family_id", default=None, min_value=1)
        action = q_str(query, "action", "")
        sql = "SELECT * FROM audit_log WHERE 1=1"
        params = []
        if family_id is not None:
            sql += " AND family_id=?"
            params.append(family_id)
        if action:
            sql += " AND action LIKE ?"
            params.append(action + "%")
        sql += " ORDER BY id DESC LIMIT ?"
        params.append(limit)
        rows = self._db().execute(sql, params).fetchall()
        items = []
        for row in rows:
            item = dict(row)
            try:
                item["metadata"] = json.loads(item.pop("metadata_json") or "{}")
            except ValueError:
                item["metadata"] = {}
            items.append(item)
        self._json(200, {"items": items})

    def h_audit_create(self, match, query):
        self._require_admin_actor()
        data = self._read_json()
        actor_id = req_str(data, "actor_id", max_len=64, required=True).strip()
        action = req_str(data, "action", max_len=64, required=True).strip()
        if not AUDIT_ACTION_RE.fullmatch(action):
            raise ApiError(400, "invalid_request", "action has invalid format")
        family_id = req_int(data, "family_id", required=False, default=None, min_value=1)
        entity = req_str(data, "entity", max_len=64, required=False, default="") or None
        entity_id = req_str(data, "entity_id", max_len=64, required=False, default="") or None
        metadata = data.get("metadata", {})
        if metadata is None:
            metadata = {}
        if not isinstance(metadata, dict):
            raise ApiError(400, "invalid_request", "metadata must be an object")
        try:
            encoded = json.dumps(metadata, ensure_ascii=False, sort_keys=True)
        except (TypeError, ValueError):
            raise ApiError(400, "invalid_request", "metadata is not JSON-serializable")
        if len(encoded.encode("utf-8")) > 4096:
            raise ApiError(400, "invalid_request", "metadata is too large")
        now = now_iso()
        conn = self._db()
        with write_tx(conn):
            if family_id is not None:
                self._require_family(conn, family_id)
            cur = conn.execute(
                "INSERT INTO audit_log(actor_type, actor_id, family_id, action, entity,"
                " entity_id, metadata_json, created_at) VALUES(?,?,?,?,?,?,?,?)",
                ("admin", actor_id, family_id, action, entity, entity_id, encoded, now),
            )
            entry_id = cur.lastrowid
        self._json(201, {"id": entry_id, "created_at": now})


ROUTES = [
    ("GET", re.compile(r"/healthz"), "h_healthz", "none", True),
    ("GET", re.compile(r"/v1/health"), "h_health", "none", False),
    ("POST", re.compile(r"/v1/device/enroll"), "h_enroll", "none", False),
    ("POST", re.compile(r"/v1/device/sync"), "h_sync", "device", False),
    ("POST", re.compile(r"/v1/device/unenroll"), "h_unenroll", "device", False),
    ("POST", re.compile(r"/internal/v1/parent-requests"), "h_parent_request_create",
     "internal", True),
    ("GET", re.compile(r"/internal/v1/parent-requests"), "h_parent_requests_list",
     "internal", True),
    ("POST", re.compile(r"/internal/v1/parent-requests/(\d+)/decide"),
     "h_parent_request_decide", "internal", True),
    ("GET", re.compile(r"/internal/v1/families"), "h_families_list", "internal", True),
    ("POST", re.compile(r"/internal/v1/families"), "h_family_create", "internal", True),
    ("GET", re.compile(r"/internal/v1/families/(\d+)"), "h_family_get", "internal", True),
    ("GET", re.compile(r"/internal/v1/parents/by-max-user"), "h_parent_by_max_user",
     "internal", True),
    ("GET", re.compile(r"/internal/v1/families/(\d+)/parents"), "h_parents_list",
     "internal", True),
    ("POST", re.compile(r"/internal/v1/families/(\d+)/parents"), "h_parent_create",
     "internal", True),
    ("GET", re.compile(r"/internal/v1/families/(\d+)/children"), "h_children_list",
     "internal", True),
    ("POST", re.compile(r"/internal/v1/families/(\d+)/children"), "h_child_create",
     "internal", True),
    ("PATCH", re.compile(r"/internal/v1/children/(\d+)"), "h_child_patch", "internal", True),
    ("GET", re.compile(r"/internal/v1/families/(\d+)/devices"), "h_devices_list",
     "internal", True),
    ("GET", re.compile(r"/internal/v1/devices/(\d+)"), "h_device_get", "internal", True),
    ("PATCH", re.compile(r"/internal/v1/devices/(\d+)"), "h_device_patch", "internal", True),
    ("POST", re.compile(r"/internal/v1/devices/(\d+)/revoke"), "h_device_revoke",
     "internal", True),
    ("POST", re.compile(r"/internal/v1/families/(\d+)/pairing-codes"),
     "h_pairing_code_create", "internal", True),
    ("GET", re.compile(r"/internal/v1/families/(\d+)/pairing-codes"),
     "h_pairing_codes_list", "internal", True),
    ("GET", re.compile(r"/internal/v1/devices/(\d+)/policy"), "h_policy_get",
     "internal", True),
    ("PUT", re.compile(r"/internal/v1/devices/(\d+)/policy"), "h_policy_put",
     "internal", True),
    ("GET", re.compile(r"/internal/v1/time-requests"), "h_time_requests_list",
     "internal", True),
    ("POST", re.compile(r"/internal/v1/time-requests/(\d+)/decide"), "h_time_request_decide",
     "internal", True),
    ("GET", re.compile(r"/internal/v1/admin-users"), "h_admin_users_list",
     "internal", True),
    ("POST", re.compile(r"/internal/v1/admin-users"), "h_admin_user_create",
     "internal", True),
    ("POST", re.compile(r"/internal/v1/admin-users/credentials-lookup"),
     "h_admin_credentials_lookup", "internal", True),
    ("GET", re.compile(r"/internal/v1/admin-users/(\d+)"), "h_admin_user_get",
     "internal", True),
    ("PATCH", re.compile(r"/internal/v1/admin-users/(\d+)"), "h_admin_user_patch",
     "internal", True),
    ("GET", re.compile(r"/internal/v1/audit"), "h_audit_list", "internal", True),
    ("POST", re.compile(r"/internal/v1/audit"), "h_audit_create", "internal", True),
]


class KidsApiServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, server_address, config):
        self.config = config
        self.last_prune = 0.0
        self.prune_lock = threading.Lock()
        super().__init__(server_address, Handler)


def create_server(config, host="127.0.0.1", port=8094):
    init_db(config.db_path)
    return KidsApiServer((host, port), config)
