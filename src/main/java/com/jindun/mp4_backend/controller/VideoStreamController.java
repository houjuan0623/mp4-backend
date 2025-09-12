package com.jindun.mp4_backend.controller;

import com.jindun.mp4_backend.service.VideoStreamService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class VideoStreamController {

    @Autowired
    private VideoStreamService videoStreamService;

    @GetMapping("/stream/{objectName}")
    public void streamVideo(@PathVariable("objectName") String objectName, HttpServletRequest request,
            HttpServletResponse response) {
        videoStreamService.streamVideo(objectName, request, response);
    }
}