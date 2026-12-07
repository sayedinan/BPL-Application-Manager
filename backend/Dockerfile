# syntax=docker/dockerfile:1.7
#
# Multi-stage build — distroless Java 25 runtime (SPEC §11.1).
# Read-only filesystem, non-root user, image of about 480 MB (the first goal was under 150 MB; the Java runtime and libraries are larger).
# Fallback if gcr.io/distroless/java25-debian13:nonroot is unavailable:
#   FROM eclipse-temurin:25-jre
#   RUN useradd -u 65532 -r app
#   USER 65532:65532

# --- build ---
FROM eclipse-temurin:25-jdk@sha256:ce2ef9d2d67a68de5e196d4de9d743327c44a10b57fe02ec39f572c652cacfd3 AS build
WORKDIR /src

# Cache Gradle wrapper + dependencies first for faster subsequent builds.
COPY settings.gradle.kts build.gradle.kts gradle.lockfile ./
COPY gradle ./gradle
COPY gradlew ./gradlew
# The cache mount keeps downloaded dependencies across builds, even when this layer is rebuilt.
RUN --mount=type=cache,target=/root/.gradle chmod +x ./gradlew && ./gradlew --no-daemon dependencies > /dev/null

# Now copy sources and build the bootJar. No `clean`: the build dir starts empty in a fresh layer anyway.
COPY src ./src
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon bootJar

# Writable directories for the SQLite database and its backups. Created here
# (distroless has no shell to mkdir/chown) and copied below owned by uid 65532,
# so a fresh named volume mounted on /data or /backups inherits that ownership.
# The placeholder file makes sure the directory is copied even though it is empty.
RUN mkdir -p /out/data /out/backups && touch /out/data/.keep /out/backups/.keep

# --- runtime ---
FROM gcr.io/distroless/java25-debian13:nonroot@sha256:4618e7a1a1f5177222985347e1ffd503076f6be5837b89c8fd02800bd8551bde
WORKDIR /app

# Spring Boot's layered jar extracts more efficiently than a fat jar.
COPY --from=build /src/build/libs/*.jar /app/app.jar

# Script validation when applications are saved. The image holds only this static binary.
COPY --from=koalaman/shellcheck:v0.11.0@sha256:61862eba1fcf09a484ebcc6feea46f1782532571a34ed51fedf90dd25f925a8d /bin/shellcheck /usr/local/bin/shellcheck

COPY --from=build --chown=65532:65532 /out/data /data
COPY --from=build --chown=65532:65532 /out/backups /backups

# Distroless nonroot uid = 65532.
USER 65532:65532

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
