package com.cloudstoragesystem.data;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

// The details of one file. The contents are stored in S3 under s3Key.
@Entity
@Table(name = "files")
public class FileRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "s3_key")
    private String s3Key;

    private String name;

    @Column(name = "content_type")
    private String contentType;

    private long size;

    @Column(name = "created_at")
    private Instant createdAt;

    // Null until the file is confirmed to be in S3.
    @Column(name = "uploaded_at")
    private Instant uploadedAt;

    // Null only for files uploaded before accounts existed.
    @Column(name = "owner_id")
    private Long ownerId;

    // Only set while a multipart upload is unfinished.
    @Column(name = "upload_id")
    private String uploadId;

    protected FileRecord() {
        // Required by JPA.
    }

    public FileRecord(String s3Key, String name, String contentType, long size, Long ownerId) {
        this.s3Key = s3Key;
        this.name = name;
        this.contentType = contentType;
        this.size = size;
        this.ownerId = ownerId;
        this.createdAt = Instant.now();
    }

    public String getS3Key() {
        return s3Key;
    }

    public String getName() {
        return name;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSize() {
        return size;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public String getUploadId() {
        return uploadId;
    }
    
    public void setUploadId(String uploadId) {
        this.uploadId = uploadId;
    }

    public boolean isUploaded() {
        return uploadedAt != null;
    }

    public void markUploaded(Instant uploadedAt) {
        this.uploadedAt = uploadedAt;
    }
}
