package com.cloudstoragesystem.beans;

public record UploadUrlRequest(String fileName, String contentType, long size) {}
