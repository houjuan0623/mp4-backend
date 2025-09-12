package com.jindun.mp4_backend.config;

import io.minio.MinioClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MinioConfig 的集成测试。
 * <p>
 * 此测试类验证 MinioClient bean 是否能够根据 application.properties 中的配置成功加载到 Spring 上下文中。
 * 它依赖于 `application.properties` 中配置的属性，特别是 `minio.endpoint` 和与 truststore
 * 相关的路径及密码。
 * </p>
 * <p>
 * <b>测试前提:</b>
 * <ul>
 * <li>确保 `src/main/resources/application.properties` 文件中的配置是有效的。</li>
 * <li>如果 `minio.endpoint` 配置为 HTTPS，那么 `minio.truststore.path` 必须指向一个真实有效的 JKS
 * 文件，
 * 并且 `minio.truststore.password` 必须是正确的密码。否则，Spring 上下文将无法加载，测试会失败。</li>
 * </ul>
 * </p>
 */
@SpringBootTest
class MinioConfigTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void minioClientBeanShouldBeCreatedSuccessfully() {
        MinioClient minioClient = context.getBean(MinioClient.class);
        assertThat(minioClient).isNotNull();
    }
}