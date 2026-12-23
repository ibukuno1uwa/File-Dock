package com.cloudstoragesystem.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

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

    private final String prefix = "test/" + UUID.randomUUID() + "/";

    private void save(String name, String uploadedAt) {
        FileRecord file = new FileRecord(prefix + name, name, "text/plain", 5);
        if (uploadedAt != null) file.markUploaded(Instant.parse(uploadedAt));
        files.saveAndFlush(file);
    }

    @Test
    void listsOnlyFinishedUploadsNewestFirst() {
        save("old.txt", "2026-01-01T00:00:00Z");
        save("pending.txt", null);
        save("new.txt", "2026-01-02T00:00:00Z");

        List<String> names = files.findByUploadedAtIsNotNullOrderByUploadedAtDesc().stream()
            .filter(file -> file.getS3Key().startsWith(prefix))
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
