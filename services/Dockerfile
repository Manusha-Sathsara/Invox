# Multi-stage hardened Java 21 Dockerfile for all 6 Invox Spring Boot microservices.
# Build from the ./services directory:
#   docker build --build-arg SERVICE_NAME=tenant-service --build-arg SERVER_PORT=8081 -f services/Dockerfile services

FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
ARG SERVICE_NAME
WORKDIR /workspace

# Fail fast if SERVICE_NAME build arg was omitted
RUN test -n "$SERVICE_NAME" || (echo "ERROR: SERVICE_NAME build arg is required" >&2 && exit 1)

# Copy parent and all 7 module POMs first for shared dependency layer caching
COPY pom.xml ./pom.xml
COPY invox-common-security/pom.xml ./invox-common-security/pom.xml
COPY tenant-service/pom.xml ./tenant-service/pom.xml
COPY customer-service/pom.xml ./customer-service/pom.xml
COPY product-service/pom.xml ./product-service/pom.xml
COPY invoice-service/pom.xml ./invoice-service/pom.xml
COPY payment-service/pom.xml ./payment-service/pom.xml
COPY notification-pdf-service/pom.xml ./notification-pdf-service/pom.xml

# Pre-resolve dependencies for the shared starter and target service
RUN mvn -B -pl "invox-common-security,${SERVICE_NAME}" -am dependency:go-offline

# Copy shared starter and target service sources only
COPY invox-common-security/src ./invox-common-security/src
COPY ${SERVICE_NAME}/src ./${SERVICE_NAME}/src

# Package executable Spring Boot fat JAR (tests run in CI via mvn verify)
RUN mvn -B -pl "${SERVICE_NAME}" -am -DskipTests package && \
    mkdir -p /build && \
    JAR_FILE=$(find "${SERVICE_NAME}/target" -maxdepth 1 -type f -name "*.jar" ! -name "*.original" | head -n 1) && \
    test -n "$JAR_FILE" && \
    cp "$JAR_FILE" /build/app.jar

# ---------------------------------------------------------------------------
# Runtime stage: minimal Alpine JRE, numeric non-root UID, read-only rootfs ready
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine AS runtime
ARG SERVER_PORT=8081

RUN addgroup -S -g 10001 invox && \
    adduser -S -u 10001 -G invox -h /app -s /sbin/nologin invox

WORKDIR /app
COPY --from=builder --chown=10001:10001 /build/app.jar /app/app.jar

# Explicitly enable liveness/readiness probe endpoints outside Kubernetes (Docker Compose / ACA)
ENV SERVER_PORT=${SERVER_PORT} \
    MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true \
    JAVA_OPTS="-XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

EXPOSE ${SERVER_PORT}
USER 10001:10001

HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=3 \
  CMD wget -q --spider "http://127.0.0.1:${SERVER_PORT}/actuator/health/readiness" || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Djava.io.tmpdir=/tmp -jar /app/app.jar"]
