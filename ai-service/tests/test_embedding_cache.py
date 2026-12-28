import pytest

from app.safety.embedding_cache import EmbeddingCache, EmbeddingCacheKey


def _key(
    prepared_text: str = "Java Spring Boot",
    kind: str = "cv",
    model_version: str = "gemini-embedding-001",
    task_type: str = "SEMANTIC_SIMILARITY",
) -> EmbeddingCacheKey:
    return EmbeddingCacheKey(
        kind=kind,
        model_version=model_version,
        task_type=task_type,
        prepared_text=prepared_text,
    )


def test_get_returns_none_on_miss_and_copy_on_hit():
    cache = EmbeddingCache(max_size=4)
    key = _key()

    assert cache.get(key) is None

    cache.put(key, [0.6, 0.8])
    first_read = cache.get(key)
    assert first_read == [0.6, 0.8]

    first_read[0] = -1.0
    assert cache.get(key) == [0.6, 0.8]


def test_lru_evicts_least_recently_used_entry():
    cache = EmbeddingCache(max_size=2)
    first, second, third = _key("first"), _key("second"), _key("third")

    cache.put(first, [1.0, 0.0])
    cache.put(second, [0.0, 1.0])
    assert cache.get(first) == [1.0, 0.0]

    cache.put(third, [0.5, 0.5])

    assert cache.get(first) == [1.0, 0.0]
    assert cache.get(second) is None
    assert cache.get(third) == [0.5, 0.5]


def test_zero_capacity_disables_caching_and_negative_raises():
    disabled = EmbeddingCache(max_size=0)
    key = _key()
    disabled.put(key, [0.6, 0.8])

    assert disabled.get(key) is None

    with pytest.raises(ValueError, match="non-negative"):
        EmbeddingCache(max_size=-1)


def test_key_digest_separates_kind_model_task_and_text():
    base = _key().digest()

    assert _key(kind="job").digest() != base
    assert _key(model_version="other-model").digest() != base
    assert _key(task_type="RETRIEVAL_DOCUMENT").digest() != base
    assert _key(prepared_text="Different text").digest() != base
