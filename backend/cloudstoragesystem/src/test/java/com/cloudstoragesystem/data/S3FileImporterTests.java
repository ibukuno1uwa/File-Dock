package com.cloudstoragesystem.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.paginators.ListObjectsV2Iterable;

class S3FileImporterTests {

    private static final Instant UPLOADED = Instant.parse("2026-01-01T00:00:00Z");

    private final S3Client s3 = mock(S3Client.class);
    private final FileRepository files = mock(FileRepository.class);

    private static S3Object object(String key) {
        return S3Object.builder().key(key).size(5L).lastModified(UPLOADED).build();
    }

    @Test
    @SuppressWarnings("unchecked")
    void importsUnknownAndUnfinishedFilesFromEveryPage() {
        when(s3.listObjectsV2Paginator(any(Consumer.class))).thenAnswer(call -> new ListObjectsV2Iterable(s3,
            ListObjectsV2Request.builder().applyMutation(call.getArgument(0)).build()));
        when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(
            ListObjectsV2Response.builder().isTruncated(true).nextContinuationToken("next")
                .contents(object("uploads/"), object("uploads/1/known.txt"), object("uploads/2/pending.txt")).build(),
            ListObjectsV2Response.builder().isTruncated(false).contents(object("uploads/3/new.txt")).build());
        when(s3.headObject(any(Consumer.class)))
            .thenReturn(HeadObjectResponse.builder().contentType("text/plain").build());

        FileRecord known = new FileRecord("uploads/1/known.txt", "known.txt", "text/plain", 5);
        known.markUploaded(UPLOADED);
        when(files.findByS3Key(any())).thenReturn(Optional.empty());
        when(files.findByS3Key("uploads/1/known.txt")).thenReturn(Optional.of(known));
        when(files.findByS3Key("uploads/2/pending.txt"))
            .thenReturn(Optional.of(new FileRecord("uploads/2/pending.txt", "pending.txt", "text/plain", 5)));

        new S3FileImporter(s3, files, "test-bucket").run(null);

        ArgumentCaptor<FileRecord> saved = ArgumentCaptor.forClass(FileRecord.class);
        verify(files, times(2)).save(saved.capture());
        assertEquals(List.of("pending.txt", "new.txt"), saved.getAllValues().stream().map(FileRecord::getName).toList());
        saved.getAllValues().forEach(file -> assertEquals(UPLOADED, file.getUploadedAt()));
        assertEquals("text/plain", saved.getAllValues().get(1).getContentType());
    }
}
