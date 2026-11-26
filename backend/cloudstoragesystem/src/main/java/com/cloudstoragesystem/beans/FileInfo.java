package com.cloudstoragesystem.beans;


public class FileInfo {
    private String fileName;
    private Long fileLength;
    private String contentType;
    private byte[] fileData;

    private boolean isReadable;
    private boolean isFileEmpty;

    private String fileUploadStatus;

    // g and s for fileName
    public String getFileName() {
        return this.fileName;
    }
    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    // g and s for fileLength;
    public Long getFileLength() {
        return this.fileLength;
    }
    public void setFileLength(Long fileLength) {
        this.fileLength = fileLength;
    }

    // g and s for contentType
    public String getContentType() {
        return this.contentType;
    }
    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    // g and s for fileData
    public byte[] getFileData() {
        return this.fileData;
    } 
    public void setFileData(byte[] fileData) {
        this.fileData = fileData;
    }

    // g and s for isReadable
    public boolean isReadable() {
        return this.isReadable;
    }
    public void setIsReadable(boolean isReadable) {
        this.isReadable = isReadable;
    }

    // g and s for isFileEmpty
    public boolean isFileEmpty() {
        return this.isFileEmpty;
    }
    public void setIsFileEmpty(boolean isFileEmpty) {
        this.isFileEmpty = isFileEmpty;
    }


    // g and s for fileUploadStatus
    public String getFileUploadStatus() {
        return this.fileUploadStatus;
    }
    public void setFileUploadStatus(String fileUploadStatus) {
        this.fileUploadStatus = fileUploadStatus;
    }
    
}
