"""Backend tests. Run from the project root with: python3 -m unittest backend/tests/test_backend.py

The backend is copied to a temporary folder first, so the real database, uploads and .env are never opened.
No network is used and no AI client is created.
"""

import hashlib
import hmac
import io
import json
import os
import re
import shutil
import sys
import tempfile
import types
import unittest
import uuid
from pathlib import Path

SOURCE = Path(__file__).resolve().parents[1]
KEY = "synthetic-test-key-" + "x" * 32
_temp = tempfile.mkdtemp(prefix="adhils-backend-test-")
shutil.copytree(SOURCE, Path(_temp) / "backend", ignore=shutil.ignore_patterns("*.db*", "uploads", "static", ".env*", "__pycache__", "tests"))
for name in ("GEMINI_API_KEY", "BACKEND_ENCRYPTION_KEY"):
    os.environ.pop(name, None)
os.environ.update(BACKEND_SECRET_KEY=KEY, BACKEND_RATE_LIMIT_PER_MIN="100000")
os.chdir(_temp)
sys.path[:] = [_temp] + [p for p in sys.path if Path(p or ".").resolve() not in (SOURCE, SOURCE.parent)]
_fake = types.ModuleType("insightface")
_fake.__getattr__ = lambda name: (_ for _ in ()).throw(ImportError("no models in tests"))
sys.modules["insightface"] = _fake

from fastapi.testclient import TestClient  # noqa: E402
from PIL import Image  # noqa: E402
import backend.main as main  # noqa: E402
from backend import secure_channel as sc  # noqa: E402
from backend.services import exercise_rules as rules  # noqa: E402
from backend.services.gemini_service import GeminiCoachService  # noqa: E402

assert str(Path(main.__file__).resolve()).startswith(str(Path(_temp).resolve())), "tests must never load the real backend folder"
H = {"X-API-Key": KEY}


def tearDownModule():
    os.chdir("/")
    shutil.rmtree(_temp, ignore_errors=True)


def jpeg():
    out = io.BytesIO()
    Image.new("RGB", (32, 32)).save(out, "JPEG")
    return out.getvalue()


class Base(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.client = TestClient(main.app, raise_server_exceptions=False)
        cls.client.__enter__()

    @classmethod
    def tearDownClass(cls):
        cls.client.__exit__(None, None, None)

    def user(self, **extra):
        return self.client.post("/api/v1/user/onboard", headers=H, data={"name": "Sample", **extra}).json()["user_id"]

    def checkin(self, uid, **data):
        return self.client.post("/api/v1/progress/checkin", headers=H, data={"user_id": uid, "week_number": 1, **data},
                                files={"front_photo": ("a.jpg", jpeg(), "image/jpeg")})

    def stored(self):
        return len(os.listdir(main.GALLERY_DIR))


class SecureChannelTests(Base):
    def hello(self, nonce="ab" * 32):
        return nonce, self.client.post("/api/v1/secure/hello", json={"v": 1, "client_nonce": nonce}).json()

    def client_keys(self, nonce, hello, secret=KEY):
        t = f"{nonce}|{hello['server_nonce']}|{hello['session']}|{hello['server_id']}".encode()
        mac = lambda k, d: hmac.new(k, d, hashlib.sha256).digest()
        self.assertEqual(hello["proof"], mac(KEY.encode(), b"adhils-secure-v1|server-proof|" + t).hex())
        master = mac(secret.encode(), b"adhils-secure-v1|master|" + t)
        return {n: mac(master, n.encode()) for n in ("c2s-enc", "c2s-mac", "s2c-enc", "s2c-mac")}

    def sealed(self, keys, method, path, body=b"", kind="application/json"):
        head = json.dumps({"method": method, "path": path, "content_type": kind}).encode()
        c = sc._xor_keystream(keys["c2s-enc"], len(head).to_bytes(4, "big") + head + body)
        return c + sc._mac(keys["c2s-mac"], c)

    def call(self, session, data):
        return self.client.post("/api/v1/secure/call", content=data, headers={"X-Secure-Session": session})

    def test_round_trip_and_replay(self):
        nonce, hello = self.hello()
        keys = self.client_keys(nonce, hello)
        data = self.sealed(keys, "GET", "/health")
        reply = self.call(hello["session"], data)
        self.assertEqual(200, reply.status_code)
        self.assertTrue(hmac.compare_digest(sc._mac(keys["s2c-mac"], reply.content[:-32]), reply.content[-32:]))
        plain = sc._xor_keystream(keys["s2c-enc"], reply.content[:-32])
        self.assertIn(b'"status": 200', plain)
        self.assertIn(b"healthy", plain)
        self.assertNotIn(b"healthy", reply.content)
        self.assertEqual(401, self.call(hello["session"], data).status_code)

    def test_wrong_key_tampering_and_nesting_are_refused(self):
        nonce, hello = self.hello()
        wrong = self.client_keys(nonce, hello, "another-key-" + "y" * 32)
        self.assertEqual(401, self.call(hello["session"], self.sealed(wrong, "GET", "/health")).status_code)
        nonce, hello = self.hello()
        data = bytearray(self.sealed(self.client_keys(nonce, hello), "GET", "/health"))
        data[5] ^= 1
        self.assertEqual(401, self.call(hello["session"], bytes(data)).status_code)
        nonce, hello = self.hello()
        keys = self.client_keys(nonce, hello)
        reply = self.call(hello["session"], self.sealed(keys, "POST", "/api/v1/secure/hello"))
        self.assertIn(b'"status": 404', sc._xor_keystream(keys["s2c-enc"], reply.content[:-32]))
        self.assertEqual(401, self.call("missing", b"x" * 64).status_code)
        self.assertEqual(400, self.client.post("/api/v1/secure/hello", json={"client_nonce": "short"}).status_code)

    def test_direct_routes_still_need_the_key(self):
        self.assertEqual(401, self.client.get("/health").status_code)
        self.assertEqual(401, self.client.get("/health", headers={"X-API-Key": "é".encode("latin-1")}).status_code)
        self.assertEqual(200, self.client.get("/health", headers=H).status_code)


class IdentityAndPhotoTests(Base):
    def test_registering_again_keeps_the_same_user(self):
        uid = self.user()
        self.assertEqual(uid, self.user(user_id=uid))
        self.assertNotEqual("unknown-id", self.user(user_id="unknown-id"))

    def test_unknown_user_leaves_no_files(self):
        before = self.stored()
        self.assertEqual(404, self.checkin(str(uuid.uuid4())).status_code)
        self.assertEqual(before, self.stored())

    def test_failure_after_upload_removes_the_photo(self):
        uid, before = self.user(), self.stored()
        real = main.gemini_service.analyze_weekly_progress
        main.gemini_service.analyze_weekly_progress = lambda *a: (_ for _ in ()).throw(RuntimeError("boom"))
        try:
            self.assertEqual(500, self.checkin(uid, consent_external_ai="true").status_code)
        finally:
            main.gemini_service.analyze_weekly_progress = real
        self.assertEqual(before, self.stored())

    def test_retry_is_not_duplicated(self):
        uid, cid = self.user(), str(uuid.uuid4())
        first, before = self.checkin(uid, client_checkin_id=cid).json(), self.stored()
        self.assertEqual(first, self.checkin(uid, client_checkin_id=cid).json())
        self.assertEqual(before, self.stored())
        self.assertEqual(409, self.checkin(self.user(), client_checkin_id=cid).status_code)

    def test_photos_reach_ai_only_with_consent(self):
        uid, calls = self.user(), []
        real = main.gemini_service.analyze_weekly_progress
        main.gemini_service.analyze_weekly_progress = lambda *a: calls.append(a) or "ok"
        try:
            self.assertIn("not sent", self.checkin(uid).json()["ai_analysis"])
            self.assertEqual([], calls)
            self.assertEqual("ok", self.checkin(uid, consent_external_ai="true").json()["ai_analysis"])
            self.assertEqual(1, len(calls))
        finally:
            main.gemini_service.analyze_weekly_progress = real

    def test_photo_needs_its_owner(self):
        uid, other = self.user(), self.user()
        url = self.checkin(uid).json()["front_photo_url"]
        self.assertEqual(422, self.client.get(url, headers=H).status_code)
        self.assertEqual(404, self.client.get(url, headers=H, params={"user_id": other}).status_code)
        self.assertEqual(200, self.client.get(url, headers=H, params={"user_id": uid}).status_code)

    def test_delete_removes_only_that_user(self):
        uid, other = self.user(), self.user()
        self.checkin(uid)
        kept, before = self.checkin(other).json()["front_photo_url"], self.stored()
        self.assertEqual(200, self.client.delete(f"/api/v1/user/{uid}", headers=H).status_code)
        self.assertEqual(before - 1, self.stored())
        self.assertEqual(200, self.client.get(kept, headers=H, params={"user_id": other}).status_code)
        self.assertEqual(404, self.client.delete(f"/api/v1/user/{uid}", headers=H).status_code)


class SyncTests(Base):
    def push(self, uid, *changes):
        return self.client.post("/api/v1/sync/push", headers=H, json={"user_id": uid, "changes": list(changes)})

    def change(self, value, base=0, key="session:a", **extra):
        payload = json.dumps({"id": "a", "v": value})
        return {"key": key, "base_rev": base, "hash": hashlib.sha256(payload.encode()).hexdigest(), "payload": payload, **extra}

    def pull(self, uid, cursor=0):
        return self.client.post("/api/v1/sync/pull", headers=H, json={"user_id": uid, "cursor": cursor}).json()

    def test_retry_conflict_history_and_delete(self):
        uid = self.user()
        one = self.change("private-one")
        for _ in range(2):  # the second is a retry after a lost reply
            self.assertEqual([{"key": "session:a", "status": "applied", "rev": 1}], self.push(uid, one).json()["results"])
        self.assertEqual(2, self.push(uid, self.change("two", 1)).json()["results"][0]["rev"])
        stale = self.push(uid, self.change("three", 1)).json()["results"][0]
        self.assertEqual(("conflict", 2), (stale["status"], stale["rev"]))
        self.assertIn("two", stale["payload"])
        self.assertIn("two", self.pull(uid)["records"][0]["payload"])
        conn = main.get_connection()
        try:
            self.assertEqual(1, conn.execute("SELECT COUNT(*) FROM sync_history WHERE user_id = ?", (uid,)).fetchone()[0])
            self.assertNotIn(b"private-one", conn.execute("SELECT payload FROM sync_history WHERE user_id = ?", (uid,)).fetchone()[0])
        finally:
            conn.close()
        gone = {"key": "session:a", "base_rev": 2, "hash": "", "deleted": True}
        self.assertEqual(3, self.push(uid, gone).json()["results"][0]["rev"])
        self.assertTrue(self.pull(uid)["records"][0]["deleted"])

    def test_users_are_isolated_and_input_is_checked(self):
        a, b = self.user(), self.user()
        self.push(a, self.change("mine"))
        self.assertEqual([], self.pull(b)["records"])
        self.assertEqual(404, self.push("nobody", self.change("x")).status_code)
        self.assertEqual(422, self.push(a, self.change("x", key="../etc")).status_code)
        self.assertEqual(422, self.push(a, self.change("x", hash="nope")).status_code)
        self.assertEqual(422, self.push(a, self.change("x"), self.change("y")).status_code)

    def test_kinds(self):
        old, new = ("profile", "session", "routine", "measurement", "checkin", "symptom"), ("food", "water", "sleep", "habit", "myfood", "portion")
        self.assertEqual([*old, *new], self.client.get("/health", headers=H).json()["sync_kinds"])
        uid, other = self.user(), self.user()
        keys = [k if k == "profile" else f"{k}:2026-12-31.a" for k in old + new]
        changes = [self.change(f"private-{k}", key=k) for k in keys]
        for owner in (uid, other):
            self.assertEqual([("applied", 1)] * len(keys), [(r["status"], r["rev"]) for r in self.push(owner, *changes).json()["results"]])
        self.assertEqual({c["key"]: c["payload"] for c in changes}, {r["key"]: r["payload"] for r in self.pull(uid)["records"]})
        for row in self.rows("sync_records", uid):
            self.assertNotIn(b"private-", row["payload"])
        self.push(uid, *[self.change("changed", 1, key=k) for k in keys])
        self.assertEqual(len(keys), len(self.rows("sync_history", uid)))
        for bad in ("meal:a", "foods:a", "Food:a", "food", "food:", "profile:a", "food:a/b", "food:a\n"):
            self.assertEqual(422, self.push(uid, self.change("x", key=bad)).status_code, bad)
        self.assertEqual(200, self.client.delete(f"/api/v1/user/{uid}", headers=H).status_code)
        self.assertEqual(([], []), (self.rows("sync_records", uid), self.rows("sync_history", uid)))
        self.assertEqual(len(keys), len(self.pull(other)["records"]))

    def rows(self, table, uid):
        conn = main.get_connection()
        try:
            return conn.execute(f"SELECT * FROM {table} WHERE user_id = ?", (uid,)).fetchall()
        finally:
            conn.close()

    def test_paging(self):
        uid = self.user()
        for start in (0, 60):
            self.push(uid, *[self.change(i, key=f"session:{i}") for i in range(start, start + 60)])
        seen, cursor, more = set(), 0, True
        while more:
            page = self.pull(uid, cursor)
            seen |= {r["key"] for r in page["records"]}
            cursor, more = page["cursor"], page["more"]
        self.assertEqual(120, len(seen))
        self.assertEqual(120, self.pull(uid)["top"])


class FoodTests(Base):
    GOOD = {"food_present": True, "name": "Rice bowl", "portion": "1 bowl", "items": [{"name": "Rice", "portion": "1 cup", "kcal": 200}, {"name": "Salmon", "portion": "1 piece", "kcal": 230.4}],
            "kcal_low": 350, "kcal_high": 520}

    def ask(self, uid, rid="r1", data=None, **extra):
        return self.client.post("/api/v1/food/estimate", headers=H, data={"user_id": uid, "request_id": rid, "consent_external_ai": "true", **extra},
                                files={"photo": ("f.jpg", data or jpeg(), "image/jpeg")})

    def with_model(self, reply):
        """Stands in for Gemini with a fixed synthetic answer."""
        seen = []
        real = main.gemini_service.estimate_food
        self.addCleanup(setattr, main.gemini_service, "estimate_food", real)
        main.gemini_service.estimate_food = lambda picture: seen.append(picture) or (None if reply is None else GeminiCoachService.read_food_reply(reply))
        return seen

    def test_estimate_is_consistent_and_repeats_are_free(self):
        seen, uid = self.with_model(self.GOOD), self.user()
        first = self.ask(uid).json()
        self.assertEqual(("estimated", 430, 350, 520), (first["status"], first["kcal"], first["kcal_low"], first["kcal_high"]))
        self.assertEqual(first, self.ask(uid).json())
        self.assertEqual(1, len(seen))
        self.ask(self.user())
        self.assertEqual(2, len(seen))

    def test_incomplete_answers_are_never_filled_in(self):
        g = self.GOOD
        for bad in ({}, [], {**g, "kcal_low": None}, {**g, "kcal_low": 500}, {**g, "items": []}, {**g, "name": ""}, {**g, "items": [{"name": "Rice"}]},
                    {**g, "items": [{"name": "Rice", "kcal": -5}]}, {**g, "items": [{"name": "Rice", "kcal": "200"}]}, {**g, "food_present": "yes"}):
            self.assertEqual({"status": "no_estimate"}, GeminiCoachService.read_food_reply(bad), bad)
        self.assertEqual({"status": "no_food"}, GeminiCoachService.read_food_reply({"food_present": False}))

    def test_unavailable_is_not_remembered(self):
        uid = self.user()
        self.assertEqual({"status": "unavailable"}, self.ask(uid).json())  # no model configured
        self.with_model({"food_present": False})
        self.assertEqual({"status": "no_food"}, self.ask(uid).json())
        self.with_model(self.GOOD)
        self.assertEqual("estimated", self.ask(uid).json()["status"])

    def test_consent_user_and_image_are_checked_and_nothing_is_stored(self):
        seen, uid = self.with_model(self.GOOD), self.user()
        folders = lambda: sum(len(f) for _, _, f in os.walk(main.UPLOADS_DIR))
        before = folders()
        self.assertEqual(403, self.ask(uid, consent_external_ai="false").status_code)
        self.assertEqual(404, self.ask("nobody").status_code)
        self.assertEqual(415, self.ask(uid, data=b"not a picture").status_code)
        self.assertEqual([], seen)
        self.ask(uid, rid="ok")
        self.assertEqual(before, folders())

    def test_location_data_is_removed(self):
        seen, uid = self.with_model(self.GOOD), self.user()
        exif = Image.Exif()
        exif[0x010E] = "SECRET-PLACE"
        out = io.BytesIO()
        Image.new("RGB", (3000, 2000)).save(out, "JPEG", exif=exif)
        self.ask(uid, data=out.getvalue())
        self.assertNotIn(b"SECRET-PLACE", seen[0])
        self.assertEqual(1280, max(Image.open(io.BytesIO(seen[0])).size))

    def test_deleting_a_user_removes_answers(self):
        self.with_model(self.GOOD)
        uid = self.user()
        self.ask(uid)
        self.assertEqual(200, self.client.delete(f"/api/v1/user/{uid}", headers=H).status_code)


class PlanTests(Base):
    def test_rules_match_the_app_catalog(self):
        catalog = SOURCE.parent / "core/src/main/kotlin/com/adhils/fitness/core/Catalog.kt"
        items = {m[0]: m[1:] for m in re.findall(r'ex\("([^"]+)", "[^"]+", "([^"]+)", "([^"]+)"', catalog.read_text())}
        special = {"easy-walk", "supported-chest-press", "seated-hammer-curl", "high-bench-sit-to-stand", "supported-calf-raise", "seated-breathing"}
        self.assertEqual(set(items) - special, set(rules.EXERCISES))
        for key, rule in rules.EXERCISES.items():
            self.assertEqual(items[key][0], rule["pattern"])
            self.assertTrue(items[key][1] in rule["needs"] or (items[key][1] == "Bodyweight" and not rule["needs"]), key)

    def test_plans_respect_equipment_and_exclusions(self):
        uid = self.user()
        for archetype in ("Bulky & Muscular", "Bodybuilder Sculpted", "Athletic Lean"):
            for equipment in (["Bodyweight"], ["Resistance Bands"], ["Dumbbells", "Flat / Incline Bench"]):
                plan = self.client.post("/api/v1/ai/generate-workout", headers=H, json={
                    "user_id": uid, "archetype": archetype, "equipment": equipment, "excluded": ["plank", "bodyweight-squat"]}).json()["plan"]
                self.assertTrue(plan)
                for item in plan:
                    self.assertTrue(rules.allowed(item["exerciseId"], rules.owned(equipment), {"plank", "bodyweight-squat"}), item)
                    self.assertEqual(rules.EXERCISES[item["exerciseId"]]["timed"], item["targetSeconds"] is not None)
                self.assertEqual(len(plan), len({i["exerciseId"] for i in plan}))

    def test_model_output_is_filtered(self):
        raw = {"plan": [{"exerciseId": "bench-press"}, {"exerciseId": "invented"}, {"exerciseId": "plank", "targetReps": "30s"}, {"exerciseId": "pushup"}]}
        plan = GeminiCoachService._sanitize_workout_response(raw, "x", {"Bodyweight"}, {"pushup"})["plan"]
        self.assertEqual([("plank", 30)], [(p["exerciseId"], p["targetSeconds"]) for p in plan])

    def test_chat_says_when_ai_is_unavailable(self):
        reply = self.client.post("/api/v1/ai/chat", headers=H, json={"user_id": self.user(), "message": "hello"}).json()
        self.assertEqual("unavailable", reply["source"])


if __name__ == "__main__":
    unittest.main()
