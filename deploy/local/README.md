# Local trial: Vendor Platform + one Clinic Server

```bash
docker compose -f deploy/local/docker-compose.yml up --build
```

**On Windows** you can instead double-click `deploy\windows\start.bat`: it checks Docker Desktop (offers to install
it with winget, starts it if needed), builds and starts everything, waits until both servers answer and opens them in
the browser. `stop.bat` stops (data kept), `reset.bat` deletes all trial data.

**Demo for a presentation:** double-click `deploy\windows\demo.bat` instead. It does the same and then fills a demo
clinic through the API (`seed-demo.ps1`, data in `demo-data.json`, all people fictional): vendor clinic + licence,
pairing, staff, prices with per-doctor consultations, discounts, an agent, queues, wards, lab sections/tubes/forms and
today's patients — paid visits in the queue, lab work collected/in progress/ready, one visit waiting at the cashier.
Every user's password is `Demo-2026` (`admin`, `reception`, `cashier`, `kardiolog`, `nevrolog`, `nurse`, `lab`; vendor
`owner`). Running it again keeps the existing data; for a fresh demo run `reset.bat` first. Lab normal ranges in the demo
are samples only. The same seed works on Linux/macOS: `pwsh deploy/windows/seed-demo.ps1` after `docker compose up`.

The first build takes 5–10 minutes. Then:

1. **Vendor Platform** – <http://localhost:8080>, sign in as `owner` / `Change-Me-Now-2026`, set your own password.
   Create a clinic → add a branch → issue a license → on the branch press **Connect server** and copy the code.
2. **Clinic Server** – <http://localhost:8081> opens the first-run setup.
   Vendor address: `http://vendor:8080` (the vendor's name inside Docker), pairing code from step 1.
   Then create the Admin account and sign in.
3. Back in the Vendor Platform, **Servers** shows the clinic server as online within a minute.

## Try a full clinic day

Sign in to the Clinic Server as the Admin and prepare the clinic once:

1. **Xodimlar** – add staff, one per role, e.g. `reception` (Qabulxona), `cashier` (Kassir), `doctor` (Shifokor),
   `lab` (Laborant), `nurse` (Hamshira). Upload the doctor's signature in their card.
2. **Sozlamalar** – clinic name, address, phone and logo (printed on receipts, conclusions and lab results).
3. **Narxlar** – a group (e.g. "Kardiologiya") with a consultation priced per doctor, a lab service, a ward bed-day;
   discount types (e.g. "Pensioner 10 %"). **Agentlar** – one agent with a fee. **Navbat → Sozlash** – a queue (letter + room) for the doctor.
4. **Laboratoriya → Tahlil shakllari** (as `lab`) – a form for the lab service with reference ranges.
5. **Statsionar** – a ward linked to the bed-day service.

Then walk a patient through, each step in its own browser profile or a private window per user
(or use **Foydalanuvchini almashtirish** to switch user on one screen):

| Who | What |
|---|---|
| reception | **Bemorlar** → new patient → order consultation + lab test (agent, discount optional) |
| cashier | **Kassa** → open shift → take payment → receipt and room slips print (Chrome's print dialog) |
| doctor | **Navbat** → call the number → write a conclusion → print on the letterhead |
| lab | **Laboratoriya** → enter results → **Tayyor** → print |
| Admin | refund a service (cashier pays it out), **Hisobotlar** for income, doctor pay and agent fees, **Zaxira nusxa** → run a backup now, **Audit jurnali** |
| reception, cashier, nurse | **Statsionar** → admit, pay bed-days, nurse notes, discharge |

Backups are written inside the `clinic-data` volume (`/app/data/backups`).

## Automated tests

```bash
./gradlew test                      # backend + libraries (needs Docker for Testcontainers)
pnpm install && pnpm -r test        # web apps
pnpm -r typecheck
```

Stop with `Ctrl + C`. Start again later with `docker compose -f deploy/local/docker-compose.yml up`.
To delete all local trial data, add `down -v` instead of `up` (this removes the Docker volumes).

This trial uses development settings (plain http, generated keys). In production the Clinic Server runs on the
clinic's Windows PC as Windows services (installer milestone) and the vendor's public key is built into the release.
