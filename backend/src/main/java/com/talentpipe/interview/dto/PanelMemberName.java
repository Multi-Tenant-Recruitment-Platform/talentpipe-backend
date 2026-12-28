package com.talentpipe.interview.dto;

import java.util.UUID;

/** An interviewer's name as a candidate sees it on their own interviews. */
public record PanelMemberName(UUID id, String name) {
}
