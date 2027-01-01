"""Short-term limits, kept in memory. The daily limits that protect the budget are in the durable ledger."""
import time
from collections import defaultdict, deque
from typing import Callable, Deque, Dict, Optional


class RateLimiter:
    def __init__(self, clock: Callable[[], float] = time.monotonic):
        self._clock = clock
        self._hits: Dict[str, Deque[float]] = defaultdict(deque)

    def hit(self, key: str, per_minute: int) -> Optional[int]:
        """Returns None when allowed, or the seconds to wait."""
        now, hits = self._clock(), self._hits[key]
        while hits and now - hits[0] >= 60:
            hits.popleft()
        if len(hits) >= per_minute:
            return max(1, int(60 - (now - hits[0])) + 1)
        hits.append(now)
        return None
