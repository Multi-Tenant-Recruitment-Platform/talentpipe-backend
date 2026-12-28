import hashlib
from collections import OrderedDict
from dataclasses import dataclass


@dataclass(frozen=True)
class EmbeddingCacheKey:
    """Inputs hashed to build a collision-free cache key without retaining raw text."""

    kind: str
    model_version: str
    task_type: str
    prepared_text: str

    def digest(self) -> str:
        payload = f"{self.kind}\x00{self.model_version}\x00{self.task_type}\x00{self.prepared_text}"
        return hashlib.sha256(payload.encode("utf-8")).hexdigest()


class EmbeddingCache:
    """Bounded in-memory LRU cache keyed by SHA-256 digests."""

    def __init__(self, max_size: int = 512):
        if max_size < 0:
            raise ValueError("max_size must be non-negative")
        self._max_size = max_size
        self._entries: OrderedDict[str, list[float]] = OrderedDict()

    def get(self, key: EmbeddingCacheKey) -> list[float] | None:
        digest = key.digest()
        if self._max_size == 0 or digest not in self._entries:
            return None
        self._entries.move_to_end(digest)
        return list(self._entries[digest])

    def put(self, key: EmbeddingCacheKey, vector: list[float]) -> None:
        if self._max_size == 0:
            return
        digest = key.digest()
        self._entries[digest] = list(vector)
        self._entries.move_to_end(digest)
        while len(self._entries) > self._max_size:
            self._entries.popitem(last=False)
