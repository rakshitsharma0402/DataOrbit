# Development setup

How to prepare a machine to build and run DataOrbit V1 locally. Build, run and test commands are added to the [README](../README.md) as Milestone 1 delivers them.

## Toolchain

The JDK version is a project decision ([ADR-0006](adr/0006-java-25-baseline.md)). For the other tools, use a current release; the versions below are the ones the project was verified with.

| Tool | Required | Verified version | Check with |
|---|---|---|---|
| JDK | 25 (LTS) | OpenJDK 25.0.5 (Homebrew `openjdk@25`) | `java -version` and `javac -version` |
| Maven | current 3.x | 3.10.0 | `mvn -v` (also shows which JDK Maven uses) |
| Node.js | current LTS | 24.21.0 | `node -v` |
| npm | bundled with Node | 11.19.0 | `npm -v` |
| PostgreSQL | current | 18.6 (Homebrew `postgresql@18`) | `psql --version` and `pg_ctl --version` |
| Git | current | 2.56.0 | `git --version` |

Verified on macOS (Apple silicon) on 2026-11-23. Re-verified from scratch on Linux (Ubuntu 24.04, OpenJDK 25.0.5, Maven 3.9.11, Node 22.23.5, PostgreSQL 16.15) on 2026-12-05; see [the V1 test report](testing/v1-test-report.md#setup-guide-check).

### Selecting the JDK

Maven builds with the JDK that `JAVA_HOME` points to. Make sure `mvn -v` reports Java 25. On macOS with several JDKs installed:

```bash
/usr/libexec/java_home -V
```

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 25)"
```

Put the `export` line in your shell profile (for example `~/.zshrc`) to make it permanent.

## Local PostgreSQL

DataOrbit uses one local database owned by a dedicated, non-superuser login role. The server should accept connections only from this machine (`listen_addresses = localhost`, the Homebrew default).

1. Check that the server is running:

   ```bash
   pg_isready
   ```

   If it is not running and was installed with Homebrew:

   ```bash
   brew services start postgresql@18
   ```

2. Create the role and the database (run once, as your PostgreSQL admin user):

   ```bash
   psql -d postgres -c "CREATE ROLE dataorbit LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION;"
   ```

   ```bash
   psql -d postgres -c "CREATE DATABASE dataorbit OWNER dataorbit ENCODING 'UTF8' TEMPLATE template0;"
   ```

   The automated tests use a separate database, so they never touch your development data:

   ```bash
   psql -d postgres -c "CREATE DATABASE dataorbit_test OWNER dataorbit ENCODING 'UTF8' TEMPLATE template0;"
   ```

3. Set the role's password interactively, so it never appears in shell history or in the repository:

   ```bash
   psql -d postgres -c '\password dataorbit'
   ```

4. Check that you can connect as the new role:

   ```bash
   psql -h 127.0.0.1 -U dataorbit -d dataorbit -c 'select current_user, current_database();'
   ```

### Password authentication

Homebrew's default `pg_hba.conf` uses `trust` for local connections: PostgreSQL then accepts any password, or none, for any role from this machine. That is acceptable only because the server listens on `localhost` alone. To make PostgreSQL check the password, change `trust` to `scram-sha-256` on the `local` and `host` lines of `pg_hba.conf` (Homebrew: `/opt/homebrew/var/postgresql@18/pg_hba.conf`), then restart:

```bash
brew services restart postgresql@18
```

Keep at least one way to connect as your admin user before you change it.

### Credentials for the backend

The backend connects to `jdbc:postgresql://127.0.0.1:5432/dataorbit` as `dataorbit` and reads the password from the `DATAORBIT_DB_PASSWORD` environment variable. Startup fails if it is not set. Set it in your shell, never in a committed file:

```bash
export DATAORBIT_DB_PASSWORD='<your password>'
```

Put that line in your shell profile, or in an untracked `.env` file you `source`; `.env` files are git-ignored. Never commit the password or a real connection string.

### On Linux

The same steps work on Linux. Install JDK 25, a current Maven 3.x, Node.js and PostgreSQL from your distribution or the vendors (distribution Maven packages can be older than the table above; the project was checked with Maven 3.9.11). On Ubuntu 24.04, for example:

```bash
sudo apt-get install openjdk-25-jdk-headless postgresql
```

```bash
sudo service postgresql start
```

Run the `psql -d postgres ...` commands of step 2 and 3 as the `postgres` admin user: `sudo -u postgres psql -d postgres -c "..."`. Ubuntu's `pg_hba.conf` (`/etc/postgresql/<version>/main/pg_hba.conf`) already checks passwords for TCP connections from `127.0.0.1`.

### A server on another port or host

The backend and the tests expect PostgreSQL on `127.0.0.1:5432`. For another port, point both at it:

```bash
export DATAORBIT_TEST_DB_URL=jdbc:postgresql://127.0.0.1:5433/dataorbit_test
```

```bash
java -jar backend/dataorbit-app/target/dataorbit-app-<version>.jar --spring.datasource.url=jdbc:postgresql://127.0.0.1:5433/dataorbit
```

(or set `spring.datasource.url` in `config/application.yml`). The backup scripts read `DATAORBIT_DB_PORT` and `DATAORBIT_DB_HOST`.

## Storage root

The backend keeps uploaded and stored files under one folder, set with `DATAORBIT_STORAGE_ROOT` (the `dataorbit.storage.root` setting). It must be an absolute path to an existing directory that your user can read and write. DataOrbit never creates or removes this folder, so a typo fails startup instead of silently starting an empty store:

```bash
mkdir -p "$HOME/dataorbit-storage"
export DATAORBIT_STORAGE_ROOT="$HOME/dataorbit-storage"
```

Add the export to your shell profile next to the database password. `~` is not expanded inside the setting, so use `$HOME` or the full path. Back up this folder together with the database ([handbook chapter 20](book/chapters/20-operating-the-local-system-responsibly.md)); one without the other cannot be restored consistently.

Tests never use this folder. Tests that don't store files share the system temp directory, and tests that do use their own temporary root.

## V2 sign-in and settings

The v2 web application and `/api/v2` need an account. The first one, a platform administrator who also administers the default workspace, is created when the backend starts with these two settings and the database has no account yet:

```bash
umask 077
printf '%s\n' 'a long password of your choice' > "$HOME/.dataorbit-admin-password"
java -jar backend/dataorbit-app/target/dataorbit-app-2.0.0-SNAPSHOT.jar \
  --dataorbit.setup.admin-username=admin \
  --dataorbit.setup.admin-password-file="$HOME/.dataorbit-admin-password"
```

- The password is read from a file, never from the command line or an environment variable, so it does not show up in the process list or shell history. The file holds one line of 12 to 1024 characters; a final newline is ignored. Delete it once the account exists: later starts ignore both settings because an account exists.
- Give both settings or neither; one alone fails startup. Startup errors name the setting, never the file's path or content.
- Further accounts and workspaces are created in the web application under **Administration**, or through `/api/v2/accounts` and `/api/v2/workspaces`.

Settings with defaults (each validated at startup; a bad value fails startup with the setting's name):

| Setting | Default | Meaning |
|---|---|---|
| `dataorbit.identity.session-idle-timeout` | `30m` | A session ends after this long without a request; an open live-update connection does not count as activity |
| `dataorbit.identity.session-absolute-timeout` | `12h` | A session ends this long after sign-in at the latest (not shorter than the idle timeout) |
| `dataorbit.identity.login-window` | `15m` | The window in which failed sign-ins are counted |
| `dataorbit.identity.login-max-failures-per-username` | `5` | Failed sign-ins per username in the window before `429 LOGIN_RATE_LIMITED` with `Retry-After` |
| `dataorbit.identity.login-max-failures-per-client` | `20` | The same per client address |
| `dataorbit.identity.password-hash-iterations` | `600000` | PBKDF2-HMAC-SHA256 iterations for new password hashes (at least 100,000) |
| `dataorbit.outbox.poll-interval` | `250ms` | Longest wait before a committed event reaches listeners and live updates when the wake-up after its commit is missed |
| `dataorbit.outbox.retention` | `7d` | How long delivered events stay in `platform_outbox` for diagnosis |
| `dataorbit.catalog.deletion-retention` | `7d` | How long a deleted asset version keeps its content before the purge task removes it (1 hour to 365 days). The purge runs on the maintenance thread every `dataorbit.execution.maintenance.interval` |
| `dataorbit.processing.work-directory` | `<storage root>/work/processing` | Absolute directory for DuckDB's scratch files (a spooled Parquet input, pipeline run tables and spill files), deleted after each use |
| `dataorbit.processing.duckdb-memory-limit` | `256MB` | DuckDB's memory limit, outside the Java heap |
| `dataorbit.processing.duckdb-threads` | `2` | DuckDB worker threads (1 to 64) |
| `dataorbit.schedules.interval` | `15s` | How often due pipeline schedules are fired; schedules fire only when `dataorbit.jobs.enabled` is true |
| `dataorbit.web.tls-proxy` | `false` | `true` only behind the TLS reverse proxy of the Docker Compose package (ADR-0013, `deploy/README.md`): `server.address` may then be any literal IP, `dataorbit.web.allowed-origin` must be the deployment's public `https` origin, and `server.forward-headers-strategy` must be `native` so that requests forwarded over TLS count as secure. Run directly, the backend stays on a loopback address |

Health and metrics: `GET /actuator/health` (and `/liveness`, `/readiness`) answers `UP` or `DOWN` without signing in; `/actuator/metrics` needs a platform administrator's session. The OpenAPI document of `/api/v2` is at `/api/v2/openapi.json`.

The session cookie is `Secure` only when the request arrives over TLS, so on `http://127.0.0.1` it works without a certificate. Open the v2 application through the Vite server (`http://127.0.0.1:5173`), which forwards `/api/v2` to the backend; the backend's port `8080` serves the API, not the web pages.

## Local settings file (optional)

Instead of exporting variables in your shell profile, you can keep your personal settings in a file. Spring Boot reads `config/application.yml` from the folder the backend is started in, so starting it from the repository root (as the README does) picks up `DataOrbit/config/application.yml`. The file is git-ignored and must never be committed:

```yaml
spring:
  datasource:
    password: <the dataorbit role password>
dataorbit:
  storage:
    root: /absolute/path/to/your/storage
```

Which value wins: a command-line argument, then an environment variable (such as `DATAORBIT_STORAGE_ROOT`), then this file, then the committed defaults in `backend/dataorbit-app/src/main/resources/application.yml`. Tests never read this file: Maven runs them from `backend/dataorbit-app`.

One backend at a time owns a database: it holds the advisory lock `0x446174614F726231` ("DataOrb1") for as long as it runs ([ADR-0002](adr/0002-exclusive-runtime-ownership-via-advisory-lock.md)). To see which session holds it:

```bash
psql -h 127.0.0.1 -U dataorbit -d dataorbit -c "select pid from pg_locks where locktype = 'advisory' and classid::bigint = 1147237473 and objid::bigint = 1332896305;"
```

The lock is per database, so a backend on `dataorbit` and the tests on `dataorbit_test` never block each other.

The tests use `dataorbit_test` and read the same variable. If it is not set, they fall back to a placeholder that works only while PostgreSQL uses `trust`. Set `DATAORBIT_TEST_DB_URL` to point the tests at a different server.
