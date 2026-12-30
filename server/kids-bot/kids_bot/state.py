"""Small persistent state for kids-bot (poll marker, awaiting input, notifications)."""

import sqlite3


class StateStore:
    def __init__(self, path):
        self.path = path
        self.conn = sqlite3.connect(path, timeout=10, check_same_thread=False)
        self.conn.row_factory = sqlite3.Row
        self.conn.execute("PRAGMA journal_mode=WAL")
        self.conn.execute("PRAGMA busy_timeout=5000")
        self.conn.execute(
            "CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)"
        )
        self.conn.execute(
            "CREATE TABLE IF NOT EXISTS notified_time_requests ("
            "request_id INTEGER PRIMARY KEY, notified_at TEXT NOT NULL)"
        )
        self.conn.commit()

    def get_setting(self, key, default=None):
        row = self.conn.execute(
            "SELECT value FROM settings WHERE key=?", (key,)
        ).fetchone()
        return row["value"] if row is not None else default

    def set_setting(self, key, value):
        if value is None or value == "":
            self.conn.execute("DELETE FROM settings WHERE key=?", (key,))
        else:
            self.conn.execute(
                "INSERT INTO settings(key, value) VALUES(?,?)"
                " ON CONFLICT(key) DO UPDATE SET value=excluded.value",
                (key, str(value)),
            )
        self.conn.commit()

    def is_notified(self, request_id):
        row = self.conn.execute(
            "SELECT 1 FROM notified_time_requests WHERE request_id=?", (int(request_id),)
        ).fetchone()
        return row is not None

    def mark_notified(self, request_id, notified_at):
        self.conn.execute(
            "INSERT OR IGNORE INTO notified_time_requests(request_id, notified_at)"
            " VALUES(?,?)",
            (int(request_id), notified_at),
        )
        self.conn.commit()

    def close(self):
        try:
            self.conn.close()
        except Exception:
            pass
