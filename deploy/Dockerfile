FROM eclipse-temurin:21-jdk-alpine AS builder

WORKDIR /workspace

COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle ./gradle
COPY shared/build.gradle.kts ./shared/build.gradle.kts
COPY server/build.gradle.kts ./server/build.gradle.kts

RUN sed -i 's/\r$//' gradlew && chmod +x gradlew && mkdir -p client-core app-manager app-executor app-cli

COPY shared/src ./shared/src
COPY server/src ./server/src

RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew :server:installDist --no-daemon

FROM eclipse-temurin:21-jre-alpine AS runtime

RUN addgroup -S teamlink && adduser -S -G teamlink teamlink

WORKDIR /app

COPY --from=builder /workspace/server/build/install/server /app

RUN mkdir -p /app/uploads && chown -R teamlink:teamlink /app

USER teamlink

ENV SERVER_PORT=8080 \
    FILES_STORAGE_DIR=/app/uploads

EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=3s --start-period=20s --retries=5 \
    CMD wget -qO- "http://127.0.0.1:${SERVER_PORT}/api/v1/health" >/dev/null || exit 1

ENTRYPOINT ["/app/bin/server"]
