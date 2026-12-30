package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.talentpipe.ai.StructuredCvFields;
import com.talentpipe.ai.StructuredCvFields.EducationItem;
import com.talentpipe.ai.StructuredCvFields.ExperienceItem;
import com.talentpipe.candidate.entity.CandidateCvDetails;
import com.talentpipe.candidate.entity.CvDetailsStatus;
import com.talentpipe.candidate.repository.CandidateCvDetailsRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Verifies Flyway V40 ({@code candidate_cv_details}): JSONB round-trip, composite FK,
 * array/range CHECK constraints, cascade delete, and hash reuse query.
 */
class CandidateCvDetailsIntegrationTest extends AbstractIntegrationTest {

    private static final String FILE_HASH = "0".repeat(64);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CandidateCvDetailsRepository detailsRepository;

    private UUID candidateA;
    private UUID candidateB;
    private UUID cvA;
    private UUID cvB;

    @BeforeEach
    void seedCandidatesAndCvs() {
        candidateA = insertCandidate();
        candidateB = insertCandidate();
        cvA = insertCv(candidateA, FILE_HASH);
        cvB = insertCv(candidateB, FILE_HASH);
    }

    @Test
    void jsonbRoundTripAndReuseByFileHash_skipCandidateEditedRows() {
        CandidateCvDetails first = CandidateCvDetails.pending(cvA, candidateA);
        first.recordExtracted(sampleFields("Kasun Silva"), "gemini-2.5-flash", Instant.now());
        detailsRepository.saveAndFlush(first);

        CandidateCvDetails loaded = detailsRepository.findByCvIdAndCandidateId(cvA, candidateA).orElseThrow();
        assertThat(loaded.getDetailsStatus()).isEqualTo(CvDetailsStatus.EXTRACTED);
        assertThat(loaded.toStructuredFields().experience())
                .containsExactly(new ExperienceItem("SWE", "Acme", "2022", "Present", "APIs"));
        assertThat(loaded.toStructuredFields().education())
                .containsExactly(new EducationItem("BSc", "CS", "University of Moratuwa", 2020));

        assertThat(detailsRepository.findReusableByFileHash(FILE_HASH, Limit.of(1)))
                .extracting(CandidateCvDetails::getCvId)
                .containsExactly(cvA);

        loaded.applyCandidateEdits(sampleFields("Edited Name"), Instant.now());
        detailsRepository.saveAndFlush(loaded);

        assertThat(detailsRepository.findReusableByFileHash(FILE_HASH, Limit.of(1))).isEmpty();
        assertThat(detailsRepository.findByCvIdAndCandidateId(cvA, candidateA).orElseThrow().getVersion())
                .isGreaterThan(0L);
    }

    @Test
    void constraints_enforceCompositeOwnershipRangesAndArrayTypes() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO candidate_cv_details (cv_id, candidate_id) VALUES (?, ?)",
                cvA, candidateB))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_cv_details_cv");

        CandidateCvDetails details = CandidateCvDetails.pending(cvA, candidateA);
        detailsRepository.saveAndFlush(details);

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE candidate_cv_details SET experience_years = 71 WHERE cv_id = ?", cvA))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_cv_details_exp_years");

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE candidate_cv_details SET skills = '{}'::jsonb WHERE cv_id = ?", cvA))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_cv_details_arrays");

        jdbc.update("DELETE FROM candidate_cvs WHERE id = ?", cvA);
        assertThat(detailsRepository.findById(cvA)).isEmpty();
        assertThat(detailsRepository.findById(cvB)).isEmpty();
    }

    private UUID insertCandidate() {
        String email = UUID.randomUUID() + "@example.com";
        return jdbc.queryForObject(
                "INSERT INTO candidates (email, password_hash, full_name, identity_card_number, address, "
                        + "contact_number, status, in_talent_pool) "
                        + "VALUES (?, 'hash', 'Test Candidate', '912345678V', 'Colombo', '0771234567', "
                        + "'ACTIVE', true) RETURNING id",
                UUID.class, email);
    }

    private UUID insertCv(UUID candidateId, String hash) {
        return jdbc.queryForObject(
                "INSERT INTO candidate_cvs (candidate_id, file_name, storage_key, mime_type, file_size_bytes, "
                        + "file_hash_sha256, version, is_active, extraction_status, extracted_text, text_extracted_at) "
                        + "VALUES (?, 'cv.pdf', ?, 'application/pdf', 100, ?, 1, true, 'EXTRACTED', 'Java dev', now()) "
                        + "RETURNING id",
                UUID.class, candidateId, "k/" + UUID.randomUUID(), hash);
    }

    private static StructuredCvFields sampleFields(String name) {
        return new StructuredCvFields(
                name, "kasun@example.com", "+94771234567", "Colombo", "Backend dev", 5,
                List.of("Java", "Spring Boot"),
                List.of(new ExperienceItem("SWE", "Acme", "2022", "Present", "APIs")),
                List.of(new EducationItem("BSc", "CS", "University of Moratuwa", 2020)),
                List.of("AWS"),
                List.of("English"));
    }
}
