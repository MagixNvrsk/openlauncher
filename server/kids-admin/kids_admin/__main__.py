"""CLI for kids-admin: serve the web cabinet or create the first superadmin."""

import argparse
import logging
import os
import sys

from .api_client import KidsApiClient, KidsApiError
from .passwords import generate_password, hash_password
from .totp import generate_secret, otpauth_uri
from .web import Config, create_server


def _env(name, default=""):
    return (os.environ.get(name) or default).strip()


def bootstrap(args):
    api_url = _env("KIDS_API_URL", "http://127.0.0.1:8094")
    token = _env("KIDS_ADMIN_TOKEN")
    if not token:
        print("KIDS_ADMIN_TOKEN не задан", file=sys.stderr)
        return 2
    login = (args.login or "").strip()
    if not login or len(login) > 64:
        print("Укажите логин: --login <login>", file=sys.stderr)
        return 2
    role = args.role
    api = KidsApiClient(api_url, token)
    try:
        users = api.admin_users()
    except KidsApiError as exc:
        print("kids-api недоступен: %s" % exc.message, file=sys.stderr)
        return 1
    if any(u.get("login") == login for u in users):
        print("Администратор с логином %s уже существует" % login, file=sys.stderr)
        return 1
    password = generate_password()
    secret = generate_secret()
    try:
        created = api.create_admin_user(login, hash_password(password), secret, role)
    except KidsApiError as exc:
        print("Не удалось создать администратора: %s" % exc.message, file=sys.stderr)
        return 1
    print("Администратор создан (id=%s)" % created.get("id"))
    print("Логин: %s" % login)
    print("Роль: %s" % role)
    print("Пароль: %s" % password)
    print("TOTP-секрет: %s" % secret)
    print("otpauth URI: %s" % otpauth_uri(secret, login))
    print("Сохраните данные сейчас: пароль и секрет больше не показываются.")
    return 0


def serve(args):
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
        stream=sys.stderr,
    )
    log = logging.getLogger("kids_admin")
    token = _env("KIDS_ADMIN_TOKEN")
    if not token:
        log.error("KIDS_ADMIN_TOKEN не задан — kids-admin не может обращаться к kids-api")
        return 2
    bind = _env("KIDS_ADMIN_BIND", "127.0.0.1:8097")
    if args.bind:
        bind = args.bind
    host, _, port_text = bind.rpartition(":")
    try:
        port = int(port_text)
    except ValueError:
        log.error("Некорректный адрес привязки: %s", bind)
        return 2
    config = Config(
        state_path=_env("KIDS_ADMIN_STATE", "/opt/kids-admin/data/admin.sqlite3"),
        kids_api_url=_env("KIDS_API_URL", "http://127.0.0.1:8094"),
        admin_token=token,
    )
    server = create_server(config, host=host or "127.0.0.1", port=port)
    log.info("kids-admin listening on %s:%d (kids-api: %s)", host, port, config.kids_api_url)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(prog="kids_admin", description="KidsHome admin cabinet")
    sub = parser.add_subparsers(dest="command")
    p_boot = sub.add_parser("bootstrap", help="Create an admin user and print credentials once")
    p_boot.add_argument("--login", required=True)
    p_boot.add_argument("--role", default="superadmin", choices=("superadmin", "support"))
    p_serve = sub.add_parser("serve", help="Run the admin cabinet web server")
    p_serve.add_argument("--bind", default="")
    args = parser.parse_args(argv)
    if args.command == "bootstrap":
        return bootstrap(args)
    return serve(args)


if __name__ == "__main__":
    raise SystemExit(main())
