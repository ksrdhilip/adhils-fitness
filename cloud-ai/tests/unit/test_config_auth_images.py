import asyncio
import io
import json

import pytest
from PIL import Image

from app import authentication
from app.authentication import AuthUnavailable, Authenticator, parse_devices
from app.config import ConfigError, load_settings
from app.services.image_processor import BadImage, clean_photo
from app.services.rate_limiter import RateLimiter
from tests.fixtures.fakes import DEVICES, ENV, TOKENS, device_list, photo


def test_defaults_match_the_agreed_budget():
    s = load_settings({})
    assert (s.budget_micros, s.reserve_micros, s.spend_limit_micros, s.warning_percent, s.second_warning_percent) == (5_000_000, 250_000, 4_750_000, 80, 90)
    assert s.production and s.budget_enforced and s.budget_store == "firestore" and not s.paid_tier_confirmed
    assert {o.model for o in s.operations.values()} == {"gemini-helium"}
    assert [s.operations[o].thinking for o in ("food", "chat", "daily", "workout", "progress")] == ["low", "minimal", "low", "medium", "medium"]


@pytest.mark.parametrize("env", [{"BUDGET_STORE": "memory"}, {"AI_BUDGET_ENFORCEMENT": "false"}, {"AI_MONTHLY_BUDGET_USD": "five"}, {"AI_MONTHLY_BUDGET_USD": "NaN"},
                                 {"AI_COST_RESERVE_USD": "5"}, {"GEMINI_FOOD_MODEL": "gemini-9-preview"}, {"GEMINI_PRIMARY_MODEL": "gemini-flash-latest"},
                                 {"THINKING_CHAT": "extreme"}, {"BUDGET_TIMEZONE": "Mars/Base"}, {"SERVICE_OWNER_ID": "me@example.com"}])
def test_unsafe_settings_stop_the_service(env):
    with pytest.raises(ConfigError) as error:
        load_settings(env)
    assert not any(v in str(error.value) for v in env.values() if len(v) > 6)


def test_secrets_stay_out_of_repr():
    s = load_settings({**ENV, "GEMINI_API_KEY": "synthetic-key-value"})
    assert "synthetic-key-value" not in repr(s) and "sha256" not in repr(s)


def test_tokens():
    auth = Authenticator(load_settings(ENV))
    assert auth.authenticate(f"Bearer {TOKENS['phone-1']}").id == "phone-1"
    for header in (None, "", "Bearer", f"Basic {TOKENS['phone-1']}", f"Bearer {'z' * 43}", f"Bearer {TOKENS['old-phone']}", f"Bearer {TOKENS['lost-phone']}", f"Bearer {TOKENS['phone-1']} "):
        assert auth.authenticate(header) is None


def test_revoking_a_device_needs_no_restart(tmp_path, monkeypatch):
    file = tmp_path / "devices.json"
    file.write_text(DEVICES)
    auth = Authenticator(load_settings({**ENV, "DEVICE_TOKENS_FILE": str(file)}))
    header, now = f"Bearer {TOKENS['phone-1']}", [1000.0]
    monkeypatch.setattr(authentication.time, "monotonic", lambda: now[0])
    auth._entries = None
    assert auth.authenticate(header)
    file.write_text(device_list(phone_1={"disabled": True}))
    now[0] += 61
    assert auth.authenticate(header) is None
    file.write_text("{broken")
    now[0] += 61
    with pytest.raises(AuthUnavailable):  # nobody gets in with a damaged list
        auth.authenticate(header)


@pytest.mark.parametrize("raw", ["", "[]", "{}", '{"devices":[{"id":"a"}]}', json.dumps({"devices": [{"id": "a", "sha256": "0" * 64, "expires": "2099-01-01", "scopes": ["admin"]}]}),
                                 json.dumps({"devices": [{"id": "a", "sha256": "0" * 64}]})])
def test_damaged_device_lists_are_refused(raw):
    with pytest.raises(AuthUnavailable):
        parse_devices(raw)


def test_photo_loses_metadata_and_size():
    original = photo((3000, 2000), exif=True)
    assert b"SECRET-DESCRIPTION" in original
    clean = clean_photo(original)
    with Image.open(io.BytesIO(clean)) as image:
        assert image.format == "JPEG" and max(image.size) == 1024 and not image.getexif() and not image.info.get("exif")
    assert b"SECRET" not in clean and b"Exif" not in clean


@pytest.mark.parametrize("data", [b"", b"hello", photo()[:300], photo((8, 8)), photo(kind="GIF"), photo(kind="BMP")])
def test_unusable_images(data):
    with pytest.raises(BadImage):
        clean_photo(data)


def test_huge_dimensions_are_refused_before_decoding(monkeypatch):
    monkeypatch.setitem(__import__("app.services.image_processor", fromlist=["x"]).MAX_PIXELS, "PNG", 1000)
    with pytest.raises(BadImage):
        clean_photo(photo(kind="PNG"))


def test_rate_limiter():
    now = [0.0]
    limiter = RateLimiter(lambda: now[0])
    assert [limiter.hit("a", 2), limiter.hit("a", 2), limiter.hit("b", 2)] == [None, None, None]
    assert limiter.hit("a", 2) == 61
    now[0] = 60
    assert limiter.hit("a", 2) is None
