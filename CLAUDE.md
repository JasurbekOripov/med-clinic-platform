# CLAUDE.md — project state and conventions

Start here on any device or in any new session. `main` holds all merged work; this file is the handoff.

## Project state (handoff, updated 2026-12-15)
**Product:** management platform for private medical clinics in Uzbekistan. One clinic now, 50–60 branches later.
Web + backend only, no mobile app. UI in Uzbek Latin (default), Uzbek Cyrillic, Russian (+ English for vendor staff).

**Architecture** (details: `docs/ARCHITECTURE.md`):
- `clinic-server`: one Windows server PC inside each clinic on its wired LAN; staff use Chrome/Edge at `https://<server-ip>`.
  Works offline; patient data never leaves it.
- `vendor-platform`: the owner's platform for clinics, licenses, pairing and server health. First phase: a Windows
  service on the first clinic's server (127.0.0.1:8080); later a remote VPS. Clinics only call out to it.
- Stack: Kotlin 2.3 / JVM 21, Spring Boot 4.1 modular monolith, PostgreSQL 17, Flyway; React 19 + TypeScript + Vite.

**Built** (as-built notes per module in `docs/clinic-server.md`): staff, roles and permissions, settings, audit,
license, Excel import, patients (name, phone, birthday), price list, agents, visits, cashier with shifts and split
payment, live queues (no booking), doctor's conclusions and prescriptions, lab (forms, tubes, barcode labels), inpatients,
operations, stock, salary, reports, owner dashboard, encrypted daily backups, Telegram daily income report, Windows
installers (clinic and vendor) with HTTPS on the LAN, update and rollback.

**Owner's decisions:** live queue only, no appointment booking; no payment integration (the cashier records
cash, card or transfer); staff passwords are typed by the Admin, min 4 characters, not forced to change;
the idle lock is enforced by the server; `gradlew.bat` local line-ending changes are not committed (owner, 2026-12-14).
The vendor sets the clinic owner's password from the vendor console (clinic page → Access → Set password), and signs in
to any clinic as the superadmin `vendor.support` (owner, 2026-12-15). How: the vendor signs a command with the license
key, the clinic server picks it up in the next heartbeat, checks the signature offline and applies it; only a BCrypt
hash travels, the old password and sessions stop working. Signing in as `vendor.support` is checked locally, so it
works without internet. Defaults chosen in that session (change if the owner disagrees): owner = the longest-standing
active Admin; superadmin password min 8 characters; a clinic that deactivated `vendor.support` keeps it off; a
command expires after 30 days; every step is in both audit logs. Details: `docs/vendor-platform.md` §6.

**Run it:**
- Locally (Docker): `docker compose -f deploy/local/docker-compose.yml up --build` — see `deploy/local/README.md`.
  On Windows: `deploy\windows\start.bat`, or `demo.bat` for a filled demo clinic (password `Demo-2026`).
- Real clinic server: `deploy/windows/NEW-CLINIC.md` (runbook + session prompt); installer details in
  `docs/clinic-server.md` §22; vendor on Windows in `deploy/vendor/README.md`.

**Open questions (ask the owner, don't decide):**
- A clinic server that never comes online can't receive a new owner password (no offline route yet, e.g. a signed
  code typed at the server). Also: should the clinic be told on screen when the vendor signs in?
- Server-side idle lock for sessions whose tab was closed before the idle timer fired (`docs/clinic-server.md` §2).
- Changing the amount of a payment already taken (not built).
- Salary: are days off paid (calendar days assumed)?
- Not built yet: Print Agent, automatic updates and offsite backups from the Vendor Platform.
- Legal checks: fiscal receipts, patient consent wording, record retention, image signatures, vendor support consent.

**Where earlier sessions left off** (Claude Code sessions, Nov–Dec 2026):
- "Medical center management platform architecture" (cloud): architecture, vendor platform, clinic modules up to
  the Windows demo and runbook; branch `claude/friendly-babbage-rywc3m`, merged in PRs #1–#3.
- "Clinic platform local demo setup" (cloud): lab barcodes, LAN HTTPS, installer hardening, vendor as a Windows
  service; branch `claude/friendly-babbage-rywc3m-p7b70z`, merged in PR #4.
- "MedClinic Windows server setup" (on the clinic server PC): first real install; Admin-typed staff passwords and
  the server-side idle lock (commit 12439f7). The Admin password question it waited on is now decided (see above).
- "MedClinic Windows server setup" (cloud): no code changes.
- Medclinic channel thread "Vendor sets owner password and logs in as superadmin" (cloud, 2026-12-15): vendor
  password commands over the heartbeat; branch `claude/vendor-owner-password-superadmin`.

## Conventions
Read `docs/ARCHITECTURE.md` (system rules) and the component doc (`docs/vendor-platform.md`, `docs/clinic-server.md`) before changing code.

### Non-negotiables
- Patient personal data never leaves the Clinic Server. The Vendor Platform must never store it.
- Never invent facts about laws, device protocols or third-party APIs: mark `ASSUMPTION` and ask.
- Modular monolith: modules talk only through their `api` package or published events (Spring Modulith test enforces it).
- UUIDv7 ids (`Ids.newId()`), `timestamptz` in UTC, money as `bigint` UZS, soft delete (`deleted_at`), optimistic locking (`version`).
- Every endpoint checks a permission (`@PreAuthorize("hasAuthority('…')")`), never a role name.
- Every state change of a business entity writes an audit row in the same transaction.
- Errors are problem+json with a stable `code`; UI translates codes (uz-Latn, uz-Cyrl, ru, en). No user-facing text in the backend.
- No personal data or secrets in logs.

### Code style (Kotlin)
- Domain: plain Kotlin, no Spring/SQL annotations; invariants enforced in constructors/factory methods and behaviour methods.
- Persistence: `JdbcClient` with explicit SQL in `infrastructure`; Flyway migrations `V<n>__<module>_<what>.sql`, never edited after merge.
- Application services own transactions (`@Transactional`) and inject `java.time.Clock`.
- Controllers are thin: validate request DTO → call service → map to response DTO.
- Tests: domain unit tests (JUnit 5 + AssertJ), API integration tests extend `IntegrationTest` (Testcontainers PostgreSQL).

### Commands
- Backend + libs tests (Docker needed for Testcontainers): `./gradlew test`
- Web (pnpm workspace at the repo root): `pnpm install` once, then `pnpm -r test` / `pnpm -r typecheck`;
  per app `cd vendor-platform/web && pnpm dev` (proxies /api to :8080) / `pnpm build`
- Shared web UI lives in `libs/web-ui` (imported as `@medclinic/web-ui/...`); shared Spring code in `libs/spring-support`
- API contract changed? `./gradlew :vendor-platform:backend:test --tests '*OpenApiExportTest'` then `cd vendor-platform/web && pnpm gen:api`
- API contract (clinic): `./gradlew :clinic-server:backend:test --tests '*OpenApiExportTest'` then `cd clinic-server/web && pnpm gen:api`
- Local run of everything: `docker compose -f deploy/local/docker-compose.yml up --build` (vendor :8080, clinic :8081)
- Clinic Server Windows installer (on Windows): `deploy\windows\installer\build.ps1`; CI builds and tests it on Windows Server (`.github/workflows/windows-installer.yml`)

### Web console conventions
- All user-facing text via i18next keys in all 4 locales (`src/i18n/locales/*.json`); the parity test fails on missing keys.
  Uzbek Latin uses `ʻ` (U+02BB) in oʻ/gʻ and `ʼ` (U+02BC) for the tutuq belgisi.
- Server data only through hooks in `src/api/hooks.ts`; errors shown through `errorMessage`/`fieldErrors` (never raw text).
- Instants are displayed in Asia/Tashkent via `src/lib/format.ts`, regardless of the browser time zone.
- Hide actions the user lacks permission for (`usePermissions().can`), but never rely on it: the server enforces.

### Git
- Small, meaningful commits. Never commit secrets (signing keys, `.env`).
