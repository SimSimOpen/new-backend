package net.jemsit.notification.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.jemsit.common.api.AuthApi;
import net.jemsit.common.dto.message.MediaFromMobileStarted;
import net.jemsit.common.dto.message.BookingEvent;
import net.jemsit.common.dto.message.ChatEvent;
import net.jemsit.common.dto.message.MediaUploaded;
import net.jemsit.common.dto.response.auth.AuthenticationResponseDTO;
import net.jemsit.notification.service.NotificationService;
import net.jemsit.notification.service.OtpStore;
import net.jemsit.common.exceptions.UserException;
import net.jemsit.notification.service.SmsNotSentException;
import net.jemsit.notification.service.SmsRequestDTO;
import net.jemsit.notification.service.SmsService;
import net.jemsit.notification.service.SseEmitterRegistry;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;

@Service
@Slf4j
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private final SseEmitterRegistry sseEmitterRegistry;
    private final SmsService smsService;
    private final OtpStore otpStore;
    private final AuthApi authApi;

    /**
     * A stream lives 30 minutes, then the server ends it and the client reconnects (the admin panel,
     * the site and the app all do, within seconds). An endless stream whose client vanished without a
     * clean close would otherwise stay registered for as long as writes to it happened to succeed.
     */
    static final long STREAM_TIMEOUT_MS = 30 * 60 * 1000L;

    @Override
    public SseEmitter openStream(Long userId) {
        String key = String.valueOf(userId);
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        emitter.onCompletion(() -> sseEmitterRegistry.unregister(key, emitter));
        emitter.onTimeout(() -> {
            sseEmitterRegistry.unregister(key, emitter);
            emitter.complete();
        });
        emitter.onError(error -> sseEmitterRegistry.unregister(key, emitter));
        sseEmitterRegistry.register(key, emitter);
        try {
            emitter.send(SseEmitter.event().name("connected").data("Connection established"));
        } catch (IOException e) {
            sseEmitterRegistry.unregister(key, emitter);
            emitter.completeWithError(e);
        }
        log.info("SSE stream opened for user {}", userId);
        return emitter;
    }

    @Override
    public void sendOtp(SmsRequestDTO request) {
        String phoneNumber = OtpStore.normalizePhone(request.phoneNumber());
        String otp = otpStore.issue(phoneNumber);
        try {
            smsService.sendSms(new SmsRequestDTO(phoneNumber), otp);
        } catch (SmsNotSentException e) {
            otpStore.discard(phoneNumber);
            throw new UserException("Could not send the SMS. Please try again or use Telegram");
        }
        log.info("OTP issued for phone number {}", phoneNumber);
    }

    @Override
    public AuthenticationResponseDTO verifyOtp(String phoneNumber, String otp) {
        String key = OtpStore.normalizePhone(phoneNumber);
        otpStore.verify(key, otp);
        log.info("OTP verified for phone number {}", key);
        return authApi.authenticateWithOtp(key);
    }

    @EventListener
    public void onMediaUploaded(MediaUploaded event) {
        notifyUser(event.getUserId(), event.getMessage().getMessage());
    }

    @EventListener
    public void onMediaFromMobileStarted(MediaFromMobileStarted event) {
        notifyUser(event.getUserId(), event.getMessage().getMessage());
    }

    /** Chat messages go to every open tab of both participants; nothing is queued for offline users. */
    @EventListener
    public void onChatEvent(ChatEvent event) {
        event.recipientIds().stream().distinct().forEach(userId ->
                sseEmitterRegistry.sendEvent(String.valueOf(userId), "chat", event.payload()));
    }

    /** Booking changes go to the agent and the client; the mobile app refreshes its lists on them. */
    @EventListener
    public void onBookingEvent(BookingEvent event) {
        event.recipientIds().stream().distinct().forEach(userId ->
                sseEmitterRegistry.sendEvent(String.valueOf(userId), "booking", event.payload()));
    }

    private void notifyUser(String userId, String message) {
        sseEmitterRegistry.sendToUser(userId, message);
    }
}
