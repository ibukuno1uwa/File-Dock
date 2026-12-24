package com.cloudstoragesystem.controller;


import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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

import com.cloudstoragesystem.auth.CurrentUser;
import com.cloudstoragesystem.beans.DownloadUrlResponse;
import com.cloudstoragesystem.beans.FileInfo;
import com.cloudstoragesystem.beans.StoredFile;
import com.cloudstoragesystem.beans.UploadUrlRequest;
import com.cloudstoragesystem.beans.UploadUrlResponse;
import com.cloudstoragesystem.data.FileRecord;
import com.cloudstoragesystem.data.FileRepository;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;


@RestController
@RequestMapping("/files")
public class UserFilesController {

    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    private static final int MAX_KEY_NAME_LENGTH = 200;
    // Matches the column sizes in the files table.
    private static final int MAX_TEXT_LENGTH = 255;
    private static final Duration URL_LIFETIME = Duration.ofMinutes(5);
    private static final String UPLOAD_PREFIX = "uploads/";

    private final S3Client s3;
    private final S3Presigner presigner;
    private final FileRepository files;
    private final String bucketName;

    public UserFilesController(S3Client s3, S3Presigner presigner, FileRepository files,
            @Value("${aws.s3.bucket}") String bucketName) {
        this.s3 = s3;
        this.presigner = presigner;
        this.files = files;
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
    public UploadUrlResponse createUploadUrl(@RequestBody UploadUrlRequest request,
            @AuthenticationPrincipal CurrentUser user) {
        if (request.fileName() == null || request.fileName().isBlank()
                || request.contentType() == null || request.contentType().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File name and content type are required");
        }
        if (request.fileName().length() > MAX_TEXT_LENGTH || request.contentType().length() > MAX_TEXT_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File name or content type is too long");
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

        // Hidden from the list until completeUpload confirms the file reached S3.
        files.save(new FileRecord(key, request.fileName(), request.contentType(), request.size(), user.getId()));

        return new UploadUrlResponse(presigned.url().toString(), key);
    }

    // Called by the browser after its upload to S3 succeeds. Safe to repeat.
    @PostMapping(value = "/complete", produces = MediaType.APPLICATION_JSON_VALUE)
    public StoredFile completeUpload(@RequestParam("key") String key, @AuthenticationPrincipal CurrentUser user) {
        FileRecord file = files.findByS3KeyAndOwnerId(key, user.getId()).orElseThrow(UserFilesController::fileNotFound);
        if (!file.isUploaded()) {
            file.markUploaded(findUploadInS3(key).lastModified());
            files.save(file);
        }
        return toStoredFile(file);
    }

    // Lists the user's uploaded files, newest first.
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<StoredFile> listFiles(@AuthenticationPrincipal CurrentUser user) {
        return files.findByOwnerIdAndUploadedAtIsNotNullOrderByUploadedAtDesc(user.getId()).stream()
            .map(UserFilesController::toStoredFile)
            .toList();
    }

    // Returns a short-lived URL the browser uses to download the file straight from S3.
    @GetMapping(value = "/download-url", produces = MediaType.APPLICATION_JSON_VALUE)
    public DownloadUrlResponse createDownloadUrl(@RequestParam("key") String key, @AuthenticationPrincipal CurrentUser user) {
        FileRecord file = files.findByS3KeyAndOwnerId(key, user.getId())
            .filter(FileRecord::isUploaded)
            .orElseThrow(UserFilesController::fileNotFound);

        // "attachment" makes the browser save the file instead of opening it.
        String disposition = ContentDisposition.attachment()
            .filename(file.getName(), StandardCharsets.UTF_8)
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

    // Files that are already gone count as deleted, so repeating a delete is harmless.
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFile(@RequestParam("key") String key, @AuthenticationPrincipal CurrentUser user) {
        // Only touch S3 for the user's own files, never other objects in the bucket.
        if (files.findByS3KeyAndOwnerId(key, user.getId()).isEmpty()) {
            return;
        }
        // S3 goes first: if it fails, the file stays in the list and the delete can be retried.
        s3.deleteObject(delete -> delete.bucket(bucketName).key(key));
        files.deleteByS3Key(key);
    }

    private HeadObjectResponse findUploadInS3(String key) {
        try {
            return s3.headObject(head -> head.bucket(bucketName).key(key));
        } catch (S3Exception e) {
            if (e.statusCode() == HttpStatus.NOT_FOUND.value()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The file has not been uploaded yet", e);
            }
            throw e;
        }
    }

    private static ResponseStatusException fileNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown file");
    }

    private static StoredFile toStoredFile(FileRecord file) {
        return new StoredFile(file.getS3Key(), file.getName(), file.getSize(), file.getUploadedAt());
    }

    private static String toSafeFileName(String fileName) {
        String safe = fileName.replaceAll("[^\\p{L}\\p{N}._-]", "_");
        // Trim from the front so the file extension is kept.
        return safe.substring(Math.max(0, safe.length() - MAX_KEY_NAME_LENGTH));
    }
}
