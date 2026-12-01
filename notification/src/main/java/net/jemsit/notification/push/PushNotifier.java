package net.jemsit.notification.push;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.jemsit.common.dto.message.BookingEvent;
import net.jemsit.common.dto.message.ChatEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Pushes booking changes and chat messages to the phones of the people they concern, so the SimSim app
 * shows them even when it is closed. Runs off the request thread and after commit, so FCM being slow or
 * down never delays or breaks a booking or a message.
 *
 * <p>The data mirrors the SSE events: {@code kind=booking} carries the same JSON as the {@code booking}
 * event, so the app handles both the same way (and shows each change once).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PushNotifier {

    private static final int MAX_BODY = 300;

    private final FcmClient fcm;
    private final PushTokenStore tokens;
    private final ObjectMapper objectMapper;

    @Async
    @TransactionalEventListener(fallbackExecution = true)
    public void onBookingEvent(BookingEvent event) {
        if (!fcm.isConfigured()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(event.payload());
            Map<String, String> data = Map.of("kind", "booking", "event", json);
            event.recipientIds().stream().filter(Objects::nonNull).distinct().forEach(id -> push(id, data));
        } catch (Exception e) {
            log.warn("Booking push failed: {}", e.getMessage());
        }
    }

    @Async
    @EventListener
    public void onChatEvent(ChatEvent event) {
        if (!fcm.isConfigured()) {
            return;
        }
        try {
            Map<?, ?> payload = objectMapper.convertValue(event.payload(), Map.class);
            if (payload == null || !"message".equals(payload.get("type"))
                    || !(payload.get("message") instanceof Map<?, ?> message)) {
                return;
            }
            String body = String.valueOf(message.get("body"));
            if (body.length() > MAX_BODY) {
                body = body.substring(0, MAX_BODY) + "…";
            }
            Map<String, String> data = new HashMap<>();
            data.put("kind", "chat");
            data.put("conversationId", String.valueOf(payload.get("conversationId")));
            data.put("messageId", String.valueOf(message.get("id")));
            data.put("body", body);
            if (event.senderName() != null) {
                data.put("title", event.senderName());
            }
            event.recipientIds().stream()
                    .filter(Objects::nonNull)
                    .filter(id -> !id.equals(event.senderId()))
                    .distinct()
                    .forEach(id -> push(id, data));
        } catch (Exception e) {
            log.warn("Chat push failed: {}", e.getMessage());
        }
    }

    private void push(Long userId, Map<String, String> data) {
        for (String token : tokens.tokens(userId)) {
            if (fcm.send(token, data) == FcmClient.Result.INVALID_TOKEN) {
                tokens.remove(userId, token);
            }
        }
    }
}
