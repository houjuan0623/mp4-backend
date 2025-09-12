package com.jindun.mp4_backend.service;

import io.minio.StatObjectResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 视频流服务。
 * <p>
 * 负责处理视频文件的流式传输请求。它支持 HTTP Range Requests，
 * 允许客户端（如浏览器中的 video 标签）请求文件的特定部分，
 * 这对于在线播放大视频文件和实现拖动进度条功能至关重要。
 * </p>
 */
@Service
@Slf4j
public class VideoStreamService {

    @Autowired
    private MinioStorageService minioStorageService;

    /**
     * 处理视频流请求。
     * <p>
     * 此方法执行以下操作：
     * 1. 从 MinIO 获取视频对象的元数据（特别是文件总大小和内容类型）。
     * 2. 解析来自客户端的 HTTP Range 请求头，以确定请求的字节范围。
     * 3. 如果没有 Range 头，则默认提供文件的第一个块。
     * 4. 设置 HTTP 响应状态码为 206 (Partial Content)，并配置相应的响应头，
     * 如 Content-Type, Content-Length, 和 Content-Range。
     * 5. 从 MinIO 精确获取请求的字节范围的数据流。
     * 6. 将数据流写入 HTTP 响应，发送给客户端。
     * 7. 妥善处理 I/O 异常和资源关闭。
     * </p>
     *
     * @param objectName MinIO 中存储的视频对象名称。
     * @param request    HTTP 请求对象，用于获取 Range 头。
     * @param response   HTTP 响应对象，用于写入视频数据和设置响应头。
     */
    public void streamVideo(String objectName, HttpServletRequest request, HttpServletResponse response) {
        try {
            // 1. 从 MinIO 获取对象元数据
            StatObjectResponse stat = minioStorageService.getObjectStat(objectName);
            long fileSize = stat.size();

            // 2. 解析 Range Header，格式通常为 "bytes=start-end"
            // 默认范围为整个文件，但通常客户端会提供 Range 头
            String rangeHeader = request.getHeader(HttpHeaders.RANGE);
            long rangeStart = 0;
            long rangeEnd = fileSize - 1;

            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                // 使用 split("-", -1) 来保留尾部的空字符串，以正确处理 "bytes=500-" 这种情况
                String[] ranges = rangeHeader.substring("bytes=".length()).split("-", -1);
                try {
                    // Case: "bytes=500-" (从 500 字节到文件末尾)
                    if (ranges.length == 2 && !ranges[0].isEmpty() && ranges[1].isEmpty()) {
                        rangeStart = Long.parseLong(ranges[0]);
                        // rangeEnd 已经是 fileSize - 1，无需更改
                    }
                    // Case: "bytes=500-1000" (一个明确的范围)
                    else if (ranges.length == 2 && !ranges[0].isEmpty() && !ranges[1].isEmpty()) {
                        rangeStart = Long.parseLong(ranges[0]);
                        rangeEnd = Long.parseLong(ranges[1]);
                    }
                    // Case: "bytes=-500" (文件的最后 500 字节)
                    else if (ranges.length == 2 && ranges[0].isEmpty() && !ranges[1].isEmpty()) {
                        long suffixLength = Long.parseLong(ranges[1]);
                        rangeStart = Math.max(0, fileSize - suffixLength);
                        // rangeEnd 已经是 fileSize - 1，无需更改
                    }
                } catch (NumberFormatException e) {
                    log.warn("无效的 Range Header 值: {}", rangeHeader);
                    // 如果 Range 头格式错误，则退回发送整个文件或返回错误
                    response.setStatus(HttpStatus.BAD_REQUEST.value());
                    return;
                }
            }

            // 3. 验证并调整范围
            if (rangeStart >= fileSize) {
                response.setStatus(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE.value());
                response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + fileSize);
                return;
            }
            rangeEnd = Math.min(rangeEnd, fileSize - 1);
            long contentLength = rangeEnd - rangeStart + 1;

            // 4. 设置响应头
            response.setStatus(HttpStatus.PARTIAL_CONTENT.value()); // 206
            response.setContentType(stat.contentType());
            response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
            response.setHeader(HttpHeaders.CONTENT_LENGTH, String.valueOf(contentLength));
            // Content-Range 格式: "bytes start-end/total"
            response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes " + rangeStart + "-" + rangeEnd + "/" + fileSize);

            // 5. 从 MinIO 获取指定范围的对象流并写入响应
            // 使用 try-with-resources 确保 InputStream 和 OutputStream 在使用后被自动关闭
            try (InputStream inputStream = minioStorageService.getObjectRange(objectName, rangeStart, contentLength);
                    OutputStream outputStream = response.getOutputStream()) {

                byte[] buffer = new byte[4096];
                int bytesRead;
                while ((bytesRead = inputStream.read(buffer)) != -1) {
                    // 将从 MinIO 读取的数据块直接写入响应输出流
                    outputStream.write(buffer, 0, bytesRead);
                }
                outputStream.flush();
                log.info("成功流式传输字节范围 {}-{} for object {}", rangeStart, rangeEnd, objectName);
            } catch (IOException e) {
                // 捕获流操作中的异常。
                // "ClientAbortException" (Tomcat 特定) 或 "Connection reset by peer" (通用 Socket
                // 错误)
                // 都通常意味着客户端（如浏览器）主动关闭了连接（例如，关闭标签页、切换视频）。
                // 这种情况是正常的，因此我们使用 warn 级别记录以减少日志噪音，避免不必要的告警。
                String message = e.getMessage();
                if (e.getClass().getName().contains("ClientAbortException") ||
                        (message != null
                                && (message.contains("Connection reset by peer") || message.contains("Broken pipe")))) {
                    // 这是一个正常的客户端行为。我们将其记录在 DEBUG 级别，以避免在生产日志中产生过多噪音。
                    // 在默认的 INFO 日志级别下，此消息将不可见。
                    log.debug("客户端提前关闭了连接 (正常操作)。 原始异常: {}", message);
                } else {
                    // 对于其他未预期的 I/O 错误，记录为 error 级别并包含完整的堆栈跟踪以供调试。
                    log.error("在流式传输过程中发生未预期的 I/O 错误", e);
                }
            }

        } catch (Exception e) {
            // 捕获顶层异常，例如 statObject 失败（文件不存在）或解析 Range 头失败
            log.error("无法流式传输视频 {}: {}", objectName, e.getMessage(), e);
            response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
            try {
                response.getWriter().write("Error streaming video.");
                // 再次捕获，以防 response 的 writer 也无法使用
            } catch (Exception ioEx) {
                log.error("无法向客户端写入错误信息: {}", ioEx.getMessage());
            }
        }
    }
}