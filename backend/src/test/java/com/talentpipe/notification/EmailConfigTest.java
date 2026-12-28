package com.talentpipe.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.mock.env.MockEnvironment;

/** Live environments must refuse to start without the email key; local dev may use console mode. */
class EmailConfigTest {

    private final EmailConfig config = new EmailConfig();

    @Test
    void localDevelopmentWithoutAKeyUsesConsoleMode() {
        EmailService service = config.emailService(
                new ResendProperties("", "onboarding@resend.dev", false),
                new RestTemplateBuilder(), new MockEnvironment());

        assertThat(service).isInstanceOf(ConsoleEmailService.class);
    }

    @Test
    void productionProfileWithoutAKeyFailsStartup() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        assertThatThrownBy(() -> config.emailService(
                new ResendProperties("", "onboarding@resend.dev", false),
                new RestTemplateBuilder(), environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RESEND_API_KEY");
    }

    @Test
    void stagingProfileWithoutAKeyFailsStartup() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("staging");

        assertThatThrownBy(() -> config.emailService(
                new ResendProperties("   ", "onboarding@resend.dev", false),
                new RestTemplateBuilder(), environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RESEND_API_KEY");
    }

    @Test
    void requireKeyFlagWithoutALiveProfileAlsoFailsStartup() {
        assertThatThrownBy(() -> config.emailService(
                new ResendProperties("", "onboarding@resend.dev", true),
                new RestTemplateBuilder(), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RESEND_API_KEY");
    }

    @Test
    void aConfiguredKeySelectsTheResendTransport() {
        EmailService service = config.emailService(
                new ResendProperties("re_test_key", "no-reply@example.com", true),
                new RestTemplateBuilder(), new MockEnvironment());

        assertThat(service).isInstanceOf(ResendEmailService.class);
    }
}
