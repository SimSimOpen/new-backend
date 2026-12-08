package net.jemsit.notify;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class NotifyStreamRegistryTest {

    private final NotifyStreamRegistry registry =
            new NotifyStreamRegistry(new NotifyProperties(), mock(NotifyStore.class));

    @Test
    void heartbeatSurvivesAnUnexpectedExceptionAndDropsThatStream() throws Exception {
        SseEmitter broken = mock(SseEmitter.class);
        doThrow(new IllegalArgumentException("boom")).when(broken).send(any(SseEmitter.SseEventBuilder.class));
        SseEmitter healthy = mock(SseEmitter.class);
        registry.register("phone-a", broken);
        registry.register("phone-b", healthy);

        assertThatCode(registry::heartbeats).doesNotThrowAnyException();

        assertThat(registry.isConnected("phone-a")).isFalse();
        assertThat(registry.isConnected("phone-b")).isTrue();
        verify(healthy).send(any(SseEmitter.SseEventBuilder.class));
    }

    @Test
    void failedWriteRemovesTheStream() throws Exception {
        SseEmitter gone = mock(SseEmitter.class);
        doThrow(new IOException("Broken pipe")).when(gone).send(any(SseEmitter.SseEventBuilder.class));
        registry.register("phone", gone);

        assertThat(registry.broadcast(SseEmitter.event().comment("x"))).isZero();
        assertThat(registry.openStreamCount()).isZero();
    }

    @Test
    void aDeviceKeepsAtMostThreeStreams() {
        List<SseEmitter> opened = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            SseEmitter emitter = mock(SseEmitter.class);
            opened.add(emitter);
            registry.register("phone", emitter);
        }
        assertThat(registry.openStreamCount()).isEqualTo(NotifyStreamRegistry.MAX_STREAMS_PER_DEVICE);
        verify(opened.get(0)).complete();
        verify(opened.get(7), never()).complete();
    }
}
