"""Command line entry point for kids-bot."""

import logging
import os
import signal
import sys
import time

from .bot import KidsBot
from .kids_api_client import KidsApiClient
from .max_api import DEFAULT_API_BASE, MaxClient
from .state import StateStore

STOP = False


def _stop(signum=None, frame=None):
    global STOP
    STOP = True


def bot_commands():
    return [
        {"name": "start", "description": "Запустить бота"},
        {"name": "menu", "description": "Главное меню"},
        {"name": "help", "description": "Помощь"},
    ]


def main(argv=None):
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
        stream=sys.stderr,
    )
    log = logging.getLogger("kids_bot")
    api_base = os.environ.get("MAX_API", DEFAULT_API_BASE).strip()
    token = os.environ.get("MAX_TOKEN", "").strip()
    kids_api_url = os.environ.get("KIDS_API_URL", "http://127.0.0.1:8094").strip()
    kids_bot_token = os.environ.get("KIDS_BOT_TOKEN", "").strip()
    admin_ids = [
        x for x in os.environ.get("KIDS_BOT_ADMIN_IDS", "").replace(",", " ").split()
        if x.isdigit()
    ]
    state_path = os.environ.get("STATE_PATH", "/opt/kids-bot/data/state.sqlite3").strip()
    poll_timeout = int(os.environ.get("POLL_TIMEOUT", "30"))
    notify_interval = int(os.environ.get("NOTIFY_INTERVAL", "20"))
    if not token:
        log.error("MAX_TOKEN не задан — kids-bot не может подключиться к MAX API")
        return 2
    if not kids_bot_token:
        log.error("KIDS_BOT_TOKEN не задан — kids-bot не может обращаться к kids-api")
        return 2
    os.makedirs(os.path.dirname(os.path.abspath(state_path)), exist_ok=True)
    state = StateStore(state_path)
    max_client = MaxClient(api_base, token)
    api = KidsApiClient(kids_api_url, kids_bot_token)
    bot = KidsBot(max_client, api, state, admin_ids=admin_ids, logger=log)
    signal.signal(signal.SIGTERM, _stop)
    signal.signal(signal.SIGINT, _stop)
    try:
        max_client.set_commands(bot_commands())
    except Exception:
        log.warning("set_commands failed", exc_info=True)
    try:
        me = max_client.get_me()
        log.info("kids-bot started: %s (@%s), user_id=%s",
                 me.get("name") or me.get("first_name"), me.get("username"),
                 me.get("user_id"))
    except Exception:
        log.warning("get_me failed", exc_info=True)
    marker = state.get_setting("poll_marker")
    failures = 0
    last_notify = 0.0
    log.info("kids-api: %s; admins: %d", kids_api_url, len(bot.admin_ids))
    try:
        while not STOP:
            try:
                now = time.monotonic()
                if now - last_notify >= notify_interval:
                    last_notify = now
                    try:
                        bot.check_time_requests()
                    except Exception:
                        log.exception("check_time_requests failed")
                data = max_client.get_updates(marker=marker, timeout=poll_timeout)
                failures = 0
                for upd in data.get("updates") or []:
                    try:
                        bot.handle_update(upd)
                    except Exception:
                        log.exception("update failed: %s", upd.get("update_type"))
                new_marker = data.get("marker")
                if new_marker is not None and str(new_marker) != str(marker):
                    marker = new_marker
                    state.set_setting("poll_marker", str(marker))
            except Exception as exc:
                failures += 1
                delay = min(60, 2 ** min(failures, 6))
                log.warning("poll error: %s; retry in %s s", exc, delay)
                time.sleep(delay)
    finally:
        state.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
