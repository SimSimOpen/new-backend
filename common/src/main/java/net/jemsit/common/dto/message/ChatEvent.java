package net.jemsit.common.dto.message;

import java.util.List;

/**
 * Something happened in a listing chat that its participants' open browsers should see at once.
 * Published by the product module, pushed by the notification module over /api/event/stream as an
 * SSE event named {@code chat}; the payload is serialized to JSON as it is.
 *
 * <p>{@code senderId} and {@code senderName} are for phone push notifications: the sender is among the
 * recipients (for their other tabs) but must not get a push about their own message, and the name is
 * the notification's title. Either may be null.
 */
public record ChatEvent(List<Long> recipientIds, Object payload, Long senderId, String senderName) {

    public ChatEvent(List<Long> recipientIds, Object payload) {
        this(recipientIds, payload, null, null);
    }
}
