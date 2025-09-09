# mp4预览问题的解决

## 项目环境

- java: 21
- springboot: 3.5.5
- geadle: 8.14.3
- minio: 
    > server install(ubuntu):
    >
    > - wget https://dl.min.io/aistor/minio/release/linux-amd64/minio_20250829212749.0.0_amd64.deb
    > - sudo dpkg -i minio_20250829212749.0.0_amd64.deb
    > - minio --version
    >
    > client install(ubuntu):
    > 
    > - wget https://dl.min.io/aistor/mc/release/linux-amd64/mcli_20250829213041.0.0_amd64.deb
    > - sudo dpkg -i mcli_20250829213041.0.0_amd64.deb
    > - mcli --version
    >
    > kms install(ubuntu):
    > - wget https://dl.min.io/aistor/minkms/release/linux-amd64/minkms
    > - chmod +x minkms
    > - ./minkms --version

### build.gradle
---
添加依赖：`implementation 'io.minio:minio:8.4.3'` 


