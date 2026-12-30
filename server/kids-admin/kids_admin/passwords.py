"""Password hashing for admin accounts: bcrypt when installed, PBKDF2-HMAC-SHA256 otherwise."""

import base64
import hashlib
import hmac
import secrets

PBKDF2_PREFIX = "pbkdf2_sha256"
PBKDF2_ITERATIONS = 600_000
BCRYPT_ROUNDS = 12

try:  # Debian: python3-bcrypt
    import bcrypt as _bcrypt
except Exception:  # pragma: no cover - depends on the environment
    _bcrypt = None


def bcrypt_available():
    return _bcrypt is not None


def _bcrypt_prehash(raw):
    # bcrypt truncates input at 72 bytes; pre-hash with SHA-256 so long passwords count fully.
    return base64.b64encode(hashlib.sha256(raw).digest())


def hash_password(password):
    if not isinstance(password, str) or not password:
        raise ValueError("password must not be empty")
    raw = password.encode("utf-8")
    if _bcrypt is not None:
        hashed = _bcrypt.hashpw(_bcrypt_prehash(raw), _bcrypt.gensalt(rounds=BCRYPT_ROUNDS))
        return "bcrypt$" + hashed.decode("ascii")
    salt = secrets.token_bytes(16)
    dk = hashlib.pbkdf2_hmac("sha256", raw, salt, PBKDF2_ITERATIONS)
    return "%s$%d$%s$%s" % (
        PBKDF2_PREFIX,
        PBKDF2_ITERATIONS,
        base64.b64encode(salt).decode("ascii"),
        base64.b64encode(dk).decode("ascii"),
    )


def verify_password(password, stored):
    if not isinstance(password, str) or not isinstance(stored, str) or not stored:
        return False
    raw = password.encode("utf-8")
    if stored.startswith("bcrypt$"):
        if _bcrypt is None:
            return False
        try:
            return bool(_bcrypt.checkpw(_bcrypt_prehash(raw), stored[len("bcrypt$"):].encode("ascii")))
        except Exception:
            return False
    parts = stored.split("$")
    if len(parts) != 4 or parts[0] != PBKDF2_PREFIX:
        return False
    try:
        iterations = int(parts[1])
        salt = base64.b64decode(parts[2].encode("ascii"))
        expected = base64.b64decode(parts[3].encode("ascii"))
    except Exception:
        return False
    if iterations < 10_000 or iterations > 5_000_000:
        return False
    actual = hashlib.pbkdf2_hmac("sha256", raw, salt, iterations)
    return hmac.compare_digest(actual, expected)


def password_problem(password):
    """Return a user-facing error for a password that violates policy, else None."""
    if not isinstance(password, str) or not password:
        return "Пароль обязателен"
    if len(password) < 12:
        return "Пароль должен быть не короче 12 символов"
    if len(password) > 128:
        return "Пароль слишком длинный (максимум 128 символов)"
    has_letter = any(ch.isalpha() for ch in password)
    has_digit = any(ch.isdigit() for ch in password)
    if not (has_letter and has_digit):
        return "Пароль должен содержать буквы и цифры"
    return None


def generate_password(length=20):
    alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    while True:
        value = "".join(secrets.choice(alphabet) for _ in range(length))
        if password_problem(value) is None:
            return value
