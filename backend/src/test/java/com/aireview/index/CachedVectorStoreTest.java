package com.aireview.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CachedVectorStoreTest {
    @Mock private VectorStore delegate;
    @Mock private VectorSearchCache cache;

    private CachedVectorStore store;
    private final VectorSearchFilter filter =
        new VectorSearchFilter(7L, ResourceType.NOTE, 100L, 2, 3);
    private final float[] vector = new float[]{0.1f, 0.2f, 0.3f};

    @BeforeEach
    void setUp() {
        store = new CachedVectorStore(delegate, cache, 300, 0);
    }

    @Test
    void hitReturnsCachedWithoutTouchingMilvus() {
        List<VectorHit> cached = List.of(new VectorHit(1L, 100L, 2, "缓存命中", 0.9f));
        when(cache.get(filter, vector)).thenReturn(cached);

        List<VectorHit> result = store.search(filter, vector);

        assertThat(result).isEqualTo(cached);
        verify(delegate, never()).search(any(), any());
    }

    @Test
    void missFallsBackToMilvusAndFillsCache() {
        List<VectorHit> fresh = List.of(new VectorHit(2L, 100L, 2, "回源结果", 0.8f));
        when(cache.get(filter, vector)).thenReturn(null);
        when(delegate.search(filter, vector)).thenReturn(fresh);

        List<VectorHit> result = store.search(filter, vector);

        assertThat(result).isEqualTo(fresh);
        verify(delegate, times(1)).search(filter, vector);
        ArgumentCaptor<Long> ttl = ArgumentCaptor.forClass(Long.class);
        verify(cache).put(eq(filter), eq(vector), eq(fresh), ttl.capture());
        assertThat(ttl.getValue()).isEqualTo(300L);
    }

    @Test
    void emptyResultIsCachedToPreventPenetration() {
        when(cache.get(filter, vector)).thenReturn(null);
        when(delegate.search(filter, vector)).thenReturn(List.of());

        store.search(filter, vector);

        verify(cache).put(eq(filter), eq(vector), eq(List.of()), anyLong());
    }

    @Test
    void replaceInvalidatesCacheAfterWritingMilvus() {
        store.replace(ResourceType.NOTE, 100L, List.of());

        verify(delegate).replace(eq(ResourceType.NOTE), eq(100L), any());
        verify(cache).invalidate(ResourceType.NOTE, 100L);
    }

    @Test
    void deleteInvalidatesCacheAfterWritingMilvus() {
        store.delete(ResourceType.DOCUMENT, 200L);

        verify(delegate).delete(ResourceType.DOCUMENT, 200L);
        verify(cache).invalidate(ResourceType.DOCUMENT, 200L);
    }
}
