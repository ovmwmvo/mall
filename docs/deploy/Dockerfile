# syntax=docker/dockerfile:1.7
# =====================================================================
# 上线前 #3 · 四服务容器化（单文件、多目标）
#
# 旧版本这个文件还是"单模块时代"的产物（COPY backend/src），
# 第 9 期 api/server 分包 + 第 10/12 期拆进程之后它已经跑不通了：
# backend 下没有 src/，只有 5 个模块。这里按现在的结构重写。
#
# ---------------------------------------------------------------------
# 为什么一个文件四个 target，而不是每个模块一个 Dockerfile？
#   5 个模块共用同一份父 pom、同一个 mall-api、同一棵依赖树。
#   拆成 4 个 Dockerfile 就是把「mvn 下载全量依赖」重复 4 遍，
#   每遍 2~5 分钟，且 4 份文件里的构建逻辑迟早会不一致。
#   这里只写一份 build 阶段，四个运行镜像各用 --target 取自己的 jar：
#
#     docker build -f docs/deploy/Dockerfile --target gateway       -t mall-pro-learn/gateway:0.0.1       .
#     docker build -f docs/deploy/Dockerfile --target server        -t mall-pro-learn/server:0.0.1        .
#     docker build -f docs/deploy/Dockerfile --target system-server -t mall-pro-learn/system-server:0.0.1 .
#     docker build -f docs/deploy/Dockerfile --target job-server    -t mall-pro-learn/job-server:0.0.1    .
#
#   第 2/3/4 次构建会命中 build 阶段的缓存，实际只多做一次 COPY + tag，几秒钟。
#   一条条 build 太麻烦就用 compose：docs/deploy/docker-compose.yml。
#
# 前置条件：
#   · 构建上下文必须是**仓库根目录**（要 COPY 整个 backend/），不是 backend/ 也不是 docs/；
#   · 需要 BuildKit（Docker 23+ 默认开）。老版本命令前加 DOCKER_BUILDKIT=1；
#   · mall-api 是纯 jar 库，没有 main、没有镜像，所以只有四个 target。
# =====================================================================

ARG MAVEN_IMAGE=maven:3.9.9-eclipse-temurin-21
ARG JRE_IMAGE=eclipse-temurin:21-jre-jammy


# ---------------------------------------------------------------------
# 阶段 1：构建（四个镜像共用）
# ---------------------------------------------------------------------
FROM ${MAVEN_IMAGE} AS build
WORKDIR /build

# ---- 1.1 只拷 pom，先把依赖拉下来 ----
# Docker 的层缓存只看"输入有没有变"。源码天天改、pom 很少改，
# 所以把依赖下载和源码拷贝拆成两层：改代码不会触发重新下载依赖。
#
# 注意路径：根 pom 里的 <module>mall-api</module> 是相对路径，
# 所以子 pom 必须展开到 /build/mall-api/pom.xml，不能一股脑堆到根目录。
COPY backend/pom.xml                        ./pom.xml
COPY backend/mall-api/pom.xml               ./mall-api/pom.xml
COPY backend/mall-server/pom.xml            ./mall-server/pom.xml
COPY backend/mall-system-server/pom.xml     ./mall-system-server/pom.xml
COPY backend/mall-job-server/pom.xml        ./mall-job-server/pom.xml
COPY backend/mall-gateway/pom.xml           ./mall-gateway/pom.xml

# --mount=type=cache：把 ~/.m2 挂在构建缓存里，跨镜像、跨次构建复用，
# 不用每次从中央仓库重下几个 G。
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -DskipTests dependency:go-offline

# ---- 1.2 拷源码并打包 ----
# .dockerignore 已经把 **/target、node_modules、证书挡在外面了。
COPY backend/ ./
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -DskipTests package


# ---------------------------------------------------------------------
# 阶段 2：运行基线（非 root）
# ---------------------------------------------------------------------
FROM ${JRE_IMAGE} AS base

# UID 10001 是固定值，不图好看：
#   · 容器逃逸时拿不到 root；
#   · k8s 的 runAsNonRoot / PodSecurity 需要"已知的非 0 UID"才能校验；
#   · 挂载进来的证书用 chown 10001 授权，UID 固定才不会在不同机器上错位。
#
# /home/mallpro 必须自己建：useradd -r 不会创建家目录，而 Nacos 客户端会把配置快照
# 写到 ${user.home}/nacos/config/... 。目录不存在会一直刷
#   "save snapshot error: /home/mallpro/nacos/config/..."
# 这行 ERROR，而且 Nacos 挂掉时没有快照可降级（optional: 退化成"什么配置都没读到"）。
RUN groupadd -g 10001 mallpro \
 && useradd -r -u 10001 -g mallpro -s /usr/sbin/nologin mallpro \
 && mkdir -p /app/certs /home/mallpro/nacos \
 && chown -R mallpro:mallpro /app /home/mallpro

WORKDIR /app

# MaxRAMPercentage 按容器内存算堆——容器里 "free" 看到的永远是宿主机内存，
# 写死 -Xmx2g 在 4G 机器上会被 OOMKill，在 64G 机器上又浪费。
# ExitOnOutOfMemoryError：堆爆了立刻退出让编排重启，硬撑着只会吐一堆半截响应。
ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

USER 10001:10001
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]


# ---------------------------------------------------------------------
# 目标 1：mall-gateway —— 对外唯一入口，TLS 在这里终止
# ---------------------------------------------------------------------
FROM base AS gateway
COPY --from=build --chown=10001:10001 /build/mall-gateway/target/*.jar /app/app.jar
# 8443 = 激活 ssl profile 后的 HTTPS 入口（生产唯一对外端口）
# 48080 = 不激活 profile 时的明文入口（仅本地联调）
# 两个端口互斥，见 application-ssl.yml 顶部的说明
EXPOSE 8443 48080


# ---------------------------------------------------------------------
# 目标 2：mall-server —— 业务主进程（8089）
# ---------------------------------------------------------------------
FROM base AS server
COPY --from=build --chown=10001:10001 /build/mall-server/target/*.jar /app/app.jar
# 只在容器网络内可达，不对宿主机发布端口；外部一律走网关
EXPOSE 8089


# ---------------------------------------------------------------------
# 目标 3：mall-system-server —— system 域进程（8090，双数据源）
# ---------------------------------------------------------------------
FROM base AS system-server
COPY --from=build --chown=10001:10001 /build/mall-system-server/target/*.jar /app/app.jar
EXPOSE 8090


# ---------------------------------------------------------------------
# 目标 4：mall-job-server —— 后台任务进程（8091，不承载在线请求）
# ---------------------------------------------------------------------
# 跑批不吃在线流量，堆给小一点，把内存让给 server。
# 覆盖 JAVA_OPTS 即可，jar / 代码不用改任何东西。
FROM base AS job-server
ENV JAVA_OPTS="-XX:MaxRAMPercentage=45 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"
COPY --from=build --chown=10001:10001 /build/mall-job-server/target/*.jar /app/app.jar
# 只暴露 /job/health 与 actuator，生产可以不发布到宿主机
EXPOSE 8091
