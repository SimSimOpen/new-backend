package net.jemsit.notification.push;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Sends Firebase Cloud Messaging pushes through the HTTP v1 API, authenticated with the Firebase
 * project's service account.
 *
 * <p>{@code push.fcm.credentials} holds that service account: the JSON itself, the JSON base64-encoded
 * (handy for a one-line .env value), or a path to the file. Empty switches pushes off; nothing else
 * changes, the SSE stream and Telegram alerts keep working.
 *
 * <p>Messages are data-only with high priority, so Android wakes the app even when it is closed and the
 * app builds the notification itself, in the user's language and without duplicating one it already
 * showed from the live stream.
 */
@Component
@Slf4j
public class FcmClient {

    private static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";

    public enum Result { SENT, INVALID_TOKEN, FAILED }

    private final GoogleCredentials credentials;
    private final String projectId;
    private final RestClient http = RestClient.builder().baseUrl("https://fcm.googleapis.com").build();

    public FcmClient(@Value("${push.fcm.credentials:}") String config) {
        GoogleCredentials creds = null;
        String project = null;
        if (config != null && !config.isBlank()) {
            try (InputStream in = open(config.trim())) {
                ServiceAccountCredentials account = ServiceAccountCredentials.fromStream(in);
                creds = account.createScoped(List.of(SCOPE));
                project = account.getProjectId();
            } catch (Exception e) {
                log.error("FCM credentials could not be read, phone pushes are off: {}", e.getMessage());
                creds = null;
            }
        }
        this.credentials = creds;
        this.projectId = project;
        if (isConfigured()) {
            log.info("FCM pushes enabled for Firebase project {}", projectId);
        } else {
            log.info("FCM pushes disabled (push.fcm.credentials not set)");
        }
    }

    public boolean isConfigured() {
        return credentials != null && projectId != null;
    }

    public Result send(String token, Map<String, String> data) {
        if (!isConfigured()) {
            return Result.FAILED;
        }
        Map<String, Object> message = Map.of("message", Map.of(
                "token", token,
                "data", data,
                // Delivered at once even in Doze; kept for a day if the phone is offline.
                "android", Map.of("priority", "HIGH", "ttl", "86400s")));
        try {
            http.post()
                    .uri("/v1/projects/{project}/messages:send", projectId)
                    .header("Authorization", "Bearer " + accessToken())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(message)
                    .retrieve()
                    .toBodilessEntity();
            return Result.SENT;
        } catch (RestClientResponseException e) {
            String body = e.getResponseBodyAsString();
            // 404 UNREGISTERED: the app was uninstalled or the token deleted at sign-out.
            // 400 naming the token: it was never valid. Either way, forget it.
            if (e.getStatusCode().value() == 404 || body.contains("UNREGISTERED")
                    || (e.getStatusCode().value() == 400 && body.contains("registration token"))) {
                return Result.INVALID_TOKEN;
            }
            log.warn("FCM push failed ({}): {}", e.getStatusCode().value(), body);
            return Result.FAILED;
        } catch (Exception e) {
            log.warn("FCM push failed: {}", e.getMessage());
            return Result.FAILED;
        }
    }

    private synchronized String accessToken() throws IOException {
        credentials.refreshIfExpired();
        return credentials.getAccessToken().getTokenValue();
    }

    private static InputStream open(String config) throws IOException {
        if (config.startsWith("{")) {
            return new ByteArrayInputStream(config.getBytes(StandardCharsets.UTF_8));
        }
        Path path = Path.of(config);
        if (Files.isRegularFile(path)) {
            return Files.newInputStream(path);
        }
        return new ByteArrayInputStream(Base64.getDecoder().decode(config));
    }
}
