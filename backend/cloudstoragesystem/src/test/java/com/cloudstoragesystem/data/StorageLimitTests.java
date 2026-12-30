package com.cloudstoragesystem.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;

// Uses the real database without a surrounding transaction, because the uploads must compete with each other.
@SpringBootTest
class StorageLimitTests {

    private static final long MB = 1024 * 1024;

    @Autowired
    private StorageLimit limit;
    @Autowired
    private FileRepository files;
    @Autowired
    private UserRepository users;

    private final String prefix = "test/" + UUID.randomUUID() + "/";
    private UserAccount owner;

    @BeforeEach
    void createOwner() {
        owner = users.save(new UserAccount(UUID.randomUUID() + "@example.com", "hash"));
    }

    @AfterEach
    void cleanUp() {
        files.deleteAll(files.findAll().stream().filter(file -> file.getS3Key().startsWith(prefix)).toList());
        users.delete(owner);
    }

    private void reserve(String name, long size) {
        limit.reserve(new FileRecord(prefix + name, name, "text/plain", size, owner.getId()));
    }

    @Test
    void allowsExactlyTheLimit() {
        assertEquals(0, files.totalSizeByOwnerId(owner.getId()));
        reserve("a", 499 * MB);
        assertThrows(ResponseStatusException.class, () -> reserve("b", MB + 1));
        reserve("c", MB);
        assertThrows(ResponseStatusException.class, () -> reserve("d", 1));
        assertEquals(500 * MB, files.totalSizeByOwnerId(owner.getId()));
    }

    @Test
    void uploadsStartedTogetherCannotPassTheLimit() throws Exception {
        List<Callable<Boolean>> uploads = IntStream.range(0, 10).<Callable<Boolean>>mapToObj(index -> () -> {
            try {
                reserve("file" + index, 100 * MB);
                return true;
            } catch (ResponseStatusException e) {
                return false;
            }
        }).toList();

        int accepted = 0;
        try (var threads = Executors.newFixedThreadPool(10)) {
            for (var result : threads.invokeAll(uploads)) {
                if (result.get()) accepted++;
            }
        }
        assertEquals(5, accepted);
    }
}
