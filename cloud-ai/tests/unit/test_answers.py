"""What Gemini says is never trusted as it is."""
import copy
import json

import pytest

from app.models import requests as rq
from app.services import food_names, tasks, workouts
from app.services.runner import InvalidAnswer
from tests.fixtures.fakes import PLAN, THALI, item


def food(**changes):
    return {**copy.deepcopy(THALI), **changes}


def test_mixed_south_indian_meal():
    a = tasks.read_food(THALI)
    assert a["status"] == "estimated" and a["v"] == 2 and len(a["items"]) == 6
    assert a["kcal"] == sum(i["kcal"] for i in a["items"]) == 770 and a["kcal_low"] <= 770 <= a["kcal_high"]
    assert a["data_source"] == "ai_estimate" and a["verified"] is False
    by_name = {i["name"]: i["matches"][0] for i in a["items"]}
    assert by_name["Sadam"] == "cooked white rice" and by_name["ரசம்"] == "rasam" and by_name["Thayir sadam"] == "curd rice" and by_name["Vadai"] == "medu vada"
    assert a["sugar_g"] is None and a["protein_g"] > 0


@pytest.mark.parametrize("raw,status,code", [(food(status="no_food", items=[]), "no_food", "NO_FOOD_DETECTED"), (food(status="unclear", items=[]), "unclear", "NO_RELIABLE_ESTIMATE"),
    (food(items=[]), "no_estimate", "NO_RELIABLE_ESTIMATE"), (food(name=" "), "no_estimate", "NO_RELIABLE_ESTIMATE"), (food(items=[item("Dosa", kcal_low=None)]), "no_estimate", "NO_RELIABLE_ESTIMATE"),
    (food(items=[item("Dosa", kcal_low=300, kcal_high=400)]), "no_estimate", "NO_RELIABLE_ESTIMATE"), (food(items=[{"name": "Dosa"}]), "no_estimate", "NO_RELIABLE_ESTIMATE"),
    (food(items=[item("Dosa", kcal=True)]), "no_estimate", "NO_RELIABLE_ESTIMATE"), (food(items="Dosa"), "no_estimate", "NO_RELIABLE_ESTIMATE"), ({}, "no_estimate", "NO_RELIABLE_ESTIMATE")])
def test_no_numbers_without_a_reliable_estimate(raw, status, code):
    assert tasks.read_food(raw) == {"status": status, "code": code}


def test_missing_and_impossible_nutrients_stay_missing():
    a = tasks.read_food(food(items=[item("Dosa", fiber_g=None), item("Tea", 60, protein_g=90), item("Vada", 45, grams=5, grams_low=4, grams_high=6)]))
    dosa, tea, vada = a["items"]
    assert dosa["fiber_g"] is None and dosa["protein_g"] is not None
    assert tea["nutrients_dropped"] and tea["protein_g"] is None and tea["kcal"] == 60
    assert vada["nutrients_dropped"]
    assert a["fiber_g"] is None and a["protein_g"] is None, "a partly unknown total is unknown"


def test_alias_data_is_consistent():
    names = [n for c, a in food_names.ALIASES.items() for n in (c, *a)]
    assert len(names) == len(set(names)) and all(n == food_names.normal(n) for n in names)
    for wanted in ("idli", "dosa", "ven pongal", "upma", "sambar", "rasam", "chutney", "curd rice", "chicken biryani", "mutton biryani", "chicken curry", "fish curry", "chapati", "parotta", "dal", "poriyal", "filter coffee", "tea"):
        assert any(not a.isascii() for a in food_names.ALIASES[wanted]), f"{wanted} needs a Tamil name"


def label(**n):
    return {"status": "read", "name": "Biscuits", "basis": "100g", "serving_g": 30, "serving_ml": None, "serving_text": None, "nutrients": {"kcal": 480, "protein_g": 7, **n}}


def test_labels():
    a = tasks.read_label(label())
    assert a["status"] == "read" and a["nutrients"]["kcal"] == 480 and a["nutrients"]["sugar_g"] is None
    assert tasks.read_label(label(kcal=2010))["status"] == "unclear"  # kilojoules read as kcal
    assert tasks.read_label(label(kcal=None))["status"] == "unclear"
    assert tasks.read_label({"status": "no_label"}) == {"status": "no_label"}


def test_plan_keeps_only_what_the_user_can_and_wants_to_do():
    r = rq.WorkoutRequest(equipment=["dumbbells"], excluded=["row"])
    raw = copy.deepcopy(PLAN)
    raw["plan"] += [{"exerciseId": "bench-press", "targetSets": 3}, {"exerciseId": "made-up"}, {"exerciseId": "press"}, "junk",
                    {"exerciseId": "curl", "targetSets": 99, "targetReps": "9000", "restSeconds": 0}]
    plan = tasks.workout(r).parse(raw)["plan"]
    assert [p["exerciseId"] for p in plan] == ["press", "plank", "curl"]
    assert plan[1]["targetReps"] == "30s" and plan[1]["targetSeconds"] == 30 and plan[0]["targetSeconds"] is None
    assert (plan[2]["targetSets"], plan[2]["targetReps"], plan[2]["restSeconds"]) == (3, "8-12", 15)


def test_exercises_that_need_a_clinicians_approval_are_never_offered_unasked():
    assert "high-bench-sit-to-stand" not in workouts.options({"Bodyweight"}, set(), None)
    assert workouts.options({"Bodyweight"}, set(), ["high-bench-sit-to-stand", "row", "from-a-newer-app"]) == ["high-bench-sit-to-stand", "from-a-newer-app"]


def test_gym_machines_are_not_assumed():
    assert "treadmill" not in workouts.activities(workouts.owned(["Dumbbells"])) and "treadmill" in workouts.activities(workouts.owned(["Treadmill"]))
    job = tasks.workout(rq.WorkoutRequest(focus="cardio", equipment=["Bodyweight"], duration_minutes=30))
    raw = {**PLAN, "plan": [], "activities": [{"name": "treadmill", "minutes": 20, "intensity": "easy"}, {"name": "walk", "minutes": 500, "intensity": "hard"}]}
    with pytest.raises(InvalidAnswer):
        job.parse({**raw, "activities": raw["activities"][:1]})
    raw["activities"][1]["minutes"] = 60
    assert job.parse(raw)["activities"] == [{"name": "walk", "minutes": 30, "intensity": "easy"}]


def test_plan_fits_the_time():
    raw = {**PLAN, "plan": PLAN["plan"] * 1 + [{"exerciseId": i, "targetSets": 5, "targetReps": "10", "restSeconds": 120} for i in ("curl", "rdl", "goblet-squat")]}
    a = tasks.workout(rq.WorkoutRequest(equipment=["Dumbbells"], duration_minutes=15)).parse(raw)
    assert 1 <= len(a["plan"]) < 6 and a["estimated_minutes"] <= 18


def test_adjusted_plan_says_what_changed():
    r = rq.AdjustRequest(equipment=["Dumbbells"], plan=[{"exerciseId": "press"}, {"exerciseId": "bench-press"}], change="no bench today")
    a = tasks.adjust(r).parse(PLAN)
    assert a["removed"] == ["bench-press"] and a["added"] == ["row", "plank"]


def test_ideas_respect_allergies_and_carry_no_nutrients():
    raw = {"suggestions": [{"title": "Peanut chikki", "why": "", "items": [{"name": "Jaggery", "grams": 20}]}, {"title": "Snack", "why": "", "items": [{"name": "Roasted peanuts", "grams": 20}]},
                           {"title": "Curd rice", "why": "Protein", "items": [{"name": "curd rice", "grams": 200, "kcal": 1}]}]}
    a = tasks.ideas(rq.NutritionRequest(avoid="Peanuts, shellfish")).parse(raw)
    assert a["suggestions"] == [{"title": "Curd rice", "why": "Protein", "items": [{"name": "curd rice", "grams": 200}]}]
    with pytest.raises(InvalidAnswer):
        tasks.ideas(rq.NutritionRequest(avoid="allergic to peanuts")).parse({"suggestions": raw["suggestions"][:2]})


def test_chat_safety_notes_and_history():
    r = rq.ChatRequest(message="I get chest pain when I run", history=[{"role": "coach", "text": "Hi"}] + [{"role": "you", "text": "x" * 3000}] * 10)
    job = tasks.chat(r)
    assert len(job.turns) == 7 and all(len(t) <= 1000 for _, t in job.turns[:-1]) and job.turns[0][0] == "user"
    assert job.parse("Rest today.")["reply"].startswith("If this is happening now")
    assert "dietitian" in tasks.chat(rq.ChatRequest(message="hi")).parse("Eat 800 kcal per day.")["reply"]
    assert "dietitian" not in tasks.chat(rq.ChatRequest(message="hi")).parse("Eat 2100 kcal per day.")["reply"]


def test_prompts_treat_content_as_data_and_stay_small():
    for system in (tasks.FOOD_SYSTEM, tasks.LABEL_SYSTEM, tasks.CHAT_SYSTEM, tasks.WORKOUT_SYSTEM, tasks.IDEAS_SYSTEM, tasks.PROGRESS_SYSTEM, tasks.CHECKIN_SYSTEM):
        assert tasks.DATA_RULE in system and len(system.encode()) < 2600
    assert json.dumps(tasks.FOOD_SCHEMA)
