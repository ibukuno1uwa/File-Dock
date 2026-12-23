package com.cloudstoragesystem.controller;


import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.cloudstoragesystem.beans.DownloadUrlResponse;
import com.cloudstoragesystem.beans.FileInfo;
import com.cloudstoragesystem.beans.StoredFile;
import com.cloudstoragesystem.beans.UploadUrlRequest;
import com.cloudstoragesystem.beans.UploadUrlResponse;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;


@RestController
@RequestMapping("/files")
public class UserFilesController {

    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    private static final int MAX_FILE_NAME_LENGTH = 200;
    private static final Duration URL_LIFETIME = Duration.ofMinutes(5);
    private static final String UPLOAD_PREFIX = "uploads/";

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucketName;

    public UserFilesController(S3Client s3, S3Presigner presigner, @Value("${aws.s3.bucket}") String bucketName) {
        this.s3 = s3;
        this.presigner = presigner;
        this.bucketName = bucketName;
    }

    @PostMapping(value = "/getFileInfo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public FileInfo getFileInfo(@RequestParam("File") MultipartFile userFile) throws IOException{
        FileInfo fileInfo = new FileInfo();

        fileInfo.setFileName(userFile.getOriginalFilename());
        fileInfo.setFileLength(userFile.getSize());
        fileInfo.setContentType(userFile.getContentType());
        fileInfo.setFileData(userFile.getBytes());
        fileInfo.setIsReadable(userFile.getResource().isReadable());
        fileInfo.setIsFileEmpty(userFile.isEmpty());

        return fileInfo;

    }

    // Returns a short-lived URL the browser uses to PUT the file straight to S3.
    @PostMapping(value = "/upload-url", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public UploadUrlResponse createUploadUrl(@RequestBody UploadUrlRequest request) {
        if (request.fileName() == null || request.fileName().isBlank()
                || request.contentType() == null || request.contentType().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File name and content type are required");
        }
        if (request.size() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is empty");
        }
        if (request.size() > MAX_FILE_SIZE) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "File must be 10MB or less");
        }

        // The UUID keeps files with the same name from overwriting each other.
        String key = UPLOAD_PREFIX + UUID.randomUUID() + "/" + toSafeFileName(request.fileName());

        // S3 rejects the upload if its type or size differs from what is signed here.
        PresignedPutObjectRequest presigned = presigner.presignPutObject(presign -> presign
            .signatureDuration(URL_LIFETIME)
            .putObjectRequest(put -> put
                .bucket(bucketName)
                .key(key)
                .contentType(request.contentType())
                .contentLength(request.size())));

        return new UploadUrlResponse(presigned.url().toString(), key);
    }

    // Lists every uploaded file, newest first.
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<StoredFile> listFiles() {
        ListObjectsV2Request request = ListObjectsV2Request.builder()
            .bucket(bucketName)
            .prefix(UPLOAD_PREFIX)
            .build();

        // S3 returns at most 1000 objects per response; the paginator fetches the rest.
        return s3.listObjectsV2Paginator(request).contents().stream()
            // The S3 console creates empty "folder" objects whose keys end in a slash.
            .filter(object -> !object.key().endsWith("/"))
            .map(object -> new StoredFile(object.key(), toFileName(object.key()), object.size(), object.lastModified()))
            .sorted(Comparator.comparing(StoredFile::uploadedAt).reversed())
            .toList();
    }

    // Returns a short-lived URL the browser uses to download the file straight from S3.
    @GetMapping(value = "/download-url", produces = MediaType.APPLICATION_JSON_VALUE)
    public DownloadUrlResponse createDownloadUrl(@RequestParam("key") String key) {
        requireUploadedFileKey(key);

        // "attachment" makes the browser save the file instead of opening it.
        String disposition = ContentDisposition.attachment()
            .filename(toFileName(key), StandardCharsets.UTF_8)
            .build()
            .toString();

        PresignedGetObjectRequest presigned = presigner.presignGetObject(presign -> presign
            .signatureDuration(URL_LIFETIME)
            .getObjectRequest(get -> get
                .bucket(bucketName)
                .key(key)
                .responseContentDisposition(disposition)));

        return new DownloadUrlResponse(presigned.url().toString());
    }

    // S3 also reports success when the file is already gone, so repeating a delete is harmless.
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFile(@RequestParam("key") String key) {
        requireUploadedFileKey(key);
        s3.deleteObject(delete -> delete.bucket(bucketName).key(key));
    }

    // Keeps callers from reaching anything in the bucket outside the uploads folder.
    private static void requireUploadedFileKey(String key) {
        if (!key.startsWith(UPLOAD_PREFIX) || key.endsWith("/")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown file");
        }
    }

    private static String toFileName(String key) {
        return key.substring(key.lastIndexOf('/') + 1);
    }

    private static String toSafeFileName(String fileName) {
        String safe = fileName.replaceAll("[^\\p{L}\\p{N}._-]", "_");
        // Trim from the front so the file extension is kept.
        return safe.substring(Math.max(0, safe.length() - MAX_FILE_NAME_LENGTH));
    }
}
