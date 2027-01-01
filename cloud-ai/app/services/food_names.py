"""Common spellings, Tamil names and transliterations, used to add search terms for the app's nutrition database."""
import json
import re
from pathlib import Path
from typing import Dict, List

ALIASES: Dict[str, List[str]] = json.loads((Path(__file__).resolve().parents[1] / "data" / "food_aliases.json").read_text(encoding="utf-8"))
_LOOKUP = {name: canonical for canonical, names in ALIASES.items() for name in (canonical, *names)}


def normal(name: str) -> str:
    return re.sub(r"\s+", " ", name.strip().lower())


def canonical(name: str) -> str:
    """The usual English name, or the name itself when it isn't in the list."""
    return _LOOKUP.get(normal(name), normal(name))


def with_known_names(name: str, matches: List[str]) -> List[str]:
    found = _LOOKUP.get(normal(name)) or next((_LOOKUP[normal(m)] for m in matches if normal(m) in _LOOKUP), None)
    return list(dict.fromkeys(([found] if found else []) + [normal(m) for m in matches]))[:5]
