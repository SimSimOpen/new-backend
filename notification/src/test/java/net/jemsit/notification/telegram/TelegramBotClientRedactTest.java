package net.jemsit.notification.telegram;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TelegramBotClientRedactTest {

    @Test
    void blanksTheTokenInBothUrlForms() {
        String encoded = "I/O error on GET request for \"https://api.telegram.org/bot1234567890%3AAAH1Oo-T7_ArU9xyz/getUpdates\": Connection reset";
        String plain = "https://api.telegram.org/bot1234567890:AAH1Oo-T7_ArU9xyz/sendMessage failed";

        assertThat(TelegramBotClient.redact(encoded))
                .isEqualTo("I/O error on GET request for \"https://api.telegram.org/bot<redacted>/getUpdates\": Connection reset");
        assertThat(TelegramBotClient.redact(plain)).isEqualTo("https://api.telegram.org/bot<redacted>/sendMessage failed");
        assertThat(TelegramBotClient.redact(null)).isNull();
        assertThat(TelegramBotClient.redact("502 Bad Gateway")).isEqualTo("502 Bad Gateway");
    }
}
