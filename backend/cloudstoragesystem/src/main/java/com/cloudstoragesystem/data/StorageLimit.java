package com.cloudstoragesystem.data;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

// Limits how much each user can store.
@Component
public class StorageLimit {

    // The sidebar shows this limit too; see files.js.
    static final long MAX_BYTES_PER_USER = 500L * 1024 * 1024;

    private final FileRepository files;
    private final UserRepository users;

    public StorageLimit(FileRepository files, UserRepository users) {
        this.files = files;
        this.users = users;
    }

    // Saves a new upload if the user has room for it. Unfinished uploads count, or many could be started at once.
    @Transactional
    public void reserve(FileRecord file) {
        // Uploads by the same user wait here for each other, so two cannot both take the last free space.
        users.lockById(file.getOwnerId());
        if (files.totalSizeByOwnerId(file.getOwnerId()) + file.getSize() > MAX_BYTES_PER_USER) {
            throw new ResponseStatusException(HttpStatus.INSUFFICIENT_STORAGE, "Not enough storage left");
        }
        files.save(file);
    }
}
