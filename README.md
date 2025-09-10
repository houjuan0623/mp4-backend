# mp4预览问题的解决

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
    minio/minio server /disk{1...4} --console-address ":9001"
    ```

## 配置 ffmpeg

1. `sudo apt update`
2. `sudo apt install ffmpeg`
3. `ffmpeg -version`

目前ubuntu用的源是 "mirrors.aliyun.com"，下载的ffmpeg的版本为 4.4.2-0ubuntu0.22.04.1