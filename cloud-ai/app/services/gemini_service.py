"""The only code that talks to Gemini. It never retries by itself and says whether a failure may have cost money."""
import asyncio
import json
from dataclasses import dataclass
from typing import Any, Dict, Optional, Protocol, Tuple

from .pricing import Usage

# Upper bounds used for reservations. Google documents 1,120 tokens per image at high resolution and 2,240 at the maximum.
IMAGE_TOKENS = 2240
OVERHEAD_TOKENS = 512


@dataclass(frozen=True)
class ProviderCall:
    model: str
    system: str
    turns: Tuple[Tuple[str, str], ...]  # (role, text); photos belong to the last turn
    thinking: str
    max_output_tokens: int
    timeout_seconds: float
    schema: Optional[Dict[str, Any]] = None
    images: Tuple[bytes, ...] = ()

    @property
    def max_input_tokens(self) -> int:
        """A token covers at least one byte, so the byte count can't be exceeded."""
        text = len(self.system.encode()) + sum(len(t.encode()) for _, t in self.turns)
        if self.schema:
            text += len(json.dumps(self.schema))
        return text + len(self.images) * IMAGE_TOKENS + OVERHEAD_TOKENS


@dataclass(frozen=True)
class ProviderResult:
    text: Optional[str]
    usage: Optional[Usage]  # None when the provider didn't report it
    complete: bool


class ProviderError(Exception):
    """`billable` is True when Google may have charged for the request."""
    def __init__(self, kind: str, billable: bool, status: Optional[int] = None):
        super().__init__(kind)
        self.kind, self.billable, self.status = kind, billable, status  # kind: timeout, busy, rejected, connection


class Provider(Protocol):
    async def generate(self, call: ProviderCall) -> ProviderResult: ...


def read_usage(meta: Any, answered: bool = False) -> Optional[Usage]:
    """None unless the report is complete. A partial one would book the missing part as free."""
    def count(name: str) -> int:
        value = getattr(meta, name, None)
        return value if type(value) is int and value > 0 else 0
    if meta is None or not count("prompt_token_count") or not count("total_token_count") or (answered and not count("candidates_token_count")):
        return None
    return Usage(count("prompt_token_count"), count("cached_content_token_count"), count("tool_use_prompt_token_count"),
                 count("candidates_token_count"), count("thoughts_token_count"), count("total_token_count"))


class GeminiProvider:
    def __init__(self, api_key: str, client: Any = None):
        self._api_key, self._client = api_key, client

    def _get(self) -> Any:
        if self._client is None:
            from google import genai
            from google.genai import types
            self._client = genai.Client(api_key=self._api_key, vertexai=False, http_options=types.HttpOptions(
                retry_options=types.HttpRetryOptions(attempts=1)))
        return self._client

    async def generate(self, call: ProviderCall) -> ProviderResult:
        from google.genai import errors, types
        contents = [types.Content(role=role, parts=[types.Part.from_text(text=text)]) for role, text in call.turns]
        contents[-1].parts.extend(types.Part.from_bytes(data=i, mime_type="image/jpeg") for i in call.images)
        config = types.GenerateContentConfig(
            system_instruction=call.system, max_output_tokens=call.max_output_tokens, candidate_count=1,
            thinking_config=types.ThinkingConfig(thinking_level=call.thinking.upper(), include_thoughts=False),
            media_resolution="MEDIA_RESOLUTION_HIGH" if call.images else None,
            response_mime_type="application/json" if call.schema else None, response_json_schema=call.schema,
            http_options=types.HttpOptions(timeout=int(call.timeout_seconds * 1000)))
        # No tools are passed, so search grounding, code execution and other paid extras can't run.
        try:
            client = await asyncio.to_thread(self._get)
            reply = await asyncio.wait_for(client.aio.models.generate_content(model=call.model, contents=contents, config=config), call.timeout_seconds + 2)
        except asyncio.TimeoutError:
            raise ProviderError("timeout", True) from None
        except errors.APIError as exc:
            status = exc.code if isinstance(exc.code, int) else None
            if status in (408, 499, 504) or status is None:
                raise ProviderError("timeout", True, status) from None
            # Google documents that requests answered with 4xx or 5xx aren't billed.
            raise ProviderError("busy" if status in (429, 500, 502, 503) else "rejected", False, status) from None
        except Exception as exc:
            names = {c.__name__ for c in type(exc).__mro__}
            if names & {"ConnectError", "ConnectTimeout"}:
                raise ProviderError("connection", False) from None
            raise ProviderError("timeout" if "TimeoutException" in names else "connection", True) from None
        candidates = reply.candidates or []
        reason = getattr(candidates[0].finish_reason, "value", candidates[0].finish_reason) if candidates else None
        parts = (candidates[0].content.parts or []) if candidates and candidates[0].content else []
        text = "".join(p.text for p in parts if p.text and not p.thought).strip() or None
        return ProviderResult(text, read_usage(reply.usage_metadata, text is not None), reason == "STOP")
