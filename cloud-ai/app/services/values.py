"""Reading untrusted values. A missing or impossible value stays missing."""
import re
from typing import Any, Optional

from .runner import InvalidAnswer  # noqa: F401  (re-exported for the validators)


def text(value: Any, limit: int) -> str:
    return re.sub(r"[\x00-\x09\x0b-\x1f\x7f\ud800-\udfff]", " ", value).strip()[:limit] if isinstance(value, str) else ""


def number(value: Any, low: float, high: float) -> Optional[float]:
    return value if isinstance(value, (int, float)) and not isinstance(value, bool) and low <= value <= high else None


def whole(value: Any, low: int, high: int) -> Optional[int]:
    found = number(value, low, high)
    return None if found is None else round(found)
