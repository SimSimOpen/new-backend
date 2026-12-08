package net.jemsit.notification.service.impl;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import net.jemsit.notification.service.SseEmitterRegistry;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Open SSE streams per user.
 *
 * <p>A dead stream is only noticed when a write to it fails, so the heartbeat is what keeps this map
 * clean. Two rules protect it:
 * <ul>
 *   <li>The heartbeat task never throws. {@code scheduleAtFixedRate} silently cancels a task that
 *       throws once; that stopped every heartbeat on 2026-12-08, every client then reconnected each
 *       48 s and none of the abandoned streams was ever released, until the heap ran out.</li>
 *   <li>A user holds at most {@link #MAX_STREAMS_PER_USER} streams; a new one closes the oldest, so a
 *       reconnect loop cannot grow the map without bound whatever the cause.</li>
 * </ul>
 */
@Service
@Slf4j
public class SseEmitterRegistryImpl implements SseEmitterRegistry {

    // the clients close the stream after 45s without traffic (heartbeatTimeout) and reconnect
    static final long HEARTBEAT_SECONDS = 20;
    /** Phone + a few browser tabs; anything beyond that is a reconnect loop, not a person. */
    static final int MAX_STREAMS_PER_USER = 5;

    private final Map<String, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final ScheduledExecutorService heartbeatScheduler =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "sse-heartbeat");
                thread.setDaemon(true);
                return thread;
            });

    @PostConstruct
    void startHeartbeat() {
        heartbeatScheduler.scheduleAtFixedRate(this::sendHeartbeats,
                HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stopHeartbeat() {
        heartbeatScheduler.shutdownNow();
    }

    @Override
    public void register(String userId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> evicted = new CopyOnWriteArrayList<>();
        CopyOnWriteArrayList<SseEmitter> list = emitters.compute(userId, (key, current) -> {
            CopyOnWriteArrayList<SseEmitter> open = current != null ? current : new CopyOnWriteArrayList<>();
            open.add(emitter);
            while (open.size() > MAX_STREAMS_PER_USER) {
                evicted.add(open.remove(0));
            }
            return open;
        });
        // Closed outside compute(): completing runs the emitter's callbacks, which call unregister.
        evicted.forEach(this::closeQuietly);
        if (!evicted.isEmpty()) {
            log.info("User {} reached {} SSE streams, closed the oldest {}", userId, MAX_STREAMS_PER_USER, evicted.size());
        }
        log.info("Registered SSE emitter for user {}. Open emitters: {}", userId, list.size());
    }

    @Override
    public void unregister(String userId, SseEmitter emitter) {
        boolean[] removed = {false};
        int[] left = {0};
        emitters.computeIfPresent(userId, (key, open) -> {
            removed[0] = open.remove(emitter);
            left[0] = open.size();
            return open.isEmpty() ? null : open;
        });
        // Completion, timeout and error callbacks can all fire for one emitter: log the first only.
        if (removed[0]) {
            log.info("Unregistered SSE emitter for user {}. Open emitters: {}", userId, left[0]);
        }
    }

    @Override
    public void sendToUser(String userId, String message) {
        List<SseEmitter> userEmitters = emitters.get(userId);
        if (userEmitters == null || userEmitters.isEmpty()) {
            log.info("No open SSE connection for user {}, dropping notification: {}", userId, message);
            return;
        }
        log.info("Sending notification to user {}: {}", userId, message);
        userEmitters.forEach(emitter ->
                send(userId, emitter, SseEmitter.event().name("media-notification").data(message)));
    }

    @Override
    public void sendEvent(String userId, String eventName, Object data) {
        List<SseEmitter> userEmitters = emitters.get(userId);
        if (userEmitters == null || userEmitters.isEmpty()) {
            return;
        }
        userEmitters.forEach(emitter ->
                send(userId, emitter, SseEmitter.event().name(eventName).data(data, MediaType.APPLICATION_JSON)));
    }

    @Override
    public boolean isConnected(String userId) {
        List<SseEmitter> userEmitters = emitters.get(userId);
        return userEmitters != null && !userEmitters.isEmpty();
    }

    /** Streams currently held, over all users; for tests and diagnostics. */
    int openStreamCount() {
        return emitters.values().stream().mapToInt(List::size).sum();
    }

    void sendHeartbeats() {
        try {
            emitters.forEach((userId, userEmitters) -> userEmitters.forEach(emitter ->
                    send(userId, emitter, SseEmitter.event().name("heartbeat").data("ping"))));
        } catch (Throwable t) {
            // Never escape: a throw here would cancel every future heartbeat (see the class comment).
            log.warn("SSE heartbeat round failed: {}", t.toString());
        }
    }

    /**
     * Writes one event; on any failure the stream is dropped from the map right here, without waiting
     * for the container's completion callback, which does not always come for a broken connection.
     */
    private void send(String userId, SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (Exception e) {
            log.debug("SSE send to user {} failed, dropping the stream: {}", userId, e.toString());
            unregister(userId, emitter);
            closeQuietly(emitter);
        }
    }

    private void closeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (Exception e) {
            log.debug("SSE emitter could not be completed: {}", e.toString());
        }
    }
}
