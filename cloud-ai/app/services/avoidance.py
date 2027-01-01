"""A second check that suggestions leave out what the user avoids. It sees names, not hidden ingredients."""
import json
import re
from pathlib import Path
from typing import List, Set, Tuple

from . import food_names

_GROUPS = json.loads((Path(__file__).resolve().parents[1] / "data" / "avoid_groups.json").read_text())
_DIETS = {"vegetarian": ("meat", "fish", "shellfish", "egg"), "vegan": ("meat", "fish", "shellfish", "egg", "dairy")}
_FILLER = set("""i im am a an the and or to of in is me my all any no not do dont don t s with without avoid avoiding please allergy allergic allergie intolerant intolerance
 free product food thing anything contain containing contains eat eating like have can cannot cant severe severely strictly because type kind raw also very based dish meal
 but plus except for from it its on at this that we are be tree non veg only bit much too some lot""".split())
# Names that contain a dairy word without being dairy.
_NOT_DAIRY = re.compile(r"\b(coconut|almond|soy|soya|oat|rice|cashew) (milk|cream|yogurt|curd)\b|\b(peanut|almond|cashew|cocoa|nut) butter\b|\bbutter bean\b")
_NOT_GLUTEN = re.compile(r"\brice noodle\b|\brice cake\b")


def _singular(word: str) -> str:
    if len(word) > 4 and word.endswith("ies"):
        return word[:-3] + "y"
    if len(word) > 4 and word.endswith("oes"):
        return word[:-2]
    return word[:-1] if len(word) > 3 and word.endswith("s") and not word.endswith(("ss", "us")) else word


def _words(text: str) -> str:
    """Lower-case singular words with single spaces; keeps Tamil letters with their vowel signs."""
    return " ".join(_singular(w) for w in re.sub(r"[^\w\u0b80-\u0bff]+|_", " ", text.lower()).split())


def _has(term: str, words: str) -> bool:
    return f" {term} " in f" {words} "


class Avoided:
    def __init__(self, text: str):
        words = _words(text)
        self.groups: Set[str] = {g for g, v in _GROUPS.items() if any(_has(t, words) for t in v["asked"])}
        for diet, groups in _DIETS.items():
            if _has(diet, words):
                self.groups.update(groups)
        # Someone who avoids "nuts" means peanuts too.
        if _has("nut", words) and not _has("tree nut", words):
            self.groups.add("peanut")
        self.words: Set[str] = {w for w in words.split() if w not in _FILLER and w not in _DIETS and len(w) > 2}

    @property
    def checked(self) -> List[str]:
        """What was really compared, so the app can show it."""
        return sorted(self.groups | self.words)

    def clashes(self, name: str) -> bool:
        words = _words(f"{name} {food_names.canonical(name)}")
        if any(_has(w, words) for w in self.words):
            return True
        for group in self.groups:
            seen = {"dairy": _NOT_DAIRY, "gluten": _NOT_GLUTEN}.get(group)
            shown = seen.sub(" ", words) if seen else words
            if any(_has(f, shown) for f in _GROUPS[group]["foods"]):
                return True
        return False


def vocabulary() -> Tuple[str, ...]:
    return tuple(t for g in _GROUPS.values() for k in ("asked", "foods") for t in g[k])
