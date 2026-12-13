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

## Production on the clinic's server (first phase)

While the Vendor Platform shares the machine with the Clinic Server, nothing of it is reachable from the network:

1. Run `docker-compose.prod.yml` (steps in its header): production profile, port bound to `127.0.0.1:8080` only,
   read-only container, no capabilities, rotated logs, memory capped at 1 GB per container.
2. Pair the Clinic Server with the vendor URL `http://localhost:8080`. Plain http is accepted for this computer only
   (`localhost`, `127.x`, `::1`); any other vendor address must be https.
3. You open the vendor console on the server itself (remote session), at `http://localhost:8080`. Browsers keep the
   `Secure` session cookie on `http://localhost` (checked with Chromium), so no certificate is needed here.
4. Never publish 8080 on `0.0.0.0`, never add a firewall rule or a router port forward for it. Remote work goes
   through the remote-desktop tool (unattended access with its own strong password and two-factor login), not through
   open ports.
5. Back up the vendor database nightly (Task Scheduler on the host), e.g.
   `docker compose -f deploy/vendor/docker-compose.prod.yml exec -T db pg_dump -U vendor -Fc vendor > vendor-YYYYMMDD.dump`,
   and keep the license signing key's offline copy (step 3 below) away from this server.

ASSUMPTION (to check on the actual machine): Docker with Linux containers on this Windows edition. Docker Desktop
needs WSL 2 and its support and licence terms for Windows Server must be checked; Docker Engine inside a WSL 2
Ubuntu or a small Hyper-V Linux VM are the alternatives. Bind-mount permissions for `keys/` differ between them.

Moving to a VPS later: the same compose file behind Caddy (below), and the clinic's vendor URL becomes `https://…`.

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
