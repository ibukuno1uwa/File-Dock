package com.cloudstoragesystem.controller;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.paginators.ListObjectsV2Iterable;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

// Signing happens locally, so fake credentials are enough and nothing is sent to AWS.
class UserFilesControllerTests {

    private final S3Client s3 = mock(S3Client.class);
    private final S3Presigner presigner = S3Presigner.builder()
        .region(Region.EU_NORTH_1)
        .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
        .build();
    private final MockMvc mvc = MockMvcBuilders
        .standaloneSetup(new UserFilesController(s3, presigner, "test-bucket"))
        .build();

    @AfterEach
    void closePresigner() {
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

    private static S3Object object(String key, long size, String uploadedAt) {
        return S3Object.builder().key(key).size(size).lastModified(Instant.parse(uploadedAt)).build();
    }

    @Test
    void listsFilesFromEveryPageNewestFirst() throws Exception {
        when(s3.listObjectsV2Paginator(any(ListObjectsV2Request.class)))
            .thenAnswer(call -> new ListObjectsV2Iterable(s3, call.getArgument(0)));
        when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(
            ListObjectsV2Response.builder().isTruncated(true).nextContinuationToken("next").contents(
                object("uploads/", 0, "2026-01-01T00:00:00Z"),
                object("uploads/1/old.txt", 5, "2026-01-02T00:00:00Z")).build(),
            ListObjectsV2Response.builder().isTruncated(false).contents(
                object("uploads/2/new.txt", 7, "2026-01-03T00:00:00Z")).build());

        mvc.perform(get("/files"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].name").value("new.txt"))
            .andExpect(jsonPath("$[0].key").value("uploads/2/new.txt"))
            .andExpect(jsonPath("$[0].size").value(7))
            .andExpect(jsonPath("$[0].uploadedAt").value("2026-01-03T00:00:00Z"))
            .andExpect(jsonPath("$[1].name").value("old.txt"));
    }

    @Test
    void returnsDownloadUrlThatSavesTheFile() throws Exception {
        mvc.perform(get("/files/download-url").param("key", "uploads/1/report.pdf"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.url").value(allOf(
                containsString("/uploads/1/report.pdf?"),
                containsString("response-content-disposition=attachment"),
                containsString("X-Amz-Expires=300"))));
    }

    @Test
    void refusesDownloadsOutsideUploads() throws Exception {
        mvc.perform(get("/files/download-url").param("key", "private/keys.txt")).andExpect(status().isBadRequest());
        mvc.perform(get("/files/download-url").param("key", "uploads/")).andExpect(status().isBadRequest());
    }

    @Test
    void deletesOnlyTheRequestedFile() throws Exception {
        mvc.perform(delete("/files").param("key", "uploads/1/old.txt")).andExpect(status().isNoContent());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Consumer<DeleteObjectRequest.Builder>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(s3).deleteObject(captor.capture());
        DeleteObjectRequest request = DeleteObjectRequest.builder().applyMutation(captor.getValue()).build();
        assertEquals("test-bucket", request.bucket());
        assertEquals("uploads/1/old.txt", request.key());
    }

    @Test
    void refusesDeletesOutsideUploads() throws Exception {
        mvc.perform(delete("/files").param("key", "private/keys.txt")).andExpect(status().isBadRequest());
        mvc.perform(delete("/files").param("key", "uploads/")).andExpect(status().isBadRequest());
        verifyNoInteractions(s3);
    }

    @Test
    void rejectsEmptyFilesAndMissingDetails() throws Exception {
        requestUrl("a.txt", "text/plain", 0).andExpect(status().isBadRequest());
        requestUrl("", "text/plain", 10).andExpect(status().isBadRequest());
        requestUrl("a.txt", "", 10).andExpect(status().isBadRequest());
    }
}
