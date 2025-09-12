package com.jindun.mp4_backend.controller;

import com.jindun.mp4_backend.service.MinioStorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 用于查询视频信息的控制器。
 */
@RestController
@RequestMapping("/api")
@Slf4j
public class VideoQueryController {

    @Autowired
    private MinioStorageService minioStorageService;

    /**
     * 获取所有已上传视频的列表。
     *
     * @return 包含所有视频对象名称的列表。
     */
    @GetMapping("/videos")
    public ResponseEntity<Map<String, Object>> listVideos() {
        try {
            List<String> objectNames = minioStorageService.listObjects();
            return ResponseEntity.ok(Map.of("success", true, "videos", objectNames));
        } catch (Exception e) {
            log.error("获取视频列表时发生错误", e);
            throw new RuntimeException("无法获取视频列表", e); // 重新抛出为运行时异常，由 GlobalExceptionHandler 统一处理
        }
    }
}