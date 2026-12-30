"""RFC 6238 TOTP (SHA-1, 6 digits, 30 s step) and otpauth URI, stdlib only."""

import base64
import hashlib
import hmac
import secrets
import struct
import time
from urllib.parse import quote

PERIOD = 30
DIGITS = 6
WINDOW = 1
SECRET_BYTES = 20
ISSUER = "KidsHome Admin"


def generate_secret():
    return base64.b32encode(secrets.token_bytes(SECRET_BYTES)).decode("ascii").rstrip("=")


def _decode_secret(secret):
    if not isinstance(secret, str):
        raise ValueError("secret must be a string")
    cleaned = secret.strip().replace(" ", "").upper()
    if not cleaned:
        raise ValueError("secret is empty")
    padding = (-len(cleaned)) % 8
    return base64.b32decode(cleaned + "=" * padding, casefold=True)


def hotp(secret, counter, digits=DIGITS):
    key = _decode_secret(secret)
    msg = struct.pack(">Q", int(counter))
    digest = hmac.new(key, msg, hashlib.sha1).digest()
    offset = digest[-1] & 0x0F
    code = struct.unpack(">I", digest[offset:offset + 4])[0] & 0x7FFFFFFF
    return str(code % (10 ** digits)).zfill(digits)


def code_at(secret, timestamp=None, step=PERIOD, digits=DIGITS):
    ts = time.time() if timestamp is None else timestamp
    return hotp(secret, int(ts // step), digits)


def verify_totp(secret, code, timestamp=None, window=WINDOW, step=PERIOD, digits=DIGITS):
    if not isinstance(code, str):
        return False
    cleaned = code.strip().replace(" ", "")
    if len(cleaned) != digits or not cleaned.isdigit():
        return False
    try:
        _decode_secret(secret)
    except Exception:
        return False
    ts = time.time() if timestamp is None else timestamp
    counter = int(ts // step)
    for offset in range(-window, window + 1):
        if counter + offset < 0:
            continue
        if hmac.compare_digest(hotp(secret, counter + offset, digits), cleaned):
            return True
    return False


def otpauth_uri(secret, login, issuer=ISSUER):
    label = quote(issuer + ":" + login, safe=":")
    return (
        "otpauth://totp/%s?secret=%s&issuer=%s&algorithm=SHA1&digits=%d&period=%d"
        % (label, secret, quote(issuer, safe=""), DIGITS, PERIOD)
    )
