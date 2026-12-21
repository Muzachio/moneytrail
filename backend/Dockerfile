# syntax=docker/dockerfile:1
# The backend image (ADR-0008): one image for Fly.io today and any container host later.
# Build from the repository root, because the API interfaces are generated from api/openapi.yaml:
#   docker build -f backend/Dockerfile -t moneytrail-backend .
# Base images are pinned by digest; Renovate keeps the digests current.

FROM eclipse-temurin:25-jdk-noble@sha256:0538ad255ad3893e3598b0b46f0314ae258481d483428c28f0ec3743602ac210 AS build
WORKDIR /workspace
COPY api/ api/
COPY backend/ backend/
WORKDIR /workspace/backend
# Only the jar: the tests already ran in CI before the image is built.
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew bootJar --no-daemon --console=plain
# Split the jar into layers ordered by how often they change (libraries rarely, our code
# often), so an update only rebuilds and uploads the layers that changed.
RUN java -Djarmode=tools -jar build/libs/moneytrail.jar extract --layers --destination /workspace/extracted

FROM eclipse-temurin:25-jre-noble@sha256:4d4dcd22a86e89648ddee73ca484ae307df38d26c33a7475fe0b0458d2da2c0e
# Ubuntu security fixes released after the base image was built: the CI scan fails on fixable
# HIGH and CRITICAL vulnerabilities, and the base image is only rebuilt every few weeks.
# The build cache would reuse this layer for as long as the base image stays the same (#154,
# #161), so CI and the deploy pass today's date: a new value is a cache miss, and the upgrade
# runs again once a day.
ARG UBUNTU_UPDATES_DATE
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y --no-install-recommends \
    && rm -rf /var/lib/apt/lists/*
# A user without a shell or home: if someone breaks into the app, they are not root.
RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin moneytrail
WORKDIR /app
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./
USER 10001
EXPOSE 8080
# The heap gets 75% of the machine's memory; metaspace, threads and the OS need the rest.
# On OutOfMemoryError the process exits, so the platform restarts it instead of leaving a
# half-working JVM running. An environment variable, so a smaller machine can override it
# (backend/fly.toml) without a new image.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
# Arguments after the image name (fly.toml's process groups) go to Spring Boot.
ENTRYPOINT ["java", "-jar", "moneytrail.jar"]
