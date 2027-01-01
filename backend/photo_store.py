"""Authenticated, encrypted storage for uploaded biometric photos."""

import hashlib
import os
from pathlib import Path

from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

MAGIC_V1 = b"ADHFOTO1"
MAGIC_V2 = b"ADHFOTO2"
MAGIC = MAGIC_V2


def _legacy_v1_cipher() -> AESGCM:
    secret = os.environ.get("BACKEND_SECRET_KEY", "")
    if len(secret) < 32:
        raise RuntimeError("Backend secret is not configured")
    return AESGCM(hashlib.sha256(secret.encode("utf-8")).digest())


def _cipher() -> AESGCM:
    secret = os.environ.get("BACKEND_ENCRYPTION_KEY") or os.environ.get("BACKEND_SECRET_KEY", "")
    if len(secret) < 32:
        raise RuntimeError("Backend secret is not configured")
    hkdf = HKDF(
        algorithm=hashes.SHA256(),
        length=32,
        salt=b"adhils-fitness-photo-salt-v2",
        info=b"adhils-fitness-photo-aead-v2",
    )
    return AESGCM(hkdf.derive(secret.encode("utf-8")))


def encrypt_photo(path: str | Path) -> Path:
    source = Path(path)
    destination = source.with_name(source.name + ".enc")
    nonce = os.urandom(12)
    ciphertext = _cipher().encrypt(nonce, source.read_bytes(), source.name.encode("utf-8"))
    temporary = destination.with_name(destination.name + ".tmp")
    try:
        descriptor = os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(descriptor, "wb") as stream:
            stream.write(MAGIC_V2 + nonce + ciphertext)
        os.replace(temporary, destination)
        source.unlink()
    finally:
        temporary.unlink(missing_ok=True)
    return destination


def read_photo(path: str | Path) -> bytes:
    source = Path(path)
    encrypted = source.with_name(source.name + ".enc")
    blob = encrypted.read_bytes()
    if len(blob) < 36:
        raise ValueError("Invalid encrypted photo")
    if blob.startswith(MAGIC_V2):
        return _cipher().decrypt(blob[8:20], blob[20:], source.name.encode("utf-8"))
    if blob.startswith(MAGIC_V1):
        return _legacy_v1_cipher().decrypt(blob[8:20], blob[20:], source.name.encode("utf-8"))
    raise ValueError("Invalid encrypted photo")


def photo_exists(path: str | Path) -> bool:
    source = Path(path)
    return source.with_name(source.name + ".enc").is_file()


def seal_text(text: str, context: str) -> bytes:
    """Encrypts a synced record. The context ties it to one user and one record."""
    nonce = os.urandom(12)
    return MAGIC_V2 + nonce + _cipher().encrypt(nonce, text.encode("utf-8"), context.encode("utf-8"))


def open_text(blob: bytes, context: str) -> str:
    if len(blob) < 36 or not blob.startswith(MAGIC_V2):
        raise ValueError("Invalid encrypted record")
    return _cipher().decrypt(blob[8:20], blob[20:], context.encode("utf-8")).decode("utf-8")


def delete_photo(path: str | Path) -> None:
    source = Path(path)
    source.unlink(missing_ok=True)
    source.with_name(source.name + ".enc").unlink(missing_ok=True)
