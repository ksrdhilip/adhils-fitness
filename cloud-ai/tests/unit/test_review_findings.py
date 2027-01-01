"""One test per defect found in the independent review."""
import io
from types import SimpleNamespace

import pytest
from PIL import Image

from app.models import requests as rq
from app.services import image_processor, tasks, workouts
from app.services.avoidance import Avoided
from app.services.gemini_service import read_usage
from app.services.image_processor import BadImage, clean_photo
from tests.fixtures.fakes import PLAN, THALI, item, photo


@pytest.mark.parametrize("avoid,dish", [("peanut allergy", "Peanut chikki"), ("I'm allergic to peanuts", "Peanut chikki"), ("no peanuts please", "Peanut chikki"), ("peanuts or shrimp", "Peanut chikki"),
    ("peanuts & shrimp", "Shrimp curry"), ("peanuts/shrimp", "shrimp curry"), ("peanuts. shrimp", "shrimp curry"), ("avoid all nuts", "Cashew nuts"), ("nuts", "Almond laddu"), ("nuts", "Groundnut sundal"),
    ("dairy", "Paneer curry"), ("lactose intolerant", "Thayir sadam"), ("milk", "தயிர் சாதம்"), ("shellfish", "Prawn curry"), ("gluten", "Chapati"), ("gluten-free", "Rava upma"), ("tomatoes", "Tomato rice"),
    ("berries", "Berry bowl"), ("vegetarian", "Chicken biryani"), ("vegan", "Egg dosa"), ("egg", "Omelette"), ("soya", "Tofu stir fry"), ("bell pepper", "Pepper rasam")])
def test_avoided_foods_are_caught_however_they_are_written(avoid, dish):
    assert Avoided(avoid).clashes(dish)


@pytest.mark.parametrize("avoid,dish", [("nuts", "Coconut chutney"), ("eggs", "Eggplant curry"), ("egg", "Veggie upma"), ("tea", "Steamed idli"), ("dairy", "Coconut milk stew"), ("dairy", "Peanut butter toast"),
    ("gluten", "Rice noodles"), ("fish", "Dal"), ("", "Peanut chikki"), ("no food allergies please", "Curd rice")])
def test_harmless_foods_are_not_refused(avoid, dish):
    assert not Avoided(avoid).clashes(dish)


def test_the_app_learns_what_was_checked():
    job = tasks.ideas(rq.NutritionRequest(avoid="I am allergic to peanuts and okra"))
    answer = job.parse({"suggestions": [{"title": "Dal", "why": "", "items": [{"name": "dal", "grams": 100}]}]})
    assert answer["avoid_checked"] == ["okra", "peanut"]


def test_an_empty_allow_list_allows_nothing():
    assert workouts.options({"Dumbbells"}, set(), []) == []
    with pytest.raises(rq.NothingToOffer):
        tasks.workout(rq.WorkoutRequest(allowed_exercise_ids=[]))


def test_photos_that_need_too_much_memory_are_refused(monkeypatch):
    def made(kind, size, **more):
        out = io.BytesIO()
        Image.new("RGB", size).save(out, kind, **more)
        return out.getvalue()
    with pytest.raises(BadImage):
        clean_photo(made("WEBP", (4000, 2200)))
    with pytest.raises(BadImage):
        clean_photo(made("JPEG", (6000, 4200), progressive=True))
    assert clean_photo(made("JPEG", (6000, 4200))) and clean_photo(made("WEBP", (1000, 800))) and clean_photo(made("PNG", (1000, 800)))
    palette = io.BytesIO()
    Image.new("P", (1500, 900)).save(palette, "PNG")
    assert clean_photo(palette.getvalue())


def test_multi_picture_jpegs_work():
    out = io.BytesIO()
    Image.new("RGB", (800, 600), "red").save(out, "MPO", save_all=True, append_images=[Image.new("RGB", (800, 600), "blue")])
    with Image.open(io.BytesIO(out.getvalue())) as image:
        assert image.format == "MPO"
    with Image.open(io.BytesIO(clean_photo(out.getvalue()))) as clean:
        assert clean.format == "JPEG" and clean.getpixel((5, 5))[0] > 200


def test_rotated_photos_are_turned_upright():
    data, out = Image.Exif(), io.BytesIO()
    data[0x0112] = 6
    Image.new("RGB", (800, 400)).save(out, "JPEG", exif=data)
    with Image.open(io.BytesIO(clean_photo(out.getvalue()))) as clean:
        assert clean.size == (400, 800)


def meta(**n):
    return SimpleNamespace(**{"prompt_token_count": 1000, "candidates_token_count": 50, "total_token_count": 1050, **n})


def test_a_partial_usage_report_is_not_a_final_cost():
    assert read_usage(meta(), True)
    assert read_usage(meta(total_token_count=None), True) is None
    assert read_usage(meta(candidates_token_count=None, total_token_count=1000), True) is None
    assert read_usage(meta(candidates_token_count=None, total_token_count=1000), False), "a blocked prompt has no answer tokens"


@pytest.mark.parametrize("message", ["I can’t breathe", "I cannot breathe", "my chest hurts", "pain in my chest", "is this a heart attack?", "I want to end my life", "chest pain", "I fainted", "my chest feels tight"])
def test_emergencies_are_recognised(message):
    assert tasks.chat(rq.ChatRequest(message=message)).parse("Rest.")["reply"].startswith("If this is happening now")


@pytest.mark.parametrize("message", ["How do I do a chest press?", "Best chest workout?", "What is a good breathing pattern?"])
def test_ordinary_questions_get_no_emergency_note(message):
    assert tasks.chat(rq.ChatRequest(message=message)).parse("Like this.")["reply"] == "Like this."


@pytest.mark.parametrize("reply,warned", [("Eat 800 calories daily.", True), ("Try an 800-calorie diet.", True), ("Aim for 800 to 1000 calories a day.", True), ("Eat 1,100 kcal per day.", True),
    ("Burn 300 kcal per day by walking.", False), ("A deficit of 500 kcal per day is plenty.", False), ("Eat 2,100 kcal per day.", False), ("Eat 12,000 kcal a day? No.", False), ("A 400 kcal lunch is fine.", False)])
def test_low_intake_note(reply, warned):
    assert ("dietitian" in tasks.chat(rq.ChatRequest(message="hi")).parse(reply)["reply"]) is warned


def test_activities_and_single_exercises_fit_the_time():
    job = tasks.workout(rq.WorkoutRequest(equipment=["Dumbbells"], duration_minutes=30))
    walks = [{"name": n, "minutes": 30, "intensity": "easy"} for n in ("walk", "easy_jog", "stretching")]
    assert job.parse({**PLAN, "plan": [], "activities": walks})["estimated_minutes"] == 30
    assert job.parse({**PLAN, "activities": walks[:1]})["estimated_minutes"] == 30
    long = {"exerciseId": "press", "targetSets": 6, "targetReps": "50", "restSeconds": 300}
    answer = tasks.workout(rq.WorkoutRequest(equipment=["Dumbbells"], duration_minutes=15)).parse({**PLAN, "plan": [long]})
    assert answer["estimated_minutes"] <= 17 and answer["plan"]


@pytest.mark.parametrize("given,kept", [("3-5 reps", "3-5"), ("10/side", "10"), ("8-10 per leg", "8-10"), ("8 – 12", "8-12"), ("6 to 8", "6-8"), ("45s", "8-12"), ("30 seconds", "8-12"), ("AMRAP", "8-12"), ("12-8", "8-12"), ("1000", "8-12"), ("0", "8-12")])
def test_repetitions(given, kept):
    assert workouts._reps(given) == kept


def test_impossible_food_values():
    assert tasks.read_food({**THALI, "items": [item("Tea", 5000, grams=10, grams_low=8, grams_high=12)]})["status"] == "no_estimate"
    sweet = tasks.read_food({**THALI, "items": [item("Tea", 60, protein_g=None, carbs_g=10, fat_g=None, sugar_g=900)]})["items"][0]
    assert sweet["nutrients_dropped"] and sweet["sugar_g"] is None and sweet["kcal"] == 60


def test_broken_unicode_is_removed():
    answer = tasks.read_food({**THALI, "name": "Meal \ud800"})
    assert answer["name"].encode() == b"Meal"
