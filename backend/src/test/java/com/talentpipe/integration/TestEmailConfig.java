package com.talentpipe.integration;

import com.talentpipe.notification.EmailMessage;
import com.talentpipe.notification.EmailService;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Test-only Spring configuration that swaps the real email transport for an
 * in-memory one, so integration tests can read the emailed link without
 * parsing log output or contacting Resend.
 */
@TestConfiguration
public class TestEmailConfig {

    @Bean
    @Primary
    public CapturingEmailService capturingEmailService() {
        return new CapturingEmailService();
    }

    /**
     * Records every message instead of sending it.
     *
     * <p>Delivery runs asynchronously after the originating transaction commits
     * (see {@code NotificationDispatcher}), so the accessors wait briefly for
     * the message to land rather than assuming it is already there.</p>
     */
    public static class CapturingEmailService implements EmailService {

        private static final Duration TIMEOUT = Duration.ofSeconds(5);
        private static final Pattern HREF = Pattern.compile("href=\"([^\"]+)\"");

        private final List<EmailMessage> messages = new CopyOnWriteArrayList<>();

        @Override
        public void send(EmailMessage message) {
            messages.add(message);
        }

        /** Most recent verification link, waiting for it if the send is in flight. */
        public String lastVerificationLink() {
            return awaitLastLinkContaining("/verify-email");
        }

        /**
         * Most recent verification link sent to {@code to}, waiting for it if the send is in flight.
         *
         * <p>Use this when a test registers more than one account: the plain accessor returns
         * whichever link is already captured, so it can hand back the previous account's link
         * while the new one is still being delivered.</p>
         */
        public String lastVerificationLinkFor(String to) {
            return org.awaitility.Awaitility.await()
                    .atMost(TIMEOUT)
                    .pollInterval(Duration.ofMillis(50))
                    .until(() -> findLastLink("/verify-email", to), java.util.Objects::nonNull);
        }

        /** Most recent password-reset link, waiting for it if the send is in flight. */
        public String lastResetLink() {
            return awaitLastLinkContaining("/reset-password");
        }

        /** Most recent invitation link, waiting for it if the send is in flight. */
        public String lastInviteLink() {
            return awaitLastLinkContaining("/accept-invite");
        }

        /** All messages captured so far, newest last. */
        public List<EmailMessage> messages() {
            return List.copyOf(messages);
        }

        public void clear() {
            messages.clear();
        }

        private String awaitLastLinkContaining(String pathFragment) {
            return org.awaitility.Awaitility.await()
                    .atMost(TIMEOUT)
                    .pollInterval(Duration.ofMillis(50))
                    .until(() -> findLastLink(pathFragment), java.util.Objects::nonNull);
        }

        private String findLastLink(String pathFragment) {
            return findLastLink(pathFragment, null);
        }

        /** Last link containing {@code pathFragment}; only in mail to {@code to} unless it is null. */
        private String findLastLink(String pathFragment, String to) {
            for (int i = messages.size() - 1; i >= 0; i--) {
                if (to != null && !to.equalsIgnoreCase(messages.get(i).to())) {
                    continue;
                }
                Matcher matcher = HREF.matcher(messages.get(i).html());
                while (matcher.find()) {
                    String href = matcher.group(1);
                    if (href.contains(pathFragment)) {
                        return href;
                    }
                }
            }
            return null;
        }
    }
}
