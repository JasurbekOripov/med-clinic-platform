# Vendor Platform — running and deploying

## Local (development profile)

```bash
docker compose -f deploy/vendor/docker-compose.yml up --build
```

Open <http://localhost:8080>, sign in as `owner` with `Change-Me-Now-2026` and set your own password.
The dev profile generates a throw-away license signing key into the `signing-keys` volume, uses
plain-HTTP cookies and plain-text logs.

Without Docker (fast UI work): run PostgreSQL, start the backend with `SPRING_PROFILES_ACTIVE=dev`
(`./gradlew :vendor-platform:backend:bootRun`), then `cd vendor-platform/web && pnpm dev` → <http://localhost:5173>.

## Production on the clinic's server (first phase): Windows service, no Docker

While the Vendor Platform shares the Windows server with the first Clinic Server, it is installed like the clinic:
`MedClinicVendor-Setup-<version>.exe` (built by `deploy\windows\installer\build.ps1 -Product Vendor`, or the
`MedClinicVendor-Setup` artifact of the *Windows installer* CI workflow). Docker is not needed.

| Topic | As built |
|---|---|
| Services | `MedClinicVendorDB` (its own PostgreSQL 17, NetworkService, localhost only, port 5432 or the next free one) and `MedClinicVendor` (the app, LocalService). Both start with Windows before anyone signs in; Windows restarts either after a crash (10 s, 30 s, then every 60 s). Independent of the clinic's services. |
| Network | The app listens on **127.0.0.1:8080 only** (`server.address`), no firewall rule. Open the console on the server itself (remote desktop) at `http://localhost:8080`; the Clinic Server on the same computer pairs with the vendor URL `http://localhost:8080` (plain http is accepted for this computer only). Never change `server.address`, never forward the port. |
| Folders | Programs `C:\Program Files\MedClinicVendor`; data `C:\ProgramData\MedClinicVendor` (`pgdata\`, `config\`, `keys\`, `backups\`, `logs\`, `pre-update\`), Administrators and SYSTEM only; the app account reads `config\` and `keys\`. |
| First sign-in | A random starting password for `owner` is in `first-login.txt` (Administrators only, never logged). The console makes you set your own password at the first sign-in; the next setup run (update/repair) then removes the starting password from the config and deletes the file. |
| License signing key | Made once on a new install by the app's own code (`SigningKeyGenerator`, Ed25519) in `keys\`: `vendor-license.pem` (private), `.pem.pub`, and `keyring-line.txt` = the line Clinic Server release builds trust (`keyId=base64`; key id `vk-<year>-<random>`). Never replaced or overwritten by any later setup run. **Copy the `keys` folder to a USB stick right after the install and keep it away from the server**: without it no license can be issued or renewed, and every clinic installer would have to be rebuilt. Moving the vendor to another computer: `setup.exe /KEYS=<folder with the three files>`. |
| Backups | Scheduled task *MedClinic Vendor backup* (SYSTEM, 02:15 nightly, made up after a night the server was off): `pg_dump` to `backups\vendor-<time>.dump`, checked with `pg_restore --list`, written under a temporary name first; a copy of the signing key in `backups\signing-key\`; 30 days kept (the 7 newest always). `config\backup.properties`: `directory` (point it at the second disk), `keep-days`, `mirror-directory` (optional second copy, e.g. a USB disk; a missing mirror does not fail the backup). Result in `last-backup.txt`, details in `logs\backup.log`. Restore: stop `MedClinicVendor`, then `pgsql\bin\pg_restore -h localhost -p <port> -U postgres --clean --if-exists -d vendor <file>` (port and superuser password in `config\db-admin.properties`), start it again. |
| Update | Run a newer setup: database copy to `pre-update\`, program files swapped, the app migrates; if it is not healthy within 10 minutes, the copy and the previous version are restored and started (the same steps as the Clinic Server, `scripts\setup-lib.ps1`). |
| Uninstall | Removes services, task, shortcut and programs; never the data folder or the key. Installing again reuses them. |
| Tested (CI, Windows Server 2022) | install; loopback-only listening; service accounts; key ACL (not readable by users); starting password not in any log; owner sign-in, forced password change; served public key = `keyring-line.txt`; **a clinic release build trusting that key, installed next to it, paired with `http://localhost:8080` and licensed (state ACTIVE)**; nightly backup; app and database killed and back; update keeps the key and removes the starting password; uninstall keeps data and key; reinstall keeps the owner's password. |

Order for the first clinic: (1) install the vendor, (2) copy `keys\` offline, (3) send the line from
`keys\keyring-line.txt` (public, safe to share; never the `.pem`) so it is committed to
`clinic-server/backend/src/main/resources/license/keyring.properties`, (4) build the clinic release and install it,
(5) in the vendor console: clinic, branch, license, pairing code; then pair the clinic with `http://localhost:8080`.

Docker on this server is no longer needed; `docker-compose.prod.yml` stays for the VPS later.

Moving to a VPS later: the same compose file behind Caddy (below) with the same key (`keys\` folder), the vendor
database restored from a backup, and the clinic's vendor URL becomes `https://…`.

## Production checklist (vendor VPS)

1. **TLS**: put a reverse proxy (e.g. Caddy) in front; expose only 443. The app trusts `X-Forwarded-*`
   (`server.forward-headers-strategy=framework`), so the app port must not be reachable from outside.
2. **Profile**: do not set `SPRING_PROFILES_ACTIVE=dev`. Secure cookies, JSON logs and fail-fast key loading are the defaults.
3. **License signing key** (the most valuable secret of the business):
   ```bash
   openssl genpkey -algorithm ed25519 -out vendor-license.pem
   openssl pkey -in vendor-license.pem -pubout -out vendor-license.pem.pub
   chmod 600 vendor-license.pem
   ```
   Mount both files read-only, set `LICENSE_SIGNING_KEY_PATH` and a new `LICENSE_SIGNING_KEY_ID`
   (e.g. `vk-2026-1`). Keep an offline copy. The public key (`GET /api/v1/license-keys`) is embedded into
   Clinic Server builds. Losing the private key means re-issuing every license with a new key.
4. **Secrets**: `DB_PASSWORD`, `VENDOR_BOOTSTRAP_OWNER_PASSWORD` (used only while no staff exist) from an
   `.env` file outside git (`chmod 600`).
5. **Backups** of the vendor database (pg_dump nightly, off the VPS). It holds no patient data.
6. **Monitoring**: `/actuator/health/liveness` and `/actuator/health/readiness`.

| Variable | Default | Meaning |
|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | localhost/vendor | PostgreSQL connection |
| `LICENSE_SIGNING_KEY_PATH`, `LICENSE_SIGNING_KEY_ID` | – / `vk-dev-1` | Ed25519 key (PEM + `.pub` next to it) |
| `SESSION_IDLE_TIMEOUT`, `SESSION_ABSOLUTE_TIMEOUT` | `30m`, `12h` | staff sessions |
| `SESSION_COOKIE_SECURE` | `true` | only `false` for local http |
| `PAIRING_CODE_TTL` | `24h` | lifetime of a pairing code |
| `HEARTBEAT_INTERVAL`, `MONITORING_OFFLINE_AFTER` | `60s`, `10m` | heartbeat cadence and offline alert threshold |
| `MONITORING_HEARTBEAT_RETENTION` | `30d` | heartbeat history kept |
| `SWAGGER_UI_ENABLED` | `false` | Swagger UI at `/swagger-ui.html` |
