package com.cloudstoragesystem.controller;


import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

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
import com.cloudstoragesystem.beans.MultipartUploadResponse;
import com.cloudstoragesystem.beans.StoredFile;
import com.cloudstoragesystem.beans.UploadUrlRequest;
import com.cloudstoragesystem.beans.UploadUrlResponse;
import com.cloudstoragesystem.data.FileRecord;
import com.cloudstoragesystem.data.FileRepository;
import com.cloudstoragesystem.data.StorageLimit;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchUploadException;
import software.amazon.awssdk.services.s3.model.Part;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;


@RestController
@RequestMapping("/files")
public class UserFilesController {

    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;

    // The maximum size for a single-part upload is 10MB. Multipart uploads can be larger.
    private static final long MAX_FILE_SIZE_MULTIPART = 100L * 1024 * 1024;
    // S3 needs every part except the last to be at least 5MB.
    private static final long PART_SIZE = 10L * 1024 * 1024;

    private static final int MAX_KEY_NAME_LENGTH = 200;
    // Matches the column sizes in the files table.
    private static final int MAX_TEXT_LENGTH = 255;
    private static final Duration URL_LIFETIME = Duration.ofMinutes(5);
    // Uploads that take longer than this are treated as abandoned.
    private static final Duration MAX_UPLOAD_TIME = Duration.ofDays(1);
    private static final String UPLOAD_PREFIX = "uploads/";

    private final S3Client s3;
    private final S3Presigner presigner;
    private final FileRepository files;
    private final StorageLimit storageLimit;
    private final String bucketName;

    public UserFilesController(S3Client s3, S3Presigner presigner, FileRepository files, StorageLimit storageLimit,
            @Value("${aws.s3.bucket}") String bucketName) {
        this.s3 = s3;
        this.presigner = presigner;
        this.files = files;
        this.storageLimit = storageLimit;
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

    // Starts a multipart upload, used for files too large for a single PUT.
    @PostMapping(value = "/multipart", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public MultipartUploadResponse uploadMultipart(@RequestBody UploadUrlRequest request, @AuthenticationPrincipal CurrentUser user) {
        validateUpload(request, MAX_FILE_SIZE_MULTIPART);

        String key = createKey(request.fileName());
        FileRecord file = new FileRecord(key, request.fileName(), request.contentType(), request.size(), user.getId());
        reserveStorage(file);
        try {
            // The uploadId stays on the server, so later requests can only reach the user's own uploads.
            file.setUploadId(s3.createMultipartUpload(create -> create
                .bucket(bucketName)
                .key(key)
                .contentType(request.contentType())).uploadId());
        } catch (RuntimeException e) {
            // Give the space back, because nothing was started.
            files.delete(file);
            throw e;
        }
        files.save(file);

        return new MultipartUploadResponse(key, PART_SIZE);
    }

    // Returns a short-lived URL the browser uses to PUT one part straight to S3. Part numbers start at 1.
    @PostMapping(value = "/multipart/part-url", produces = MediaType.APPLICATION_JSON_VALUE)
    public DownloadUrlResponse getPartUrl(@RequestParam("key") String key, @RequestParam("partNumber") int partNumber, @AuthenticationPrincipal CurrentUser user) {
        FileRecord file = files.findByS3KeyAndOwnerId(key, user.getId()).orElseThrow(UserFilesController::fileNotFound);
        requireUnfinishedMultipart(file);
        if (partNumber < 1 || partNumber > partCount(file)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid part number");
        }

        // Every part is PART_SIZE except the last, which is whatever remains.
        long partSize = Math.min(PART_SIZE, file.getSize() - (partNumber - 1) * PART_SIZE);
        PresignedUploadPartRequest presigned = presigner.presignUploadPart(presign -> presign
            .signatureDuration(URL_LIFETIME)
            .uploadPartRequest(part -> part
                .bucket(bucketName)
                .key(key)
                .uploadId(file.getUploadId())
                .partNumber(partNumber)
                .contentLength(partSize)));
        return new DownloadUrlResponse(presigned.url().toString());
    }

    // Called by the browser after every part is in S3. Joins them into one file. Safe to repeat.
    @PostMapping(value = "/multipart/complete", produces = MediaType.APPLICATION_JSON_VALUE)
    public StoredFile completeMultipartUpload(@RequestParam("key") String key, @AuthenticationPrincipal CurrentUser user) {
        FileRecord file = files.findByS3KeyAndOwnerId(key, user.getId()).orElseThrow(UserFilesController::fileNotFound);
        if (file.isUploaded()) {
            return toStoredFile(file);
        }
        requireUnfinishedMultipart(file);

        try {
            // S3 needs the number and ETag of each part to join them.
            List<CompletedPart> parts = listUploadedParts(file).stream()
                .map(part -> CompletedPart.builder().partNumber(part.partNumber()).eTag(part.eTag()).build())
                .toList();
            if (parts.size() != partCount(file)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Some parts have not been uploaded yet");
            }
            s3.completeMultipartUpload(complete -> complete
                .bucket(bucketName)
                .key(key)
                .uploadId(file.getUploadId())
                .multipartUpload(upload -> upload.parts(parts)));
        } catch (NoSuchUploadException e) {
            // An earlier attempt may have joined the parts already. The check below finds out.
        }

        file.markUploaded(findUploadInS3(key).lastModified());
        file.setUploadId(null);
        files.save(file);
        return toStoredFile(file);
    }

    // Throws away an unfinished upload and its parts, which would otherwise keep costing money.
    @PostMapping("/multipart/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelMultipartUpload(@RequestParam("key") String key, @AuthenticationPrincipal CurrentUser user) {
        FileRecord file = files.findByS3KeyAndOwnerId(key, user.getId()).orElseThrow(UserFilesController::fileNotFound);
        requireUnfinishedMultipart(file);
        removeFile(file);
    }

    // Lists the parts S3 does not have yet, so an interrupted upload can continue. Empty if it finished.
    @PostMapping(value = "/multipart/missing-parts", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Integer> getMissingParts(@RequestParam("key") String key, @AuthenticationPrincipal CurrentUser user) {
        FileRecord file = files.findByS3KeyAndOwnerId(key, user.getId()).orElseThrow(UserFilesController::fileNotFound);
        if (file.isUploaded()) {
            return List.of();
        }
        requireUnfinishedMultipart(file);
        try {
            List<Integer> uploadedParts = listUploadedParts(file).stream().map(Part::partNumber).toList();
            return IntStream.rangeClosed(1, partCount(file))
                .filter(partNumber -> !uploadedParts.contains(partNumber))
                .boxed()
                .toList();
        } catch (NoSuchUploadException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This upload can no longer be continued", e);
        }
    }

    // Returns a short-lived URL the browser uses to PUT the file straight to S3.
    @PostMapping(value = "/upload-url", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public UploadUrlResponse createUploadUrl(@RequestBody UploadUrlRequest request,
            @AuthenticationPrincipal CurrentUser user) {
        validateUpload(request, MAX_FILE_SIZE);

        String key = createKey(request.fileName());

        // S3 rejects the upload if its type or size differs from what is signed here.
        PresignedPutObjectRequest presigned = presigner.presignPutObject(presign -> presign
            .signatureDuration(URL_LIFETIME)
            .putObjectRequest(put -> put
                .bucket(bucketName)
                .key(key)
                .contentType(request.contentType())
                .contentLength(request.size())));

        // Hidden from the list until completeUpload confirms the file reached S3.
        reserveStorage(new FileRecord(key, request.fileName(), request.contentType(), request.size(), user.getId()));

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
        files.findByS3KeyAndOwnerId(key, user.getId()).ifPresent(this::removeFile);
    }

    // S3 goes first: if it fails, the file stays in the database and the delete can be retried.
    private void removeFile(FileRecord file) {
        if (file.getUploadId() != null) {
            try {
                s3.abortMultipartUpload(abort -> abort
                    .bucket(bucketName)
                    .key(file.getS3Key())
                    .uploadId(file.getUploadId()));
            } catch (NoSuchUploadException e) {
                // S3 has already discarded or joined the parts.
            }
        }
        s3.deleteObject(delete -> delete.bucket(bucketName).key(file.getS3Key()));
        files.deleteByS3Key(file.getS3Key());
    }

    private void reserveStorage(FileRecord file) {
        // Uploads that were abandoned should not use up the user's space forever.
        files.findByOwnerIdAndUploadedAtIsNullAndCreatedAtBefore(file.getOwnerId(), Instant.now().minus(MAX_UPLOAD_TIME))
            .forEach(this::removeFile);
        storageLimit.reserve(file);
    }

    private static void validateUpload(UploadUrlRequest request, long maxSize) {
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
        if (request.size() > maxSize) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE,
                "File must be " + maxSize / (1024 * 1024) + "MB or less");
        }
    }

    // The UUID keeps files with the same name from overwriting each other.
    private static String createKey(String fileName) {
        return UPLOAD_PREFIX + UUID.randomUUID() + "/" + toSafeFileName(fileName);
    }

    private static void requireUnfinishedMultipart(FileRecord file) {
        if (file.getUploadId() == null || file.isUploaded()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is not in multipart upload state");
        }
    }

    // Rounds up, so a smaller last part is counted too.
    private static int partCount(FileRecord file) {
        return (int) ((file.getSize() + PART_SIZE - 1) / PART_SIZE);
    }

    // S3 returns at most 1,000 parts at a time. The size limit keeps uploads far below that.
    private List<Part> listUploadedParts(FileRecord file) {
        return s3.listParts(list -> list
            .bucket(bucketName)
            .key(file.getS3Key())
            .uploadId(file.getUploadId())).parts();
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
