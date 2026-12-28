package com.talentpipe.interview.event;

import java.util.UUID;

/** An interviewer has submitted their feedback. Published inside the submitting transaction. */
public record InterviewFeedbackSubmittedEvent(UUID tenantId, UUID interviewId, UUID interviewerUserId) {
}
