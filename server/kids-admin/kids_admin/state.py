"""SQLite state for kids-admin: admin sessions and login rate limiting."""

import hashlib
import os
import secrets
import sqlite3
from datetime import datetime, timedelta, timezone

SCHEMA_SQL = """
CREATE TABLE IF NOT EXISTS sessions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    token_hash TEXT NOT NULL UNIQUE,
    admin_id INTEGER NOT NULL,
    login TEXT NOT NULL,
    role TEXT NOT NULL,
    csrf_token TEXT NOT NULL,
    created_at TEXT NOT NULL,
    last_seen_at TEXT NOT NULL,
    expires_at TEXT NOT NULL,
    revoked_at TEXT,
    ip TEXT NOT NULL DEFAULT '',
    user_agent TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS idx_sessions_admin ON sessions(admin_id);

CREATE TABLE IF NOT EXISTS login_failures (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    login TEXT NOT NULL,
    ip TEXT NOT NULL DEFAULT '',
    failed_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_login_failures_login ON login_failures(login, failed_at);
CREATE INDEX IF NOT EXISTS idx_login_failures_ip ON login_failures(ip, failed_at);
"""


def utc_now():
    return datetime.now(timezone.utc)


def to_iso(dt):
    return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def now_iso():
    return to_iso(utc_now())


def parse_iso(value):
    return datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)


def hash_token(token):
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


class StateStore:
    def __init__(self, path):
        self.path = path
        parent = os.path.dirname(os.path.abspath(path))
        os.makedirs(parent, exist_ok=True)
        conn = self._connect()
        try:
            conn.execute("PRAGMA journal_mode=WAL")
            conn.executescript(SCHEMA_SQL)
        finally:
            conn.close()

    def _connect(self):
        conn = sqlite3.connect(self.path, timeout=10.0, isolation_level=None)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA busy_timeout=5000")
        return conn

    # ---- sessions ----

    def create_session(self, admin_id, login, role, ttl_seconds, ip="", user_agent=""):
        token = secrets.token_urlsafe(32)
        csrf = secrets.token_urlsafe(24)
        now_dt = utc_now()
        now = to_iso(now_dt)
        expires = to_iso(now_dt + timedelta(seconds=ttl_seconds))
        conn = self._connect()
        try:
            conn.execute(
                "INSERT INTO sessions(token_hash, admin_id, login, role, csrf_token,"
                " created_at, last_seen_at, expires_at, ip, user_agent)"
                " VALUES(?,?,?,?,?,?,?,?,?,?)",
                (hash_token(token), admin_id, login, role, csrf, now, now, expires,
                 (ip or "")[:64], (user_agent or "")[:200]),
            )
        finally:
            conn.close()
        return {"token": token, "csrf_token": csrf, "expires_at": expires}

    def get_session(self, token):
        if not token:
            return None
        conn = self._connect()
        try:
            row = conn.execute(
                "SELECT * FROM sessions WHERE token_hash=?", (hash_token(token),)
            ).fetchone()
            return dict(row) if row is not None else None
        finally:
            conn.close()

    def touch_session(self, session_id, role=None):
        conn = self._connect()
        try:
            if role is not None:
                conn.execute(
                    "UPDATE sessions SET last_seen_at=?, role=? WHERE id=?",
                    (now_iso(), role, session_id),
                )
            else:
                conn.execute(
                    "UPDATE sessions SET last_seen_at=? WHERE id=?", (now_iso(), session_id)
                )
        finally:
            conn.close()

    def revoke_session(self, session_id):
        conn = self._connect()
        try:
            conn.execute(
                "UPDATE sessions SET revoked_at=? WHERE id=? AND revoked_at IS NULL",
                (now_iso(), session_id),
            )
        finally:
            conn.close()

    def revoke_admin_sessions(self, admin_id, except_session_id=None):
        conn = self._connect()
        try:
            if except_session_id is None:
                conn.execute(
                    "UPDATE sessions SET revoked_at=? WHERE admin_id=? AND revoked_at IS NULL",
                    (now_iso(), admin_id),
                )
            else:
                conn.execute(
                    "UPDATE sessions SET revoked_at=? WHERE admin_id=? AND revoked_at IS NULL"
                    " AND id!=?", (now_iso(), admin_id, except_session_id),
                )
        finally:
            conn.close()

    def cleanup_sessions(self, now=None):
        now_dt = now or utc_now()
        now_s = to_iso(now_dt)
        # Sessions older than 2 days past expiry can be dropped safely.
        cutoff = to_iso(now_dt - timedelta(days=2))
        conn = self._connect()
        try:
            conn.execute("DELETE FROM sessions WHERE expires_at < ?", (cutoff,))
            conn.execute(
                "UPDATE sessions SET revoked_at=? WHERE expires_at < ? AND revoked_at IS NULL",
                (now_s, now_s),
            )
        finally:
            conn.close()

    # ---- login failures ----

    def count_login_failures(self, login, since_iso):
        conn = self._connect()
        try:
            row = conn.execute(
                "SELECT COUNT(*) AS c FROM login_failures WHERE login=? AND failed_at>=?",
                (login, since_iso),
            ).fetchone()
            return int(row["c"])
        finally:
            conn.close()

    def count_ip_failures(self, ip, since_iso):
        if not ip:
            return 0
        conn = self._connect()
        try:
            row = conn.execute(
                "SELECT COUNT(*) AS c FROM login_failures WHERE ip=? AND failed_at>=?",
                (ip, since_iso),
            ).fetchone()
            return int(row["c"])
        finally:
            conn.close()

    def record_login_failure(self, login, ip):
        conn = self._connect()
        try:
            conn.execute(
                "INSERT INTO login_failures(login, ip, failed_at) VALUES(?,?,?)",
                (login[:64], (ip or "")[:64], now_iso()),
            )
        finally:
            conn.close()

    def clear_login_failures(self, login):
        conn = self._connect()
        try:
            conn.execute("DELETE FROM login_failures WHERE login=?", (login,))
        finally:
            conn.close()

    def cleanup_login_failures(self, max_age_seconds=24 * 3600):
        cutoff = to_iso(utc_now() - timedelta(seconds=max_age_seconds))
        conn = self._connect()
        try:
            conn.execute("DELETE FROM login_failures WHERE failed_at < ?", (cutoff,))
        finally:
            conn.close()
