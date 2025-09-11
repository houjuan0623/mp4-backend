package com.jindun.mp4_backend.runner;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * MinIO 存储桶初始化器。
 * <p>
 * 此类实现了 {@link ApplicationRunner} 接口，在 Spring Boot 应用启动成功后执行。
 * 它的主要职责是检查配置的 MinIO 存储桶是否存在，如果不存在，则自动创建它。
 * 这确保了应用在后续操作中可以安全地使用该存储桶。
 * </p>
 */
@Component
@Slf4j
public class MinioBucketInitializer implements ApplicationRunner {

    @Autowired
    private MinioClient minioClient; // 注入 MinioClient

    @Value("${minio.bucket-name}")
    private String bucketName;

    /**
     * 在应用启动后执行检查和创建存储桶的逻辑。
     *
     * @param args 应用程序启动参数
     * @throws Exception 如果在与 MinIO 服务器通信或创建存储桶时发生错误
     */
    @Override
    public void run(ApplicationArguments args) throws Exception {
        log.info("开始检查 MinIO Bucket 是否存在...");
        try {
            boolean bucketExists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucketName).build());
            if (!bucketExists) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucketName).build());
                log.info("Bucket '{}' 创建成功。", bucketName);
            } else {
                log.info("Bucket '{}' 已存在。", bucketName);
            }
        } catch (Exception e) {
            log.error("检查或创建 Bucket 时发生错误: {}", e.getMessage(), e);
        }
    }
}