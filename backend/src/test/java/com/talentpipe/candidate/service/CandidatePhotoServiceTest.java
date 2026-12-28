package com.talentpipe.candidate.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.talentpipe.auth.entity.UserStatus;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.common.exception.AccountNotVerifiedException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.storage.FileStorageService;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CandidatePhotoServiceTest {

    private final CandidateRepository candidates = mock(CandidateRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final CandidatePhotoService service = new CandidatePhotoService(candidates, storage);
    private final UUID candidateId = UUID.randomUUID();
    private Candidate candidate;

    @BeforeEach
    void candidate() {
        candidate = new Candidate("jane@example.com", "hash", "Jane Perera", "200012345678",
                "Colombo", "+94 77 123 4567", UserStatus.ACTIVE);
        when(candidates.findById(candidateId)).thenReturn(Optional.of(candidate));
    }

    @Test
    void loadOwnReturnsTheStoredPhotoBytes_withTheMimeTypeSniffedFromContent() {
        candidate.setPhotoUrl("candidate/" + candidateId + "/photos/p.png");
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 1, 2};
        when(storage.load("candidate/" + candidateId + "/photos/p.png")).thenReturn(png);

        CandidatePhotoService.PhotoPayload payload = service.loadOwn(candidateId);

        assertThat(payload.mimeType()).isEqualTo("image/png");
        assertThat(payload.data()).isEqualTo(png);
    }

    @Test
    void detectsJpegWebpAndFallsBackToOctetStream() {
        assertThat(CandidatePhotoService.detectImageMime(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}))
                .isEqualTo("image/jpeg");
        assertThat(CandidatePhotoService.detectImageMime(new byte[]{'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'}))
                .isEqualTo("image/webp");
        assertThat(CandidatePhotoService.detectImageMime(new byte[]{1, 2, 3}))
                .isEqualTo("application/octet-stream");
        assertThat(CandidatePhotoService.detectImageMime(null)).isEqualTo("application/octet-stream");
    }

    @Test
    void noStoredPhoto_isNotFound() {
        assertThatThrownBy(() -> service.loadOwn(candidateId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Profile photo not found");
    }

    @Test
    void unknownCandidate_isNotFound() {
        UUID missing = UUID.randomUUID();
        when(candidates.findById(missing)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.loadOwn(missing)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.loadForCandidate(missing)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void unverifiedAndInactiveCandidatesCannotLoadTheirPhoto() {
        candidate.setPhotoUrl("candidate/" + candidateId + "/photos/p.png");
        candidate.setStatus(UserStatus.PENDING_VERIFICATION);
        assertThatThrownBy(() -> service.loadOwn(candidateId)).isInstanceOf(AccountNotVerifiedException.class);

        candidate.setStatus(UserStatus.DISABLED);
        assertThatThrownBy(() -> service.loadOwn(candidateId)).isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void loadForCandidateWorksForCompanyReviewFlow() {
        candidate.setPhotoUrl("candidate/" + candidateId + "/photos/p.png");
        when(storage.load("candidate/" + candidateId + "/photos/p.png")).thenReturn(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});

        assertThat(service.loadForCandidate(candidateId).mimeType()).isEqualTo("image/jpeg");
    }

    @Test
    void photoPayloadComparesByContentAndPrintsNoBytes() {
        CandidatePhotoService.PhotoPayload first = new CandidatePhotoService.PhotoPayload(new byte[]{1, 2}, "image/png");
        CandidatePhotoService.PhotoPayload same = new CandidatePhotoService.PhotoPayload(new byte[]{1, 2}, "image/png");
        CandidatePhotoService.PhotoPayload different = new CandidatePhotoService.PhotoPayload(new byte[]{1, 3}, "image/png");

        assertThat(first).isEqualTo(same).hasSameHashCodeAs(same);
        assertThat(first).isNotEqualTo(different);
        assertThat(first.equals("other")).isFalse();
        assertThat(first.toString()).contains("image/png").contains("dataLength=2");
    }
}
