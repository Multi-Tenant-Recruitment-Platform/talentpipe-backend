package com.talentpipe.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.talentpipe.notification.entity.NotificationType;
import com.talentpipe.notification.event.NotificationRequestedEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class EmailTemplatesTest {

    @ParameterizedTest
    @EnumSource(NotificationType.class)
    void rendersEveryNotificationTypeWithEscapedRecipientData(NotificationType type) {
        NotificationRequestedEvent event = NotificationRequestedEvent.forCandidate(
                type, "user@example.com", "https://example.test/?q=1&x=2", "<Admin>");

        EmailMessage message = EmailTemplates.render(event);

        assertThat(message.to()).isEqualTo("user@example.com");
        assertThat(message.html()).contains("&lt;Admin&gt;").doesNotContain("<Admin>");
    }

    @Test
    void aRejection_namesTheJob_escaped() {
        EmailMessage message = EmailTemplates.render(NotificationRequestedEvent.forCandidate(
                NotificationType.APPLICATION_REJECTED, "ann@example.com", "https://example.test/applications",
                "Ann", "QA <Lead>"));

        assertThat(message.subject()).isEqualTo("An update on your application");
        assertThat(message.html()).contains("QA &lt;Lead&gt;").contains("https://example.test/applications");
    }
}
