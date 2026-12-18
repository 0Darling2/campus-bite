# 校园食刻 · 通用服务镜像（D5）
# 用法：先在仓库根执行 .\mvnw.cmd -DskipTests package（或 ./mvnw -DskipTests package）生成各模块可执行 jar，
# 再由 infra/docker-compose.yml 的 app profile 以 build.args.JAR_FILE 指定要打包的 jar。
# 注意：本文件在 JDK 8 运行时镜像中启动 Spring Boot fat jar；服务端口绑定地址由 compose 的
# SERVER_ADDRESS=0.0.0.0 覆盖各服务默认的 127.0.0.1，防止容器内只监听回环导致其它容器无法访问。
# 默认使用 JDK 8 运行时；离线/内网环境可通过 build-arg BASE_IMAGE 指向本地已有的 JRE 镜像
ARG BASE_IMAGE=eclipse-temurin:8-jre
FROM ${BASE_IMAGE}
ARG JAR_FILE
WORKDIR /app
COPY ${JAR_FILE} /app/app.jar
ENV JAVA_OPTS="-Xms96m -Xmx256m -XX:MaxMetaspaceSize=128m"
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
