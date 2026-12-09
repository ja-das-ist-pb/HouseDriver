import base64
import binascii
import hashlib
import hmac
import secrets


_HASH_NAME = "pbkdf2_sha256"
_ITERATIONS = 200_000
_SALT_LENGTH = 16


def hash_password(password: str) -> str:
    salt = secrets.token_bytes(_SALT_LENGTH)
    password_hash = hashlib.pbkdf2_hmac(
        "sha256", password.encode("utf-8"), salt, _ITERATIONS
    )
    return "$".join(
        (
            _HASH_NAME,
            str(_ITERATIONS),
            base64.b64encode(salt).decode("ascii"),
            base64.b64encode(password_hash).decode("ascii"),
        )
    )


def verify_password(password: str, encoded_hash: str) -> bool:
    try:
        algorithm, iterations_text, salt_text, hash_text = encoded_hash.split("$")
        if algorithm != _HASH_NAME:
            return False
        iterations = int(iterations_text)
        if not 1 <= iterations <= _ITERATIONS:
            return False
        salt = base64.b64decode(salt_text, validate=True)
        expected_hash = base64.b64decode(hash_text, validate=True)
    except (ValueError, binascii.Error):
        return False

    actual_hash = hashlib.pbkdf2_hmac(
        "sha256", password.encode("utf-8"), salt, iterations
    )
    return hmac.compare_digest(actual_hash, expected_hash)


def hash_access_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()
