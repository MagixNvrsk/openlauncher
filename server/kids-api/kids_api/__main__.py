"""Command line entry point for kids-api."""

import argparse
import logging
import os
import sys

from .app import Config, create_server


def parse_args(argv=None):
    parser = argparse.ArgumentParser(prog="kids-api", description="KidsHome remote API")
    parser.add_argument("--host", default=os.environ.get("KIDS_HOST", "127.0.0.1"))
    parser.add_argument("--port", type=int, default=int(os.environ.get("KIDS_PORT", "8094")))
    parser.add_argument(
        "--db", default=os.environ.get("KIDS_DB_PATH", "/opt/kids-api/data/kids.db")
    )
    return parser.parse_args(argv)


def main(argv=None):
    args = parse_args(argv)
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
        stream=sys.stderr,
    )
    config = Config(
        db_path=args.db,
        bot_token=os.environ.get("KIDS_BOT_TOKEN", ""),
        admin_token=os.environ.get("KIDS_ADMIN_TOKEN", ""),
    )
    server = create_server(config, host=args.host, port=args.port)
    logger = logging.getLogger("kids_api")
    logger.info("kids-api listening on %s:%d (db=%s)", args.host, args.port, args.db)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
