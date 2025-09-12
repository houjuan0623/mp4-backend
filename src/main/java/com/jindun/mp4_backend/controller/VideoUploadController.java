package com.jindun.mp4_backend.controller;

import com.jindun.mp4_backend.service.VideoUploadService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
@RequestMapping("/api")
@Slf4j
public class VideoUploadController {

    @Autowired
    private VideoUploadService videoUploadService;

    @PostMapping("/upload")
    public ResponseEntity<Map<String, Object>> uploadVideo(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "上传的文件不能为空"));
        }

        // 让 GlobalExceptionHandler 统一处理来自服务层的任何异常
        String objectName = videoUploadService.processAndUpload(file);
        log.info("文件上传和处理成功，ObjectName: {}", objectName);
        return ResponseEntity.ok(Map.of("success", true, "objectName", objectName));
    }
}