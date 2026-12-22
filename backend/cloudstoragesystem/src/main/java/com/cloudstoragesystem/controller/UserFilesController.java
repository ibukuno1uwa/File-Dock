package com.cloudstoragesystem.controller;


import java.io.IOException;
import java.time.Duration;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.cloudstoragesystem.beans.FileInfo;
import com.cloudstoragesystem.beans.UploadUrlRequest;
import com.cloudstoragesystem.beans.UploadUrlResponse;

import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;


@RestController
@RequestMapping("/files")
public class UserFilesController {

    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    private static final int MAX_FILE_NAME_LENGTH = 200;
    private static final Duration UPLOAD_URL_LIFETIME = Duration.ofMinutes(5);

    private final S3Presigner presigner;
    private final String bucketName;

    public UserFilesController(S3Presigner presigner, @Value("${aws.s3.bucket}") String bucketName) {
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
        String key = "uploads/" + UUID.randomUUID() + "/" + toSafeFileName(request.fileName());

        // S3 rejects the upload if its type or size differs from what is signed here.
        PresignedPutObjectRequest presigned = presigner.presignPutObject(presign -> presign
            .signatureDuration(UPLOAD_URL_LIFETIME)
            .putObjectRequest(put -> put
                .bucket(bucketName)
                .key(key)
                .contentType(request.contentType())
                .contentLength(request.size())));

        return new UploadUrlResponse(presigned.url().toString(), key);
    }

    private static String toSafeFileName(String fileName) {
        String safe = fileName.replaceAll("[^\\p{L}\\p{N}._-]", "_");
        // Trim from the front so the file extension is kept.
        return safe.substring(Math.max(0, safe.length() - MAX_FILE_NAME_LENGTH));
    }
}
