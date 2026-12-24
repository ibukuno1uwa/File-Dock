package com.cloudstoragesystem.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

// Uses the real database; every change is rolled back after each test.
@SpringBootTest
@Transactional
class FileRepositoryTests {

    @Autowired
    private FileRepository files;
    @Autowired
    private UserRepository users;

    private final String prefix = "test/" + UUID.randomUUID() + "/";

    private Long ownerId;

    @BeforeEach
    void createOwner() {
        ownerId = users.saveAndFlush(new UserAccount(UUID.randomUUID() + "@example.com", "hash")).getId();
    }

    private void save(String name, String uploadedAt) {
        FileRecord file = new FileRecord(prefix + name, name, "text/plain", 5, ownerId);
        if (uploadedAt != null) file.markUploaded(Instant.parse(uploadedAt));
        files.saveAndFlush(file);
    }

    @Test
    void listsOnlyFinishedUploadsNewestFirst() {
        save("old.txt", "2026-01-01T00:00:00Z");
        save("pending.txt", null);
        save("new.txt", "2026-01-02T00:00:00Z");

        List<String> names = files.findByOwnerIdAndUploadedAtIsNotNullOrderByUploadedAtDesc(ownerId).stream()
            .map(FileRecord::getName)
            .toList();
        assertEquals(List.of("new.txt", "old.txt"), names);
    }

    @Test
    void deletesByKey() {
        save("a.txt", null);
        files.deleteByS3Key(prefix + "a.txt");
        assertTrue(files.findByS3Key(prefix + "a.txt").isEmpty());
    }
}
