"""Per-device access tokens. The service stores only SHA-256 hashes; the home server is never involved.

Tokens carry 256 random bits, so a plain hash is enough and guessing is not practical.
"""
import hashlib
import hmac
import json
import re
import time
from dataclasses import dataclass
from datetime import date, datetime, timezone
from pathlib import Path
from typing import FrozenSet, List, Optional

from .config import Settings

SCOPES = frozenset({"ai", "usage"})
RELOAD_SECONDS = 60


@dataclass(frozen=True)
class Device:
    id: str
    scopes: FrozenSet[str]


@dataclass(frozen=True)
class _Entry:
    device: Device
    digest: bytes
    expires: date


class AuthUnavailable(Exception):
    """The device list is missing or damaged, so nobody can be authenticated."""


def parse_devices(raw: str) -> List[_Entry]:
    try:
        entries = []
        for item in json.loads(raw)["devices"]:
            if item.get("disabled", False) is not False:
                continue
            identifier, digest, scopes = item["id"], item["sha256"], frozenset(item.get("scopes", ["ai", "usage"]))
            if not re.fullmatch(r"[a-z0-9-]{1,40}", identifier) or not re.fullmatch(r"[a-f0-9]{64}", digest) or not scopes <= SCOPES:
                raise ValueError
            entries.append(_Entry(Device(identifier, scopes), bytes.fromhex(digest), date.fromisoformat(item["expires"])))
        return entries
    except (ValueError, KeyError, TypeError, AttributeError) as exc:
        raise AuthUnavailable("device list is not valid") from exc


class Authenticator:
    def __init__(self, settings: Settings):
        self._file, self._json = settings.tokens_file, settings.tokens_json
        self._entries: Optional[List[_Entry]] = None
        self._loaded_at = 0.0

    def _load(self) -> List[_Entry]:
        # A mounted secret is read again every minute, so revoking a phone needs no new deployment.
        if self._entries is None or (self._file and time.monotonic() - self._loaded_at > RELOAD_SECONDS):
            self._entries = None
            try:
                raw = Path(self._file).read_text() if self._file else self._json
            except OSError as exc:
                raise AuthUnavailable("device list can't be read") from exc
            if not raw:
                raise AuthUnavailable("device list is missing")
            self._entries, self._loaded_at = parse_devices(raw), time.monotonic()
        return self._entries

    def check(self) -> None:
        if not self._load():
            raise AuthUnavailable("no device is registered")

    def authenticate(self, header: Optional[str]) -> Optional[Device]:
        match = re.fullmatch(r"Bearer ([A-Za-z0-9_-]{40,200})", header or "")
        entries = self._load()
        if not match:
            return None
        digest, today, found = hashlib.sha256(match[1].encode()).digest(), datetime.now(timezone.utc).date(), None
        for entry in entries:
            if hmac.compare_digest(entry.digest, digest) and today <= entry.expires:
                found = entry.device
        return found
