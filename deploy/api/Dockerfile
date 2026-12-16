# syntax=docker/dockerfile:1
# DataOrbit API image (book 7.4, issue #126): the Spring Boot application with embedded execution and
# DuckDB. Built from the repository root: docker build -f deploy/api/Dockerfile .
# Base images are pinned by digest; update the tag and the digest together.

# Optional seed for the Maven repository: empty by default. CI replaces this stage with its cached
# Maven repository (build context "maven-seed", deploy/compose.maven-seed.yaml), so the image build
# downloads only what that cache lacks instead of every dependency from Maven Central (HTTP 429).
# The resolver's tracking files are removed so that the seeded artifacts count as present whatever
# repository recorded them (otherwise Maven reports them "present, but unavailable" and downloads).
FROM scratch AS maven-seed

FROM maven:3.10.0-eclipse-temurin-27@sha256:a83dca2f65c72ace081f55a63231adbd6d88741caa4fdc68f7d5c9e450d1070c AS build
WORKDIR /build
COPY backend/ backend/
# The resolver retries with backoff when Maven Central answers 429 or 503, as in CI.
RUN --mount=type=cache,target=/root/.m2 \
    --mount=type=bind,from=maven-seed,target=/maven-seed \
    mkdir -p /root/.m2/repository \
    && cp -R --update=none /maven-seed/. /root/.m2/repository/ \
    && find /root/.m2/repository \( -name _remote.repositories -o -name '*.lastUpdated' \) -delete \
    && mvn -B -q -ntp -f backend/pom.xml -DskipTests package \
        -Daether.connector.http.retryHandler.count=6 \
        -Daether.connector.http.retryHandler.interval=5000 \
        -Daether.connector.http.retryHandler.serviceUnavailable=429,503 \
    && cp backend/dataorbit-app/target/dataorbit-app-*.jar /build/dataorbit.jar

FROM eclipse-temurin:25-jre-noble@sha256:3c184a1bcc28711518a1b018ad7440d9f79b52150e37829364e8cb0d9ed13ef0
ARG DATAORBIT_VERSION=dev
LABEL org.opencontainers.image.title="DataOrbit API" \
      org.opencontainers.image.source="https://github.com/rakshitsharma0402/DataOrbit" \
      org.opencontainers.image.licenses="MIT" \
      org.opencontainers.image.version="${DATAORBIT_VERSION}"
# A fixed, unprivileged user; the storage volume is created owned by it.
RUN groupadd --system --gid 10001 dataorbit \
    && useradd --system --uid 10001 --gid dataorbit --home-dir /nonexistent --shell /usr/sbin/nologin dataorbit \
    && mkdir -p /var/lib/dataorbit/storage \
    && chown -R dataorbit:dataorbit /var/lib/dataorbit
COPY --from=build /build/dataorbit.jar /opt/dataorbit/dataorbit.jar
COPY deploy/api/entrypoint.sh deploy/api/healthcheck.sh /opt/dataorbit/
USER 10001:10001
ENV DATAORBIT_STORAGE_ROOT=/var/lib/dataorbit/storage \
    SERVER_ADDRESS=0.0.0.0 \
    SERVER_FORWARD_HEADERS_STRATEGY=native \
    DATAORBIT_WEB_TLS_PROXY=true \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 --enable-native-access=ALL-UNNAMED"
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 CMD ["/opt/dataorbit/healthcheck.sh"]
ENTRYPOINT ["/opt/dataorbit/entrypoint.sh"]
