FROM eclipse-temurin:21-jdk-jammy AS build

WORKDIR /workspace
COPY --chmod=755 gradlew ./
# Use the build image's JDK 21 instead of the workstation Gradle daemon toolchain.
COPY gradle/wrapper/ gradle/wrapper/
COPY gradle/libs.versions.toml gradle/
COPY settings.gradle.kts build.gradle.kts gradle.properties ./
COPY buildSrc/build.gradle.kts buildSrc/
COPY buildSrc/src/ buildSrc/src/
COPY core/build.gradle.kts core/
COPY core/src/ core/src/
COPY server/build.gradle.kts server/
COPY server/src/ server/src/

RUN --mount=type=cache,target=/root/.gradle,sharing=locked \
    ./gradlew --no-daemon -PserverOnly :server:installDist

FROM eclipse-temurin:21-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ffmpeg \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 --create-home app

WORKDIR /app
COPY --from=build /workspace/server/build/install/server/ ./
# Gradle can copy downloaded libraries with owner-only permissions.
RUN chmod a+r /app/lib/*.jar

USER app

EXPOSE 8000

ENV HOST=0.0.0.0 \
    PORT=8000

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
    CMD curl -fsS "http://127.0.0.1:${PORT}/health" || exit 1

ENTRYPOINT ["/app/bin/server"]
