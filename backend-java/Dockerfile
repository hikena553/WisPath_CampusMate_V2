# syntax=docker/dockerfile:1
# ---- 构建阶段：Maven + JDK 24 工具链 ----
FROM maven:3.9-eclipse-temurin-24 AS build
WORKDIR /build

# 先拷 POM 利用依赖缓存
COPY pom.xml .
COPY campus-common/pom.xml campus-common/
COPY campus-infrastructure/pom.xml campus-infrastructure/
COPY campus-server/pom.xml campus-server/
RUN mvn -B -q -DskipTests dependency:go-offline || true

COPY . .
RUN mvn -B -q -DskipTests package

# ---- 运行阶段：Temurin 24 JRE ----
FROM eclipse-temurin:24-jre
WORKDIR /app
RUN useradd -r -u 10001 appuser || true
COPY --from=build /build/campus-server/target/campus-server-*.jar /app/app.jar
RUN chown -R appuser /app
USER appuser
EXPOSE 8081
ENV JAVA_OPTS="-Xms256m -Xmx768m"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
