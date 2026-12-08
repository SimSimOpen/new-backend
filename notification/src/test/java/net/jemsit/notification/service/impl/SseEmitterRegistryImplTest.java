package net.jemsit.notification.service.impl;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class SseEmitterRegistryImplTest {

    private final SseEmitterRegistryImpl registry = new SseEmitterRegistryImpl();

    @Test
    void heartbeatRoundSurvivesAnUnexpectedExceptionAndDropsThatStream() throws Exception {
        SseEmitter broken = mock(SseEmitter.class);
        doThrow(new IllegalArgumentException("not an IOException")).when(broken).send(any(SseEmitter.SseEventBuilder.class));
        SseEmitter healthy = mock(SseEmitter.class);
        registry.register("1", broken);
        registry.register("2", healthy);

        assertThatCode(registry::sendHeartbeats).doesNotThrowAnyException();

        assertThat(registry.isConnected("1")).isFalse();
        assertThat(registry.isConnected("2")).isTrue();
        verify(broken).complete();
        verify(healthy).send(any(SseEmitter.SseEventBuilder.class));
    }

    /** The 2026-12-08 outage: the scheduled heartbeat must keep running after a stream throws. */
    @Test
    void scheduledHeartbeatKeepsRunningAfterAStreamThrows() throws Exception {
        SseEmitter broken = mock(SseEmitter.class);
        doThrow(new RuntimeException("boom")).when(broken).send(any(SseEmitter.SseEventBuilder.class));
        registry.register("1", broken);

        AtomicInteger rounds = new AtomicInteger();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            ScheduledFuture<?> task = scheduler.scheduleAtFixedRate(() -> {
                registry.sendHeartbeats();
                rounds.incrementAndGet();
                if (rounds.get() == 1) {
                    registry.register("2", mock(SseEmitter.class));
                }
            }, 0, 20, TimeUnit.MILLISECONDS);
            Thread.sleep(300);
            assertThat(task.isDone()).as("heartbeat task cancelled").isFalse();
            assertThat(rounds.get()).isGreaterThan(3);
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void failedWriteRemovesTheStreamWithoutWaitingForTheContainerCallback() throws Exception {
        SseEmitter gone = mock(SseEmitter.class);
        doThrow(new IOException("Broken pipe")).when(gone).send(any(SseEmitter.SseEventBuilder.class));
        registry.register("7", gone);

        registry.sendEvent("7", "booking", "{}");

        assertThat(registry.isConnected("7")).isFalse();
        assertThat(registry.openStreamCount()).isZero();
    }

    @Test
    void aUserKeepsAtMostFiveStreamsAndTheOldestAreClosed() {
        List<SseEmitter> opened = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            SseEmitter emitter = mock(SseEmitter.class);
            opened.add(emitter);
            registry.register("1", emitter);
        }

        assertThat(registry.openStreamCount()).isEqualTo(SseEmitterRegistryImpl.MAX_STREAMS_PER_USER);
        for (int i = 0; i < 7; i++) {
            verify(opened.get(i), times(1)).complete();
        }
        for (int i = 7; i < 12; i++) {
            verify(opened.get(i), never()).complete();
        }
    }

    @Test
    void streamsOfDifferentUsersDoNotEvictEachOther() {
        for (int user = 0; user < 10; user++) {
            registry.register(String.valueOf(user), mock(SseEmitter.class));
        }
        assertThat(registry.openStreamCount()).isEqualTo(10);
    }

    @Test
    void unregisterTwiceIsHarmless() {
        SseEmitter emitter = mock(SseEmitter.class);
        registry.register("1", emitter);
        registry.unregister("1", emitter);
        registry.unregister("1", emitter);
        assertThat(registry.isConnected("1")).isFalse();
    }

    @Test
    void liveStreamsGetEveryHeartbeat() throws Exception {
        SseEmitter healthy = mock(SseEmitter.class);
        registry.register("1", healthy);
        registry.sendHeartbeats();
        registry.sendHeartbeats();
        verify(healthy, atLeast(2)).send(any(SseEmitter.SseEventBuilder.class));
    }
}
