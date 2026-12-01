package net.jemsit.notification.push;

import lombok.RequiredArgsConstructor;
import net.jemsit.common.UserContext;
import net.jemsit.common.exceptions.UserException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** The mobile app registers its FCM token after sign-in and removes it at sign-out. */
@RestController
@RequestMapping("/api/event/push-token")
@RequiredArgsConstructor
public class PushController {

    private final PushTokenStore tokens;
    private final FcmClient fcm;

    public record TokenRequest(String token) {
    }

    @PostMapping
    public Map<String, Boolean> register(@RequestBody TokenRequest request) {
        Long userId = UserContext.getUserId();
        if (userId == null) {
            throw new UserException("Sign in first");
        }
        tokens.register(userId, valid(request));
        return Map.of("enabled", fcm.isConfigured());
    }

    @PostMapping("/delete")
    public Map<String, Boolean> remove(@RequestBody TokenRequest request) {
        Long userId = UserContext.getUserId();
        if (userId != null) {
            tokens.remove(userId, valid(request));
        }
        return Map.of("ok", true);
    }

    private static String valid(TokenRequest request) {
        String token = request == null ? null : request.token();
        if (token == null || token.isBlank() || token.length() > 4096) {
            throw new UserException("Invalid push token");
        }
        return token.trim();
    }
}
