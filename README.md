# mp4预览问题的解决

## 流程描述

本项目实现了一个支持大视频文件高效上传、处理和流式播放的后端服务。其核心思想是避免在服务器上存储完整的中间文件，通过流式处理来优化 I/O 和性能。

### 文件上传流程

1.  **接收请求**: 客户端通过 `POST /api/upload` 接口，以 `multipart/form-data` 格式上传一个视频文件。
2.  **临时存储**: `VideoUploadService` 将接收到的文件保存为一个本地临时文件。这是为了给 `FFmpeg` 提供一个稳定的文件输入源。
3.  **流式处理**: 服务启动一个 `FFmpeg` 进程。该进程：
    *   读取上一步创建的临时文件。
    *   使用 `-c copy` 参数直接复制视频和音频流，不进行耗时的重新编码。
    *   通过 `-movflags empty_moov+...` 参数将视频容器转换为**分片 MP4 (fMP4)** 格式。这种格式的元数据（`moov` atom）位于文件头部，非常适合网络流式播放，可以实现“快速启动”。
    *   `FFmpeg` 的输出不写入磁盘，而是直接通过**标准输出 (stdout) 管道**流出。
4.  **流式上传**: 应用主程序实时捕获 `FFmpeg` 的标准输出流，并将其直接传递给 `MinioStorageService`。
5.  **加密存储**: `MinioStorageService` 使用 MinIO 的**分块上传 (Multipart Upload)** 功能，将这个流式数据上传到 MinIO 存储桶中。由于流的大小未知，这种方式非常适合。同时，上传过程使用 **SSE-KMS** 进行服务器端加密，确保数据安全。
6.  **清理**: 上传完成后，服务器上最初的临时文件被删除。
7.  **响应**: 最终，存储在 MinIO 中的唯一对象名称（Object Name）被返回给客户端。

这个流程的最大优势是**避免了生成处理后的视频文件**，显著减少了磁盘 I/O，降低了延迟和服务器磁盘空间的占用。

### 文件播放（下载）流程

本服务实现了支持 HTTP Range 请求的流式播放，这是现代视频网站实现拖拽进度条播放的关键技术。

1.  **接收请求**: 客户端（如浏览器 `<video>` 标签）向 `GET /api/stream/{objectName}` 发起请求。通常，浏览器会自动在请求头中包含 `Range` 字段（例如 `Range: bytes=1024-2048`），表示只请求视频文件的一部分。
2.  **解析范围**: `VideoStreamService` 解析请求头中的 `Range` 信息，确定客户端需要的是哪一段字节范围的数据。
3.  **设置响应**: 服务器设置响应状态码为 `206 Partial Content`，并配置 `Content-Range` 和 `Content-Length` 等响应头，告知客户端本次响应只包含了部分内容。
4.  **范围读取**: 服务调用 `MinioStorageService`，从 MinIO 中**仅下载**客户端请求的那一小部分字节范围的数据，而不是整个文件。
5.  **流式响应**: 服务器将从 MinIO 获取的数据流直接写入 HTTP 响应体，发送给客户端。

通过这种方式，客户端可以按需、分块地加载视频，实现了高效的在线播放和快速的进度条拖拽响应。

## 项目环境

- java: 21
- springboot: 3.5.5
- gradle: 8.14.3
- minio: RELEASE.2025-09-07T16-13-09Z (commit-id=07c3a429bfed433e49018cb0f78a52145d4bedeb)
- kes: 2025-03-12T09-35-18Z(commit-id=3516828509b215fe55dde6676f219f79f101aea8)

### build.gradle
---
添加依赖：`implementation 'io.minio:minio:8.4.3'` 

### 配置minio

整个过程分为三个主要阶段：

- 准备环境：创建 Docker 网络和所需目录。
- 部署 KES 服务器：生成服务器和客户端证书、编写配置文件并启动 KES 容器。
- 配置 MinIO Server：更新 MinIO Server 的配置，使其携带自己的客户端证书连接到 KES 服务器。

1. 准备环境

    1.1. **创建 Docker 网络**

    `docker network create minio-net`

    1.2. **创建配置目录**

    ```
    # 创建一个主目录
    mkdir -p ~/minio-kes
    # 在主目录下创建用于存放证书的子目录
    mkdir -p ~/minio-kes/certs
    ```

2. 部署和配置 KES 服务器

    2.1. **生成所需的 TLS 证书 (使用 OpenSSL)**

    生成两套证书：一套给 KES 服务器自己用，另一套给 MinIO 客户端用。

    **首先，进入存放证书的目录：**

    ```
    cd ~/minio-kes/certs
    # 如果有旧文件，先全部删除
    rm -f *.key *.crt *.csr *.srl
    ```

    **然后，在`~/minio-kes/certs`文件夹下运行以下 OpenSSL 命令：**

    ```
    ---配置minio server和kes server之间的加密证书---
    # 1. 创建自签名的根证书颁发机构 (CA)
    openssl genrsa -out rootCA.key 4096
    openssl req -x509 -new -nodes -key rootCA.key -sha256 -days 3650 -out rootCA.crt \
      -subj "/C=US/ST=California/L=Palo Alto/O=MinIO/CN=MinIO Root CA"

    # 2. 生成 KES 服务器的私钥和证书签名请求 (CSR)
    openssl genrsa -out kes-server.key 4096
    openssl req -new -key kes-server.key -out kes-server.csr \
      -subj "/C=US/ST=California/L=Palo Alto/O=MinIO/CN=kes-server"

    # 3. 使用我们的 CA 签署 KES 服务器的证书，并添加 SAN 字段
    openssl x509 -req -in kes-server.csr -CA rootCA.crt -CAkey rootCA.key -CAcreateserial \
      -out kes-server.crt -days 3650 -sha256 \
      -extfile <(printf "subjectAltName=DNS:kes-server,DNS:localhost,IP:127.0.0.1")

    # 4. 生成 MinIO 客户端的私钥和证书签名请求 (CSR)
    # 注意：这里的 CN (Common Name) 就是 MinIO 的默认身份
    openssl genrsa -out minio-client.key 4096
    openssl req -new -key minio-client.key -out minio-client.csr \
      -subj "/C=US/ST=California/L=Palo Alto/O=MinIO/OU=MinIO/CN=minio"

    # 5. 使用我们的 CA 签署 MinIO 客户端的证书
    openssl x509 -req -in minio-client.csr -CA rootCA.crt -CAkey rootCA.key -CAcreateserial \
      -out minio-client.crt -days 3650 -sha256

    # 注意生成minio-client.crt之后，使用下面的命令获取加密密钥的唯一标识，并将结果配置到config.yml的identities中
    openssl x509 -in minio-client.crt -pubkey -noout | openssl pkey -pubin -outform DER | openssl dgst -sha256 -binary | xxd -p -c 256

    ---配置java server和minio server之间的加密证书---

    # 6. 生成 MinIO 服务器的私钥和证书签名请求 (CSR)
    openssl genrsa -out minio-server.key 4096
    openssl req -new -key minio-server.key -out minio-server.csr \
      -subj "/C=US/ST=California/L=Palo Alto/O=MinIO/CN=minio-server"

    # 7. 使用我们的 CA 签署 MinIO 服务器的证书，并添加 SAN 字段
    openssl x509 -req -in minio-server.csr -CA rootCA.crt -CAkey rootCA.key -CAcreateserial \
      -out minio-server.crt -days 3650 -sha256 \
      -extfile <(printf "subjectAltName=DNS:minio-server-secure,DNS:localhost,IP:127.0.0.1")

    # 8. (重要) MinIO 默认在证书目录中寻找名为 private.key 和 public.crt 的文件
    cp minio-server.key private.key
    cp minio-server.crt public.crt

    # 9. Spring Boot 应用默认只信任全球公认的证书颁发机构（比如 Let's Encrypt, DigiCert）。而 MinIO 服务器使用的是自己创建的 rootCA 签发的证书，Java 应用默认不认识也不信任它。配置java程序的信任库。truststore.jks 文件扮演的角色就是 TrustStore（信任库）
    # 注意需更新 application.properties 中的minio.truststore.path和minio.truststore.password

    keytool -importcert -alias minio-ca -file rootCA.crt -keystore truststore.jks -storepass 3.1415926aB -noprompt
    ```

    2.2. **创建 KES 配置文件**

    在 ~/minio-kes 目录下，创建一个名为 config.yaml 的文件。

    `nano ~/minio-kes/config.yaml`

    将以下全新的内容粘贴到 config.yaml 文件中：

    ```
    address: 0.0.0.0:7373

    # Admin Identity: 使用 KES 服务器证书的身份
    admin:
      identity: disabled # 在 mTLS 模式下，我们不再需要 admin identity

    # TLS 配置
    tls:
      key: /kes-config/certs/kes-server.key
      cert: /kes-config/certs/kes-server.crt
      ca: /kes-config/certs/rootCA.crt

    # 策略配置
    policy:
      minio:
        allow:
        - /v1/key/create/*
        - /v1/key/generate/*
        - /v1/key/decrypt/*
        - /v1/key/list/*
        - /v1/status
        - /v1/metrics
        # 身份标识: 现在它匹配 MinIO 客户端证书的 Subject
        identities:
        - 65b57e4a42a2b3951ef1b4358cc284f9f3a3d4969a8a4537aa1c33d6a09f4ccb

    # 密钥存储配置
    keystore:
      fs:
        path: /kes-config/keystore
    ```

    2.3. 启动 KES 服务器容器

    ```
    docker run -d \
    --name kes-server \
    --network minio-net \
    -p 7373:7373 \
    -v ~/minio-kes:/kes-config \
    -e KES_SERVER_USER=kes \
    -e KES_SERVER_PASSWORD=3.1415926aB \
    minio/kes server --config /kes-config/config.yaml
    ```

3. 配置 MinIO Server 连接到 KES

    ```
    docker run \
    -d \
    -p 9000:9000 \
    -p 9001:9001 \
    --name minio-server-secure \
    --network minio-net \
    -v ~/minio/disk1:/disk1 \
    -v ~/minio/disk2:/disk2 \
    -v ~/minio/disk3:/disk3 \
    -v ~/minio/disk4:/disk4 \
    -v ~/minio-kes/certs:/certs \
    -e "MINIO_ROOT_USER=minio" \
    -e "MINIO_ROOT_PASSWORD=3.1415926aB" \
    -e "MINIO_KMS_KES_ENDPOINT=https://kes-server:7373" \
    -e "MINIO_KMS_KES_KEY_FILE=/certs/minio-client.key" \
    -e "MINIO_KMS_KES_CERT_FILE=/certs/minio-client.crt" \
    -e "MINIO_KMS_KES_CAPATH=/certs" \
    -e "MINIO_KMS_KES_KEY_NAME=my-minio-key" \
    minio/minio server /disk{1...4} --console-address ":9001" --certs-dir /certs
    ```

## 配置 ffmpeg

1. `sudo apt update`
2. `sudo apt install ffmpeg`
3. `ffmpeg -version`

目前ubuntu用的源是 "mirrors.aliyun.com"，下载的ffmpeg的版本为 4.4.2-0ubuntu0.22.04.1