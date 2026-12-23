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

// Adds files that are in S3 but not in the database. Runs at startup only with
// --files.import-from-s3=true, and is safe to repeat because known files are skipped.
@Component
@ConditionalOnProperty("files.import-from-s3")
public class S3FileImporter implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(S3FileImporter.class);

    private final S3Client s3;
    private final FileRepository files;
    private final String bucketName;

    public S3FileImporter(S3Client s3, FileRepository files, @Value("${aws.s3.bucket}") String bucketName) {
        this.s3 = s3;
        this.files = files;
        this.bucketName = bucketName;
    }

    @Override
    public void run(ApplicationArguments args) {
        int imported = 0;
        for (S3Object object : s3.listObjectsV2Paginator(list -> list.bucket(bucketName).prefix("uploads/")).contents()) {
            // The S3 console creates empty "folder" objects whose keys end in a slash.
            if (!object.key().endsWith("/") && importFile(object)) {
                imported++;
            }
        }
        log.info("Imported {} files from S3", imported);
    }

    private boolean importFile(S3Object object) {
        FileRecord file = files.findByS3Key(object.key()).orElse(null);
        if (file != null && file.isUploaded()) {
            return false;
        }
        if (file == null) {
            // Listing does not include the content type, so ask for it.
            String contentType = s3.headObject(head -> head.bucket(bucketName).key(object.key())).contentType();
            String name = object.key().substring(object.key().lastIndexOf('/') + 1);
            file = new FileRecord(object.key(), name,
                contentType == null ? "application/octet-stream" : contentType, object.size());
        }
        file.markUploaded(object.lastModified());
        files.save(file);
        return true;
    }
}
