package com.jindun.mp4_backend.service;

import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.ServerSideEncryption;
import io.minio.StatObjectResponse;
import io.minio.ServerSideEncryptionS3;
import io.minio.ServerSideEncryptionKms;
import io.minio.messages.Item;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

@Service
@Slf4j
public class MinioStorageService {

        @Autowired
        private MinioClient minioClient;

        @Value("${minio.bucket-name}")
        private String bucketName;

        @Value("${minio.kms.key-name}")
        private String kmsKeyName;

        // MinIO 的分块上传最小 part 大小为 5MiB。
        // 我们使用 10MiB 作为流式上传时合理的默认分块大小。
        private static final long DEFAULT_MULTIPART_SIZE = 10 * 1024 * 1024; // 10 MiB

        /**
         * 使用服务器端加密 (SSE-KMS) 上传文件。
         *
         * @param objectName  在 MinIO 中存储的对象名称
         * @param stream      文件输入流
         * @param size        文件大小
         * @param contentType 文件类型, e.g., "video/mp4"
         * @throws Exception 如果上传失败
         */
        public void uploadFileWithSseKms(String objectName, InputStream stream, long size, String contentType)
                        throws Exception {
                log.info("准备使用 SSE-KMS 加密上传文件: {}", objectName);

                // 1. 创建 SSE-KMS 加密配置
                // 注意：这里的 Key ID ("my-minio-key") 必须与你启动 MinIO 时在环境变量中设置的 MINIO_KMS_KES_KEY_NAME
                // 匹配
                ServerSideEncryption sse = new ServerSideEncryptionKms(kmsKeyName, null);

                // 当对象大小未知时 (size = -1)，MinIO 客户端会执行分块上传 (multipart upload)。
                // 此时，我们必须为其指定一个有效的分块大小 (partSize)。
                long partSize = (size == -1) ? DEFAULT_MULTIPART_SIZE : -1;

                // 2. 构建上传参数，并设置 SSE
                minioClient.putObject(
                                PutObjectArgs.builder().bucket(bucketName).object(objectName)
                                                .stream(stream, size, partSize)
                                                .contentType(contentType).sse(sse).build());

                log.info("文件 '{}' 使用 SSE-KMS 加密上传成功。", objectName);
        }

        /**
         * 使用服务器端加密 (SSE-S3) 上传文件。
         * MinIO 将自动管理加密密钥。
         *
         * @param objectName  在 MinIO 中存储的对象名称
         * @param stream      文件输入流
         * @param size        文件大小
         * @param contentType 文件类型, e.g., "video/mp4"
         * @throws Exception 如果上传失败
         */
        public void uploadFileWithSseS3(String objectName, InputStream stream, long size, String contentType)
                        throws Exception {
                log.info("准备使用 SSE-S3 加密上传文件: {}", objectName);

                // 1. 创建 SSE-S3 加密配置
                ServerSideEncryption sse = new ServerSideEncryptionS3();

                // 同样，为未知大小的流式上传设置分块大小
                long partSize = (size == -1) ? DEFAULT_MULTIPART_SIZE : -1;

                // 2. 构建上传参数，并设置 SSE
                minioClient.putObject(
                                PutObjectArgs.builder().bucket(bucketName).object(objectName)
                                                .stream(stream, size, partSize)
                                                .contentType(contentType).sse(sse).build());

                log.info("文件 '{}' 使用 SSE-S3 加密上传成功。", objectName);
        }

        /**
         * 获取对象的元数据信息。
         *
         * @param objectName 对象名称
         * @return 对象的元数据响应
         * @throws Exception 如果获取失败
         */
        public StatObjectResponse getObjectStat(String objectName) throws Exception {
                return minioClient.statObject(
                                StatObjectArgs.builder().bucket(bucketName).object(objectName).build());
        }

        /**
         * 获取对象的指定字节范围的输入流。
         *
         * @param objectName 对象名称
         * @param offset     起始偏移量
         * @param length     读取长度
         * @return 对象的输入流
         * @throws Exception 如果获取失败
         */
        public InputStream getObjectRange(String objectName, long offset, long length) throws Exception {
                return minioClient.getObject(
                                GetObjectArgs.builder().bucket(bucketName).object(objectName).offset(offset)
                                                .length(length)
                                                .build());
        }

        /**
         * 列出存储桶中的所有对象。
         *
         * @return 对象名称列表
         * @throws Exception 如果列出对象失败
         */
        public List<String> listObjects() throws Exception {
                List<String> objectNames = new ArrayList<>();
                Iterable<Result<Item>> results = minioClient.listObjects(
                                ListObjectsArgs.builder().bucket(bucketName).build());

                for (Result<Item> result : results) {
                        objectNames.add(result.get().objectName());
                }
                log.info("在 Bucket '{}' 中找到 {} 个对象。", bucketName, objectNames.size());
                return objectNames;
        }
}