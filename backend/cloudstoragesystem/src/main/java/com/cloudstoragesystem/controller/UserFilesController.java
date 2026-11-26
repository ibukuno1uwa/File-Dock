package com.cloudstoragesystem.controller;


import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Time;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.cloudstoragesystem.beans.FileInfo;

@RestController
@RequestMapping("/files")
public class UserFilesController {
    
    @PostMapping(value = "/getFileInfo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public FileInfo getFileInfo(@RequestParam("File") MultipartFile userFile) throws IOException{
        FileInfo fileInfo = new FileInfo();

        fileInfo.setFileName(userFile.getOriginalFilename());
        fileInfo.setFileLength(userFile.getSize());
        fileInfo.setContentType(userFile.getContentType());
        fileInfo.setFileData(userFile.getBytes());
        fileInfo.setIsReadable(userFile.getResource().isReadable());
        fileInfo.setIsFileEmpty(userFile.isEmpty());

        return fileInfo;

    }

    @PostMapping(value ="/fileUpload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public FileInfo uploadFile(@RequestParam("File") MultipartFile userFile) throws IOException{

        FileInfo fileInfo = new FileInfo();

        fileInfo.setFileName(userFile.getOriginalFilename());
        fileInfo.setFileLength(userFile.getSize());
        fileInfo.setContentType(userFile.getContentType());
        fileInfo.setFileData(userFile.getBytes());
        fileInfo.setIsReadable(userFile.getResource().isReadable());
        fileInfo.setIsFileEmpty(userFile.isEmpty());

        try {
            Path uploadDirectory = Paths.get(
                "C:\\Users\\admin\\Desktop\\temp_cloudfile_SS"
            ).toAbsolutePath().normalize();
            Files.createDirectories(uploadDirectory);

            String originalFileName = userFile.getOriginalFilename();
            String safeFileName = Paths.get(originalFileName).getFileName().toString();
            String safeFileName_ = safeFileName.replace(".", "_" + System.currentTimeMillis() + ".");
            Path filePath = uploadDirectory.resolve(safeFileName_).normalize();

            userFile.transferTo(filePath);

            fileInfo.setFileUploadStatus("File uploaded successfully to: " + filePath);
        
        } catch (Exception e) {
            System.out.println("An error occured: " + e);
            fileInfo.setFileUploadStatus("File upload failed: " + e.getMessage());
        }
        return fileInfo;
    }
}
