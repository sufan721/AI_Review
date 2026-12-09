package com.aireview.index;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class InMemoryVectorSearchCacheTest {
    private final InMemoryVectorSearchCache cache = new InMemoryVectorSearchCache();

    @Test
    void missReturnsNullAndHitReturnsStoredHits() {
        VectorSearchFilter filter = new VectorSearchFilter(7L, ResourceType.NOTE, 100L, 2, 3);
        float[] vector = new float[]{0.1f, 0.2f};
        assertThat(cache.get(filter, vector)).isNull();

        List<VectorHit> hits = List.of(new VectorHit(1L, 100L, 2, "内容", 0.9f));
        cache.put(filter, vector, hits, 60);
        assertThat(cache.get(filter, vector)).isEqualTo(hits);
    }

    @Test
    void differentVectorOrVersionDoesNotCollide() {
        VectorSearchFilter filter = new VectorSearchFilter(7L, ResourceType.NOTE, 100L, 2, 3);
        cache.put(filter, new float[]{0.1f}, List.of(new VectorHit(1L, 100L, 2, "A", 1f)), 60);
        cache.put(filter, new float[]{0.9f}, List.of(new VectorHit(2L, 100L, 2, "B", 1f)), 60);

        VectorSearchFilter nextVersion = new VectorSearchFilter(7L, ResourceType.NOTE, 100L, 3, 3);
        cache.put(nextVersion, new float[]{0.1f}, List.of(new VectorHit(3L, 100L, 3, "C", 1f)), 60);

        assertThat(cache.get(filter, new float[]{0.1f})).extracting(VectorHit::content).containsExactly("A");
        assertThat(cache.get(filter, new float[]{0.9f})).extracting(VectorHit::content).containsExactly("B");
        assertThat(cache.get(nextVersion, new float[]{0.1f})).extracting(VectorHit::content).containsExactly("C");
    }

    @Test
    void invalidateOnlyRemovesMatchingResource() {
        VectorSearchFilter target = new VectorSearchFilter(7L, ResourceType.NOTE, 100L, 2, 3);
        VectorSearchFilter other = new VectorSearchFilter(7L, ResourceType.NOTE, 200L, 2, 3);
        float[] vector = new float[]{0.1f};
        cache.put(target, vector, List.of(new VectorHit(1L, 100L, 2, "A", 1f)), 60);
        cache.put(other, vector, List.of(new VectorHit(2L, 200L, 2, "B", 1f)), 60);

        cache.invalidate(ResourceType.NOTE, 100L);

        assertThat(cache.get(target, vector)).isNull();
        assertThat(cache.get(other, vector)).isNotNull();
    }

    @Test
    void expiredEntryIsTreatedAsMiss() throws InterruptedException {
        VectorSearchFilter filter = new VectorSearchFilter(7L, ResourceType.NOTE, 100L, 2, 3);
        float[] vector = new float[]{0.1f};
        cache.put(filter, vector, List.of(new VectorHit(1L, 100L, 2, "A", 1f)), 0);
        Thread.sleep(5);
        assertThat(cache.get(filter, vector)).isNull();
    }
}
