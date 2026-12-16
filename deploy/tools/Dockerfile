# syntax=docker/dockerfile:1
# DataOrbit tools image (book 7.9, issue #126): the backup, restore and verification scripts of scripts/
# with the PostgreSQL 18 client, run on demand by the Compose "tools" service. Built from the
# repository root: docker build -f deploy/tools/Dockerfile .
# The base image is pinned by digest; update the tag and the digest together.
FROM postgres:18-trixie@sha256:768da55bc59463b98ff61568830df30af8bd092a37cd58b96de65ce3ceb8b2a1
ARG DATAORBIT_VERSION=dev
ARG DATAORBIT_GIT_COMMIT=unknown
LABEL org.opencontainers.image.title="DataOrbit tools" \
      org.opencontainers.image.source="https://github.com/rakshitsharma0402/DataOrbit" \
      org.opencontainers.image.licenses="MIT" \
      org.opencontainers.image.version="${DATAORBIT_VERSION}"
# The same unprivileged user as the API image, so restored files belong to it. The storage directory
# exists in the image so that a new storage volume first mounted here is created owned by that user.
RUN groupadd --system --gid 10001 dataorbit \
    && useradd --system --uid 10001 --gid dataorbit --home-dir /nonexistent --shell /usr/sbin/nologin dataorbit \
    && mkdir -p /var/lib/dataorbit/storage /backups \
    && chown dataorbit:dataorbit /var/lib/dataorbit/storage /backups
COPY scripts/ /opt/dataorbit/scripts/
COPY backend/pom.xml /opt/dataorbit/backend/pom.xml
COPY deploy/tools/compose-tool.sh /opt/dataorbit/compose-tool.sh
USER 10001:10001
ENV DATAORBIT_DB_HOST=db DATAORBIT_STORAGE_ROOT=/var/lib/dataorbit/storage DATAORBIT_COMPOSE_TOOLS=1 \
    DATAORBIT_GIT_COMMIT=${DATAORBIT_GIT_COMMIT}
ENTRYPOINT ["/opt/dataorbit/compose-tool.sh"]
