package net.jemsit.notification.push;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Which phones (FCM registration tokens) belong to which account, in Redis next to the Telegram links.
 * A token belongs to one account at a time: signing in with another account on the same phone moves it.
 */
@Component
@RequiredArgsConstructor
public class PushTokenStore {

    /** More would only be stale tokens of reinstalled apps; they are dropped as FCM rejects them. */
    private static final int MAX_PER_USER = 10;

    private final StringRedisTemplate redis;

    public void register(Long userId, String token) {
        String owner = String.valueOf(userId);
        String previous = redis.opsForValue().getAndSet(tokenKey(token), owner);
        if (previous != null && !previous.equals(owner)) {
            redis.opsForSet().remove(userKey(previous), token);
        }
        redis.opsForSet().add(userKey(owner), token);
        Long size = redis.opsForSet().size(userKey(owner));
        if (size != null && size > MAX_PER_USER) {
            String extra = redis.opsForSet().pop(userKey(owner));
            if (extra != null && !extra.equals(token)) {
                redis.delete(tokenKey(extra));
            } else if (extra != null) {
                redis.opsForSet().add(userKey(owner), extra);
            }
        }
    }

    /** Forgets the token; with {@code userId}, only if it is that account's. */
    public void remove(Long userId, String token) {
        String owner = redis.opsForValue().get(tokenKey(token));
        if (owner == null || (userId != null && !owner.equals(String.valueOf(userId)))) {
            return;
        }
        redis.delete(tokenKey(token));
        redis.opsForSet().remove(userKey(owner), token);
    }

    public Set<String> tokens(Long userId) {
        Set<String> tokens = redis.opsForSet().members(userKey(String.valueOf(userId)));
        return tokens == null ? Set.of() : tokens;
    }

    private static String userKey(String userId) {
        return "push:user:" + userId;
    }

    private static String tokenKey(String token) {
        return "push:token:" + token;
    }
}
