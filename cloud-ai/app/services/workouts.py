"""The exercise catalog and the checks on every generated plan."""
import json
import re
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Set

from .values import InvalidAnswer, text, whole

EXERCISES: Dict[str, Dict[str, Any]] = json.loads((Path(__file__).resolve().parents[1] / "data" / "exercises.json").read_text())
_EQUIPMENT = {"resistance bands": "Bands", "resistance band": "Bands", "band": "Bands", "bands": "Bands", "flat / incline bench": "Bench",
              "flat/incline bench": "Bench", "benches": "Bench", "bench": "Bench", "dumbbell": "Dumbbells", "dumbbells": "Dumbbells",
              "machine": "Machines", "machines": "Machines", "body weight": "Bodyweight", "bodyweight": "Bodyweight"}
# Cardio and recovery ideas outside the catalog. A machine is only suggested when the request lists it.
ACTIVITIES = {"walk": None, "easy_jog": None, "stretching": None, "rest": None, "treadmill": "treadmill", "elliptical": "elliptical",
              "stationary_bike": "stationary bike", "rowing_machine": "rowing machine", "stair_climber": "stair climber", "swim": "pool"}


def owned(equipment: Iterable[str]) -> Set[str]:
    return {_EQUIPMENT.get(e.strip().lower(), e.strip()) for e in equipment}


def options(equipment: Set[str], excluded: Set[str], allowed_ids: Optional[List[str]]) -> List[str]:
    """With `allowed_ids`, the app has already checked its own, possibly newer, catalog."""
    if allowed_ids is not None:  # an empty list means nothing is allowed
        return [i for i in dict.fromkeys(allowed_ids) if i not in excluded and (i not in EXERCISES or set(EXERCISES[i]["needs"]) <= equipment)]
    return [i for i, e in EXERCISES.items() if i not in excluded and not e.get("by_request_only") and set(e["needs"]) <= equipment]


def activities(equipment: Set[str]) -> List[str]:
    have = {e.lower() for e in equipment}
    return [name for name, needs in ACTIVITIES.items() if needs is None or needs in have]


def _seconds(item: Dict[str, Any]) -> int:
    work = item["targetSeconds"] or 4 * max([int(n) for n in re.findall(r"\d+", item["targetReps"])] or [10])
    return item["targetSets"] * (min(work, 3600) + item["restSeconds"])


def _reps(value: str) -> str:
    """"10/side" and "3-5 reps" keep their numbers. A duration isn't a number of repetitions."""
    found = re.match(r"(\d{1,3})(?:\s*(?:-|–|to)\s*(\d{1,3}))?(?!\d)", value)
    if not found or re.search(r"\d\s*(s|secs?|seconds?|mins?|minutes?)\b", value, re.I):
        return "8-12"
    low, high = int(found[1]), int(found[2] or found[1])
    if not 1 <= low <= high <= 50:
        return "8-12"
    return str(low) if low == high else f"{low}-{high}"


def check_plan(raw: Any, choices: Iterable[str], archetype: str, minutes: Optional[int], activity_choices: Iterable[str] = ()) -> Dict[str, Any]:
    if not isinstance(raw, dict) or not isinstance(raw.get("plan"), list):
        raise InvalidAnswer("plan")
    choices, plan, seen = set(choices), [], set()
    for item in raw["plan"][:20]:
        exercise = item.get("exerciseId") if isinstance(item, dict) else None
        if not isinstance(exercise, str) or exercise in seen or exercise not in choices:
            continue
        seen.add(exercise)
        sets, rest = whole(item.get("targetSets"), 1, 10), whole(item.get("restSeconds"), 0, 600)
        reps, seconds = text(item.get("targetReps"), 20), whole(item.get("targetSeconds"), 1, 3600)
        known = EXERCISES.get(exercise)
        timed = known["timed"] if known else seconds is not None
        if timed:
            seconds = max(5, seconds or 45)
            reps = f"{seconds}s"
        else:
            seconds = None
            reps = _reps(reps)
        plan.append({"exerciseId": exercise, "targetSets": min(sets or 3, 6), "targetReps": reps, "targetSeconds": seconds,
                     "restSeconds": max(15, min(300, rest if rest is not None else 60)), "coachingCue": text(item.get("coachingCue"), 160)})
    allowed_activities, extra = set(activity_choices), []
    for item in raw.get("activities") if isinstance(raw.get("activities"), list) else []:
        name, length = (item.get("name"), whole(item.get("minutes"), 1, 180)) if isinstance(item, dict) else (None, None)
        if name in allowed_activities and length and len(extra) < 3:
            length = min(length, (minutes or 90) - sum(a["minutes"] for a in extra))
            if length < 1:
                break
            extra.append({"name": name, "minutes": length, "intensity": item.get("intensity") if item.get("intensity") in ("easy", "moderate") else "easy"})
    if not plan and not extra:
        raise InvalidAnswer("empty plan")
    if minutes:
        spare = max(0, minutes - sum(a["minutes"] for a in extra)) * 60
        while len(plan) > 1 and sum(map(_seconds, plan)) > spare * 1.15:
            plan.pop()
        while plan and plan[0]["targetSets"] > 1 and sum(map(_seconds, plan)) > spare * 1.15:
            plan[0]["targetSets"] -= 1
        if extra and not spare:
            plan = []
    return {"title": text(raw.get("title"), 80) or f"{archetype} Focus", "archetype_focus": text(raw.get("archetype_focus"), 120) or archetype,
            "explanation": text(raw.get("explanation"), 400), "plan": plan, "activities": extra,
            "estimated_minutes": round(sum(map(_seconds, plan)) / 60) + sum(a["minutes"] for a in extra)}
