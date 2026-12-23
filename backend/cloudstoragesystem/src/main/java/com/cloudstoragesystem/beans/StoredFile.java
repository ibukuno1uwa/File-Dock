package com.cloudstoragesystem.beans;

import java.time.Instant;

public record StoredFile(String key, String name, long size, Instant uploadedAt) {}
