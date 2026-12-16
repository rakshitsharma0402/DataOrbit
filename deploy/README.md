# DataOrbit with Docker Compose

The Docker Compose package runs DataOrbit v2 on one host (book 7.1 to 7.4, ADR-0013). It has four containers on one internal network:

| Service | Image | Role |
|---|---|---|
| `web` | `dataorbit-web` (Caddy 2.11) | Terminates TLS, serves the web application, forwards `/api/v2` (with the live-update WebSocket) and `/actuator` to `api`. HTTP only redirects to HTTPS |
| `api` | `dataorbit-api` (Java 25) | The DataOrbit backend with embedded job execution and DuckDB |
| `db` | `postgres:18-alpine` | PostgreSQL with a persistent volume |
| `tools` | `dataorbit-tools` (PostgreSQL 18 client) | Backup, restore and verification, started only on demand |

Only `web` publishes ports. `api` and `db` are reachable only on the internal network. The backend refuses a non-loopback bind address unless `dataorbit.web.tls-proxy` is `true`, which the API image sets. Every container runs as an unprivileged user: `api` and `tools` as uid 10001, `web` as uid 10002, `db` as `postgres`. The root file systems of `api` and `web` are read-only. Base images are pinned by digest in the Dockerfiles and in `compose.yaml`.

The state lives in four named volumes: `db_data` (PostgreSQL), `storage` (the storage root: asset versions, uploads, quarantine, job artifacts), and `caddy_data` and `caddy_config` (certificates). DuckDB keeps no files between runs.

## Requirements

- Docker Engine with Compose v2.
- A host name or IP address that clients use to reach the host.
- Free ports for HTTPS and HTTP, 443 and 80 by default.
- Memory: the API uses up to half of the container's memory for its heap, plus DuckDB's limit (`DATAORBIT_DUCKDB_MEMORY_LIMIT`, default 512 MB). 2 GB for the host is a practical minimum.

## First start

All commands run from the repository root.

1. **Settings.** Copy `deploy/.env.example` to `deploy/.env` and edit it. `DATAORBIT_HOSTNAME` is the name or address clients use. `DATAORBIT_PUBLIC_ORIGIN` is the HTTPS origin browsers see, with the port when it is not 443. The backend accepts browser requests only from that origin. `deploy/.env` is never committed.

2. **Secrets.** Create two files in `deploy/secrets/`. That directory is ignored by git. Keep the directory closed to other users and the files readable inside the containers:

   ```bash
   chmod 700 deploy/secrets
   openssl rand -hex 24 > deploy/secrets/db_password
   printf '%s' 'a long password for the first administrator' > deploy/secrets/admin_password
   chmod 644 deploy/secrets/db_password deploy/secrets/admin_password
   ```

   `db_password` is the password of the PostgreSQL role `dataorbit`. PostgreSQL sets it when it first creates the database volume, and the API reads it from the secret. `admin_password` is used once, when the first platform administrator (`DATAORBIT_ADMIN_USERNAME`, default `admin`) is created. Change that password after the first sign-in. No secret is ever part of an image or of `deploy/.env`.

3. **Images.** For a release, set `DATAORBIT_VERSION` (for example `2.0.0`), and Compose pulls `ghcr.io/rakshitsharma0402/dataorbit-{api,web,tools}` from GitHub Packages. To build the images from this checkout instead, set `DATAORBIT_VERSION=dev` and run:

   ```bash
   docker compose -f deploy/compose.yaml --env-file deploy/.env --profile tools build
   ```

4. **Start.**

   ```bash
   docker compose -f deploy/compose.yaml --env-file deploy/.env up -d --wait
   ```

   `db` starts first, then `api` once PostgreSQL is healthy, then `web` once the API reports ready. The API applies its database migrations at its first start.

5. **Check.** `deploy/smoke-test.sh deploy/.env` runs the deployment checks against the running stack:
   - Plain HTTP answers `308` to the public origin.
   - TLS works and HSTS is sent.
   - Only `web` publishes ports.
   - No container runs as root.
   - The session cookie is `Secure` and `HttpOnly`.
   - Another origin is refused.
   - `/api/v1` answers `410`.

   CI runs the same checks on every pull request (job `deployment`).

## Certificates

- **`DATAORBIT_TLS=internal`** (default): Caddy issues the certificate from its own local certificate authority, kept in the `caddy_data` volume. This suits a private network. Each client must trust the authority's root certificate once. Copy it out with:

  ```bash
  docker compose -f deploy/compose.yaml --env-file deploy/.env cp web:/data/caddy/pki/authorities/local/root.crt dataorbit-root.crt
  ```

  Then add `dataorbit-root.crt` to the operating system's or the browser's trusted authorities.

- **A supplied certificate:** put the PEM certificate chain and private key in `deploy/secrets/tls_certificate.pem` and `deploy/secrets/tls_private_key.pem` (mode 644, inside the closed directory). Then set `COMPOSE_FILE=compose.yaml:compose.tls-files.yaml` in `deploy/.env`. The certificate must name `DATAORBIT_HOSTNAME`. To replace it, replace the files and run `docker compose ... restart web`.

## Day-to-day operation

- Logs: `docker compose -f deploy/compose.yaml --env-file deploy/.env logs -f api`. Set `DATAORBIT_LOG_FORMAT=ecs` for JSON lines with the correlation ID as a field.
- Health: `docker compose ... ps` shows each container's health. `https://<host>/actuator/health` answers `UP` or `DOWN`.
- Stop and start: `docker compose ... stop` and `docker compose ... up -d`. The API shuts down gracefully within 60 seconds: running jobs stop at their next safe point and are reconciled at the next start.
- Settings of the backend that the package does not set can be added under `api.environment` in a Compose override file. Use Spring Boot's environment variable names, for example `DATAORBIT_JOBS_CONCURRENCY=4`. `docs/setup.md` lists the settings.

## Backup and restore

A backup needs the API stopped, because the scripts take the backend's runtime ownership lock (ADR-0002). The `tools` service runs the scripts of `scripts/` with the PostgreSQL client, the `storage` volume and the host directory `DATAORBIT_BACKUP_DIR` (default `deploy/backups/`, ignored by git) mounted as `/backups`. That directory must be writable by uid 10001:

```bash
sudo chown 10001:10001 deploy/backups
```

**Take a backup:**

```bash
docker compose -f deploy/compose.yaml --env-file deploy/.env stop api
docker compose -f deploy/compose.yaml --env-file deploy/.env --profile tools run --rm tools backup.sh /backups
docker compose -f deploy/compose.yaml --env-file deploy/.env up -d --wait
```

The set (`database.dump`, `storage.tar`, `manifest.txt`, `SHA256SUMS`) is written to `deploy/backups/dataorbit-backup-<UTC time>/`. Copy it off the host. Retention is up to the operator. A set is only known to be good once it has been restored and verified.

**Restore** goes only into a new deployment, with empty volumes, never over existing data:

1. On the new host, or under another Compose project name (`-p`), prepare `deploy/.env`, the same secrets and the backup set under `deploy/backups/`.
2. Start only PostgreSQL, then restore into its empty `dataorbit` database and the empty `storage` volume:

   ```bash
   docker compose -f deploy/compose.yaml --env-file deploy/.env up -d --wait db
   docker compose -f deploy/compose.yaml --env-file deploy/.env --profile tools run --rm tools \
       restore.sh /backups/dataorbit-backup-<UTC time> dataorbit /var/lib/dataorbit/storage
   ```

   `restore.sh` checks the set's checksums, refuses a database that has tables or a storage root that is not empty, and finishes with `verify-restore.sh`: every stored object must exist with its recorded size and SHA-256.
3. Start the rest: `docker compose ... up -d --wait`.

`verify-restore.sh dataorbit /var/lib/dataorbit/storage` checks a stopped installation at any time, read-only.

**Rehearsal:** `deploy/rehearse-backup.sh deploy/.env` runs the whole cycle against a running stack. It seeds a registered version, a quarantined upload and an export. Then it takes a backup, restores it into a new deployment (project `dataorbit-rehearsal`) and reads the version back through that deployment's proxy. Finally it removes the rehearsal deployment. CI runs it on every pull request.

## Upgrading

1. Take a backup (above).
2. Set the new `DATAORBIT_VERSION` in `deploy/.env` (or rebuild with `dev`), then run:

   ```bash
   docker compose -f deploy/compose.yaml --env-file deploy/.env pull
   docker compose -f deploy/compose.yaml --env-file deploy/.env up -d --wait
   ```

   The API applies new migrations in one transaction at its start. A failed migration leaves the database as it was, and the API does not start.

**Rollback:** set the previous `DATAORBIT_VERSION` again. If the new version has already migrated the database, an older version cannot run on it. Restore the backup taken in step 1 into a new deployment instead.

## Upgrading from V1

A V1 installation moves into the package through its backup set (specification 07):

1. On the V1 host, stop the V1 backend and take a backup with V1's `scripts/backup.sh`.
2. On the Compose host, restore that set into a new deployment as above (steps 1 and 2 of "Restore"). `verify-restore.sh` checks the V1 datasets' retained objects.
3. For the first start only, add the V1 upgrade override and name the set. In `deploy/.env`:

   ```bash
   COMPOSE_FILE=compose.yaml:compose.v1-upgrade.yaml
   DATAORBIT_V1_BACKUP_SET=./backups/dataorbit-backup-<UTC time>
   ```

   Then `docker compose ... up -d --wait`. Before any migration, the API compares the set with the restored database and storage. It then migrates the V1 data in one transaction, checks every migrated object before it serves requests, and queues the schema detection for migrated versions.
4. Remove the override from `COMPOSE_FILE` again. To repeat the migration checks read-only, use `docker compose ... --profile tools run --rm tools verify-migration.sh dataorbit /var/lib/dataorbit/storage`.
