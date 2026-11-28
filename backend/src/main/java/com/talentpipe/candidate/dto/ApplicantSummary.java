package com.talentpipe.candidate.dto;

import java.util.UUID;

/**
 * Minimal candidate identity summary passed across module boundaries to recruiter views.
 *
 * @param id       candidate identifier
 * @param fullName candidate full name
 * @param email    candidate email address
 */
public record ApplicantSummary(UUID id, String fullName, String email) {
}
