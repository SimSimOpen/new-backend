package net.jemsit.notification.telegram;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.jemsit.common.api.AuthApi;
import net.jemsit.common.dto.message.BookingEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

/**
 * Sends booking changes to the Telegram chats of the people they concern, so a provider hears about a
 * request even with SimSim closed. Free: it uses the login bot. Runs after the booking is committed and
 * off the request thread, so a slow or failing Telegram never delays or breaks a booking.
 *
 * <p>The agent gets new requests, cancellations and reminders; the client gets the agent's answer and
 * the reminder before the appointment. Messages are in Uzbek and Russian, as the users' language is
 * not known here.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class BookingTelegramNotifier {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final TelegramOtpService telegram;
    private final AuthApi authApi;
    private final ObjectMapper objectMapper;

    @Value("${app.admin-panel.url:https://admin.simsim-open.uz}")
    private String adminPanelUrl;

    /** The shape of {@code BookingDTOs.BookingEventPayload}, which lives in the product module. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Payload(String type, Info booking) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Info(Long id, String listingTitle, Long agentId, Long clientId, String clientName, String clientPhone,
                LocalDateTime startAt, LocalDateTime endAt, String status, String note) {
    }

    @Async
    @TransactionalEventListener(fallbackExecution = true)
    public void onBookingEvent(BookingEvent event) {
        try {
            Payload p = objectMapper.convertValue(event.payload(), Payload.class);
            if (p == null || p.type() == null || p.booking() == null) {
                return;
            }
            Info b = p.booking();
            switch (p.type()) {
                case "REQUESTED" -> toAgent(b, "🔔 <b>Yangi yozilish / Новая запись</b>", true);
                case "CANCELLED" -> toAgent(b, "❌ <b>Mijoz bekor qildi / Клиент отменил запись</b>", false);
                case "REMIND_PENDING" -> toAgent(b,
                        "⏰ <b>Javob kutilmoqda / Заявка ждёт ответа</b>", true);
                case "REMIND_UPCOMING" -> {
                    if (event.recipientIds().contains(b.agentId())) {
                        toAgent(b, "⏰ <b>1 soatdan keyin yozilish / Запись через час</b>", false);
                    }
                    if (event.recipientIds().contains(b.clientId())) {
                        toClient(b, "⏰ <b>1 soatdan keyin yozilish / Запись через час</b>");
                    }
                }
                case "ACCEPTED" -> toClient(b, "✅ <b>Yozilish qabul qilindi / Запись подтверждена</b>");
                case "REJECTED" -> toClient(b, "🚫 <b>Yozilish rad etildi / Запись отклонена</b>");
                default -> {
                }
            }
        } catch (Exception e) {
            log.warn("Booking Telegram alert failed: {}", TelegramBotClient.redact(e.getMessage()));
        }
    }

    private void toAgent(Info b, String headline, boolean needsAnswer) {
        StringBuilder text = new StringBuilder(headline).append("\n\n").append(details(b));
        String who = joinNonBlank(b.clientName(), b.clientPhone());
        if (!who.isEmpty()) {
            text.append("\n👤 ").append(esc(who));
        }
        if (b.note() != null && !b.note().isBlank()) {
            text.append("\n💬 ").append(esc(b.note()));
        }
        if (needsAnswer) {
            text.append("\n\nQabul qiling yoki rad eting / Примите или отклоните:\n")
                    .append(adminPanelUrl).append("/bookings");
        }
        send(b.agentId(), text.toString());
    }

    private void toClient(Info b, String headline) {
        send(b.clientId(), headline + "\n\n" + details(b));
    }

    private static String details(Info b) {
        String title = b.listingTitle() == null || b.listingTitle().isBlank() ? "SimSim" : b.listingTitle();
        String when = b.startAt() == null ? ""
                : "\n📅 " + DAY.format(b.startAt()) + "  " + TIME.format(b.startAt())
                + (b.endAt() == null ? "" : "–" + TIME.format(b.endAt()));
        return "<b>" + esc(title) + "</b>" + when;
    }

    private void send(Long userId, String html) {
        if (userId == null) {
            return;
        }
        Long chat = telegram.notificationChat(userId, phoneOf(userId));
        if (chat == null) {
            return;
        }
        try {
            telegram.send(chat, html);
        } catch (Exception e) {
            log.warn("Telegram alert to user {} failed: {}", userId, TelegramBotClient.redact(e.getMessage()));
        }
    }

    /** The account's phone, else its username when that is a number (OTP accounts are keyed by it). */
    private String phoneOf(Long userId) {
        try {
            String phone = authApi.phoneNumber(userId);
            if (phone != null) {
                return phone;
            }
            String username = authApi.getById(userId).username();
            return username != null && username.matches("^\\+?[0-9 ()-]{7,20}$") ? username : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String joinNonBlank(String... parts) {
        return String.join(", ", List.of(parts).stream()
                .filter(Objects::nonNull).filter(s -> !s.isBlank()).distinct().toList());
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
