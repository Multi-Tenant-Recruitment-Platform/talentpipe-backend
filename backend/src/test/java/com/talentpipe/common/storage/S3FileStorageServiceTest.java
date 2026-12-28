package com.talentpipe.common.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;

class S3FileStorageServiceTest {

    private final S3Client s3 = mock(S3Client.class);

    private static StorageProperties props(String cdn) {
        return new StorageProperties("s3", "uploads", "my-bucket", "ap-south-1", cdn, 0, 0, 0, 0);
    }

    @Test
    void candidatePhotoIsStoredUnderAPrivateKey_notACdnUrl() {
        S3FileStorageService storage = new S3FileStorageService(s3, props("https://cdn.example.com/media"));
        UUID candidateId = UUID.randomUUID();
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());

        String key = storage.store("candidate", candidateId, "photos", "avatar.png",
                new byte[]{1, 2}, "image/png");

        assertThat(key).startsWith("candidate/" + candidateId + "/photos/").endsWith(".png");
        assertThat(key).doesNotContain("https://").doesNotContain("/media/");
        ArgumentCaptor<PutObjectRequest> put = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3).putObject(put.capture(), any(RequestBody.class));
        assertThat(put.getValue().key()).isEqualTo(key);
        assertThat(put.getValue().contentType()).isEqualTo("image/png");
    }

    @Test
    void candidateCvIsAlsoAPrivateKey() {
        S3FileStorageService storage = new S3FileStorageService(s3, props("https://cdn.example.com/media"));
        UUID candidateId = UUID.randomUUID();
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());

        String key = storage.store("candidate", candidateId, "cvs", "resume.pdf", new byte[]{1}, "application/pdf");

        assertThat(key).startsWith("candidate/" + candidateId + "/cvs/").endsWith(".pdf");
        assertThat(key).doesNotContain("https://");
    }

    @Test
    void tenantLogoUsesTheCdnUrl_whenConfigured() {
        S3FileStorageService storage = new S3FileStorageService(s3, props("https://cdn.example.com/media/"));
        UUID tenantId = UUID.randomUUID();
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());

        String url = storage.store(tenantId, "logo", "logo.png", new byte[]{1}, "image/png");

        assertThat(url).startsWith("https://cdn.example.com/media/tenant/" + tenantId + "/logo/").endsWith(".png");
    }

    @Test
    void tenantCoverFallsBackToTheDirectS3Url_withoutACdn() {
        S3FileStorageService storage = new S3FileStorageService(s3, props(""));
        UUID tenantId = UUID.randomUUID();
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());

        String url = storage.store(tenantId, "cover", "cover.jpg", new byte[]{1}, "image/jpeg");

        assertThat(url).startsWith("https://my-bucket.s3.ap-south-1.amazonaws.com/tenant/" + tenantId + "/cover/");
    }

    @Test
    void loadReadsStoredKeyAndDeleteRemovesIt() {
        S3FileStorageService storage = new S3FileStorageService(s3, props(""));
        UUID candidateId = UUID.randomUUID();
        String key = "candidate/" + candidateId + "/photos/p.png";
        when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), new byte[]{9, 8}));

        assertThat(storage.load(key)).containsExactly(9, 8);
        storage.delete(key);
        ArgumentCaptor<DeleteObjectRequest> delete = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(delete.capture());
        assertThat(delete.getValue().key()).isEqualTo(key);
    }
}
