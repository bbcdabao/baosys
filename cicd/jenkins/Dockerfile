# ==============================================================================
# BaoSys 定制 Jenkins 单机镜像
# - 内置 Jenkins LTS (JDK 21 运行 Jenkins 自身) + 内置 Git
# - 多阶段拷贝 JDK 25 + Maven 3.9（专用于编译 BaoSys 项目）
# - 多阶段拷贝 Docker CLI + Docker Compose v2 插件（DooD 模式调用宿主机引擎）
# - 构建期自动预装必需插件，并按 USE_CN_MIRRORS 切换国内加速或官方源
# ==============================================================================
ARG MAVEN_JDK_IMAGE=maven:3.9-eclipse-temurin-25
ARG DOCKER_CLI_IMAGE=docker:27-cli
ARG JENKINS_IMAGE=jenkins/jenkins:lts-jdk21

FROM ${MAVEN_JDK_IMAGE} AS maven-jdk25
FROM ${DOCKER_CLI_IMAGE} AS docker-cli
FROM ${JENKINS_IMAGE}

ARG USE_CN_MIRRORS=true

USER root

# 拷贝 JDK 25 与 Maven 3.9（保持 Jenkins 自身使用内置 JDK 21，构建阶段显式切 JDK 25）
COPY --from=maven-jdk25 /opt/java/openjdk /opt/jdk-25
COPY --from=maven-jdk25 /usr/share/maven /opt/maven

# 拷贝 Docker CLI 与 Docker Compose v2 插件
COPY --from=docker-cli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=docker-cli /usr/local/libexec/docker/cli-plugins/docker-compose /usr/local/libexec/docker/cli-plugins/docker-compose

RUN ln -sf /opt/maven/bin/mvn /usr/local/bin/mvn \
    && chmod +x /usr/local/bin/docker /usr/local/libexec/docker/cli-plugins/docker-compose

# 配置 Maven 持久化本地仓库（USE_CN_MIRRORS=true 时使用阿里云镜像，否则直连 Maven Central）
COPY settings.xml /opt/maven/conf/settings.xml
RUN if [ "${USE_CN_MIRRORS}" != "true" ]; then \
      printf '%s\n' \
        '<?xml version="1.0" encoding="UTF-8"?>' \
        '<settings xmlns="http://maven.apache.org/SETTINGS/1.2.0"' \
        '          xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"' \
        '          xsi:schemaLocation="http://maven.apache.org/SETTINGS/1.2.0 https://maven.apache.org/xsd/settings-1.2.0.xsd">' \
        '  <localRepository>/opt/baosys-cicd/cache/m2</localRepository>' \
        '</settings>' > /opt/maven/conf/settings.xml; \
    fi

ENV JAVA_25_HOME=/opt/jdk-25
ENV MAVEN_HOME=/opt/maven
ENV PATH="/opt/maven/bin:${PATH}"
ENV TZ=Asia/Shanghai

# 预装 Jenkins 插件（USE_CN_MIRRORS=true 时使用官方元数据 + 华为云/清华国内镜像下载，失败回退官方源）
COPY plugins.txt /usr/share/jenkins/ref/plugins.txt
RUN if [ "${USE_CN_MIRRORS}" = "true" ]; then \
      JENKINS_UC_DOWNLOAD_URL=https://mirrors.huaweicloud.com/jenkins/plugins \
      jenkins-plugin-cli --clean-download-directory --plugin-file /usr/share/jenkins/ref/plugins.txt \
      || (JENKINS_UC_DOWNLOAD_URL=https://mirrors.tuna.tsinghua.edu.cn/jenkins/plugins \
          jenkins-plugin-cli --clean-download-directory --plugin-file /usr/share/jenkins/ref/plugins.txt) \
      || jenkins-plugin-cli --clean-download-directory --plugin-file /usr/share/jenkins/ref/plugins.txt; \
    else \
      jenkins-plugin-cli --clean-download-directory --plugin-file /usr/share/jenkins/ref/plugins.txt; \
    fi

# 配置只读 Git credential helper（仅响应 get，读取宿主机只读挂载的 ~/.config/git/credentials，不写锁、不擦除凭证）
RUN git config --system credential.helper '!f() { [ "$1" = get ] && git credential-store --file=/var/jenkins_home/.config/git/credentials get; }; f'

# 预先创建挂载父目录并授权给 jenkins
RUN mkdir -p /opt/baosys-cicd /opt/baosys-cicd/cache \
    && chown -R jenkins:jenkins /opt/baosys-cicd

USER jenkins
