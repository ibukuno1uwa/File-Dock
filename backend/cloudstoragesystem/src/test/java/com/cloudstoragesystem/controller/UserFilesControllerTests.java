package com.cloudstoragesystem.controller;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.cloudstoragesystem.auth.CurrentUser;
import com.cloudstoragesystem.data.FileRecord;
import com.cloudstoragesystem.data.FileRepository;
import com.cloudstoragesystem.data.StorageLimit;
import com.cloudstoragesystem.data.UserAccount;
import com.cloudstoragesystem.data.UserRepository;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadResponse;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListPartsResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.Part;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

// Signing happens locally, so fake credentials are enough and nothing is sent to AWS.
class UserFilesControllerTests {

    private static final Long USER_ID = 42L;
    private static final long MB = 1024 * 1024;

    private final S3Client s3 = mock(S3Client.class);
    private final FileRepository files = mock(FileRepository.class);
    private final S3Presigner presigner = S3Presigner.builder()
        .region(Region.EU_NORTH_1)
        .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
        .build();
    private final MockMvc mvc = MockMvcBuilders
        .standaloneSetup(new UserFilesController(s3, presigner, files,
            new StorageLimit(files, mock(UserRepository.class)), "test-bucket"))
        .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
        .build();

    @BeforeEach
    void signIn() {
        UserAccount account = new UserAccount("me@example.com", "hash");
        ReflectionTestUtils.setField(account, "id", USER_ID);
        SecurityContextHolder.getContext().setAuthentication(
            new TestingAuthenticationToken(new CurrentUser(account), null));
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        presigner.close();
    }

    private ResultActions requestUrl(String fileName, String contentType, long size) throws Exception {
        String json = "{\"fileName\":\"%s\",\"contentType\":\"%s\",\"size\":%d}".formatted(fileName, contentType, size);
        return mvc.perform(post("/files/upload-url").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void returnsUrlSignedForTypeAndSize() throws Exception {
        requestUrl("my photo.png", "image/png", 1234)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.key").value(matchesPattern("uploads/[0-9a-f-]{36}/my_photo\\.png")))
            .andExpect(jsonPath("$.url").value(allOf(
                containsString("test-bucket.s3.eu-north-1.amazonaws.com/uploads/"),
                containsString("X-Amz-Expires=300"),
                // Exactly the headers a browser sends; any extra one would break the upload.
                containsString("X-Amz-SignedHeaders=content-length%3Bcontent-type%3Bhost&"),
                not(containsString("checksum")))));

        ArgumentCaptor<FileRecord> saved = ArgumentCaptor.forClass(FileRecord.class);
        verify(files).save(saved.capture());
        assertEquals("my photo.png", saved.getValue().getName());
        assertEquals("image/png", saved.getValue().getContentType());
        assertEquals(1234, saved.getValue().getSize());
        assertEquals(USER_ID, saved.getValue().getOwnerId());
        assertFalse(saved.getValue().isUploaded());
    }

    @Test
    void fileNameCannotAddFolders() throws Exception {
        requestUrl("../../secret.txt", "text/plain", 10)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.key").value(matchesPattern("uploads/[0-9a-f-]{36}/[^/]+")));
    }

    @Test
    void acceptsExactlyTenMegabytesButNotMore() throws Exception {
        requestUrl("a.bin", "application/octet-stream", 10L * 1024 * 1024).andExpect(status().isOk());
        requestUrl("a.bin", "application/octet-stream", 10L * 1024 * 1024 + 1).andExpect(status().isContentTooLarge());
    }

    private FileRecord existingFile(String key, String name, String uploadedAt) {
        FileRecord file = new FileRecord(key, name, "text/plain", 7, USER_ID);
        if (uploadedAt != null) file.markUploaded(Instant.parse(uploadedAt));
        when(files.findByS3KeyAndOwnerId(key, USER_ID)).thenReturn(Optional.of(file));
        return file;
    }

    @Test
    void listsFilesFromTheDatabase() throws Exception {
        FileRecord file = existingFile("uploads/2/my_file.txt", "my file.txt", "2026-01-03T00:00:00Z");
        when(files.findByOwnerIdAndUploadedAtIsNotNullOrderByUploadedAtDesc(USER_ID)).thenReturn(List.of(file));

        mvc.perform(get("/files"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].name").value("my file.txt"))
            .andExpect(jsonPath("$[0].key").value("uploads/2/my_file.txt"))
            .andExpect(jsonPath("$[0].size").value(7))
            .andExpect(jsonPath("$[0].uploadedAt").value("2026-01-03T00:00:00Z"));
        verifyNoInteractions(s3);
    }

    @Test
    @SuppressWarnings("unchecked")
    void completesUploadOnceFileIsInS3() throws Exception {
        FileRecord file = existingFile("uploads/1/a.txt", "a.txt", null);
        when(s3.headObject(any(Consumer.class))).thenReturn(
            HeadObjectResponse.builder().lastModified(Instant.parse("2026-01-03T00:00:00Z")).build());

        mvc.perform(post("/files/complete").param("key", "uploads/1/a.txt"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.uploadedAt").value("2026-01-03T00:00:00Z"));
        verify(files).save(file);
    }

    @Test
    @SuppressWarnings("unchecked")
    void doesNotCompleteUploadMissingFromS3() throws Exception {
        existingFile("uploads/1/a.txt", "a.txt", null);
        when(s3.headObject(any(Consumer.class))).thenThrow(NoSuchKeyException.builder().statusCode(404).build());

        mvc.perform(post("/files/complete").param("key", "uploads/1/a.txt")).andExpect(status().isConflict());
        mvc.perform(post("/files/complete").param("key", "uploads/unknown")).andExpect(status().isNotFound());
        verify(files, never()).save(any());
    }

    @Test
    void returnsDownloadUrlThatSavesTheFile() throws Exception {
        existingFile("uploads/1/report.pdf", "report.pdf", "2026-01-03T00:00:00Z");
        mvc.perform(get("/files/download-url").param("key", "uploads/1/report.pdf"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.url").value(allOf(
                containsString("/uploads/1/report.pdf?"),
                containsString("response-content-disposition=attachment"),
                containsString("X-Amz-Expires=300"))));
    }

    @Test
    void refusesDownloadsOfUnknownOrUnfinishedFiles() throws Exception {
        existingFile("uploads/1/pending.txt", "pending.txt", null);
        mvc.perform(get("/files/download-url").param("key", "private/keys.txt")).andExpect(status().isNotFound());
        mvc.perform(get("/files/download-url").param("key", "uploads/1/pending.txt")).andExpect(status().isNotFound());
    }

    @Test
    void deletesOnlyTheRequestedFile() throws Exception {
        existingFile("uploads/1/old.txt", "old.txt", "2026-01-03T00:00:00Z");
        mvc.perform(delete("/files").param("key", "uploads/1/old.txt")).andExpect(status().isNoContent());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Consumer<DeleteObjectRequest.Builder>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(s3).deleteObject(captor.capture());
        DeleteObjectRequest request = DeleteObjectRequest.builder().applyMutation(captor.getValue()).build();
        assertEquals("test-bucket", request.bucket());
        assertEquals("uploads/1/old.txt", request.key());
        verify(files).deleteByS3Key("uploads/1/old.txt");
    }

    @Test
    void deletingUnknownFileNeverTouchesS3() throws Exception {
        mvc.perform(delete("/files").param("key", "private/keys.txt")).andExpect(status().isNoContent());
        verifyNoInteractions(s3);
    }

    @Test
    void rejectsEmptyFilesAndMissingDetails() throws Exception {
        requestUrl("a.txt", "text/plain", 0).andExpect(status().isBadRequest());
        requestUrl("", "text/plain", 10).andExpect(status().isBadRequest());
        requestUrl("a.txt", "", 10).andExpect(status().isBadRequest());
        requestUrl("a".repeat(256), "text/plain", 10).andExpect(status().isBadRequest());
        verifyNoInteractions(files);
    }

    private FileRecord unfinishedUpload(long size) {
        FileRecord file = new FileRecord("uploads/1/big.zip", "big.zip", "application/zip", size, USER_ID);
        file.setUploadId("upload-1");
        when(files.findByS3KeyAndOwnerId("uploads/1/big.zip", USER_ID)).thenReturn(Optional.of(file));
        return file;
    }

    @SuppressWarnings("unchecked")
    private void partsInS3(Integer... numbers) {
        List<Part> parts = Stream.of(numbers).map(n -> Part.builder().partNumber(n).eTag("etag-" + n).build()).toList();
        when(s3.listParts(any(Consumer.class))).thenReturn(ListPartsResponse.builder().parts(parts).build());
    }

    private ResultActions multipart(String action) throws Exception {
        return mvc.perform(post("/files/multipart/" + action).param("key", "uploads/1/big.zip"));
    }

    private ResultActions partUrl(int partNumber) throws Exception {
        return mvc.perform(post("/files/multipart/part-url")
            .param("key", "uploads/1/big.zip").param("partNumber", String.valueOf(partNumber)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void startsMultipartUploadAndKeepsItsIdOnTheServer() throws Exception {
        when(s3.createMultipartUpload(any(Consumer.class)))
            .thenReturn(CreateMultipartUploadResponse.builder().uploadId("upload-1").build());
        String json = "{\"fileName\":\"big.zip\",\"contentType\":\"application/zip\",\"size\":%d}";

        mvc.perform(post("/files/multipart").contentType(MediaType.APPLICATION_JSON).content(json.formatted(25 * MB)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.partSize").value(10 * MB))
            .andExpect(jsonPath("$.uploadId").doesNotExist());
        ArgumentCaptor<FileRecord> saved = ArgumentCaptor.forClass(FileRecord.class);
        verify(files, times(2)).save(saved.capture());
        assertEquals("upload-1", saved.getValue().getUploadId());
        assertFalse(saved.getValue().isUploaded());

        mvc.perform(post("/files/multipart").contentType(MediaType.APPLICATION_JSON).content(json.formatted(100 * MB + 1)))
            .andExpect(status().isContentTooLarge());
    }

    @Test
    void signsOnlyPartsTheFileHas() throws Exception {
        // Exactly two parts: the last one is full size, not empty.
        unfinishedUpload(20 * MB);
        partUrl(2).andExpect(status().isOk()).andExpect(jsonPath("$.url").value(allOf(
            containsString("partNumber=2"),
            containsString("uploadId=upload-1"),
            containsString("X-Amz-SignedHeaders=content-length%3Bhost&"))));
        partUrl(0).andExpect(status().isBadRequest());
        partUrl(3).andExpect(status().isBadRequest());

        unfinishedUpload(20 * MB + 1);
        partUrl(3).andExpect(status().isOk());
    }

    @Test
    @SuppressWarnings("unchecked")
    void joinsPartsWithTheirETags() throws Exception {
        FileRecord file = unfinishedUpload(20 * MB);
        partsInS3(1, 2);
        when(s3.headObject(any(Consumer.class)))
            .thenReturn(HeadObjectResponse.builder().lastModified(Instant.parse("2026-01-03T00:00:00Z")).build());

        multipart("complete").andExpect(status().isOk());
        multipart("complete").andExpect(status().isOk());

        ArgumentCaptor<Consumer<CompleteMultipartUploadRequest.Builder>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(s3).completeMultipartUpload(captor.capture());
        assertTrue(file.isUploaded());
        assertNull(file.getUploadId());
        // The builder reads the record when it runs, so give it back its id first.
        file.setUploadId("upload-1");
        CompleteMultipartUploadRequest request =
            CompleteMultipartUploadRequest.builder().applyMutation(captor.getValue()).build();
        assertEquals(List.of("etag-1", "etag-2"), request.multipartUpload().parts().stream().map(CompletedPart::eTag).toList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void reportsMissingPartsAndRefusesToJoinWithoutThem() throws Exception {
        unfinishedUpload(25 * MB);
        partsInS3(2);
        multipart("missing-parts").andExpect(status().isOk()).andExpect(content().json("[1,3]"));
        multipart("complete").andExpect(status().isConflict());
        verify(s3, never()).completeMultipartUpload(any(Consumer.class));
        verify(files, never()).save(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void cancelDiscardsPartsAndRecord() throws Exception {
        FileRecord file = unfinishedUpload(25 * MB);
        multipart("cancel").andExpect(status().isNoContent());
        verify(s3).abortMultipartUpload(any(Consumer.class));
        verify(files).deleteByS3Key(file.getS3Key());
    }

    @Test
    void refusesUploadsOverTheStorageLimit() throws Exception {
        when(files.totalSizeByOwnerId(USER_ID)).thenReturn(495 * MB);
        requestUrl("fits.txt", "text/plain", 5 * MB).andExpect(status().isOk());
        requestUrl("big.txt", "text/plain", 5 * MB + 1).andExpect(status().isInsufficientStorage());

        mvc.perform(post("/files/multipart").contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileName\":\"big.zip\",\"contentType\":\"application/zip\",\"size\":%d}".formatted(20 * MB)))
            .andExpect(status().isInsufficientStorage());
        verifyNoInteractions(s3);
    }

    @Test
    @SuppressWarnings("unchecked")
    void clearsAbandonedUploadsBeforeCheckingTheLimit() throws Exception {
        FileRecord abandoned = unfinishedUpload(100 * MB);
        when(files.findByOwnerIdAndUploadedAtIsNullAndCreatedAtBefore(any(), any())).thenReturn(List.of(abandoned));
        requestUrl("a.txt", "text/plain", 10).andExpect(status().isOk());
        verify(s3).abortMultipartUpload(any(Consumer.class));
        verify(files).deleteByS3Key(abandoned.getS3Key());
    }

    @Test
    @SuppressWarnings("unchecked")
    void givesSpaceBackIfS3CannotStartTheUpload() throws Exception {
        when(s3.createMultipartUpload(any(Consumer.class))).thenThrow(new IllegalStateException("S3 is down"));
        assertThrows(Exception.class, () -> mvc.perform(post("/files/multipart").contentType(MediaType.APPLICATION_JSON)
            .content("{\"fileName\":\"big.zip\",\"contentType\":\"application/zip\",\"size\":%d}".formatted(20 * MB))));
        verify(files).delete(any(FileRecord.class));
    }

    @Test
    void multipartStepsRefuseUnknownFiles() throws Exception {
        for (String action : List.of("complete", "cancel", "missing-parts")) {
            multipart(action).andExpect(status().isNotFound());
        }
        partUrl(1).andExpect(status().isNotFound());
        verifyNoInteractions(s3);
    }
}
