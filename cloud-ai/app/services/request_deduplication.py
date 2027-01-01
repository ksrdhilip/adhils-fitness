"""Two copies of one request share one AI call. Answers stay in memory for a few minutes and are never stored."""
import asyncio
import hashlib
import time
from collections import OrderedDict
from typing import Any, Awaitable, Callable, Optional

KEEP_SECONDS = 600
MAX_ENTRIES = 32


class RequestIdReused(Exception):
    pass


def opaque_key(*parts: str) -> str:
    return hashlib.sha256("\x1f".join(parts).encode()).hexdigest()


class Deduplicator:
    def __init__(self, clock: Callable[[], float] = time.monotonic):
        self._clock = clock
        self._entries: "OrderedDict[str, tuple]" = OrderedDict()

    async def run(self, key: str, fingerprint: str, work: Callable[[], Awaitable[Any]], keep: Callable[[Any], bool]) -> Any:
        self._purge()
        known = self._entries.get(key)
        if known:
            if known[1] != fingerprint:
                raise RequestIdReused()
            return await asyncio.shield(known[0])
        # A separate task, so a phone that loses its connection doesn't interrupt the accounting.
        task = asyncio.ensure_future(work())
        self._entries[key] = (task, fingerprint, self._clock())
        task.add_done_callback(lambda t: self._finished(key, t, keep))
        return await asyncio.shield(task)

    def _finished(self, key: str, task: "asyncio.Future", keep: Callable[[Any], bool]) -> None:
        failed = task.cancelled() or task.exception() is not None
        if failed or not keep(task.result()):
            current = self._entries.get(key)
            if current and current[0] is task:
                del self._entries[key]

    def _purge(self) -> None:
        now = self._clock()
        for key in [k for k, (task, _, at) in self._entries.items() if task.done() and now - at > KEEP_SECONDS]:
            del self._entries[key]
        finished = [k for k, (task, _, _) in self._entries.items() if task.done()]
        for key in finished[:max(0, len(self._entries) - MAX_ENTRIES + 1)]:
            del self._entries[key]
