package com.jindun.mp4_backend.config;

import io.minio.MinioClient;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;

import java.security.KeyStore;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import java.io.InputStream;

/**
 * MinIO 客户端配置类。
 * <p>
 * 这个类负责根据 `application.properties` 中的配置，创建一个全局单例的 {@link MinioClient} Bean。
 * 它支持标准的 HTTP/HTTPS 连接，并特别处理了当 MinIO 服务器使用自定义 CA 证书时，
 * 通过加载指定的 Java TrustStore (JKS) 文件来建立信任关系，从而实现安全的 HTTPS 通信。
 * </p>
 */
@Configuration
@Slf4j
public class MinioConfig {

    @Value("${minio.endpoint}")
    private String endpoint;

    @Value("${minio.access-key}")
    private String accessKey;

    @Value("${minio.secret-key}")
    private String secretKey;

    /**
     * Java TrustStore 文件的路径。
     * 用于在 HTTPS 连接中信任自定义的根证书颁发机构 (CA)。
     * 使用 SpEL (Spring Expression Language) 设置默认值为 null，如果属性未在配置文件中定义。
     */
    @Value("${minio.truststore.path:#{null}}")
    private String trustStorePath;

    /**
     * 访问 TrustStore 文件的密码。
     */
    @Value("${minio.truststore.password:#{null}}")
    private String trustStorePassword;

    // 注入 Spring 的 ResourceLoader，用于以统一的方式加载资源文件
    private final ResourceLoader resourceLoader;

    /**
     * 创建并配置一个 {@link MinioClient} Bean。
     * <p>
     * 此方法会读取应用的配置属性来构建 MinIO 客户端。
     * 如果 `minio.endpoint` 配置为 `https://`，并且提供了 TrustStore 的路径和密码，
     * 它会构建一个自定义的 {@link OkHttpClient}，该客户端配置了 SSL 上下文以信任自定义 CA。
     * 否则，它将使用默认的 HTTP/HTTPS 配置。
     * </p>
     *
     * @return 配置完成的 {@link MinioClient} 实例。
     * @throws Exception 如果在加载 TrustStore 或初始化 SSL 上下文时发生严重错误。
     */
    public MinioConfig(ResourceLoader resourceLoader) {
        this.resourceLoader = resourceLoader;
    }

    @Bean
    public MinioClient minioClient() throws Exception {
        // 使用 OkHttp 作为底层的 HTTP 客户端，以便进行深度定制。创建一个新的 OkHttpClient 实例时，它会自动配置一个默认的连接池。根据
        // OkHttp 的文档，这个默认连接池会：保持最多 5 个空闲连接。每个空闲连接的存活时间为 5 分钟。
        // 默认这种配置够用
        // TODO: 如果需要，可以根据应用的具体需求调整连接池的大小和连接的存活时间。
        OkHttpClient.Builder httpClientBuilder = new OkHttpClient.Builder();

        // 检查是否需要配置自定义 SSL 上下文 (用于 HTTPS 和自签名证书)
        if (endpoint.startsWith("https://") && trustStorePath != null && trustStorePassword != null) {
            log.info("正在为 MinIO 客户端配置自定义 TrustStore: {}", trustStorePath);

            // 1. 加载 TrustStore 文件
            KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
            // 使用 ResourceLoader 加载资源，这比直接使用 URL 更健壮，能正确处理 'file:' 和 'classpath:' 等前缀
            Resource trustStoreResource = resourceLoader.getResource(trustStorePath);
            try (InputStream is = trustStoreResource.getInputStream()) {
                trustStore.load(is, trustStorePassword.toCharArray());
            }

            // 2. 创建 TrustManagerFactory，用于从 TrustStore 生成 TrustManager
            TrustManagerFactory trustManagerFactory = TrustManagerFactory
                    .getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trustManagerFactory.init(trustStore);
            TrustManager[] trustManagers = trustManagerFactory.getTrustManagers();

            // 3. 验证是否成功获取了 X509TrustManager
            if (trustManagers.length != 1 || !(trustManagers[0] instanceof X509TrustManager)) {
                throw new IllegalStateException("未找到预期的 X509TrustManager，请检查 TrustStore 配置。");
            }

            X509TrustManager x509TrustManager = (X509TrustManager) trustManagers[0];

            // 4. 创建 SSLContext，并使用我们的自定义 TrustManager 初始化
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, new TrustManager[] { x509TrustManager }, null);
            SSLSocketFactory sslSocketFactory = sslContext.getSocketFactory();

            // 5. 将自定义的 SSLSocketFactory 和 TrustManager 配置到 OkHttp 客户端
            httpClientBuilder.sslSocketFactory(sslSocketFactory, x509TrustManager);
            log.info("自定义 TrustStore 配置成功。");
        }

        // 6. 构建最终的 MinioClient
        return MinioClient.builder()
                .endpoint(endpoint)
                .credentials(accessKey, secretKey)
                // 注入自定义配置的 OkHttpClient
                .httpClient(httpClientBuilder.build())
                .build();
    }
}