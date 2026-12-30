package com.cloudstoragesystem.data;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface FileRepository extends JpaRepository<FileRecord, Long> {

    Optional<FileRecord> findByS3Key(String s3Key);

    Optional<FileRecord> findByS3KeyAndOwnerId(String s3Key, Long ownerId);

    List<FileRecord> findByOwnerIdAndUploadedAtIsNotNullOrderByUploadedAtDesc(Long ownerId);

    // Uploads that were started before the given time and never finished.
    List<FileRecord> findByOwnerIdAndUploadedAtIsNullAndCreatedAtBefore(Long ownerId, Instant time);

    // Includes unfinished uploads. The sum of no files is null, so coalesce turns it into 0.
    @Query("select coalesce(sum(f.size), 0) from FileRecord f where f.ownerId = :ownerId")
    long totalSizeByOwnerId(@Param("ownerId") Long ownerId);

    @Transactional
    @Modifying
    @Query("delete from FileRecord f where f.s3Key = :s3Key")
    void deleteByS3Key(@Param("s3Key") String s3Key);
}
