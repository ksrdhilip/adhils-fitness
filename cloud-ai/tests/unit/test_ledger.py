"""Both stores must follow the same rules, so every test here runs against each."""
import json
from concurrent.futures import ThreadPoolExecutor
from datetime import timedelta
from zoneinfo import ZoneInfo

import pytest

from app.config import load_settings
from app.providers.budget_store import MemoryBudgetStore, StoreUnavailable
from app.providers.firestore_budget_store import FirestoreBudgetStore
from app.services import ledger
from app.services.pricing import Price, PriceBook, UnknownPrice, Usage, actual_cost, format_usd, maximum_cost
from tests.fixtures.fakes import Clock, FakeFirestoreApi, firestore_client

UTC, LA = ZoneInfo("UTC"), ZoneInfo("America/Los_Angeles")
PRICE = Price(1_500_000, 75_000, 7_500_000, "t")
POLICY = ledger.Policy(5_000_000, 4_750_000, 80, 90, True, 10_000, 3)


@pytest.fixture(params=["memory", "firestore"])
def store(request):
    if request.param == "memory":
        return MemoryBudgetStore()
    api = FakeFirestoreApi()
    made = FirestoreBudgetStore(client=firestore_client(api))
    made.api = api
    return made


def ask(key="k1", cost=100_000, user=True, op="chat", daily=10_000):
    return ledger.ReservationRequest(key, "owner", op, "gemini-helium", PRICE, cost, daily, user)


def spend(store, clock, amount, key="seed"):
    r = store.reserve(ask(key, amount), POLICY, clock(), UTC)
    store.settle("owner", r, "completed", amount, Usage(1, 0, 0, 1, 0, 2), clock())


def test_hold_is_replaced_by_the_real_cost(store):
    clock = Clock()
    r = store.reserve(ask(), POLICY, clock(), UTC)
    assert store.month("owner", "2026-12")["reserved_micros"] == 100_000
    month = store.settle("owner", r, "completed", 1_234, Usage(100, 0, 0, 50, 20, 170), clock())
    assert (month["spent_micros"], month["reserved_micros"], month["uncertain_micros"]) == (1_234, 0, 0)
    assert month["by_operation"]["chat"] == {"requests": 1, "cost_micros": 1_234, "input_tokens": 100, "output_tokens": 70, "thought_tokens": 20}


def test_settling_twice_changes_nothing(store):
    clock = Clock()
    r = store.reserve(ask(), POLICY, clock(), UTC)
    assert store.settle("owner", r, "completed", 500, None, clock())
    assert store.settle("owner", r, "completed", 500, None, clock()) is None
    assert store.month("owner", "2026-12")["spent_micros"] == 500


def test_unknown_outcome_keeps_the_money_counted_and_a_known_failure_frees_it(store):
    clock = Clock()
    store.settle("owner", store.reserve(ask("a"), POLICY, clock(), UTC), "uncertain", 0, None, clock())
    assert store.month("owner", "2026-12")["uncertain_micros"] == 100_000
    store.settle("owner", store.reserve(ask("b"), POLICY, clock(), UTC), "released", 0, None, clock())
    assert ledger.committed(store.month("owner", "2026-12")) == 100_000


@pytest.mark.parametrize("spent,level", [(3_999_999, "normal"), (4_000_000, "warning"), (4_499_999, "warning"), (4_500_000, "saving"), (4_749_999, "saving"), (4_750_000, "exhausted")])
def test_thresholds(store, spent, level):
    clock = Clock()
    spend(store, clock, spent)
    assert ledger.level(store.month("owner", "2026-12"), POLICY) == level


def test_safety_reserve_is_never_planned_for(store):
    clock = Clock()
    spend(store, clock, 4_700_000)
    store.reserve(ask("fits", 50_000), POLICY, clock(), UTC)
    with pytest.raises(ledger.LedgerRefusal) as refused:
        store.reserve(ask("one-too-many", 1), POLICY, clock(), UTC)
    assert refused.value.reason == "budget"


def test_saving_mode_refuses_automatic_requests_only(store):
    clock = Clock()
    spend(store, clock, 4_500_000)
    with pytest.raises(ledger.LedgerRefusal) as refused:
        store.reserve(ask("auto", user=False), POLICY, clock(), UTC)
    assert refused.value.reason == "saving"
    assert store.reserve(ask("user"), POLICY, clock(), UTC).level == "saving"


def test_parallel_reservations_cannot_overspend(store):
    clock = Clock()
    policy = ledger.Policy(1_100_000, 1_000_000, 80, 90, True, 10_000, 3)

    def one(n):
        try:
            store.reserve(ask(f"p{n}"), policy, clock(), UTC)
            return "held"
        except ledger.LedgerRefusal as exc:
            return exc.reason
        except StoreUnavailable:
            return "contention"
    with ThreadPoolExecutor(16) as pool:
        results = list(pool.map(one, range(40)))
    month = store.month("owner", "2026-12")
    assert month["reserved_micros"] == 100_000 * results.count("held") <= 1_000_000
    assert results.count("held") >= 1
    if not isinstance(store, FirestoreBudgetStore):
        assert results.count("held") == 10


def test_firestore_conflict_is_retried_with_fresh_numbers():
    api, clock = FakeFirestoreApi(), Clock()
    first, second = FirestoreBudgetStore(client=firestore_client(api)), FirestoreBudgetStore(client=firestore_client(api))

    def interfere():
        api.before_commit = None
        second.reserve(ask("other", 4_700_000), POLICY, clock(), UTC)
    api.before_commit = interfere
    with pytest.raises(ledger.LedgerRefusal) as refused:
        first.reserve(ask("mine", 100_000), POLICY, clock(), UTC)
    assert api.conflicts == 1 and refused.value.reason == "budget"


def test_new_month_starts_at_zero_and_late_settlement_goes_to_the_old_one(store):
    clock = Clock("2027-01-01T07:59:00+00:00")  # still 31 December in Los Angeles
    r = store.reserve(ask("late", 4_000_000), POLICY, clock(), LA)
    assert r.period == "2026-12"
    clock.forward(minutes=2)
    assert store.reserve(ask("new", 4_000_000), POLICY, clock(), LA).period == "2027-01"
    store.settle("owner", r, "completed", 7, None, clock())
    assert store.month("owner", "2026-12")["spent_micros"] == 7
    assert store.month("owner", "2027-01")["reserved_micros"] == 4_000_000


def test_reset_date_handles_december_and_summer_time():
    assert ledger.next_reset(Clock()(), LA).isoformat() == "2027-01-01T00:00:00-08:00"
    assert ledger.next_reset(Clock("2026-03-05T00:00:00+00:00")(), LA).isoformat() == "2026-04-01T00:00:00-07:00"


def test_abandoned_request_stays_counted_and_can_be_tried_again(store):
    clock = Clock()
    lost = store.reserve(ask(), POLICY, clock(), UTC)
    with pytest.raises(ledger.LedgerRefusal) as refused:
        store.reserve(ask(), POLICY, clock(), UTC)
    assert refused.value.reason == "in_progress"
    clock.forward(minutes=5)
    again = store.reserve(ask(), POLICY, clock(), UTC)
    month = store.month("owner", "2026-12")
    assert again.attempt == 2 and (month["uncertain_micros"], month["reserved_micros"]) == (100_000, 100_000)
    # The first attempt answering after all must not free anything.
    assert store.settle("owner", lost, "released", 0, None, clock()) is None
    assert ledger.committed(store.month("owner", "2026-12")) == 200_000


def test_abandoned_request_from_last_month_is_charged_to_last_month(store):
    clock = Clock("2026-12-31T23:58:00+00:00")
    store.reserve(ask(), POLICY, clock(), UTC)
    clock.forward(minutes=5)
    store.reserve(ask(), POLICY, clock(), UTC)
    december, january = store.month("owner", "2026-12"), store.month("owner", "2027-01")
    assert (december["uncertain_micros"], december["reserved_micros"], january["reserved_micros"]) == (100_000, 0, 100_000)


def test_attempts_and_daily_limits(store):
    clock = Clock()
    for _ in range(3):
        store.settle("owner", store.reserve(ask(), POLICY, clock(), UTC), "completed", 1, None, clock())
    with pytest.raises(ledger.LedgerRefusal) as refused:
        store.reserve(ask(), POLICY, clock(), UTC)
    assert refused.value.reason == "attempts"
    with pytest.raises(ledger.LedgerRefusal) as refused:
        store.reserve(ask("x", daily=3), POLICY, clock(), UTC)
    assert refused.value.reason == "daily" and refused.value.retry_after == 6 * 3600
    clock.forward(days=1)
    store.reserve(ask("x", daily=3), POLICY, clock(), UTC)


def test_firestore_outage_is_reported_and_leaks_nothing():
    api = FakeFirestoreApi()
    store = FirestoreBudgetStore(client=firestore_client(api))
    api.down = True
    for call in (lambda: store.reserve(ask(), POLICY, Clock()(), UTC), lambda: store.month("owner", "2026-12"), store.ping):
        with pytest.raises(StoreUnavailable) as failed:
            call()
        assert "fake outage" not in str(failed.value)


def test_firestore_keeps_only_accounting_fields():
    api, clock = FakeFirestoreApi(), Clock()
    store = FirestoreBudgetStore(client=firestore_client(api))
    store.settle("owner", store.reserve(ask(), POLICY, clock(), UTC), "completed", 5, Usage(1, 0, 0, 1, 0, 2), clock())
    entry = next(d for n, d in api.docs.items() if "/ai_requests/" in n)
    assert set(entry.fields) == {"owner", "period", "operation", "model", "status", "attempt", "reserved_micros", "cost_micros", "price_version", "input_tokens", "output_tokens",
                                 "thought_tokens", "reserved_at", "settled_at", "expire_at"}


def test_costs_use_whole_microdollars_and_count_each_token_once():
    usage = Usage(prompt_tokens=1000, cached_tokens=400, tool_tokens=10, candidate_tokens=200, thought_tokens=300, total_tokens=1510)
    assert actual_cost(PRICE, usage) == 915 + 30 + 3750  # 610 fresh input, 400 cached, 500 output
    assert usage.unexplained_tokens == 0
    # 90 extra tokens nobody explained are charged like output.
    assert actual_cost(PRICE, Usage(1000, 400, 10, 200, 300, 1600)) == 915 + 30 + 4425
    assert maximum_cost(PRICE, 1, 1) == 2 + 8 and type(maximum_cost(PRICE, 1, 1)) is int
    assert format_usd(4_750_001) == "4.750001" and format_usd(-5) == "-0.000005"


def test_prices_change_on_their_date_and_unknown_models_have_none():
    book, day = PriceBook(), lambda s: Clock(s + "T12:00:00+00:00")().date()
    assert book.price("gemini-helium", day("2026-12-31")).output == 7_500_000
    assert book.price("gemini-3.8-flash", day("2026-12-31")).input == 750_000
    assert book.price("gemini-3.8-flash", day("2027-01-01")).input == 1_500_000
    for model, on in (("gemini-unknown", "2026-12-31"), ("gemini-helium", "2026-01-01")):
        with pytest.raises(UnknownPrice):
            book.price(model, day(on))
    with pytest.raises(ValueError):
        PriceBook({"version": "x", "models": {"m": [{"from": "2026-01-01", "input": 1.5, "cached_input": 1, "output": 1}]}})
