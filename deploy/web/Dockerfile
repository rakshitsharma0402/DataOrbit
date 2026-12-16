# syntax=docker/dockerfile:1
# DataOrbit web image (book 7.2 to 7.4, ADR-0013, issue #126): Caddy terminates TLS, serves the built web
# application and forwards /api/v2 (with the live-update WebSocket) and /actuator to the API container.
# Built from the repository root: docker build -f deploy/web/Dockerfile .
# Base images are pinned by digest; update the tag and the digest together.

FROM node:24-alpine@sha256:427a23a8622a9e535f4b665861ed9a07ee18b11955de2ba73e461681beaafb44 AS build
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY frontend/ ./
COPY docs/api/ /build/docs/api/
RUN npm run build

FROM caddy:2-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0
ARG DATAORBIT_VERSION=dev
LABEL org.opencontainers.image.title="DataOrbit web" \
      org.opencontainers.image.source="https://github.com/rakshitsharma0402/DataOrbit" \
      org.opencontainers.image.licenses="MIT" \
      org.opencontainers.image.version="${DATAORBIT_VERSION}"
# Caddy keeps its certificates (and its local CA, for DATAORBIT_TLS=internal) under /data; it runs as an
# unprivileged user and listens on 8080 and 8443, which Compose publishes as the host's HTTP and HTTPS.
RUN addgroup -S -g 10002 caddy-web && adduser -S -D -H -u 10002 -G caddy-web caddy-web \
    && mkdir -p /data /config && chown -R caddy-web:caddy-web /data /config
COPY deploy/web/Caddyfile deploy/web/tls-internal.caddy deploy/web/tls-files.caddy /etc/caddy/
COPY --from=build /build/frontend/dist/ /srv/
USER 10002:10002
ENV XDG_DATA_HOME=/data XDG_CONFIG_HOME=/config DATAORBIT_TLS=internal
EXPOSE 8080 8443
HEALTHCHECK --interval=15s --timeout=5s --start-period=20s --retries=5 \
    CMD wget -q -O /dev/null http://127.0.0.1:8081/healthz || exit 1
