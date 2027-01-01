"""Synthetic stand-ins. Nothing here reaches a network."""
import asyncio
import hashlib
import io
import json
import threading
from datetime import datetime, timedelta, timezone

from google.api_core.exceptions import Aborted, ServiceUnavailable
from google.auth.credentials import AnonymousCredentials
from google.cloud import firestore
from google.cloud.firestore_v1.types import document as pb_document
from google.cloud.firestore_v1.types import firestore as pb
from PIL import Image

from app.config import load_settings
from app.dependencies import build_services
from app.main import create_app
from app.providers.budget_store import MemoryBudgetStore
from app.services.gemini_service import ProviderResult
from app.services.pricing import Usage

TOKENS = {"phone-1": "a" * 43, "phone-2": "b" * 43, "viewer": "c" * 43, "old-phone": "d" * 43, "lost-phone": "e" * 43}


def device_list(**changes):
    rows = [{"id": n, "sha256": hashlib.sha256(t.encode()).hexdigest(), "scopes": ["ai", "usage"], "expires": "2099-01-01", **changes.get(n.replace("-", "_"), {})} for n, t in TOKENS.items()]
    return json.dumps({"devices": rows})


DEVICES = device_list(viewer={"scopes": ["usage"]}, old_phone={"expires": "2020-01-01"}, lost_phone={"disabled": True})
ENV = {"APP_ENV": "test", "BUDGET_STORE": "memory", "GEMINI_PAID_TIER_CONFIRMED": "true", "DEVICE_TOKENS_JSON": DEVICES,
       "RATE_PER_MINUTE_DEVICE": "600", "PROVIDER_RETRIES": "0", "DAILY_LIMIT_TOTAL": "5000",
       **{f"RATE_PER_MINUTE_{o}": "60" for o in ("FOOD", "CHAT", "WORKOUT")}, **{f"DAILY_LIMIT_{o}": "1000" for o in ("FOOD", "CHAT", "WORKOUT")}}


class Clock:
    def __init__(self, at="2026-12-20T18:00:00+00:00"):
        self.now = datetime.fromisoformat(at)

    def __call__(self):
        return self.now

    def forward(self, **delta):
        self.now += timedelta(**delta)


class FakeProvider:
    """Answers from a script. An exception in the script is raised."""
    def __init__(self, *script, usage=Usage(1000, 0, 0, 200, 100, 1300), delay=0.0):
        self.script, self.usage, self.delay, self.calls = list(script), usage, delay, []

    async def generate(self, call):
        self.calls.append(call)
        if self.delay:
            await asyncio.sleep(self.delay)
        step = self.script.pop(0) if len(self.script) > 1 else self.script[0]
        if isinstance(step, BaseException):
            raise step
        if isinstance(step, ProviderResult):
            return step
        return ProviderResult(step if isinstance(step, str) else json.dumps(step), self.usage, True)


def make_app(provider=None, store=None, clock=None, **env):
    settings = load_settings({**ENV, **env})
    return create_app(services=build_services(settings, store or MemoryBudgetStore(), provider, clock=clock or Clock()))


def bearer(name="phone-1"):
    return {"Authorization": f"Bearer {TOKENS[name]}"}


def photo(size=(640, 480), kind="JPEG", exif=False, color=(200, 160, 90)):
    out, extra = io.BytesIO(), {}
    image = Image.new("RGB", size, color)
    if exif:
        data = Image.Exif()
        data[0x010E] = "SECRET-DESCRIPTION"
        data.get_ifd(0x8825)[1] = "N"
        data.get_ifd(0x8825)[2] = (13.0, 4.0, 57.0)
        extra["exif"] = data
    image.save(out, kind, **extra)
    return out.getvalue()


def item(name, kcal=200, **more):
    return {"name": name, "portion": "1 cup", "quantity": 1, "unit": "cup", "grams": 150, "grams_low": 120, "grams_high": 180, "preparation": "steamed", "matches": [name.lower()],
            "kcal": kcal, "kcal_low": int(kcal * .8), "kcal_high": int(kcal * 1.3), "protein_g": kcal * .1 / 4, "carbs_g": kcal * .7 / 4, "fat_g": kcal * .2 / 9, "fiber_g": 2,
            "sugar_g": None, "sodium_mg": None, "portion_uncertainty": "medium", "ingredient_uncertainty": "low", **more}


THALI = {"status": "food", "name": "South Indian thali", "portion": "1 banana leaf", "items": [
    item("Sadam", 205), item("Sambar", 110), item("ரசம்", 40), item("Beans poriyal", 90), item("Thayir sadam", 190), item("Vadai", 135, preparation="deep-fried")]}
PLAN = {"title": "Upper body", "archetype_focus": "Push and pull", "explanation": "Balanced.", "activities": [], "plan": [
    {"exerciseId": "press", "targetSets": 3, "targetReps": "8-10", "targetSeconds": None, "restSeconds": 60, "coachingCue": "Brace"},
    {"exerciseId": "row", "targetSets": 3, "targetReps": "8-10", "targetSeconds": None, "restSeconds": 60, "coachingCue": "Pull to hip"},
    {"exerciseId": "plank", "targetSets": 2, "targetReps": "30s", "targetSeconds": 30, "restSeconds": 45, "coachingCue": "Flat back"}]}


class FakeFirestoreApi:
    """The RPC layer under the real Firestore client. A commit fails when a document it read has changed."""
    def __init__(self):
        self.docs, self.versions, self.reads, self._n, self._lock = {}, {}, {}, 0, threading.Lock()
        self.down, self.conflicts, self.before_commit = False, 0, None

    def _up(self):
        if self.down:
            raise ServiceUnavailable("fake outage")

    def begin_transaction(self, request, metadata=None, **_):
        self._up()
        with self._lock:
            self._n += 1
            name = str(self._n).encode()
            self.reads[name] = {}
        return pb.BeginTransactionResponse(transaction=name)

    def batch_get_documents(self, request, metadata=None, **_):
        self._up()
        now = datetime.now(timezone.utc)
        replies = []
        with self._lock:
            for name in request["documents"]:
                if request.get("transaction"):
                    self.reads[request["transaction"]][name] = self.versions.get(name, 0)
                if name in self.docs:
                    found = pb_document.Document(name=name, fields=self.docs[name].fields, create_time=now, update_time=now)
                    replies.append(pb.BatchGetDocumentsResponse(found=found, read_time=now))
                else:
                    replies.append(pb.BatchGetDocumentsResponse(missing=name, read_time=now))
        return iter(replies)

    def commit(self, request, metadata=None, **_):
        self._up()
        if self.before_commit:
            self.before_commit()
        with self._lock:
            read = self.reads.pop(request["transaction"])
            if any(self.versions.get(n, 0) != v for n, v in read.items()):
                self.conflicts += 1
                raise Aborted("changed")
            for write in request["writes"]:
                self.docs[write.update.name] = write.update
                self.versions[write.update.name] = self.versions.get(write.update.name, 0) + 1
        return pb.CommitResponse()

    def rollback(self, request, metadata=None, **_):
        self.reads.pop(request["transaction"], None)


def firestore_client(api):
    client = firestore.Client(project="synthetic", credentials=AnonymousCredentials())
    client._firestore_api_internal = api
    return client
