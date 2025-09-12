package com.jindun.mp4_backend.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class VideoUploadService {

    @Autowired
    private MinioStorageService minioStorageService;

    private final Path tempDir = Paths.get(System.getProperty("java.io.tmpdir"), "video-uploads");

    public VideoUploadService() {
        try {
            Files.createDirectories(tempDir);
            log.info("临时文件目录已创建: {}", tempDir.toAbsolutePath());
        } catch (IOException e) {
            // 在构造函数中抛出未受检异常，如果目录无法创建，应用将无法启动
            throw new RuntimeException("无法创建临时文件目录: " + tempDir.toAbsolutePath(), e);
        }
    }

    /**
     * 处理上传的视频文件，通过流式处理优化性能，并将其上传到 MinIO。
     * <p>
     * 优化点：
     * 1. 将上传的文件保存为唯一的临时文件。
     * 2. 启动 FFmpeg 进程处理该临时文件。
     * 3. FFmpeg 的输出（处理后的视频数据）不写入磁盘，而是直接通过标准输出(stdout)管道流出。
     * 4. 应用直接读取 FFmpeg 的输出流，并将其作为输入流传递给 MinIO 客户端进行上传。
     * 5. 这种“流式”处理方式避免了在服务器上生成第二个大的临时文件（处理后的文件），
     * 显著减少了磁盘 I/O 操作，从而大幅提升了处理速度和效率，并降低了磁盘空间占用。
     * </p>
     *
     * @param file 用户上传的 MultipartFile 文件。
     * @return 存储在 MinIO 中的唯一对象名称。
     */
    public String processAndUpload(MultipartFile file) {
        String originalFilename = file.getOriginalFilename();
        String fileExtension = "";
        if (originalFilename != null && originalFilename.contains(".")) {
            fileExtension = originalFilename.substring(originalFilename.lastIndexOf("."));
        }

        String uniqueObjectName = UUID.randomUUID() + fileExtension;
        Path tempInputFile = null;

        try {
            // 1. 将上传文件保存到临时文件，以便 FFmpeg 可以稳定地读取它
            tempInputFile = Files.createTempFile(tempDir, "original-", fileExtension);
            file.transferTo(tempInputFile);
            log.info("原始文件已保存到临时位置: {}", tempInputFile);

            // 2. 准备 FFmpeg 命令，将输出重定向到标准输出 (stdout)
            ProcessBuilder processBuilder = new ProcessBuilder(
                    "ffmpeg",
                    "-i", tempInputFile.toAbsolutePath().toString(),
                    "-c", "copy", // 直接复制流，不重新编码
                    // To fix the "muxer does not support non seekable output" error, we instruct
                    // FFmpeg
                    // to create a fragmented MP4 (fMP4), which is designed for streaming and
                    // doesn't
                    // require a seekable output.
                    // The 'empty_moov' flag ensures the initial metadata (moov atom) is at the
                    // start of the file,
                    // allowing for fast start of playback.
                    // This is a superior approach for streaming compared to having the moov atom at
                    // the end.
                    // Your VideoStreamService, which supports HTTP Range Requests, is perfectly
                    // compatible with this fMP4 format.
                    "-movflags", "empty_moov+frag_keyframe+default_base_moof",
                    "-f", "mp4", // 指定输出容器格式为 mp4
                    "pipe:1" // "pipe:1" 是 ffmpeg 中代表 stdout 的特殊文件名
            );
            log.info("执行 FFmpeg 命令并直接流式传输到 MinIO: {}", String.join(" ", processBuilder.command()));

            Process process = processBuilder.start();

            // 3. 将 FFmpeg 的标准输出流 (处理后的视频) 直接上传到 MinIO
            // 使用 try-with-resources 确保 FFmpeg 的输出流被正确关闭
            try (InputStream ffmpegOutputStream = process.getInputStream()) {
                // 异步处理 FFmpeg 的错误流(stderr)，以防止进程阻塞并捕获有用的诊断信息
                final StringBuilder errorOutput = new StringBuilder();
                Thread errorStreamConsumer = new Thread(() -> {
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            log.warn("FFmpeg stderr: {}", line); // 使用 warn 级别记录，因为 FFmpeg 常在 stderr 输出进度信息
                            errorOutput.append(line).append(System.lineSeparator());
                        }
                    } catch (IOException e) {
                        log.error("读取 FFmpeg 错误流时发生异常", e);
                    }
                });
                errorStreamConsumer.start();

                // 因为我们是流式上传，预先不知道确切的文件大小，所以传入 -1
                // MinIO client 会自动处理为分块上传 (multipart upload)
                minioStorageService.uploadFileWithSseKms(
                        uniqueObjectName,
                        ffmpegOutputStream,
                        -1, // 未知大小
                        file.getContentType() != null ? file.getContentType() : "video/mp4");

                // 等待 FFmpeg 进程完成
                boolean finished = process.waitFor(10, TimeUnit.MINUTES);
                errorStreamConsumer.join(1000); // 等待错误流消费线程结束

                if (!finished) {
                    process.destroyForcibly();
                    throw new IOException("FFmpeg 处理超时 (超过10分钟)");
                }

                if (process.exitValue() != 0) {
                    throw new IOException("FFmpeg 处理失败，退出代码: " + process.exitValue() + ". 错误详情: \n" + errorOutput);
                }

                log.info("文件已通过 FFmpeg 处理并流式上传到 MinIO, objectName: {}", uniqueObjectName);
            }

            return uniqueObjectName;

        } catch (Exception e) {
            log.error("视频处理或上传过程中发生错误", e);
            throw new RuntimeException("视频处理失败: " + e.getMessage(), e);
        } finally {
            // 4. 清理临时的输入文件
            cleanup(tempInputFile);
        }
    }

    private void cleanup(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
                log.info("已删除临时文件: {}", path);
            } catch (IOException e) {
                log.error("删除临时文件失败: {}", path, e);
            }
        }
    }
}