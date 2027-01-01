"""The real Google SDK, with its HTTP layer replaced by a scripted transport."""
import asyncio
import json
from types import SimpleNamespace

import pytest
from google import genai
from google.genai import errors, types

from app.services import tasks
from app.services.gemini_service import GeminiProvider, ProviderCall, ProviderError, read_usage
from app.services.pricing import Usage
from tests.fixtures.fakes import THALI, photo

CALL = ProviderCall("gemini-helium", "system", (("user", "a"), ("model", "b"), ("user", "ask")), "low", 512, 20, tasks.FOOD_SCHEMA, (photo((64, 64)),))
META = {"promptTokenCount": 1500, "cachedContentTokenCount": 100, "candidatesTokenCount": 400, "thoughtsTokenCount": 250, "totalTokenCount": 2150}


def provider(monkeypatch, reply):
    """Replaces the SDK's own request function, so everything above it is real."""
    seen = []
    client = genai.Client(api_key="synthetic", http_options=types.HttpOptions(retry_options=types.HttpRetryOptions(attempts=1)))

    async def request(method, path, body, options=None):
        seen.append((method, path, body, options))
        if isinstance(reply, BaseException):
            raise reply
        return types.HttpResponse(headers={}, body=json.dumps(reply))
    monkeypatch.setattr(client._api_client, "async_request", request)
    return GeminiProvider("synthetic", client), seen


def answer(text="{}", reason="STOP", **more):
    return {"candidates": [{"content": {"role": "model", "parts": [{"text": "thinking", "thought": True}, {"text": text}]}, "finishReason": reason}], "usageMetadata": META, **more}


def test_request_and_reply(monkeypatch):
    p, seen = provider(monkeypatch, answer(json.dumps(THALI)))
    result = asyncio.run(p.generate(CALL))
    assert json.loads(result.text) == THALI and result.complete and result.usage == Usage(1500, 100, 0, 400, 250, 2150)
    _, path, body, _ = seen[0]
    sent, config = json.loads(json.dumps(body, default=str)), body["generationConfig"]
    assert path == "models/gemini-helium:generateContent" and [c["role"] for c in sent["contents"]] == ["user", "model", "user"]
    assert config["maxOutputTokens"] == 512 and str(config["thinkingConfig"]["thinking_level" if "thinking_level" in config["thinkingConfig"] else "thinkingLevel"]).endswith("LOW")
    assert config["responseMimeType"] == "application/json" and config["responseJsonSchema"] == tasks.FOOD_SCHEMA
    assert str(config["mediaResolution"]).endswith("HIGH") and "inlineData" in sent["contents"][-1]["parts"][-1]
    assert not body.get("tools"), "no paid extras"


@pytest.mark.parametrize("reply,complete", [(answer("part", "MAX_TOKENS"), False), (answer("x", "SAFETY"), False), ({"promptFeedback": {"blockReason": "SAFETY"}, "usageMetadata": {"promptTokenCount": 10, "totalTokenCount": 10}}, False)])
def test_incomplete_replies(monkeypatch, reply, complete):
    p, _ = provider(monkeypatch, reply)
    result = asyncio.run(p.generate(CALL))
    assert result.complete is complete and result.usage


class ConnectError(Exception):
    pass


class ReadTimeout(Exception):
    pass


@pytest.mark.parametrize("failure,kind,billable", [(errors.ServerError(503, {"error": {"message": "x"}}), "busy", False), (errors.ClientError(429, {"error": {"message": "x"}}), "busy", False),
    (errors.ClientError(400, {"error": {"message": "x"}}), "rejected", False), (errors.ServerError(504, {"error": {"message": "x"}}), "timeout", True), (asyncio.TimeoutError(), "timeout", True),
    (ConnectError(), "connection", False), (ReadTimeout(), "connection", True)])
def test_failures_say_whether_money_may_be_gone(monkeypatch, failure, kind, billable):
    p, _ = provider(monkeypatch, failure)
    with pytest.raises(ProviderError) as error:
        asyncio.run(p.generate(CALL))
    assert (error.value.kind, error.value.billable) == (kind, billable)


def test_missing_usage_is_unknown_not_zero():
    assert read_usage(None) is None and read_usage(SimpleNamespace(prompt_token_count=None)) is None


def test_input_bound_covers_text_schema_and_photos():
    tamil = ProviderCall("m", "அ" * 100, (("user", "12345" * 100),), "low", 1, 1, None, (b"", b""))
    assert tamil.max_input_tokens >= 300 + 500 + 2 * 2240
