package com.cloudstoragesystem.controller;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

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
import com.cloudstoragesystem.data.UserAccount;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

// Signing happens locally, so fake credentials are enough and nothing is sent to AWS.
class UserFilesControllerTests {

    private static final Long USER_ID = 42L;

    private final S3Client s3 = mock(S3Client.class);
    private final FileRepository files = mock(FileRepository.class);
    private final S3Presigner presigner = S3Presigner.builder()
        .region(Region.EU_NORTH_1)
        .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
        .build();
    private final MockMvc mvc = MockMvcBuilders
        .standaloneSetup(new UserFilesController(s3, presigner, files, "test-bucket"))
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
}
