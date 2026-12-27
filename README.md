# Watchtower

A web app for starting, stopping and monitoring applications that run on other
servers. It connects to them over SSH, checks their health, shows their logs,
keeps an audit log, and can send email and SMS alerts. Access depends on the
user's role: Sys.Admin, Admin or User.

Parts: a Java / Spring Boot backend (`backend/`), a React / TypeScript frontend
(`frontend/`), a single SQLite database file, and Caddy in front in production.

**New to the project?** Run it locally with the steps below, then read
`docs/LEARNING-GUIDE.md`.

## What you need

| Tool | Version | Notes |
|---|---|---|
| JDK | 17 or newer to start Gradle | The code compiles with Java 25. If you do not have it, Gradle downloads it on the first run (internet needed) |
| Node.js and npm | Node 22 (used by Docker and CI) | Node 24 also worked in local checks on Windows |
| Git | any recent | |
| Docker | only to build or deploy the containers | |

You do not install a database. SQLite creates its file on the first start, but
**not the folder it goes in**.

## Run it on your computer

The database folder `backend/data` is created for you when you start the backend with
`./gradlew bootRun`. (If you start the backend another way and see
`path to './data/watchtower.db': ... does not exist`, run `mkdir backend/data` first.)

**Quick start:** run `run.bat` (Windows) or `bash run.sh` (Linux, macOS, Git Bash).
It asks for `SSH_CIPHER_KEY` (explained below), uses the first free backend port
from 8080 to 8089, starts both parts and opens the browser. Then go to
"First sign-in".

If `watchtower-live.db` (a copy of the live database, ignored by Git) is in the project
folder, the scripts use it instead of `backend/data/watchtower.db`. Sign in with a live
account. The app then works with the **real servers** in it, so never share it publicly.

To start the parts yourself, you need two terminals, both starting in the project folder.

### 1. Backend

The backend needs `SSH_CIPHER_KEY`, a secret of **at least 32 characters**.
Despite its name, it encrypts **both the SSH passwords and the health API
keys** stored in the database. For local work, make one up and **keep using the
same one**: with a different key, neither can be decrypted.

Windows PowerShell:

```powershell
cd backend
$env:SSH_CIPHER_KEY = 'local-dev-only-key-change-me-0123456789'
.\gradlew.bat bootRun
```

Linux or macOS:

```bash
cd backend
SSH_CIPHER_KEY='local-dev-only-key-change-me-0123456789' ./gradlew bootRun
```

It is ready when the log shows `Started WatchtowerApplication`. It listens on
port 8080. The command keeps running; stop it with `Ctrl+C`.

### 2. Frontend

```
cd frontend
npm ci
npm run dev
```

Open <http://localhost:5173>. The development server forwards `/api` and `/ws`
to the backend on port 8080.

### 3. First sign-in

On the first start with an empty database, the backend creates the user `admin`
and writes its password to `backend/data/initial-admin-password.txt`. Sign in
with it. The app then makes you choose a new password. The backend deletes that
file at its next start after the password has been changed.

The local database is `backend/data/watchtower.db`. To start again from nothing, stop
the backend, delete the `backend/data` folder and create it again, empty. **This
is for your local copy only.**

> **Be careful with real systems.** Adding an application makes the backend
> connect to that server, and Start and Stop run scripts on it. Use only a
> test server that you are allowed to use. Leave mail and SMS settings unset
> locally so that no messages are sent.

## Settings

Set these as environment variables. Never commit real values.

| Variable | Needed | If unset |
|---|---|---|
| `SSH_CIPHER_KEY` | always, 32+ characters | The backend does not start. Tests also refuse to run |
| `DB_PATH` | required in production | Local default is `./data/watchtower.db` |
| `CORS_ORIGIN` | production (Compose needs it) | The address users open in the browser, such as `https://host:8443`. It is also the only page address the live connection accepts, and in production the only address the site opens on: Caddy disconnects any other, also `localhost` (see [Checks on the server](#checks-on-the-server)). Write it exactly as in the browser, without a slash at the end. A local run without it accepts only `http://localhost:5173`, so open the frontend on that port |
| `APP_PUBLIC_URL` | production (Compose passes it) | The same address as `CORS_ORIGIN`, such as `https://host:8443`. Password reset emails link to `<APP_PUBLIC_URL>/reset-password`. Always set it in production: without it the links do not work |
| `CADDY_CERTS_DIR` | no | Folder on the server with `server.crt` and `server.key`, as an absolute path. Unset: `./caddy_certs` in the repository |
| `SERVER_PORT` | no | Local default 8080; Compose sets 8080 |
| `MAIL_USERNAME`, `MAIL_PASSWORD` | no | No email is sent, **and no SMS either** (next row). See the health check note below |
| `SMS_USER_ID`, `SMS_PASSWORD`, `SMS_BASE_URL` | no | No SMS is sent. **SMS also needs `MAIL_USERNAME`:** with SMS settings alone, no SMS alert is sent. `docker-compose.yml` does not pass `SMS_BASE_URL` to the container |
| `SPRING_PROFILES_ACTIVE` | Compose sets `prod` | Not set locally: the backend then runs the `dev` settings (a local SQLite file, no secure cookie) |
| `ADMIN_PASSWORD_FILE` | no, read by the production profile | `/data/initial-admin-password.txt`. Compose does not pass it, so this default is used; it is inside the data volume |
| `BACKUP_DIR` | no, read by the production profile | `/backups`. Compose does not pass it, so this default is used; it is the backup volume. A backup runs every night at 03:15 in the **container's** time zone (Compose sets none, so normally UTC) and is kept 14 days |

Defaults and other options are in `backend/src/main/resources/application*.yml`.
`docker-compose.yml` also sets `SERVER_SSL_ENABLED` and
`RATE_LIMIT_TRUST_FORWARDED_FOR`; read the comments there before changing them.

**Health check note:** in a local run with no mail settings,
`/actuator/health` returned `DOWN` (HTTP 503) even though the app worked. This
was a known issue and is fixed: the mail check is no longer part of that answer.

## Tests and checks

Backend (set `SSH_CIPHER_KEY` first; use a test-only value):

```powershell
# Windows PowerShell
cd backend
$env:SSH_CIPHER_KEY = 'test-only-32-char-key-set-by-CI-not-committed'
.\gradlew.bat test
```

```bash
# Linux or macOS
cd backend
SSH_CIPHER_KEY='test-only-32-char-key-set-by-CI-not-committed' ./gradlew test
```

Gradle skips tests when nothing changed. Add `--rerun` to force them. For a
coverage report run `test jacocoTestReport` instead of `test`; open
`backend/build/reports/jacoco/test/html/index.html`.

Frontend, in `frontend/`:

| Command | Checks |
|---|---|
| `npm test` | tests |
| `npm run lint` | code rules |
| `npm run typecheck` | TypeScript types |
| `npm run build` | production build |
| `npm run test:coverage` | tests with a coverage report in `frontend/coverage/` |

`.gitlab-ci.yml` runs tests, format and other checks on GitLab, plus dependency
and secret scans. It does not run on GitHub.

### Formatting

Tools decide code layout. Run these before you commit; the pipeline fails if
the check fails.

| Part | Fix the layout | Check it |
|---|---|---|
| Backend, in `backend/` (Windows: `.\gradlew.bat`) | `./gradlew spotlessApply` | `./gradlew spotlessCheck` |
| Frontend, in `frontend/` | `npm run format` | `npm run format:check` |

The backend uses Palantir Java Format, the frontend Prettier with
120-character lines. Database migration files are never formatted.

The two commits that formatted the whole code base changed no behaviour. They are listed in
`.git-blame-ignore-revs`, so that `git blame` shows who really wrote each line instead of
pointing at them. Turn this on once in each clone:

```
git config blame.ignoreRevsFile .git-blame-ignore-revs
```

After changing a backend dependency, run `./gradlew dependencies --write-locks`
and commit `backend/gradle.lockfile`.

## Deploy

Production runs with Docker Compose: Caddy (HTTPS on port 8443), the frontend
(nginx) and the backend.

**Before you deploy, read [docs/DB-OPERATIONS.md](docs/DB-OPERATIONS.md)** for first
install, backups, restore and the first admin password. It says that some of its
Docker steps have not been run.

1. On a new server only, create the data volumes (`docs/DB-OPERATIONS.md`, First install).
2. Create the certificate and set `CADDY_CERTS_DIR`: steps 1 to 3 of [HTTPS certificate](#https-certificate).
   On a new server, do its steps 4 to 6 after the steps below. Never commit a key.
3. Provide `SSH_CIPHER_KEY` and `CORS_ORIGIN` to Compose, for example in a `.env`
   file that is not committed. Mail and SMS settings are optional.
4. `docker compose up -d --build`

**Never delete the data volumes**; they hold the database and backups. Keep the
production `SSH_CIPHER_KEY` safe and unchanged.

> **A wrong or changed production key looks like an outage.** Saved SSH
> passwords and health API keys can no longer be decrypted. Start, stop and log
> reading fail. Every health check that uses an API key fails with `API key
> could not be decrypted`, so after 2 failures those applications are marked
> offline, audited as outside changes, and, if alerts are configured, alerts go
> out. **Put the previous key back** and restart.

These deploy steps come from the repository's files. They were **not run** while
writing this README; only building the three images was checked.

> **Open security item:** the key in `caddy_certs/` is in Git, so treat it as public. It is
> still used wherever `CADDY_CERTS_DIR` is not set. See `docs/HANDOVER.md`.

### HTTPS certificate

The key stays outside the repository, so it cannot be committed and `git pull` never touches it.
These steps have not been run on the server yet. Run them there, in the project folder, as the user
who deploys. They are for the address `180.210.129.233`.

1. Create the key and certificate (valid 825 days):

   ```bash
   (
     set -e
     umask 077
     mkdir "$HOME/watchtower-certs"
     cd "$HOME/watchtower-certs"
     printf '%s\n' '[req]' 'distinguished_name = dn' 'x509_extensions = ext' 'prompt = no' \
       '[dn]' 'CN = 180.210.129.233' \
       '[ext]' 'basicConstraints = critical, CA:FALSE' \
       'keyUsage = critical, digitalSignature, keyEncipherment' 'extendedKeyUsage = serverAuth' \
       'subjectAltName = IP:180.210.129.233' > openssl.cnf
     openssl req -x509 -newkey rsa:2048 -sha256 -nodes -days 825 -config openssl.cnf -keyout server.key -out server.crt
   )
   ```

2. Check it. It must show `IP Address:180.210.129.233`. Note the end date and the fingerprint:

   ```bash
   openssl x509 -in "$HOME/watchtower-certs/server.crt" -noout -enddate -fingerprint -sha256 -ext subjectAltName
   ```

3. Point Compose at the folder:

   ```bash
   printf '\nCADDY_CERTS_DIR=%s\n' "$HOME/watchtower-certs" >> .env
   docker compose config | grep -B1 'target: /certs'
   ```

   The `source` line must show the new folder.

4. Check that Caddy can read both files. Go on only if it says `Valid configuration`. If not, remove the
   `CADDY_CERTS_DIR` line from `.env` at once: with a wrong folder, the next deploy would stop the site:

   ```bash
   docker compose run --rm --no-deps -T caddy caddy validate --config /etc/caddy/Caddyfile
   ```

5. Restart only Caddy (the site is away for a few seconds):

   ```bash
   docker compose up -d --no-deps --force-recreate caddy
   ```

6. Check what is served. The fingerprint must be the one from step 2:

   ```bash
   openssl s_client -connect localhost:8443 </dev/null 2>/dev/null | openssl x509 -noout -fingerprint -sha256
   ```

   Then run the check under "Checks on the server".

**Undo:** remove every `CADDY_CERTS_DIR` line from `.env` and repeat step 5. The old certificate is used again.

**To renew:** repeat the steps with a new folder name, remove the old `CADDY_CERTS_DIR` line from `.env`, and trust the new certificate on each PC.

**Browsers still warn.** Nobody vouches for a self-signed certificate, so each PC must trust it once.
Copy only `server.crt` to the PC, never `server.key`, over a trusted connection such as `scp`. For Chrome
and Edge on Windows, run `certutil -user -addstore Root server.crt`. Firefox may need its own exception.

For no warning without a step on each PC, use one of these:

- a domain name with a certificate from a public authority; `CORS_ORIGIN` and `APP_PUBLIC_URL` then change to that name
- a public certificate for the IP address: few authorities offer it, it can be valid for only days, and it needs automatic renewal and usually port 80 or 443 open to the internet
- a certificate from a company authority that the PCs already trust

### Checks on the server

Caddy answers only the address in `CORS_ORIGIN`, so send it as the Host header:

```bash
curl -k -H "Host: 180.210.129.233:8443" https://localhost:8443/actuator/health
```

Without the header the connection is closed. That is intended. After a change to `Caddyfile`, run
steps 4 and 5 above; a plain `up -d` does not load it.

## When something goes wrong

| You see | Do this |
|---|---|
| `SSH_CIPHER_KEY is not set` when testing | Set it as shown above |
| `ssh.cipher.key must be at least 32 characters` ending in `got length=0` | The variable is not set in this terminal. Set it again: a new terminal does not keep it |
| The same message with another length | Use a key of at least 32 characters. The test command does not check the length |
| Port 8080 already in use | Stop that program if it is yours. Otherwise set `SERVER_PORT` to the same free port in both terminals. `run.bat` and `run.sh` do this for you |
| The page loads but requests fail | Check that the backend is running and that `SERVER_PORT` is the same in both terminals |
| `path to './data/watchtower.db': ... does not exist` | Only when not started with `./gradlew bootRun`: create the `backend/data` folder |
| No password file | The database already has a Sys.Admin. For a local copy only, delete `backend/data`, create it again and restart |
| The first Gradle run is slow or fails offline | It downloads Gradle, libraries and possibly Java 25 |

## Where to read next

| File | What it is |
|---|---|
| `docs/LEARNING-GUIDE.md` | Start here if you are new to Spring or React |
| `docs/ARCHITECTURE.md` | Where things live and how requests flow |
| `docs/HANDOVER.md` | Current state and what to avoid |
| `docs/DB-OPERATIONS.md` | Running the database in production |
| `frontend/src/guides/windows.md` | Preparing a client's Windows Server (OpenSSH, firewall, services, scripts) |
| `frontend/src/guides/linux.md` | Linux server setup guide, shown in the app at /guides/linux |
| `docs/design/` | Design documents (`SPEC.md`, `HEALTH-MONITORING.md`). Check the status line at the top; the code is the final authority |
