package net.jemsit.product.service;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.jemsit.common.dto.message.BookingEvent;
import net.jemsit.product.data.model.booking.Booking;
import net.jemsit.product.data.repository.booking.BookingRepository;
import net.jemsit.product.dto.booking.BookingDTOs.BookingEventPayload;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Second chances, so a provider does not miss a booking:
 * <ul>
 *   <li>{@code REMIND_PENDING} to the agent when a request is still unanswered after {@link #PENDING_AFTER};</li>
 *   <li>{@code REMIND_UPCOMING} to the agent and the client {@link #UPCOMING_BEFORE} before an accepted booking.</li>
 * </ul>
 * Each is sent once per booking (marked on the row) and goes out as an ordinary {@link BookingEvent}, so it
 * reaches open apps over SSE and linked Telegram chats like every other booking change.
 *
 * <p>Own scheduler instead of {@code @Scheduled}, as in {@code NotifyStreamRegistry}. Like the Telegram poller,
 * this assumes one backend instance.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class BookingReminderJob {

    static final Duration PENDING_AFTER = Duration.ofMinutes(30);
    static final Duration UPCOMING_BEFORE = Duration.ofHours(1);

    private final BookingRepository bookingRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    private ScheduledExecutorService scheduler;

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "booking-reminders");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::runSafely, 1, 1, TimeUnit.MINUTES);
    }

    @PreDestroy
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    private void runSafely() {
        try {
            transactionTemplate.executeWithoutResult(status -> remind());
        } catch (Exception e) {
            log.warn("Booking reminders failed: {}", e.getMessage());
        }
    }

    void remind() {
        LocalDateTime now = LocalDateTime.now(BookingService.ZONE);
        for (Booking b : bookingRepository.findPendingToRemind(now.minus(PENDING_AFTER), now)) {
            b.setPendingRemindedAt(now);
            publish(List.of(b.getAgentId()), "REMIND_PENDING", b);
        }
        for (Booking b : bookingRepository.findUpcomingToRemind(now, now.plus(UPCOMING_BEFORE))) {
            b.setUpcomingRemindedAt(now);
            publish(List.of(b.getAgentId(), b.getClientId()), "REMIND_UPCOMING", b);
        }
    }

    private void publish(List<Long> recipients, String type, Booking b) {
        eventPublisher.publishEvent(new BookingEvent(recipients,
                new BookingEventPayload(type, BookingService.toDto(b))));
    }
}
