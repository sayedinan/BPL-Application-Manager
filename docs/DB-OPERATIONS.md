# Database operations (SQLite)

The backend stores everything in one SQLite file. In Docker it lives on the named volume
`watchtowerData` as `/data/watchtower.db` (plus `watchtower.db-wal` and `watchtower.db-shm` while the app runs).
One backend instance only: SQLite allows a single writer process.

## First install

Compose does not create the volumes. On a new server, create them once before the first
`docker compose up`:

    docker volume create bpl-application-manager_watchtowerData
    docker volume create bpl-application-manager_watchtowerBackups
    docker volume create bpl-application-manager_caddy_data

Skip this on a server that already has them.

## Rules

- Keep `/data` on local disk or a Docker named volume. **Never on NFS/SMB**: SQLite file locking is
  unreliable there.
- Never copy `watchtower.db` while the app is running (a WAL database copied file-by-file can be corrupt).
  Use the nightly backup below.
- Never delete the volumes: they hold the database and the backups. `docker compose down -v` leaves
  external volumes alone, but `docker volume rm` does not.
- `audit_logs` is insert-only at the database level (triggers). A future purge must drop them in its
  migration.

## Backups

The app writes `watchtower-YYYYMMDD.db` into `/backups` (volume `watchtowerBackups`) every night at 03:15, using
`VACUUM INTO`, which makes a consistent copy while the app is running. Files older than 14 days
are deleted. A failed backup run keeps the older files.

**Backups on the same disk do not survive disk or host loss.** Copy them off the host regularly, for
example with a scheduled job on the host:

    docker compose cp backend:/backups/watchtower-$(date +%Y%m%d).db <off-host location>

(`docker compose cp` works on the distroless container; there is no shell or sqlite3 inside it.)

## Restore

1. `docker compose stop backend`
2. Put the chosen backup in place of the database. The container has no shell, so use a throwaway
   container on the same volumes:

       docker run --rm -v bpl-application-manager_watchtowerData:/data -v bpl-application-manager_watchtowerBackups:/backups alpine \
         sh -c "rm -f /data/watchtower.db-wal /data/watchtower.db-shm && cp /backups/watchtower-YYYYMMDD.db /data/watchtower.db && chown 65532:65532 /data/watchtower.db"

   The `-wal` and `-shm` files must be deleted, otherwise SQLite may replay a stale log over the restored file.
3. `docker compose start backend`
4. Everyone has to log in again only if the backup predates their session.

**These Docker steps have not been run yet** (no Docker daemon was available when they were written).
Test a restore at least once, on a scratch copy, before relying on the backups. The backup file
itself is verified by `SqliteBackupServiceTest` (`integrity_check` ok, data present).

## Changing text and lists without a redeploy

Two tables are read on every request, so a change shows the next time the dialog is opened. No
restart is needed. **These changes are not checked against the key list or written to the audit log.**
Back up the database first (see Backups).

The backend container has no shell. Open the database from a temporary container on the same server,
**while the backend is running** (it worked on staging on 2026-12-27; the first run downloads
the `alpine` image and `sqlite`, so it needs internet access):

    docker run --rm -it -v bpl-application-manager_watchtowerData:/data alpine \
      sh -c "apk add -q sqlite && sqlite3 -cmd '.timeout 10000' /data/watchtower.db"

Type `.quit` to leave.

### Maintenance dialog text and icon: `ui_override`

    -- See what is overridden
    SELECT key, value FROM ui_override;

    -- Add or change
    INSERT INTO ui_override (key, value) VALUES ('maintenance.title', 'Planned maintenance')
    ON CONFLICT(key) DO UPDATE SET value = excluded.value;

    -- Delete: the default comes back
    DELETE FROM ui_override WHERE key = 'maintenance.title';

In a text with an apostrophe, write it twice: `'Today''s work'`.

| Key | Default |
|---|---|
| `maintenance.title` | Maintenance |
| `maintenance.icon` | no icon; or `wrench`, `clock`, `calendar`, `warning`, `info` |
| `maintenance.intro` | the explanation at the top |
| `maintenance.status.active` | Maintenance is on until {to}. |
| `maintenance.status.scheduled` | Maintenance is scheduled from {from} to {to}. |
| `maintenance.label.from` | From |
| `maintenance.label.to` | To |
| `maintenance.label.note` | Note (optional) |
| `maintenance.placeholder.note` | Choose or type a note |
| `maintenance.button.end` | End maintenance now |
| `maintenance.button.cancelScheduled` | Cancel scheduled maintenance |
| `maintenance.button.cancel` | Cancel |
| `maintenance.button.update` | Update |
| `maintenance.button.save` | Save maintenance |

A value is plain text of at most 500 characters. The default shows instead when the key is misspelled,
or when a status text lacks its `{to}` or `{from}`. An unknown icon name shows no icon. Changing a
button's text does not change what it does, so keep the meaning. The defaults are in
`frontend/src/lib/uiText.ts`.

### Suggested maintenance notes: `maintenance_note_option`

    INSERT INTO maintenance_note_option (note) VALUES ('Server restart');
    UPDATE maintenance_note_option SET note = 'Monthly patching' WHERE note = 'Monthly update';
    DELETE FROM maintenance_note_option WHERE note = 'Security patch';

Notes are unique, 1 to 200 characters. Notes already saved on a maintenance window do not change.

## Monitoring

- Free disk space on the `watchtowerData` volume.
- The size of `watchtower.db-wal`. A very large WAL means a long-lived reader is holding back checkpoints;
  the app's transactions are short, so it should stay small.
- Log lines `SQLite backup written:` (nightly) and `SQLite backup failed` (alert on this).
- HTTP 503 with code `DATABASE_BUSY`: a request waited longer than `busy_timeout` (10 s) for the
  write lock. Rare occurrences are expected under load; frequent ones mean something holds a
  transaction open too long (see the rule in `AuditWriter`).

## Capacity

Log lines are capped at 500 per application and health history is pruned nightly (03:30), so the file
stays small. `audit_logs` is the only table that grows without bound.

## One-off: the move from PostgreSQL (done)

The staging data was copied once from PostgreSQL to SQLite with a script that is no longer kept in
the repository. The last PostgreSQL state is the Git tag `pre-sqlite`; to go back, stop the app,
`git checkout pre-sqlite` and `docker compose up -d`.

## First Sys.Admin password

On the first start with an empty database, the backend writes the `admin` password to a file. It is not logged. In production, copy it out of the container:

```
docker compose cp backend:/data/initial-admin-password.txt ./initial-admin-password.txt
```

(In development it is `backend/data/initial-admin-password.txt`.) Sign in, change the password, then delete your copy. The backend deletes its own file at the next start after the password has been changed; until then the file stays on the data volume.
