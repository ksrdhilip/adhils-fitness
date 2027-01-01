import asyncio
import json

from app.providers.budget_store import MemoryBudgetStore
from app.services.pricing import Usage
from tests.fixtures.fakes import PLAN, THALI, Clock, FakeProvider, bearer, make_app, photo
from tests.integration.test_api import CHAT, YES, call, code, food, http, spent


def test_remaining_app_routes_answer():
    label = {"status": "read", "name": "Oats", "basis": "100g", "serving_g": 40, "serving_ml": None, "serving_text": None, "nutrients": {"kcal": 380, "protein_g": 13}}
    r = food(make_app(FakeProvider(label)), path="/v1/label/read").json()
    assert r["status"] == "read" and r["basis"] == "100g" and r["nutrients"]["kcal"] == 380
    body = {**YES, "archetype": "Athletic Lean", "fresh_muscles": ["Back"], "equipment": ["Dumbbells"], "excluded": []}
    assert call(make_app(FakeProvider(PLAN)), "POST", "/v1/coach/workout", json=body).json()["plan"][0]["exerciseId"] == "press"
    idea = {"suggestions": [{"title": "Idli plate", "why": "Light", "items": [{"name": "Idli", "grams": 120}]}]}
    body = {**YES, "remaining": {"kcal": 400, "protein_g": None, "carbs_g": None, "fat_g": None, "fiber_g": None}, "foods": ["Idli"], "avoid": ""}
    assert call(make_app(FakeProvider(idea)), "POST", "/v1/nutrition/suggest", json=body).json()["suggestions"][0]["items"] == [{"name": "Idli", "grams": 120}]


def test_empty_allow_list_is_refused_before_any_cost():
    p = FakeProvider(PLAN)
    assert code(call(make_app(p), "POST", "/api/v1/ai/generate-workout", json={**YES, "equipment": ["Dumbbells"], "allowed_exercise_ids": []})) == (422, "INVALID_REQUEST")
    assert not p.calls


def test_same_id_after_restarts_is_paid_at_most_three_times():
    p, store = FakeProvider(THALI), MemoryBudgetStore()
    results = [food(make_app(p, store)) for _ in range(4)]  # each app is a new instance
    assert [r.status_code for r in results] == [200, 200, 200, 409] and code(results[3])[1] == "ATTEMPTS_EXHAUSTED"
    assert len(p.calls) == 3 and spent(make_app(p, store))["spent_usd"] == "0.011250"


def test_form_options():
    p = FakeProvider(THALI)
    food(make_app(p), complex_meal="true")
    assert p.calls[0].thinking == "medium"
    from tests.integration.test_api import seeded
    app, p, _, _ = seeded(4_500_000, FakeProvider(THALI))
    assert code(food(app, user_initiated="false")) == (429, "COST_SAVING_MODE") and not p.calls


def test_shutdown_during_a_call_keeps_the_money_counted():
    store = MemoryBudgetStore()

    async def go():
        app = make_app(FakeProvider("Hello.", delay=30), store)
        async with http(app) as c:
            asyncio.ensure_future(c.post("/api/v1/ai/chat", headers=bearer(), json=CHAT))
            await asyncio.sleep(0.1)
    asyncio.run(go())  # closing the loop cancels everything that is still running
    month = store.months["owner_2026-12"]
    assert month["spent_micros"] == 0 and month["uncertain_micros"] + month["reserved_micros"] > 9000


def test_requests_do_not_queue_behind_each_other():
    async def go():
        async with http(make_app(FakeProvider("Hello.", delay=0.2))) as c:
            start = asyncio.get_running_loop().time()
            replies = await asyncio.gather(*(c.post("/api/v1/ai/chat", headers=bearer(), json=CHAT) for _ in range(4)))
            return [r.status_code for r in replies], asyncio.get_running_loop().time() - start
    statuses, seconds = asyncio.run(go())
    assert statuses == [200] * 4 and seconds < 0.5


def test_a_slow_store_cannot_push_an_answer_past_the_time_limit(monkeypatch):
    import time
    monkeypatch.setattr("app.services.runner.TOTAL_SECONDS", 10.0)

    class Slow(MemoryBudgetStore):
        def settle(self, *a):
            time.sleep(1.5)
            return super().settle(*a)
    store, p = Slow(), FakeProvider("Hello.")

    async def go():
        async with http(make_app(p, store)) as c:
            monkeypatch.setattr("app.services.runner.TOTAL_SECONDS", 9.0)
            began = time.monotonic()
            # Almost no time is left, so the answer waits one second for the store at most.
            real = time.monotonic
            monkeypatch.setattr("app.services.runner.time.monotonic", lambda: real() + (100 if p.calls else 0))
            r = await c.post("/api/v1/ai/chat", headers=bearer(), json=CHAT)
            took = real() - began
            await asyncio.sleep(1)
            return r, took
    r, took = asyncio.run(go())
    assert r.status_code == 200 and "budget" not in r.json() and took < 1.4
    assert store.months["owner_2026-12"]["spent_micros"] == 3750 and store.months["owner_2026-12"]["reserved_micros"] == 0
    assert p.calls[0].timeout_seconds < 2


def test_broken_unicode_from_either_side():
    app = make_app(FakeProvider('{"status":"food","name":"Meal \\ud800","portion":"1","items":' + json.dumps(THALI["items"]) + "}"))
    assert food(app).json()["name"] == "Meal"
    assert code(food(app, rid="r2", hints='["\\ud800"]')) == (422, "INVALID_REQUEST")
    r = call(app, "POST", "/api/v1/ai/chat", content=b'{"consent_external_ai":true,"message":"hi \\ud800"}', headers={"Content-Type": "application/json"})
    assert code(r) == (422, "INVALID_REQUEST")


def test_firestore_is_connected_only_when_needed(monkeypatch):
    from app.config import load_settings
    from app.dependencies import LazyFirestoreStore, build_services
    from app.main import create_app
    from tests.fixtures.fakes import ENV, FakeFirestoreApi, firestore_client
    import google.cloud.firestore as firestore
    made, api = [], FakeFirestoreApi()
    real = firestore_client(api)
    monkeypatch.setattr(firestore, "Client", lambda **kw: made.append(kw) or real)
    settings = load_settings({**ENV, "BUDGET_STORE": "firestore", "GOOGLE_CLOUD_PROJECT": "synthetic"})
    app = create_app(services=build_services(settings, None, FakeProvider("Hello.", usage=Usage(100, 0, 0, 10, 0, 110)), clock=Clock()))
    assert call(app, "GET", "/health", who=None).status_code == 200 and not made
    assert call(app, "POST", "/api/v1/ai/chat", json=CHAT).status_code == 200
    assert made == [{"project": "synthetic", "database": "(default)"}] and spent(app)["spent_usd"] == "0.000225"
    monkeypatch.setattr(firestore, "Client", lambda **kw: (_ for _ in ()).throw(RuntimeError("no credentials")))
    assert LazyFirestoreStore(settings)
    app = create_app(services=build_services(settings, None, FakeProvider("Hello."), clock=Clock()))
    assert code(call(app, "POST", "/api/v1/ai/chat", json=CHAT)) == (503, "BUDGET_SERVICE_UNAVAILABLE")
