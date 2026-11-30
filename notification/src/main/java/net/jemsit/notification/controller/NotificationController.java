package net.jemsit.notification.controller;

import lombok.RequiredArgsConstructor;
import net.jemsit.common.api.AuthApi;
import lombok.extern.slf4j.Slf4j;
import net.jemsit.common.UserContext;
import net.jemsit.common.dto.response.auth.AuthenticationResponseDTO;
import net.jemsit.notification.service.NotificationService;
import net.jemsit.notification.service.SmsRequestDTO;
import net.jemsit.notification.service.SmsService;
import net.jemsit.notification.telegram.TelegramBotClient;
import net.jemsit.notification.telegram.TelegramOtpService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

@RestController
@RequestMapping("/api/event")
@RequiredArgsConstructor
@Slf4j
public class NotificationController {

    private final NotificationService notificationService;
    private final TelegramOtpService telegramOtpService;
    private final SmsService smsService;
    private final TelegramBotClient telegramBot;
    private final AuthApi authApi;

    /** Which ways of receiving a login code the server can use right now; the sites show only these. */
    @GetMapping("/otp-channels")
    public Map<String, Boolean> otpChannels() {
        return Map.of("sms", smsService.isEnabled(), "telegram", telegramBot.isConfigured());
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        // UserContext is a ThreadLocal cleared once the request thread returns, so read it here
        return notificationService.openStream(UserContext.getUserId());
    }

    @PostMapping("/send-otp")
    public Map<String, Object> sendOtp(@RequestBody SmsRequestDTO request) {
        notificationService.sendOtp(request);
        return Map.of("success", true, "message", "OTP sent successfully");
    }

    /** Sends the code to the user's Telegram, or returns the bot link if the number is not linked yet. */
    @PostMapping("/send-otp-telegram")
    public TelegramOtpService.Result sendOtpTelegram(@RequestBody SmsRequestDTO request) {
        return telegramOtpService.requestCode(request.phoneNumber());
    }

    @GetMapping("/verify-otp")
    public AuthenticationResponseDTO verifyOtp(@RequestParam String phoneNumber, @RequestParam String otp) {
        return notificationService.verifyOtp(phoneNumber, otp);
    }

    // ---------------------------------------------------------------- booking alerts in Telegram

    /** Whether the signed-in user's booking alerts reach a Telegram chat. */
    @GetMapping("/telegram/booking-alerts")
    public Map<String, Boolean> bookingAlerts() {
        Long userId = UserContext.getUserId();
        boolean available = telegramBot.isConfigured();
        boolean linked = available && telegramOtpService.notificationChat(userId, phoneOf(userId)) != null;
        return Map.of("available", available, "linked", linked);
    }

    /** t.me link that connects this account's booking alerts to the chat that opens it. */
    @PostMapping("/telegram/booking-alerts/link")
    public Map<String, String> linkBookingAlerts() {
        return Map.of("url", telegramOtpService.notificationLink(UserContext.getUserId()));
    }

    @DeleteMapping("/telegram/booking-alerts")
    public Map<String, Boolean> disableBookingAlerts() {
        telegramOtpService.disableNotifications(UserContext.getUserId());
        return Map.of("available", telegramBot.isConfigured(), "linked", false);
    }

    private String phoneOf(Long userId) {
        try {
            String phone = authApi.phoneNumber(userId);
            return phone != null ? phone : authApi.getById(userId).username();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
