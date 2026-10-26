FROM eclipse-temurin:21.0.12.1_1-jdk-jammy@sha256:742daacb9316be4b6fc60258f6e4ac2a11882f6c597373c92290a57bfad0d2e0 AS build
# The wrapper checksum is for ZIP; without unzip it falls back to a different archive.
RUN apt-get update && apt-get install -y --no-install-recommends unzip && rm -rf /var/lib/apt/lists/*
WORKDIR /workspace
COPY . .
ARG MODULE
# CI owns full verification; image builds package only the selected module.
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    chmod +x mvnw && \
    ./mvnw --batch-mode --no-transfer-progress -pl "services/${MODULE}" -am -Dmaven.test.skip=true package && \
    cp "services/${MODULE}"/target/*.jar /application.jar

FROM eclipse-temurin:21.0.12.1_1-jre-jammy@sha256:affcab5356e1270ac35d2361ee83135af2f03e8d580eca78a6d5d6fdbf048db0
RUN groupadd --gid 10001 commercecore && useradd --uid 10001 --gid 10001 --no-create-home commercecore
WORKDIR /app
COPY --from=build --chown=10001:10001 /application.jar /app/application.jar
ENV SERVER_PORT=8080 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50" \
    LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs \
    SPRING_MAIN_BANNER_MODE=off \
    MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=health,prometheus \
    MANAGEMENT_ENDPOINT_HEALTH_SHOW_DETAILS=never \
    MANAGEMENT_ENDPOINT_HEALTH_SHOW_COMPONENTS=never
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=5s --start-period=120s --retries=6 \
    CMD curl --fail --silent --show-error --output /dev/null http://127.0.0.1:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/application.jar"]
