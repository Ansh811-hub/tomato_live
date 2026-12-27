# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /app

COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY src src
RUN chmod +x mvnw && ./mvnw -B -DskipTests package

# Shared non-root JRE runtime layer reused by both API and worker targets
FROM eclipse-temurin:21-jre-alpine AS base-runtime
WORKDIR /app

# Run as non-root user
RUN addgroup -S tomato && adduser -S tomato -G tomato
USER tomato:tomato

COPY --from=build /app/target/tomato-live-0.0.1-SNAPSHOT.jar /app/app.jar

ENV SPRING_PROFILES_ACTIVE=prod
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0"
ENV JPA_DDL_AUTO=validate
ENV JPA_SHOW_SQL=false

# Dedicated independent worker target (no HTTP port, no Tomcat/SSE/PubSub)
FROM base-runtime AS worker
ENV DISPATCH_WORKER_ENABLED=true
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -cp /app/app.jar -Dloader.main=com.tomato.tomato_live.worker.DispatchWorkerApplication org.springframework.boot.loader.launch.PropertiesLauncher"]

# Default target: HTTP API (backward-compatible with root Dockerfile builds)
FROM base-runtime AS runtime
ENV PORT=8080
ENV DISPATCH_WORKER_ENABLED=false
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=3s --start-period=30s --retries=3 \
  CMD wget -qO- "http://127.0.0.1:${PORT}/actuator/health/readiness" >/dev/null || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
