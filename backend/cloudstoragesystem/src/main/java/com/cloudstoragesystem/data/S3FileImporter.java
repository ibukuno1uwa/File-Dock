package com.cloudstoragesystem.data;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

// Gives one account every file that has no owner, including files in S3 that are missing from the
// database. Runs at startup only with --files.import-for=<email>. Safe to repeat: files that already
// have an owner keep it.
@Component
@ConditionalOnProperty("files.import-for")
public class S3FileImporter implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(S3FileImporter.class);

    private final S3Client s3;
    private final FileRepository files;
    private final UserRepository users;
    private final String bucketName;
    private final String email;

    public S3FileImporter(S3Client s3, FileRepository files, UserRepository users,
            @Value("${aws.s3.bucket}") String bucketName, @Value("${files.import-for}") String email) {
        this.s3 = s3;
        this.files = files;
        this.users = users;
        this.bucketName = bucketName;
        this.email = email;
    }

    @Override
    public void run(ApplicationArguments args) {
        Long ownerId = users.findByEmail(UserAccount.normalizeEmail(email))
            .orElseThrow(() -> new IllegalStateException("No account for files.import-for; sign up first"))
            .getId();
        int imported = 0;
        for (S3Object object : s3.listObjectsV2Paginator(list -> list.bucket(bucketName).prefix("uploads/")).contents()) {
            // The S3 console creates empty "folder" objects whose keys end in a slash.
            if (!object.key().endsWith("/") && importFile(object, ownerId)) {
                imported++;
            }
        }
        log.info("Imported {} files from S3", imported);
    }

    private boolean importFile(S3Object object, Long ownerId) {
        FileRecord file = files.findByS3Key(object.key()).orElse(null);
        if (file != null && file.isUploaded() && file.getOwnerId() != null) {
            return false;
        }
        if (file == null) {
            // Listing does not include the content type, so ask for it.
            String contentType = s3.headObject(head -> head.bucket(bucketName).key(object.key())).contentType();
            String name = object.key().substring(object.key().lastIndexOf('/') + 1);
            file = new FileRecord(object.key(), name,
                contentType == null ? "application/octet-stream" : contentType, object.size(), ownerId);
        }
        if (file.getOwnerId() == null) {
            file.setOwnerId(ownerId);
        }
        file.markUploaded(object.lastModified());
        files.save(file);
        return true;
    }
}
