# M3 多阶段构建：非 root 运行
#
# 构建上下文必须是项目根目录（因为要 COPY backend/）：
#   docker build -f docs/deploy/Dockerfile -t mall-pro:latest .
#   docker run --env-file .env -p 8443:8443 mall-pro:latest
#
# 要点：
#  - 构建阶段用 maven 镜像，运行阶段只用 JRE 镜像，不把 JDK / Maven / 源码带进生产镜像；
#  - 显式创建 UID 10001 的非 root 用户并以它运行，容器逃逸时拿不到 root；
#  - 依赖下载与源码 COPY 分开，利用 Docker 层缓存加速二次构建。

FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY backend/pom.xml pom.xml
RUN mvn -q -DskipTests dependency:go-offline || true
COPY backend/src src
RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre-jammy AS runtime

RUN groupadd -g 10001 mallpro \
    && useradd -r -u 10001 -g mallpro -s /usr/sbin/nologin mallpro \
    && mkdir -p /app \
    && chown -R mallpro:mallpro /app

COPY --from=build --chown=mallpro:mallpro /build/target/*.jar /app/app.jar

USER 10001:10001
WORKDIR /app
EXPOSE 8088 8443

ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -Djava.security.egd=file:/dev/./urandom"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
