"""Whole requests through the real application, with Gemini, storage and time replaced."""
import asyncio
import json
import logging
import sys

import httpx
import pytest

from app.providers.budget_store import MemoryBudgetStore
from app.services.gemini_service import ProviderError, ProviderResult
from app.services.pricing import Usage
from tests.fixtures.fakes import PLAN, THALI, Clock, FakeProvider, bearer, make_app, photo

YES = {"consent_external_ai": True}
CHAT = {**YES, "message": "How do I squat?"}


def http(app):
    return httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://service.test")


def call(app, method, path, who="phone-1", **kw):
    async def go():
        async with http(app) as c:
            return await c.request(method, path, headers={**(bearer(who) if who else {}), **kw.pop("headers", {})}, **kw)
    return asyncio.run(go())


def food(app, data=None, rid="r1", path="/api/v1/food/estimate", consent="true", **fields):
    return call(app, "POST", path, data={"request_id": rid, "consent_external_ai": consent, **fields}, files={"photo": ("f.jpg", photo() if data is None else data, "image/jpeg")})


def code(r):
    return r.status_code, r.json()["error"]["code"]


def spent(app):
    return call(app, "GET", "/api/v1/ai/budget").json()


# ---- features ----
def test_food_photo():
    p = FakeProvider(THALI)
    r = food(make_app(p), hints='["sadam"]', data=photo(exif=True))
    a = r.json()
    assert r.status_code == 200 and a["status"] == "estimated" and a["model"] == "gemini-helium" and a["request_id"] == "r1" and a["budget"]["level"] == "normal"
    sent = p.calls[0]
    assert len(p.calls) == 1 and sent.thinking == "low" and "cooked white rice" in sent.turns[0][1] and b"SECRET" not in sent.images[0]


def test_food_contract_the_app_already_reads():
    """BackendApi.parseFood needs these exact names and types."""
    for path in ("/api/v1/food/estimate", "/v1/food/analyze"):
        a = food(make_app(FakeProvider(THALI)), path=path).json()
        assert a["status"] == "estimated" and all(type(a[k]) is int for k in ("kcal", "kcal_low", "kcal_high", "v")) and all(isinstance(a[k], str) for k in ("name", "portion", "model"))
        for i in a["items"]:
            assert type(i["kcal"]) is int and i["name"] and isinstance(i["portion"], str) and isinstance(i["matches"], list)
            assert {"quantity", "unit", "grams", "grams_low", "grams_high", "preparation", "portion_uncertainty", "ingredient_uncertainty", "protein_g", "carbs_g", "fat_g", "fiber_g", "sugar_g", "sodium_mg"} <= set(i)


def test_photo_without_food_can_be_tried_again():
    p = FakeProvider({"status": "no_food"}, THALI)
    app = make_app(p)
    first = food(app).json()
    assert first["status"] == "no_food" and first["code"] == "NO_FOOD_DETECTED" and "kcal" not in first
    assert food(app).json()["status"] == "estimated"


@pytest.mark.parametrize("path,body,answer,thinking", [
    ("/api/v1/ai/chat", CHAT, "Keep your chest up.", "minimal"), ("/api/v1/ai/generate-workout", {**YES, "equipment": ["Dumbbells"]}, PLAN, "medium"),
    ("/api/v1/ai/generate-workout", {**YES, "equipment": ["Dumbbells"], "mode": "daily"}, PLAN, "low"),
    ("/api/v1/ai/adjust-workout", {**YES, "equipment": ["Dumbbells"], "plan": [{"exerciseId": "press"}], "change": "shorter"}, PLAN, "low"),
    ("/api/v1/ai/nutrition-suggestion", {**YES, "remaining": {"protein_g": 30}}, {"suggestions": [{"title": "Dal", "why": "Protein", "items": [{"name": "dal", "grams": 200}]}]}, "low"),
    ("/api/v1/ai/progress-analysis", {**YES, "week": {"workouts_completed": 3}}, {"summary": "Three sessions.", "wins": ["3 sessions"], "focus": [], "next_steps": []}, "medium")])
def test_every_operation(path, body, answer, thinking):
    p = FakeProvider(answer)
    app = make_app(p)
    r = call(app, "POST", path, json=body)
    assert r.status_code == 200, r.text
    assert p.calls[0].thinking == thinking and r.json()["model"] == "gemini-helium"
    no = call(app, "POST", path, json={**body, "consent_external_ai": False})
    missing = call(app, "POST", path, json={k: v for k, v in body.items() if k != "consent_external_ai"})
    assert code(no) == code(missing) == (403, "CONSENT_REQUIRED") and len(p.calls) == 1


def test_app_client_routes():
    app = make_app(FakeProvider("Hello."))
    status = call(app, "POST", "/v1/status", json={}).json()
    assert status["service"] == "adhils-ai" and status["gemini"] is True and status["photos"] is True and status["remaining_today"] == 5000
    chat = {"message": "Hi", "history": [], "goal_archetype": "Athletic Lean", "equipment": "Home Gym"}
    assert code(call(app, "POST", "/v1/coach/chat", json=chat)) == (403, "CONSENT_REQUIRED")
    assert call(app, "POST", "/v1/coach/chat", json={**chat, **YES}).json()["source"] == "gemini"
    lenient = make_app(FakeProvider("Hello."), COMPAT_TEXT_CONSENT_IMPLIED="true")
    assert call(lenient, "POST", "/v1/coach/chat", json=chat).json()["reply"] == "Hello."
    assert code(call(lenient, "POST", "/v1/coach/chat", json={**chat, "consent_external_ai": False})) == (403, "CONSENT_REQUIRED")
    assert call(app, "POST", "/v1/barcode/lookup", json={"gtin": "12345678"}).json() == {"status": "unavailable"}
    assert code(call(make_app(FakeProvider("x"), COMPAT_ROUTES="false"), "POST", "/v1/status", json={})) == (404, "NOT_FOUND")


def test_checkin_and_label():
    p = FakeProvider({"points": ["Good posture."]})
    files = {n: (f"{n}.jpg", photo(), "image/jpeg") for n in ("front_photo", "previous_photo")}
    r = call(make_app(p), "POST", "/v1/checkin/analyze", data={"request_id": "c1", "consent_external_ai": "true", "archetype": "Lean"}, files=files)
    assert r.json()["analysis"] == "• Good posture." and len(p.calls[0].images) == 2
    off = make_app(FakeProvider("x"), GEMINI_PAID_TIER_CONFIRMED="false")
    r = food(off, path="/v1/food/analyze")
    assert r.status_code == 503 and r.json()["detail"] == "photos_disabled"


# ---- bad input ----
@pytest.mark.parametrize("data", [b"", b"not a picture", photo(kind="GIF"), photo()[:200]])
def test_invalid_images_cost_nothing(data):
    p = FakeProvider(THALI)
    app = make_app(p)
    assert code(food(app, data=data)) == (415, "INVALID_IMAGE")
    assert not p.calls and spent(app)["used_usd"] == "0.000000"


def test_malformed_requests():
    p = FakeProvider("x")
    app = make_app(p)
    form = {"request_id": "r1", "consent_external_ai": "true"}
    assert code(call(app, "POST", "/api/v1/food/estimate", data=form, files={"other": ("a", b"1", "image/jpeg")}))[0] in (415, 422)
    assert code(call(app, "POST", "/api/v1/food/estimate", data=form)) == (422, "INVALID_REQUEST")
    assert code(food(app, rid="../../x")) == (422, "INVALID_REQUEST")
    assert code(food(app, hints="[1]")) == (422, "INVALID_REQUEST")
    assert code(call(app, "POST", "/api/v1/food/estimate", content=b"garbage", headers={"Content-Type": "multipart/form-data; boundary=x"})) == (422, "INVALID_REQUEST")
    assert code(food(app, consent="false")) == (403, "CONSENT_REQUIRED")
    r = call(app, "POST", "/api/v1/ai/chat", json={**YES, "message": {"private": "my secret"}})
    assert code(r) == (422, "INVALID_REQUEST") and "secret" not in r.text and r.json()["error"]["fields"] == ["message"]
    assert code(call(app, "POST", "/api/v1/ai/chat", content=b"{", headers={"Content-Type": "application/json"})) == (422, "INVALID_REQUEST")
    assert code(call(app, "POST", "/api/v1/ai/chat", json={**YES, "message": "x" * 70000})) == (413, "REQUEST_TOO_LARGE")
    assert code(call(app, "POST", "/api/v1/ai/generate-workout", json={**YES, "allowed_exercise_ids": ["press"], "equipment": ["Bodyweight"]})) == (422, "INVALID_REQUEST")
    assert code(call(app, "GET", "/nothing")) == (404, "NOT_FOUND")
    assert not p.calls


def test_size_limit_without_a_content_length():
    async def endless():
        for _ in range(100):
            yield b'{"message":"' + b"x" * 1000
    app = make_app(FakeProvider("x"))

    async def go():
        async with http(app) as c:
            return await c.post("/api/v1/ai/chat", headers=bearer(), content=endless())
    assert code(asyncio.run(go())) == (413, "REQUEST_TOO_LARGE")


def test_client_cannot_choose_the_model():
    p = FakeProvider("Hello.")
    call(make_app(p), "POST", "/api/v1/ai/chat", json={**CHAT, "model": "gemini-ultra", "max_output_tokens": 999999, "thinking": "high"})
    assert p.calls[0].model == "gemini-helium" and p.calls[0].max_output_tokens == 1024 and p.calls[0].thinking == "minimal"


# ---- access ----
def test_every_route_but_health_needs_a_token():
    app = make_app(FakeProvider("x"))
    for path, methods in app.openapi()["paths"].items():
        for method in methods:
            for who in (None, "old-phone", "lost-phone"):
                r = call(app, method.upper(), path, who=who)
                if path in ("/health", "/ready"):
                    assert r.status_code == 200
                else:
                    assert code(r) == (401, "AUTHENTICATION_REQUIRED") and r.headers["www-authenticate"] == "Bearer"


def test_authentication_comes_before_the_body_is_read():
    async def never():
        raise AssertionError("the body was read")
        yield b""
    app = make_app(FakeProvider("x"))

    async def go():
        async with http(app) as c:
            return await c.post("/api/v1/ai/chat", content=never())
    assert asyncio.run(go()).status_code == 401


def test_scopes():
    app = make_app(FakeProvider("x"))
    assert code(call(app, "POST", "/api/v1/ai/chat", who="viewer", json=CHAT)) == (403, "ACCESS_DENIED")
    assert call(app, "GET", "/api/v1/ai/budget", who="viewer").status_code == 200


def test_health_and_readiness_say_little():
    store = MemoryBudgetStore()
    app = make_app(FakeProvider("x"), store)
    assert call(app, "GET", "/health", who=None).json() == {"ok": True}
    assert call(app, "GET", "/ready", who=None).json() == {"ready": True}
    store.available = False
    broken = make_app(FakeProvider("x"), store)
    r = call(broken, "GET", "/ready", who=None)
    assert r.status_code == 503 and r.json() == {"ready": False} and call(broken, "GET", "/health", who=None).status_code == 200
    r = call(make_app(FakeProvider("x"), DEVICE_TOKENS_JSON="oops"), "GET", "/api/v1/ai/status")
    assert code(r) == (503, "AI_UNAVAILABLE")


# ---- provider trouble ----
@pytest.mark.parametrize("failure,expected,counted", [(ProviderError("timeout", True), (504, "PROVIDER_TIMEOUT"), True), (ProviderError("busy", False, 503), (503, "AI_UNAVAILABLE"), False),
    (ProviderError("connection", True), (503, "AI_UNAVAILABLE"), True), (ProviderError("rejected", False, 400), (503, "AI_UNAVAILABLE"), False), (RuntimeError("private text"), (503, "AI_UNAVAILABLE"), True)])
def test_failures_and_what_they_cost(failure, expected, counted):
    app = make_app(FakeProvider(failure))
    r = call(app, "POST", "/api/v1/ai/chat", json=CHAT)
    b = spent(app)
    assert code(r) == expected and "private" not in r.text
    assert (b["uncertain_usd"] != "0.000000") is counted and b["reserved_usd"] == b["spent_usd"] == "0.000000"


@pytest.mark.parametrize("answer", ["{not json", "[]", '"text"', ProviderResult(None, Usage(500, 0, 0, 0, 0, 500), False), ProviderResult(json.dumps(THALI), Usage(500, 0, 0, 9, 0, 509), False)])
def test_unusable_answers_are_paid_for_but_never_shown(answer):
    app = make_app(FakeProvider(answer))
    assert code(food(app)) == (502, "INVALID_AI_RESPONSE")
    assert float(spent(app)["spent_usd"]) > 0


def test_missing_usage_counts_the_whole_hold():
    app = make_app(FakeProvider(ProviderResult("Hello.", None, True)))
    assert call(app, "POST", "/api/v1/ai/chat", json=CHAT).status_code == 200
    assert float(spent(app)["uncertain_usd"]) > 0.007


def test_usage_above_the_hold_is_recorded_in_full():
    app = make_app(FakeProvider("Hello.", usage=Usage(1000, 0, 0, 100, 0, 101_100)))
    assert call(app, "POST", "/api/v1/ai/chat", json=CHAT).status_code == 200
    assert spent(app)["spent_usd"] == "0.752250"


def test_unbilled_failures_are_retried_and_billed_ones_are_not(monkeypatch):
    pauses, real = [], asyncio.sleep

    async def sleep(seconds, *a):
        if seconds >= 1:
            pauses.append(seconds)
            seconds = 0
        await real(seconds, *a)
    monkeypatch.setattr("app.services.runner.asyncio.sleep", sleep)
    p = FakeProvider(ProviderError("busy", False, 503), "Hello.")
    app = make_app(p, PROVIDER_RETRIES="1")
    assert call(app, "POST", "/api/v1/ai/chat", json=CHAT).status_code == 200
    assert len(p.calls) == 2 and 1 <= pauses[0] <= 1.5 and call(app, "GET", "/api/v1/ai/usage").json()["requests"] == 1
    p = FakeProvider(ProviderError("timeout", True), "Hello.")
    assert call(make_app(p, PROVIDER_RETRIES="1"), "POST", "/api/v1/ai/chat", json=CHAT).status_code == 504 and len(p.calls) == 1


def test_unknown_price_blocks_the_call():
    p = FakeProvider("Hello.")
    app = make_app(p, GEMINI_COACH_MODEL="gemini-unpriced")
    assert code(call(app, "POST", "/api/v1/ai/chat", json=CHAT)) == (503, "AI_UNAVAILABLE") and not p.calls
    assert call(app, "GET", "/ready", who=None).status_code == 503


# ---- duplicates ----
def test_the_same_request_is_paid_for_once():
    p = FakeProvider(THALI, delay=0.05)
    app = make_app(p)

    async def go():
        async with http(app) as c:
            def one():
                return c.post("/api/v1/food/estimate", headers=bearer(), data={"request_id": "same", "consent_external_ai": "true"}, files={"photo": ("f.jpg", photo(), "image/jpeg")})
            return [*await asyncio.gather(one(), one(), one()), await one()]
    replies = asyncio.run(go())
    assert len(p.calls) == 1 and len({r.text for r in replies}) == 1
    assert call(app, "GET", "/api/v1/ai/usage").json()["requests"] == 1


def test_request_id_cannot_be_reused_for_something_else():
    app = make_app(FakeProvider("Hello."))

    async def go():
        async with http(app) as c:
            await c.post("/api/v1/ai/chat", headers=bearer(), json={**CHAT, "request_id": "x"})
            other = await c.post("/api/v1/ai/chat", headers=bearer(), json={**CHAT, "message": "Different", "request_id": "x"})
            # The same ID from another phone is another request.
            return other, await c.post("/api/v1/ai/chat", headers=bearer("phone-2"), json={**CHAT, "message": "Different", "request_id": "x"})
    mine, theirs = asyncio.run(go())
    assert code(mine) == (409, "REQUEST_ID_REUSED") and theirs.status_code == 200


def test_withdrawn_consent_also_blocks_a_remembered_answer():
    p = FakeProvider(THALI)
    app = make_app(p)

    async def go():
        async with http(app) as c:
            async def one(consent):
                return await c.post("/api/v1/food/estimate", headers=bearer(), data={"request_id": "r", "consent_external_ai": consent}, files={"photo": ("f.jpg", photo(), "image/jpeg")})
            return await one("true"), await one("false")
    first, second = asyncio.run(go())
    assert first.status_code == 200 and code(second) == (403, "CONSENT_REQUIRED") and "Sadam" not in second.text


def test_lost_connection_still_settles():
    p, store = FakeProvider("Hello.", delay=0.1), MemoryBudgetStore()
    app = make_app(p, store)

    async def go():
        async with http(app) as c:
            with pytest.raises(asyncio.TimeoutError):
                await asyncio.wait_for(c.post("/api/v1/ai/chat", headers=bearer(), json={**CHAT, "request_id": "gone"}), 0.05)
            await asyncio.sleep(0.2)
            return await c.post("/api/v1/ai/chat", headers=bearer(), json={**CHAT, "request_id": "gone"})
    assert asyncio.run(go()).json()["reply"] == "Hello." and len(p.calls) == 1
    month = store.month("owner", "2026-12")
    assert month["reserved_micros"] == 0 and month["spent_micros"] > 0


# ---- budget ----
def seeded(micros, provider=None, clock=None, **env):
    store, clock = MemoryBudgetStore(), clock or Clock()
    from app.services.ledger import new_month
    store.months["owner_2026-12"] = {**new_month("owner", "2026-12"), "spent_micros": micros}
    p = provider or FakeProvider("Hello.")
    return make_app(p, store, clock, **env), p, store, clock


def test_warning_at_four_dollars():
    app, _, _, _ = seeded(4_000_000)
    r = call(app, "POST", "/api/v1/ai/chat", json=CHAT).json()
    assert r["budget"]["level"] == "warning" and r["budget"]["percent_used"] == 80
    assert spent(app)["warning_at_usd"] == "4.000000"


def test_cost_saving_mode():
    app, p, _, _ = seeded(4_500_000, FakeProvider(PLAN))
    body = {**YES, "equipment": ["Dumbbells"]}
    r = call(app, "POST", "/api/v1/ai/generate-workout", json={**body, "user_initiated": False})
    assert code(r) == (429, "COST_SAVING_MODE") and not p.calls
    r = call(app, "POST", "/api/v1/ai/generate-workout", json=body)
    assert r.status_code == 200 and p.calls[0].thinking == "low" and r.json()["budget"]["level"] == "saving"


def test_exhausted_budget_stops_everything_until_next_month():
    app, p, store, clock = seeded(4_745_000)
    r = call(app, "POST", "/api/v1/ai/chat", json=CHAT)
    assert code(r) == (429, "MONTHLY_BUDGET_EXCEEDED") and not p.calls
    e = r.json()["error"]
    assert e["resets_at"] == "2027-01-01T00:00:00-08:00" and e["retryable"] is False and int(r.headers["retry-after"]) == e["retry_after_seconds"] > 86400
    assert code(food(app)) == (429, "MONTHLY_BUDGET_EXCEEDED")
    assert call(app, "GET", "/api/v1/ai/budget").status_code == 200, "looking at the budget still works"
    clock.now = clock.now.replace(year=2027, month=1, day=1, hour=9)
    assert call(app, "POST", "/api/v1/ai/chat", json=CHAT).status_code == 200


def test_budget_is_shared_by_all_devices():
    app, _, store, _ = seeded(0)
    for who in ("phone-1", "phone-2"):
        assert call(app, "POST", "/api/v1/ai/chat", who=who, json=CHAT).status_code == 200
    assert list(store.months) == ["owner_2026-12"] and store.months["owner_2026-12"]["requests"] == 2


def test_simultaneous_requests_cannot_pass_the_limit():
    app, p, store, _ = seeded(4_700_000, FakeProvider("Hello.", delay=0.02, usage=Usage(1000, 0, 0, 900, 0, 1900)))

    async def go():
        async with http(app) as c:
            return await asyncio.gather(*(c.post("/api/v1/ai/chat", headers=bearer(), json={**CHAT, "request_id": f"n{i}"}) for i in range(12)))
    replies = asyncio.run(go())
    good = sum(r.status_code == 200 for r in replies)
    assert 0 < good < 12 and len(p.calls) == good and store.months["owner_2026-12"]["spent_micros"] <= 4_750_000


def test_restart_keeps_spending_and_unfinished_holds():
    store, clock = MemoryBudgetStore(), Clock()  # stands for the database, which outlives the instance
    call(make_app(FakeProvider("Hello."), store, clock), "POST", "/api/v1/ai/chat", json=CHAT)
    before = store.months["owner_2026-12"]["spent_micros"]

    async def killed():
        app = make_app(FakeProvider("Hello.", delay=30), store, clock)
        async with http(app) as c:
            task = asyncio.ensure_future(c.post("/api/v1/ai/chat", headers=bearer(), json={**CHAT, "request_id": "cut"}))
            await asyncio.sleep(0.1)
            store.available = False  # the instance disappears before it can settle
            task.cancel()
    asyncio.run(killed())
    store.available = True
    b = spent(make_app(FakeProvider("Hello."), store, clock))
    assert b["spent_usd"] == f"0.{before:06d}" and float(b["reserved_usd"]) > 0
    app = make_app(FakeProvider("Hello."), store, clock)
    assert code(call(app, "POST", "/api/v1/ai/chat", json={**CHAT, "request_id": "cut"})) == (409, "REQUEST_IN_PROGRESS")
    assert call(app, "POST", "/v1/coach/chat", json={**CHAT, "request_id": "cut"}).status_code == 503
    clock.forward(minutes=5)
    assert call(app, "POST", "/api/v1/ai/chat", json={**CHAT, "request_id": "cut"}).status_code == 200
    assert float(spent(app)["uncertain_usd"]) > 0


def test_no_trusted_budget_means_no_ai():
    p, store = FakeProvider("Hello."), MemoryBudgetStore()
    app = make_app(p, store)
    store.available = False
    r = call(app, "POST", "/api/v1/ai/chat", json=CHAT)
    assert code(r) == (503, "BUDGET_SERVICE_UNAVAILABLE") and r.headers["retry-after"] == "30" and not p.calls
    assert code(call(app, "GET", "/api/v1/ai/budget")) == (503, "BUDGET_SERVICE_UNAVAILABLE")


def test_failed_settlement_keeps_the_hold_and_still_answers():
    store = MemoryBudgetStore()

    class Outage(FakeProvider):
        async def generate(self, c):
            store.available = False
            return await super().generate(c)
    app = make_app(Outage("Hello."), store)
    r = call(app, "POST", "/api/v1/ai/chat", json=CHAT)
    store.available = True
    assert r.status_code == 200 and "budget" not in r.json() and float(spent(app)["reserved_usd"]) > 0


def test_rate_and_daily_limits():
    app = make_app(FakeProvider("Hello."), RATE_PER_MINUTE_CHAT="1")

    async def twice(a):
        async with http(a) as c:
            return [await c.post("/api/v1/ai/chat", headers=bearer(), json=CHAT) for _ in range(2)]
    ok, limited = asyncio.run(twice(app))
    assert ok.status_code == 200 and code(limited) == (429, "RATE_LIMIT_EXCEEDED") and limited.json()["error"]["limit"] == "minute" and 0 < int(limited.headers["retry-after"]) <= 61
    _, limited = asyncio.run(twice(make_app(FakeProvider("Hello."), DAILY_LIMIT_CHAT="1")))
    assert code(limited) == (429, "RATE_LIMIT_EXCEEDED") and limited.json()["error"]["limit"] == "daily"


def test_usage_report():
    app = make_app(FakeProvider(THALI))
    food(app)
    u = call(app, "GET", "/api/v1/ai/usage").json()
    # 1000 input at $1.50 and 300 output (200 text + 100 thinking) at $7.50 per million
    assert u["cost_usd"] == "0.003750" and u["by_operation"]["food"]["thought_tokens"] == 100 and u["by_model"]["gemini-helium"]["output_tokens"] == 300


# ---- privacy and independence ----
def test_logs_contain_nothing_personal(capsys):
    secret = "ZEBRA-private-knee-injury"
    p = FakeProvider(f"{secret} answer", RuntimeError(secret), "Hello.")
    app = make_app(p)
    call(app, "POST", "/api/v1/ai/chat", json={**CHAT, "message": secret, "request_id": "my-own-id"})
    call(app, "POST", "/api/v1/ai/chat", json={**CHAT, "message": secret, "goal_archetype": secret})
    call(app, "POST", "/api/v1/ai/chat", json={**CHAT, "message": [secret]})
    food(make_app(FakeProvider({**THALI, "name": secret})), hints=json.dumps([secret]))
    call(app, "GET", f"/{secret}")
    logging.getLogger("some.library").error("failed with %s", secret)
    try:
        raise ValueError(secret)
    except ValueError:
        logging.getLogger("uvicorn.error").exception("crash %s", secret)
    out = capsys.readouterr()
    lines = [json.loads(line) for line in out.out.splitlines()]
    assert len(lines) > 8 and {"request", "request_settled", "library_message"} <= {line["event"] for line in lines}
    everything = out.out + out.err
    for private in ("ZEBRA", "Sadam", "my-own-id", "a" * 43, "sha256", "Traceback"):
        assert private not in everything


def test_accounting_contains_nothing_personal():
    store = MemoryBudgetStore()
    call(make_app(FakeProvider("ZEBRA answer"), store), "POST", "/api/v1/ai/chat", json={**CHAT, "message": "ZEBRA", "request_id": "ZEBRA-id"})
    assert "ZEBRA" not in repr((store.months, store.days, store.requests)) and "phone-1" not in repr(store.requests)


def test_photos_never_touch_the_disk(monkeypatch):
    import tempfile
    monkeypatch.setattr(tempfile.SpooledTemporaryFile, "rollover", lambda self: pytest.fail("a photo was written to disk"))
    import random
    noise = photo((1600, 1600)) + random.Random(1).randbytes(3_000_000)
    assert food(make_app(FakeProvider(THALI)), data=noise).status_code == 200


def test_service_stands_alone():
    """No home server, personal database or other project code is imported or named."""
    from pathlib import Path
    source = "\n".join(p.read_text() for p in Path("app").rglob("*.py"))
    for name in ("sqlite", "BACKEND_SECRET_KEY", "secure_channel", "adhils_fitness.db", "X-Secure-Session", "from backend", "import backend", "192.168"):
        assert name not in source
    assert not [m for m in sys.modules if m == "backend" or m.startswith("backend.")]
    # conftest.py blocks every network connection, so each test above also ran with the home server unreachable.
