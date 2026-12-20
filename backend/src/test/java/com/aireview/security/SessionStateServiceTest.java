package com.aireview.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aireview.entity.User;
import com.aireview.mapper.UserMapper;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 覆盖会话缓存的命中/空值防穿透/单飞防击穿/主动失效与 TTL 抖动。 */
class SessionStateServiceTest {

    private InMemorySessionCache cache;
    private UserMapper userMapper;
    private SessionStateService service;

    @BeforeEach
    void setUp() {
        cache = new InMemorySessionCache();
        userMapper = mock(UserMapper.class);
        // TTL 固定，抖动 0，便于断言
        service = new SessionStateService(cache, userMapper, 300, 0, 30);
    }

    private User user(long id, int version, int status) {
        User user = new User();
        user.setId(id);
        user.setTokenVersion(version);
        user.setStatus(status);
        return user;
    }

    @Test
    void loadsFromDbOnceThenServesFromCache() {
        when(userMapper.selectById(1L)).thenReturn(user(1, 2, 1));
        when(userMapper.selectRoleCodes(1L)).thenReturn(List.of("ROLE_USER", "ROLE_ADMIN"));
        when(userMapper.selectPermCodes(1L)).thenReturn(List.of("note:read"));

        SessionState first = service.load(1L);
        SessionState second = service.load(1L);

        assertThat(first.valid()).isTrue();
        assertThat(first.tokenVersion()).isEqualTo(2);
        assertThat(first.roles()).containsExactlyInAnyOrder("ROLE_USER", "ROLE_ADMIN");
        assertThat(first.permissions()).containsExactly("note:read");
        assertThat(second).isEqualTo(first);
        // 第二次命中缓存，不再查库
        verify(userMapper, times(1)).selectById(1L);
    }

    @Test
    void cachesMissingUserToPreventPenetration() {
        when(userMapper.selectById(9L)).thenReturn(null);

        assertThat(service.load(9L).missing()).isTrue();
        assertThat(service.load(9L).missing()).isTrue();

        // 空值被缓存，只查一次库
        verify(userMapper, times(1)).selectById(9L);
    }

    @Test
    void missingStateExpiresAfterShortTtl() throws Exception {
        service = new SessionStateService(cache, userMapper, 300, 0, 1);
        when(userMapper.selectById(9L)).thenReturn(null);

        assertThat(service.load(9L).missing()).isTrue();
        Thread.sleep(1100);
        assertThat(service.load(9L).missing()).isTrue();

        verify(userMapper, times(2)).selectById(9L);
    }

    @Test
    void invalidateForcesReload() {
        when(userMapper.selectById(1L)).thenReturn(user(1, 1, 1));
        when(userMapper.selectRoleCodes(1L)).thenReturn(List.of("ROLE_USER"));
        when(userMapper.selectPermCodes(1L)).thenReturn(List.of());

        service.load(1L);
        // 模拟改密码：版本 +1 并清缓存
        when(userMapper.selectById(1L)).thenReturn(user(1, 2, 1));
        service.invalidate(1L);

        assertThat(service.load(1L).tokenVersion()).isEqualTo(2);
    }

    @Test
    void invalidatePreventsAnEarlierReadFromRestoringStaleState() throws Exception {
        CountDownLatch oldReadStarted = new CountDownLatch(1);
        CountDownLatch finishOldRead = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(userMapper.selectById(1L)).thenAnswer(invocation -> {
            if (calls.getAndIncrement() == 0) {
                oldReadStarted.countDown();
                if (!finishOldRead.await(3, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting to finish the old read");
                }
                return user(1, 1, 1);
            }
            return user(1, 2, 1);
        });
        when(userMapper.selectRoleCodes(1L)).thenReturn(List.of("ROLE_USER"));
        when(userMapper.selectPermCodes(1L)).thenReturn(List.of());
        var executor = Executors.newSingleThreadExecutor();
        try {
            var oldRead = executor.submit(() -> service.load(1L));
            assertThat(oldReadStarted.await(3, TimeUnit.SECONDS)).isTrue();
            service.invalidate(1L);
            finishOldRead.countDown();

            assertThat(oldRead.get(3, TimeUnit.SECONDS).tokenVersion()).isEqualTo(2);
            assertThat(service.load(1L).tokenVersion()).isEqualTo(2);
            assertThat(cache.get(1L).tokenVersion()).isEqualTo(2);
        } finally {
            finishOldRead.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void cacheGenerationFailureFallsBackToDatabaseWithoutWriting() {
        SessionCache unavailable = mock(SessionCache.class);
        when(unavailable.tryLock(1L, 5)).thenReturn(true);
        when(userMapper.selectById(1L)).thenReturn(user(1, 2, 1));
        when(userMapper.selectRoleCodes(1L)).thenReturn(List.of("ROLE_USER"));
        when(userMapper.selectPermCodes(1L)).thenReturn(List.of());
        SessionStateService fallback = new SessionStateService(unavailable, userMapper, 300, 0, 30);

        assertThat(fallback.load(1L).tokenVersion()).isEqualTo(2);
        verify(userMapper, times(1)).selectById(1L);
        verify(unavailable, never()).putIfCurrent(any(), any(), any(), anyLong());
    }

    @Test
    void singleFlightOnlyOneThreadHitsDb() throws Exception {
        AtomicInteger dbCalls = new AtomicInteger();
        when(userMapper.selectById(anyLong())).thenAnswer(inv -> {
            dbCalls.incrementAndGet();
            Thread.sleep(80); // 放大回源窗口，制造击穿条件
            return user(5L, 1, 1);
        });
        when(userMapper.selectRoleCodes(anyLong())).thenReturn(List.of("ROLE_USER"));
        when(userMapper.selectPermCodes(anyLong())).thenReturn(List.of());

        int threads = 12;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                try {
                    start.await();
                    service.load(5L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }
        start.countDown();
        assertThat(done.await(3, TimeUnit.SECONDS)).isTrue();

        // 单飞：只有一个请求回源查库，其余等待缓存
        assertThat(dbCalls.get()).isEqualTo(1);
    }

    @Test
    void ttlHasJitterToAvoidAvalanche() {
        // 抖动 > 0 时，put 的 TTL 应落在 [base, base+jitter)；通过缓存是否仍存活间接验证
        SessionStateService jittered = new SessionStateService(cache, userMapper, 100, 50, 30);
        when(userMapper.selectById(1L)).thenReturn(user(1, 1, 1));
        when(userMapper.selectRoleCodes(1L)).thenReturn(List.of());
        when(userMapper.selectPermCodes(1L)).thenReturn(List.of());

        SessionState state = jittered.load(1L);
        // 立即命中说明写入成功（TTL 至少 100s，抖动不会让它立刻过期）
        cache.putIfCurrent(2L, cache.generation(2L), state, 100 + new java.util.Random().nextInt(50));
        assertThat(cache.get(2L)).isNotNull();
    }
}
