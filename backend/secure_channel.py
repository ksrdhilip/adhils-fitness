"""Pre-shared-key channel, matching SecureChannel.kt in the app.

The backend proves it holds BACKEND_SECRET_KEY by answering the app's random challenge. The app then sends one
encrypted, authenticated request per session. The key itself never crosses the network. Each session works once
and expires quickly, so a recorded request can't be replayed. There is no forward secrecy.
"""

import hashlib
import hmac
import json
import re
import secrets
import struct
import threading
import time
from typing import Dict, Optional, Tuple

SESSION_SECONDS = 60
MAX_SESSIONS = 256
MAX_BODY = 25 * 1024 * 1024
_NONCE = re.compile(r"^[0-9a-f]{64}$")


def _mac(key: bytes, data: bytes) -> bytes:
    return hmac.digest(key, data, "sha256")


def _xor_keystream(key: bytes, data: bytes) -> bytes:
    if not data:
        return b""
    base = hmac.new(key, digestmod=hashlib.sha256)
    blocks = []
    for index in range((len(data) + 31) // 32):
        block = base.copy()
        block.update(struct.pack(">Q", index))
        blocks.append(block.digest())
    stream = b"".join(blocks)[: len(data)]
    return (int.from_bytes(data, "big") ^ int.from_bytes(stream, "big")).to_bytes(len(data), "big")


class ChannelError(Exception):
    pass


class SecureSessions:
    def __init__(self) -> None:
        self._open: Dict[str, Tuple[float, Dict[str, bytes]]] = {}
        self._lock = threading.Lock()

    def hello(self, secret: str, server_id: str, client_nonce: str) -> dict:
        if not isinstance(client_nonce, str) or not _NONCE.fullmatch(client_nonce):
            raise ChannelError("Invalid challenge")
        root = secret.encode("utf-8")
        session, server_nonce = secrets.token_hex(16), secrets.token_hex(32)
        transcript = f"{client_nonce}|{server_nonce}|{session}|{server_id}".encode("utf-8")
        master = _mac(root, b"adhils-secure-v1|master|" + transcript)
        keys = {name: _mac(master, name.encode()) for name in ("c2s-enc", "c2s-mac", "s2c-enc", "s2c-mac")}
        now = time.monotonic()
        with self._lock:
            self._open = {k: v for k, v in self._open.items() if v[0] > now}
            while len(self._open) >= MAX_SESSIONS:
                self._open.pop(next(iter(self._open)))
            self._open[session] = (now + SESSION_SECONDS, keys)
        return {
            "v": 1, "session": session, "server_nonce": server_nonce, "server_id": server_id,
            "proof": _mac(root, b"adhils-secure-v1|server-proof|" + transcript).hex(),
        }

    def unseal(self, session: Optional[str], sealed: bytes) -> Tuple[dict, bytes, Dict[str, bytes]]:
        with self._lock:
            # Taking the session out first means a second attempt with the same one always fails.
            entry = self._open.pop(session or "", None)
        if entry is None or entry[0] <= time.monotonic() or len(sealed) < 36:
            raise ChannelError("Unknown or expired session")
        keys = entry[1]
        ciphertext, tag = sealed[:-32], sealed[-32:]
        if not hmac.compare_digest(_mac(keys["c2s-mac"], ciphertext), tag):
            raise ChannelError("Request could not be authenticated")
        plain = _xor_keystream(keys["c2s-enc"], ciphertext)
        size = struct.unpack(">I", plain[:4])[0]
        if size > len(plain) - 4:
            raise ChannelError("Malformed request")
        return json.loads(plain[4:4 + size]), plain[4 + size:], keys


def seal_response(keys: Dict[str, bytes], status: int, content_type: str, body: bytes) -> bytes:
    head = json.dumps({"status": status, "content_type": content_type}).encode("utf-8")
    ciphertext = _xor_keystream(keys["s2c-enc"], struct.pack(">I", len(head)) + head + body)
    return ciphertext + _mac(keys["s2c-mac"], ciphertext)
