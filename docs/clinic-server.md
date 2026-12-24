# Clinic Server — design decisions

The program that runs **inside each clinic**: one server PC holds the database and serves the web app to every
staff PC over the clinic LAN. All patient and clinic data lives only here. See [ARCHITECTURE.md](ARCHITECTURE.md)
for system-wide rules; this document records what the owner decided for the Clinic Server.

Status: **M1 implemented** (see §7); **M2 implemented** (see §8); M3 doctor's conclusions (§9), M4 laboratory (§11) and M5 cashier (§12) implemented. Daily backups (§13) and M6 inpatients (§14) implemented. Next: M7 reports for the Admin.

## 1. Deployment

| Topic | Decision |
|---|---|
| Where it runs | One server PC per clinic (per branch later), on-premise. Not cloud. |
| OS | 64-bit Windows Server 2016 or newer, or Windows 10/11 (the installer is tested on Windows Server 2022). Windows 7 is not supported: no current Chrome, no Java 21. |
| Hardware | 4+ cores, 16 GB RAM, 2 SSDs, UPS. Network and electricity assumed stable. |
| Staff PCs | Nothing installed except a desktop shortcut; current Chrome/Edge. Print Agent only on PCs with printers. |
| Address | Fixed IP via DHCP reservation on the router; shortcut `https://<ip>`. |
| Install | One `setup.exe` (Inno Setup) with bundled PostgreSQL 17, Java 21 and the app as Windows services that start with Windows — see §22. The clinic's first Admin and the vendor pairing happen afterwards in the browser (first-run setup). |
| Internet | Expected to be available; used only for the Vendor Platform (license, heartbeat, updates, later metrics and encrypted backups). The clinic keeps working if it drops. |
| Updates | Vendor publishes a release → the clinic server downloads it (signed), installs at night with a pre-update backup and automatic rollback on failure → staff refresh Chrome. |
| Vendor Platform | Runs in the cloud (or on one chosen server). Holds clinics, licenses, server health only — **never patient or clinic business data**. |

## 2. Access control

Every screen and action is a permission; roles are templates (stored as data, so new roles need no code);
the Admin can grant or remove single permissions per user.

| Role | Sees / does |
|---|---|
| **Admin (= owner)** | Everything, including money reports, audit log, settings, staff, refunds, emergency approval |
| Reception | Patients, visits, queue tickets, ready results; adds/changes services **only while unpaid** |
| Cashier | Payments, shifts (X/Z), debts list; **no refunds** |
| Doctor | Own queue, patient history, consultations, ordering services |
| Lab | Analyses, samples, results |
| Nurse | Inpatient ward tasks |
| Vendor support | Full access, used by the vendor when the clinic asks for a check/test; via the secure tunnel; every action audited. *ASSUMPTION: needs the clinic's written consent in the contract (legal check).* |

Login: login + password (no PIN). **Switch user** button on shared PCs (reception, cashier) and automatic lock
after inactivity, so nobody works under someone else's name.

Owner's decisions (2026-12):
- **Passwords are typed by the Admin, not generated.** Creating a staff login asks for its password (4+ characters,
  typed twice); a forgotten password is replaced by the Admin typing a new one ("Parolni tiklash"). The staff member is
  **not forced** to change it (older staff could not copy generated passwords). The reset ends the person's open
  sessions and is audited (`staff.password_reset`, never the password). The Admin changes their own password on the
  change-password page. The Excel staff import still gives one-time passwords that must be changed at first sign-in.
- **The idle lock is enforced by the server.** When the screen locks, the browser calls `POST /api/v1/auth/lock`; from
  then on that session gets 423 `auth.screen_locked` for every request except who-am-I, sign-in, sign-out and the
  public settings, and `GET /auth/me` returns `locked: true`, so reloading the page shows the lock screen again
  instead of the data. Unlocking is a fresh sign-in (new session). Found on the first clinic server: before this, a
  page reload skipped the lock.
  The lock request is retried, and the browser remembers who locked it until they sign in again, so a reload before
  the request reached the server (network drop, server restarting) still starts on the lock screen.
  **The server also locks on its own** (owner's decision, 2026-12-18): a session that sent no request for the idle
  minutes plus 2 minutes is locked at its next request (tab closed, PC asleep). Any API request counts as activity;
  an open console asks for the license status every minute while visible, so only the browser's own timer (mouse and
  keyboard) locks an open tab. The last activity is kept in the session (`clinic.lastActivityAt`).
- **A forgotten Admin password is set from the vendor** (owner's decision, 2026-12-18: the owner is older; the vendor
  types the new password and tells him, and he is **not** asked to change it). Vendor console → clinic → branch →
  "Admin paroli": login + new password. The vendor keeps only its bcrypt hash; the branch's server receives it with
  its next heartbeat (about a minute while online), sets it on that login if it is an **active Admin**, ends that
  Admin's sessions, audits `staff.password_reset` (actor "vendor") and answers `APPLIED`, `UNKNOWN_LOGIN`, `NOT_ADMIN`
  or `INVALID`; the vendor then forgets the hash. Other staff are not reset this way (the Admin does that).
  A server that is offline gets it when it reconnects.

## 3. Payment rules (apply to all modules)

1. **Unpaid services are visible only to Reception and Cashier.** Doctors, lab and nurses see a patient/service
   only when it is **paid**, or when the **Admin allowed it from his own account** (emergency). The allowance is
   recorded as a debt: who allowed, when, why.
2. Normal staff can never make an unpaid patient visible.
3. Inpatients: the Admin allows the **whole stay once** at admission; daily charges then accumulate on the stay
   balance (advance + final payment) without separate approvals.
4. Reception may change or remove a service **only while it is unpaid** (with reason, audited).
5. After payment: only the Admin can cancel a service and refund (reason required, audited). Cashier and Reception
   cannot cancel or refund.
6. **A payment already taken is never edited** (owner's decision, 2026-12-18): a wrong amount is corrected by a
   refund and a new payment, so the receipt, the shift totals and the audit trail stay as they happened.

## 4. License behaviour in the clinic

| State | Behaviour |
|---|---|
| Valid | Normal work |
| Grace period (default 14 days after expiry) | Normal work + visible warning to all users |
| After grace | **Program stops**: "License expired — contact your vendor" screen instead of work screens. No data is deleted. |
| Renewed/extended by the vendor | The new license arrives automatically via heartbeat (about a minute when online) and the clinic unlocks. The vendor can extend at any time (new end date or more grace days). |

Verification is offline (Ed25519, `libs/license`); a clock guard detects the system clock being moved backwards.

## 5. Data import

Manual entry everywhere **plus Excel import** for price list, staff and patients: download template → fill →
upload → preview with errors and possible duplicates → confirm. Nothing is saved before confirmation.

## 6. Milestone M1 — foundation

1. Project setup (same stack and conventions as the Vendor Platform), shared web UI pieces.
2. Identity: staff CRUD with deactivation (never delete), signature image, roles from templates, per-user
   permission overrides, login, switch user, idle lock, login throttling.
3. Clinic settings: name, logo, letterhead, address, receipt texts, working hours.
4. Audit log (Admin only).
5. Vendor link: pairing, heartbeat, license install + offline check, grace warning and stop screen, clock guard.
6. Excel import framework (template → preview → confirm), first used for staff.
7. Web shell in Uzbek Latin, Uzbek Cyrillic and Russian; tests; seed data.

Later milestones (M2–M9) follow the original plan; their module-specific questions are asked at each milestone.

## 7. M1 as built

| Module (`clinic-server/backend`) | Contents |
|---|---|
| `identity` | role templates per clinic (Admin, Vendor support locked), custom roles, per-person granted/denied permissions, staff (Admin may change a login, unique among accounts not deleted; deactivate or soft-delete, the row is never removed), signatures, sessions (`CSESSION`), throttled login, last-Admin rule, license user limit (vendor account not counted) |
| `settings` | clinic profile, logo, letterhead and receipt texts, working hours, idle lock minutes; public subset for the login page |
| `audit` | append-only, rows carry `clinic_id`/`branch_id` from `ClinicContext` |
| `vendorlink` | first-run setup (pair → first Admin), AES-GCM encrypted device token, heartbeat every minute (technical data only), automatic renewal/revocation, offline verification against build-time keys (`license/keyring.properties`), grace banner then stop, clock rollback guard (vendor time resets it), `.lic` upload |
| `imports` | Excel template in the user's language → preview with per-row problems → confirm valid rows; staff import with one-time passwords |

Shared code lives in `libs/spring-support` (errors, paging, request ids, SPA serving, login throttle) and `libs/web-ui`
(components, API client, formatting, phone input). Web app: `clinic-server/web` (Uzbek Latin, Uzbek Cyrillic, Russian).

**Before the first real release:** put the vendor's production public key into
`clinic-server/backend/src/main/resources/license/keyring.properties` (from the Vendor Platform's license keys page).
Development and tests use `clinic.vendor.dev-keyring`, honoured only in the dev/test profiles.

## 8. M2 as built so far

| Module | Contents |
|---|---|
| `catalog` | price list, changed only with `PRICE_LIST_MANAGE` (Admin); read by reception and cashiers. Groups → services (optional code, one name as the clinic writes it, price in whole UZS). A service can have **an own price per doctor** (consultations; doctors = active staff of non-system roles with `CONSULTATION_WRITE`; no general price: every ticked doctor has their own). Lab and other services: one price for all. Services can be deactivated or soft-deleted; visits will copy name and price, so past visits never change. **Discount types** (name + 1–100 %), created by the Admin; Reception picks one per visit from a list (no document number). Percent discount rounds half up to whole sum. Every change audited. |
| `agents` | referral agents managed with `AGENT_MANAGE` (Admin): name, optional phone, **fixed fee per paid referred visit** (UZS), notes, active. Reception reads the list to record who referred a visit; the visit will copy the fee, the Admin report sums fees owed and payouts. Soft delete, audited. |
| `visits` | a visit groups services ordered for one patient; name, price, the visit's single discount and the agent fee are copied at ordering. Reception (`VISIT_CREATE`) orders, a consultation needs a doctor (doctor's own price); `VISIT_EDIT_UNPAID` cancels only unpaid services (reason required) and changes the discount (re-prices unpaid services only); the agent is fixed after the first payment. **Doctors, lab and nurses get only paid services or those the Admin allowed** (`EMERGENCY_ALLOW`, reason required, the amount stays owed) — enforced by the server. Publishes `VisitItemsPaid`. Each visit gets its **number of the day** (`day_no`, from 1 at midnight Tashkent time, an atomic per-branch counter `visit_day_counter`). The 80 mm registration check prints it large, the visit number as a Code 128 barcode, and, if the Admin set **Settings → map link** (`mapUrl`, http(s) only), a QR code of the clinic's place on the map. |
| `cashier` | basic cashier (`PAYMENT_ACCEPT`): list of visits with unpaid services, pay chosen services in cash, card or transfer; the visit row is locked so a service is paid once, and the total the cashier saw must still match (409 `payment.amount_changed`). Immutable payment with copied lines and a receipt number; 80 mm receipt printed from Chrome with the clinic's receipt texts (`/settings/print`). Shifts (X/Z), refunds (Admin) and the debts list come in M5. |
| `queues` | queues set up by the Admin (`SETTINGS_MANAGE`): name, 1–2 letter prefix, room, optionally a doctor; services without a doctor are listed in one queue each. On payment (same transaction, `VisitItemsPaid`) every paid service is routed — the chosen doctor's queue first, otherwise the service's queue — and **one ticket per room** gets the day's next number (Tashkent date, restarts daily, atomic counter): `K-001`, `L-015`. The cashier prints one 80 mm slip per room plus the money receipt, each on its own page so the printer cuts between them. Queue screen: today's tickets in number order, "seen" toggle (audited); doctors call by the number on the slip, no TV or calling system. Services with no queue get no slip. Visibility (server-enforced): registration (`VISIT_CREATE`) and the Admin see every queue; doctors, lab and nurses see room queues and their own doctor's queue, never another doctor's queue or its patients (reads as not found). |
| `patients` | patient card (card number from a sequence, names, gender, birth date, phone required, address, notes), soft delete (`PATIENT_DELETE`, Admin), audit on every change. One search box over every patient, whatever the visit filters (with dates alone, the page also lists the patients registered on those days, visit or not, and every patient row shows its registration date: owner, 2026-12-19;  `GET /api/v1/patients?registeredFrom=&registeredTo=`): up to 6 digits = card number or, from 3 digits, any part of a phone (owner, 2026-12-19: the last digits "7577" must find the patient; a card match comes first), 7+ digits = phone, otherwise name in Latin or Cyrillic (`NameNormalizer` + `pg_trgm`). Duplicate warning (same name + birth date, or same phone + similar name) while typing and again on save (409 `patient.possible_duplicate` with candidates); Reception may confirm "different person". No merge (owner's decision). Medical staff opening a card is audited (`patient.viewed`, once per person and patient per 30 minutes). |

Web: keyboard-first patients screen (type → ↑/↓ → Enter, F2 = new patient), patient page with a visits-history placeholder.

Patients screen filters (owner, 2026-12-16: "search in the patients page and filters like paid/unpaid, by date, by
price"): staff with `VISIT_CREATE` or `PAYMENT_ACCEPT` get a filter bar — days (today, last 7 days, this month, or
from/to, Tashkent calendar days), paid / unpaid, amount from/to (the visit's total after discount, without cancelled or
refunded services) and order (newest, oldest, amount). The bar is open and set to today when the page opens (owner,
2026-12-17). While the search box is empty and a filter is set, the list shows the matching **visits** (date, visit
number, patient, services, total, paid or the amount still owed); typing searches all patients as before, so a
returning patient is always found. Enter or a click opens the patient. `GET /api/v1/visits/search` (same permissions, so doctors, lab and nurses never get unpaid
visits); text search goes through `PatientQueries.matching`.

Price list departments (owner, 2026-12-17: "consultations, lab tests and other services are mixed up"): each group sits in one department: **Konsultatsiyalar** and **Laboratoriya** are built in, the Admin adds others (Fizioterapiya, UZI, ...; `service_department`, `GET/POST/PUT/DELETE /api/v1/catalog/departments`, only an empty one can be deleted); a group in none is listed under "Boshqa xizmatlar". `service_group.area` (LAB, CONSULTATION, DEPARTMENT + `department_id`); a group the lab prices a section in is always LAB (`LabPriceList.category`; V38 starts the groups already linked to a lab section there). The menu's "Narxlar" opens a dropdown of the departments plus the discounts (`/prices?d=LAB|CONSULTATION|OTHER|<id>|discounts`); a new service in Konsultatsiyalar starts with an own price per doctor. Reception's service picker shows the departments with something to sell as tabs; typing still searches all of them.

M2 decisions (owner, 2026-11): consultation price differs per doctor, lab price is the same for everyone; one queue per
doctor/room with daily ticket numbers; pay first, then the patient appears in the queue (basic cashier in M2: take
payment, receipt; shifts, refunds and debts in M5); one discount per visit chosen from the Admin's list; no automatic
repeat-visit price (the doctor orders a new service at full price); referral agents managed by the Admin with a fixed
amount, totals in the Admin report; printing from Chrome (80 mm receipt / A4) until printer models are known; no TV
screen for now (doctors call by the number on the slip); one slip per room plus one money receipt; doctors' and lab's opening of patient cards is audited.

Doctors per consultation (owner, 2026-12-19: "both support and doctors were added; the Admin will choose manually"): a
per-doctor service has a list of doctors the Admin ticks in Narxlar (`service_doctor`, `doctorIds` on the service), each
with an optional own price. Reception's doctor list for that service shows only them, and the server refuses any other
(`catalog.doctor_not_assigned`); a per-doctor service with nobody ticked is not offered at Reception and is marked
"Shifokor tanlanmagan" in the price list. Who can be ticked: active staff allowed to write consultations. Existing
consultations started with nobody ticked (owner's choice, V39); own prices of a doctor not ticked are kept and apply
again once they are ticked.

No general consultation price (owner, 2026-12-23: "there should not be a general price but per doctor ... make it
mandatory to choose the doctor for consultation because we need to calculate the salary of the doctor"): a per-doctor
service has no base price (`price` is stored as 0 and ignored on input); each ticked doctor needs their own price
(`catalog.doctor_price_required` on `doctorPrices.<staffId>`). Every service in a Konsultatsiyalar group is per-doctor,
so Reception must always choose the doctor (`catalog.consultation_needs_doctors` on a flat-priced service there, or on
moving a group with flat-priced services into Konsultatsiyalar). Price lists show a consultation as the range of its
doctors' prices.

## 9. M3 as built — doctor's conclusions

Owner's decisions (2026-11): free-text conclusion inside a fixed printed layout (letterhead, title, patient, date, doctor and
signature); no ICD-10 codes (clinics do not report them); doctors do not order services — the patient returns to Reception.

| Module | Contents |
|---|---|
| `conclusions` | one conclusion per paid (or Admin-allowed) service; a service ordered with a doctor is concluded only by that doctor (`CONSULTATION_WRITE`). The author edits it on the same Tashkent day; afterwards corrections are dated, signed notes (the original text never changes). Doctors and nurses read the patient's history (`MEDICAL_HISTORY_VIEW`), Reception reads and reprints for the patient (`RESULTS_HANDOVER`). Each doctor's own text templates. Author's signature image served for printing. Audited. |

Printed conclusion: logo and clinic details from Settings, accent rule, title and date, patient box (name, card, birth date and age, sex), text, notes, doctor's name with signature image over a line, place for the stamp, footer.

Web: "Xulosa yozish" on the doctor's paid services → editor (title from the service, free text, own templates inserted at the
cursor) → A4 print on the clinic letterhead; conclusions history on the patient page with print, same-day edit and notes.

## 9a. Naznacheniya (prescriptions), 2026-12

Owner's decision: doctors write prescriptions as rows inside the conclusion — medicine · dose · how often · days ·
note (only the name required, up to 30 lines). They follow the conclusion's rules (author, same day; later only
notes) and print as a table under the text on the letterhead. A conclusion needs text **or** at least one line.
Typing a medicine the doctor prescribed before suggests it (only their own, `GET /api/v1/conclusions/prescriptions`)
and fills the empty fields from the last use. No drug database ships with the program: names are the doctor's own.

## 10. Printing

Printing goes through Chrome's print dialog, which lists every printer connected to that PC and remembers the last one.
A web page cannot list printers itself; choosing printers once inside the program (receipts → thermal, A4 → laser) and
printing without the dialog needs the **Print Agent** on PCs with printers (planned with the installer, M9).
Receipts and room slips can be reprinted from the visit ("Cheklar", cashier and Reception); copies are marked **NUSXA**
and every reprint is audited (`payment.reprinted`). No fiscal receipts for now (owner, 2026-11).
Every A4 document (lab results, conclusions) prints the clinic's **address and phone** from Settings in the letterhead,
and again in the footer line (owner, 2026-12-23). They print only once they are filled in under Sozlamalar.

## 11. M4 as built so far — laboratory forms

Owner's decisions (2026-11): the lab creates its own result forms; ranges can differ by sex, age and state (pregnancy
etc.); results typed by hand, no barcodes or analyzer link yet; "Tayyor" makes results visible to doctors and printable
by Reception. The program ships with **no medical values**.

Form editor (2026-12, after the owner showed the lab's current form): a table like the lab's paper form — indicator ·
unit · whom the norm is for ("Erkak", "Ayol · Homiladorlik, 2-trimestr", "1–14 yil") · norm typed as text
("130 - 160", "≤ 5", "manfiy"). Extra norm lines per indicator for other groups; critical limits via the same dialog.
Rows can be pasted from Excel (name, unit, whom for, norm; one-cell lines become headings; repeated names add norms).
Result entry and the printout show the same columns; the chosen norm comes from the server (`normalRange`). Typed
digits are never rounded away when printed.

Printed result (2026-12, after the owner's sample form): a patient table (name, birth date / sex, card, test and
result dates), the test title, then indicator · result · norm · unit; the norm column lists every group's
norm ("Erkak 130–160; Ayol 120–140"), numbers are printed with a decimal comma, and a row keeps at least as many
decimals as its norms use. "Tanlov" answers are typed in one line and the normal ones are clicked. The lab section is
not printed (owner's decision, 2026-12-12: it is for the lab and doctors only), nor is the sample-taken time (kept on
record and on the entry screen). The clinic's address and phone come from
Sozlamalar and print in the letterhead only when filled in.

One print per section (owner's decision, 2026-12-15): the patient page groups lab results by visit and lab section
with one Print button per group; the page holds the patient table once, each ready test under its own title, and a
signature line per lab worker who made one ready. The entry screen still prints its own result.

A4 printouts (all of them) use a zero page margin so Chrome/Edge print no header or footer (page address such as
"localhost:8081", date, title); the document keeps 15 mm margins itself, repeated on every page (owner's request,
2026-12-12). Older browsers or Firefox may still print them: untick "Headers and footers" in the print dialog.

Work list stages (owner's request, 2026-12-12): tabs above the list — **Hammasi**, **Yangi** (sample not taken),
**Namuna olingan** (sample taken or values being entered, not ready) and **Natija tayyor** — with counts, combined with
the section filter. Derived on the client from `status` and `collectedAt` (`features/lab/workStage.ts`).

Result types in the form editor (2026-12, following common LIS practice: numeric with low/high limits, a value
list with answers marked normal, free text with a written normal result): **Raqam** — norm as two fields, from and to
(per group: sex, age, state); **Roʻyxatdan tanlash** — the lab writes the answers once (one per line, or a ready list
such as "manfiy / + / ++ / +++") and ticks the normal one(s); unticked answers are flagged; **Musbat / manfiy**;
**Matn** — free text with a "normal result" text (`FormRow.normalText`) printed in the norm column; **Sarlavha**.

Staff passwords (owner's decision, 2026-12): at least 4 characters on the clinic server (LAN only, login throttled);
the internet-facing Vendor Platform keeps 8.

Lab sections (2026-12): the lab creates its own sections (IXLA, IFA, Gematologiya, ...) under Laboratoriya → Boʻlimlar
(`LAB_TEMPLATES_MANAGE`); each form belongs to at most one section. The work list filters by section (each lab PC
remembers its choice), and the forms list is grouped by section; the section is not printed on the result. A
section that still holds forms cannot be deleted (`lab.section_in_use`); switching it off keeps existing forms.

One form, many services (owner's decision, 2026-12, after reviewing the lab's price list where every analyte — ALT, AST,
glucose — is priced on its own but filled in on one shared form): a linked service fills either the whole form (a
panel such as a complete blood count) or only chosen rows (ALT → the ALT row of "Biokimyo"). "Link by name" links every
row to the free service with the same name (Latin/Cyrillic look-alikes match). Paid services of **one visit** that use
the same form become **one result**: one line on the work list, only the ordered rows (each under its heading), one
printed page. A service paid later in the same visit joins that result while it is not ready (the entry screen must
reload: version conflict); after "Tayyor", or when the form changed since values were first saved, a new result
starts. Rows removed from a form never hide an ordered test: with none of its rows left, the whole form is shown.
Headings are "Sarlavha" rows; "Boʻlim" is only the lab section (IXLA, IFA...).

Tubes and sample collection (owner's decision, 2026-12: "the patient gives blood once"): the lab names its own tube
types under Laboratoriya → Probirkalar (name + cap colour; the colour is only a visual aid, no medical defaults) and
picks one per form. **Namuna olish** (`SAMPLE_COLLECT`, Lab and Nurse role templates; V34 adds it to existing Lab and
Nurse roles) lists each paid patient with the open tests grouped by tube — ALT, AST and glucose in one serum tube, the
blood count in another — so one needle fills every tube. "Olindi" marks every test in the tube (time and person,
audited); "Hammasi olindi" does the whole visit; a mistake can be undone while the lab has not started (`lab.sample_in_work`).
A test paid after its tube was taken needs a tube of its own and is listed again. The work list marks tests whose
sample is not taken, without blocking them: when the lab draws the sample itself, entering values marks it taken. The
entry screen shows when the sample was taken and by whom; the printed result does not (owner's request, 2026-12-12).

Tube labels (owner's request, 2026-12-13: "a little paper on the tube: surname, first letter of the name, a barcode unique
per category"; changed the same day to match the owner's current lab system): "Olindi" / "Hammasi olindi" opens the labels
of the tubes just taken, Enter prints; the tag button on a taken tube reprints. **One number per physical tube**: per visit
and tube type, taken together (`lab_result.sample_no`, V37, sequence from 100001, never reused); forms without a tube type
are numbered per section, since nothing says they share a container. A tube that serves several sections prints one
label per section, all with the same number: a serum tube for Biokimyo and IFA gets two labels with one barcode, so the
nurse never sticks two different numbers on one tube. A number once given never changes: a reprint shows the same one;
a retake clears it for that result, so the new tube gets a new number while the other sections stay on the old tube.
One barcode per section (owner's decision, 2026-12-15, after Bioximiya's three tests of one visit got three numbers
because each was marked taken when its values were entered): forms without a tube type share one number per patient,
day (Tashkent day the sample was taken) and section, whenever their samples were marked taken, also for a test paid
later and for tests of several visits of that day (owner, 2026-12-17, after one patient's two visits a minute apart got
two TORCH numbers); tests of another section get their own number; only a retake gets a new number. Forms with a tube
type share one number per patient, day and tube type. The patient's results of the last week are locked while numbers
are given (`LabResultRepository.lockPatient`).
Label, as the owner's current labels: the first name in full, large; Code 128 barcode (26 mm wide, centred, so scanners
get their blank margin) with the number under it; **section** (bold, the only difference between the labels of one tube)
· tube, date and time taken; the patient as surname and initials ("Amonov A. K.") and the card number. No material line (owner's choice). Numbers are on
the work list too. The lab scans a label (or types the number) on the work list: one analysis opens, a tube shared by
several forms or sections lists them (`GET /api/v1/lab/history?sampleNo=`).
Labels are 40 x 30 mm (owner, 2026-12-23: "barcode is size 30x40"), thermal, 203 dpi (checked: the barcode decodes at
that resolution); the barcode is 26 x 13 mm. The label printer's driver needs the same paper size. Printing goes through the browser dialog until the
Print Agent exists.
**Paper orientation** (owner, 2026-12-23): the labels dialog offers "Yotiq (40×30)" or "Tik (30×40)", because the lab has
label paper both ways. Portrait prints the same label turned a quarter turn clockwise onto a 30 x 40 mm page. Each
computer remembers its own choice in the browser (`clinic.labelOrientation`), as each has its own printer and paper.

Lab categories and prices (owner's decision, 2026-12-12: "reception sees Bioximiya, clicks it and sees ALT, AST"; the
lab sets its own prices): every lab section is also a price-list group of the same name (V35 links existing sections,
reusing a same-name group). The lab prices its forms itself in the form editor with `LAB_PRICES_MANAGE` (new; in the
Lab role template, V35 adds it to existing Lab roles; the Admin can take it away; `PRICE_LIST_MANAGE` also works), per
form: **Butun shakl** — one service and price for the whole form (a blood count), or **Har koʻrsatkich** — a price per
row (ALT, AST...; a price on a heading prices the rows under it). The services are created, renamed and switched off
by the server in the section's group (`catalog.api.LabPriceList`, audited as by the lab), so nobody makes a separate
service to link. The lab chooses per form again (owner's decision, 2026-12-19, showing the clinic's paper price list:
Albumin 25 000, Glyukoza 30 000 … each on its own, a blood count or coagulogram as one price; this replaces "one price
per form" of 2026-12-15/16): the form editor has **Butun shakl — bitta narx** and **Har bir koʻrsatkich — oʻz narxi**
(a "Narx" column in the rows; a row left empty is not sold on its own). Tests of one form ordered together are still
one result, one barcode and one print. A form linked by hand to several services shows no price until the lab enters
one. Switching between the two ways, the services the form no longer sells leave the price list
(`LabPriceList.retire`: soft delete when never priced, otherwise off sale; past visits keep their own copy).
A form linked by hand to one service for the whole form shows that service's price and keeps the service when priced.
`add-lab-forms` and `lab-forms.json` price each form as the paper price list does (owner, 2026-12-19): `"price": "FORM"` one test, `"price": "ROWS"` one test per row marked `"price": true`, all at 0; forms are saved switched on, so a test goes on sale once the Admin types its price. The lab runs its part itself (owner,
2026-12-17): the first real price of a form nobody had priced switches the form on (the editor ticks "active" as the
price is typed), so its test is on sale at once; a priced form the lab switched off stays off when only its price
changes. `activate-priced-lab-forms.bat` switches on, through the API, every form already priced but still off. `lab-per-test.bat` (owner, 2026-12-19, with the paper price list) switches the forms listed in `price-lists/lab-per-test.json` (Biokimyo, Gormonlar, Onkomarkerlar, TORCH, Ekspress-test, Revmoproba) to one test per row, or per listed heading (Bilirubin; each TORCH infection), every new test at price 0 and off sale until the Admin types its price; prices already set stay. A form created switched on
under a section with no service linked by hand is its own test at once (a form saved switched off becomes one when it
is switched on unpriced, or gets the services of its first pricing) (owner's
decision, 2026-12-15): one whole-form service in the section's category, price 0 and off sale until the Admin
(Narxlar) or the lab sets its price (a same-name service already in the category is linked unchanged); an edit of the
form never puts a price-0 test on sale. Forms linked by hand before stay as they were until the lab prices them. Ordering on Reception
shows the categories as an accordion: a click opens the category's services in place, a second click closes it (owner's
request, 2026-12-12); typing searches everything.

Forms with columns (2026-12-12, from the lab's blanks): a form may have 2–8 columns (smear from 3 points: Uretra /
Vagina / Servikal; titres 1:50 … 1:600; Zimnitsky). Such a form has only heading and text rows; each text row has a
norm per column and is filled cell by cell, and printed as a table.

Default result (owner's request, 2026-12-12: smear results are "abs" unless something is found): a text row may have a
default (`FormRow.defaultText`, up to 200 characters). A new analysis (status WAITING, also after a retake) opens with
it in every empty cell; the lab changes only what it found. Once values are saved, the lab's own text is kept.

History (owner's request, 2026-12-12: "a result from 6 months ago"): Laboratoriya → **Tarix** (`LAB_WORK`) finds results
by the day they arrived (calendar, ◀ ▶) or by patient, any status (`GET /api/v1/lab/history?date=` or `?patientId=`);
the day or patient stays chosen after opening a result.

Cancel and retake (owner's request, 2026-12-12): the lab (`LAB_WORK`) can **cancel** an open analysis or send it to
**retake** (new sample), each with a reason (required, up to 500 characters, audited). A cancelled result is closed:
it shows on the work list for that day with the reason and cannot be edited (`lab.result_cancelled`); the payment is
not changed (a refund is a cashier action). A retake clears the values and the sample time, so the tube appears
again under Namuna olish with the reason; the reason stays on the result. A **ready** result can also be sent to
retake (owner, 2026-12-17: a doubtful result is redone on a new sample; button next to "Tuzatish"): it stops being
ready, so doctors and Reception no longer see it until the new one is ready; the dropped values stay in the audit row.

The clinic's own Word blanks were turned into 19 draft forms (outside the program, in a script the clinic runs with
its own login); the program still ships no medical defaults.

| Module | Contents |
|---|---|
| `lab` | result forms (`LAB_TEMPLATES_MANAGE`, now in the Lab role template): rows of kind header / number / choice / positive-negative / text; number rows carry reference ranges qualified by sex, age (days, months, years; upper bound exclusive) and physiological state (pregnancy trimester, cycle phase, postmenopause, custom label), kind normal or critical (partitioning as in CLSI EP28 / HL7 FHIR `ObservationDefinition.qualifiedInterval`). The most specific matching range is used; critical limits are checked first; with no matching range the value is printed without a norm, never guessed. Changing rows stores a new version (results keep theirs). A price-list service has at most one form, which it fills whole or in chosen rows; one result per form and visit. Audited. |

Results: paid (or Admin-allowed, `VisitItemsAllowed`) services with a form appear on the lab work list (merged per form and visit) in the same
transaction. The lab (`LAB_WORK`) saves values validated against the form version, picks the patient's state when the
form has state ranges (norms preview for that state), and presses "Tayyor"; afterwards corrections need a reason, are
audited and printed. Norms and flags are computed on the server; the entry screen marks ↑ ↓ live with the bounds the
server chose. Doctors, nurses and Reception (`RESULTS_HANDOVER`) read ready results only.

Web: "Laboratoriya" → work list ("Ishlar") and forms ("Shakllar"); result entry; "Tahlil natijalari" on the patient
page; A4 printout on the shared letterhead (values outside the norm bold with ↑/↓, ↑↑/↓↓ for critical, the norm used,
the patient's state, the lab worker's signature).

## 12. M5 as built — cashier shifts, expenses, refunds, debts

Owner's decisions (2026-11): no "pay later" (the only debts are the Admin's emergency allowances); refunds only by the
Admin, whole service, always given back in **cash from the drawer**; cashiers work in shifts; cashiers record cash
expenses (recipient = a staff member or anyone else, mandatory comment, amount).

| Part | Contents |
|---|---|
| Shift | `SHIFT_MANAGE`: open with the opening cash (change money, 0 by default); one open shift per cashier; payments need an open shift and are row-locked against closing. X report = live totals; closing (Z report) compares counted cash with **opening + cash payments − refunds paid out − expenses**, stores the difference and locks the shift. Admin (`REPORTS_VIEW`) lists every cashier's shifts by period and reprints any X/Z report. |
| Expenses | in the open shift; recipient from the staff list or typed in, amount, mandatory comment; audited. |
| Refunds | Admin (`REFUND`) approves for one paid service with a reason → the service becomes **REFUNDED** (no longer counted or visible to medical staff) → the cashier gives the cash back from an open shift ("Pul berildi"), which subtracts it from that shift. |
| Debts | `DEBT_VIEW`: services allowed by the Admin before payment and still unpaid, with patient and total. |

Every action is in the audit log with who, when and where (computer address and browser).

Split payment (2026-12): one payment can be paid partly in cash and the rest by card or transfer (`payment_part`, V25;
`payment.method` = `MIXED`). Shift X/Z totals, period reports and the expected cash in the drawer add up the parts; the
receipt lists each part. Changing the type afterwards is only offered for single-method payments.
On screen ("Boʻlib", owner's clarification 2026-12-12: "100k = 50k cash + 50k card", never a part left owed): the cash part
is typed, the rest's method is chosen with buttons (Karta / Oʻtkazma) next to its amount, the total shows the split
("Naqd 50 000 + Karta 100 000") before and after accepting. Doctors and the lab see a service only once fully paid.

Payment method correction (2026-12): the Admin (`PAYMENT_CORRECT`) changes a payment's method with a reason while
the cashier's shift is still open (the Z report of a closed shift was counted and signed, so it stays as printed).
Shift and period totals follow the payment's current method; every change is kept in `payment_correction`, shown
under the receipt in "Cheklar" and audited. Changing the *amount* of a taken payment is not built: open question.

## 13. Backups

| Topic | As built |
|---|---|
| Schedule | every night at 02:30 Asia/Tashkent (`clinic.backup.cron`), plus "Hozir zaxiralash" (Admin, audited) |
| Tool | PostgreSQL's `pg_dump --format=custom --no-owner --no-privileges`; the password goes through `PGPASSWORD`, never the command line. **The tool must be the same major version as the server or newer** (a v16 `pg_dump` refuses a v17 server), so the installer ships it from the same PostgreSQL build. The installer sets `clinic.backup.command` to its own bundled `pg_dump.exe`. |
| Where | `clinic.backup.directory` — on clinic servers the second SSD. Files `medclinic-YYYYMMDD-HHmmss.dump.enc` (encrypted, §13a); written as `.part` and renamed only on success; SHA-256 stored. |
| Second copy | optional `clinic.backup.mirror-directory` (env `CLINIC_BACKUP_MIRROR_DIRECTORY`): a USB disk, second physical disk or network share. Each encrypted file is copied there with the same retention; the outcome is shown per run. |
| Retention | Admin setting (3–365 days, default 30); the newest 3 files are always kept. |
| Monitoring | history of runs (status, size, error); the Admin sees a banner when there is no successful backup for 36 hours. |
| Offline copy | the Vendor Platform runs on the same server for now, so an "offsite" upload would add nothing. Once a week staff copy the newest file to a USB disk that is then **unplugged** — the only protection against ransomware that deletes everything the server can reach. |

### 13a. Backup encryption (2026-12)

Goal: a backup is useless to anyone who steals it **or takes over the clinic server or the platform**.

- Public-key encryption: the server stores only a public key (`backup_settings.public_key`) and can encrypt, never
  decrypt. The private key is the owner's **recovery key** (`MCRK-` + 55 letters, with a typo checksum), shown once
  to the Admin on the Backups page, printed on an A4 sheet and kept away from the server. It is never stored, logged
  or audited (only its fingerprint is).
- Construction (standard parts only): X25519 with a fresh key per file → HKDF-SHA256 → AES-256-GCM over 1 MiB chunks
  with a counter nonce and a last-chunk flag (STREAM). A file cannot be read, changed, reordered or cut short without
  detection. `pg_dump` writes to stdout and is encrypted on the fly: the plain dump never touches a disk.
- No key, no backup: until the key is created every run fails with `backup.no_key` and the page shows a red card.
- Replacing the key needs the current recovery key, so someone inside the Admin account cannot switch future backups
  to a key of their own. A **lost** key is replaced only on the server itself:
  `update backup_settings set public_key = null, key_created_at = null;` (psql), then create a new key in the UI.
  Backups made with the lost key stay unreadable.
- "Kalitni tekshirish" lets the owner confirm the paper key opens the backups (nothing stored; audited as checked).
- The web app never serves backup files; the backup folder, mirror folder and pg_dump path are server config only.
- Limits (honest): whoever controls the server already sees the live database; encryption protects the backups
  themselves (stolen disk/USB, copied folder, leaked mirror). Deleting backups is countered only by the unplugged USB.

**Decrypt (vendor, any PC with Java 21+):**
`java -cp clinic-server.jar -Dloader.main=uz.medclinic.clinic.backup.application.BackupDecryptKt org.springframework.boot.loader.launch.PropertiesLauncher medclinic-….dump.enc medclinic-….dump`
— asks for the recovery key on the console, writes the plain dump, refuses a wrong key or a damaged file. Verified with
a real PostgreSQL 17 `pg_dump` → encrypt → decrypt → `pg_restore --list`.

**Restore (vendor only — replaces all current data):** decrypt as above, stop the Clinic Server service; then
`createdb -U <user> clinic_restored` and `pg_restore -U <user> --no-owner -d clinic_restored medclinic-….dump`; check it;
then rename databases (or point `DB_URL` at the restored one) and start the service. Verified with PostgreSQL 17: a dump
made with the program's arguments restores into an empty database with the data intact.

## 14. M6 as built — inpatients

Owner's decisions (2026-11): no Admin approval for admission — Reception admits, the cashier takes payment as for any
service; doctors and nurses see an inpatient **after payment** (a paid bed-day) like every other service, or earlier if
the Admin allows it; the bed-day changes at **12:00** (morning arrival counts from noon, every started 24 h is a day,
minimum 1); the patient buys all medicines — the clinic bills bed-days and its normal services only; doctors write
free-text instructions, nurses add short notes.

| Part | As built |
|---|---|
| Wards | Admin (`SETTINGS_MANAGE`): name, number of beds and the **price per bed-day typed in the ward** (owner, 2026-12-19: "set one price in its settings, don't add services there"). Occupied beds cannot be removed. Billing still goes through a service, which the server keeps per ward (`catalog.api.WardPriceList`) in a hidden price-list group (area `INPATIENT`, V40): Narxlar, Reception and the catalog API never list or edit it. A ward made before keeps its Narxlar service until it is saved again; saving moves that service into the hidden group (a service two wards shared is split). Each stay keeps the service it was admitted with (`stay.service_id`), so a ward's new price applies to days billed from then on and never mixes up a stay's days. |
| Stay | Reception (`VISIT_CREATE`): admit to a free bed with N days billed now (a visit of its own), add days, discharge. One patient per bed, one current stay per patient. |
| Bed-days | ordinary services on the stay's visit → paid at the cashier, on receipts, refundable, in shift reports. Discharge counts the days used (noon rule): missing days are billed, unpaid extra days are cancelled (reason code `STAY_DISCHARGED`), paid extra days stay paid (Admin refunds if needed). |
| Floors | Admin adds floors (`ward_floor`: name, order; V43; `GET/POST/PUT/DELETE /api/v1/inpatient/floors`), then rooms (wards) on each (`ward.floor_id`). Owner, 2026-12-23: "they add a floor and then add rooms to it, the floor, its rooms, and below it the next floor". Only a floor with no rooms can be deleted (`floor.not_empty`). Wards made before have no floor and show under "Qavat tanlanmagan" until the Admin picks one. |
| Board | floor by floor in their order: the floor name, then its rooms as cards in rows (each room lists its beds), then the next floor; Reception and cashiers see all stays, medical staff only stays with a paid (or allowed) bed-day. |
| Notes | doctors' instructions (`CONSULTATION_WRITE`), nurses' notes (`INPATIENT_WORK`), dated and signed, audited. |
| Doctor | Reception may choose **the doctor who sent the patient in** at admission, or leave it empty (owner, 2026-12-23), and can set, change or clear it later, also after discharge (`PUT /stays/{id}/doctor`, audited `stay.doctor_changed`; `stay.doctor_id`, V41). Any active staff member with `CONSULTATION_WRITE` can be chosen. That doctor earns their **inpatient pay rule** on the stay's paid bed-days (§21). |

## 15. M7 as built — reports

Owner's decisions (2026-11): a doctor is paid **either a percentage or a fixed sum** per paid service (set by the
Admin per doctor); agents are not paid through the system, but the report **calculates what each agent is owed**
(fixed fee × paid referred visits). A Telegram report bot for Admins comes later.

| Part | As built |
|---|---|
| Period | Tashkent calendar days, inclusive; presets today / yesterday / this week (Monday) / this month / last month, or any range. |
| Totals | income by method (cash, card, transfer), gross vs discounts, refunds, cash expenses, net = income − refunds − expenses, visits, patients served, new patients. |
| Tables | by day; by service (count, gross, discount, paid); by doctor (paid services, paid amount, rule, earnings); by agent (paid visits, owed). Refunded services are excluded everywhere. |
| Doctor pay | `PERCENT` of the amount the patient paid (after discount, rounded half up) or `FIXED` UZS per paid service; edited from the doctors tab (`PRICE_LIST_MANAGE`), audited. A doctor without a rule shows "not set" and earns 0. |
| Excel | `GET /api/v1/reports/export` — the same figures, one sheet per table, headers in the user's language. |
| Access | `REPORTS_VIEW` (Admin by default). Reports read only paid lines stored with the payment (service, group, doctor), so later price-list edits do not change past reports. |

## 16. Operations (2026-12)

Owner's request: the clinic has an operating theatre; at least plan and record operations.

| Part | As built |
|---|---|
| Operating rooms | Admin (`SETTINGS_MANAGE`): add, rename, switch off; a room with planned operations ahead cannot be deleted. |
| Plan | Reception (`VISIT_CREATE`) or a surgeon (`OPERATIONS_WORK`): patient, procedure, date/time and length, room, surgeon, assistants (names), anesthesiologist, anesthesia type, note. One operation at a time per room (overlaps refused, `operation.room_busy`). |
| Close | The surgeon (`OPERATIONS_WORK`) marks it done with the actual start/end and the protocol; the protocol can be corrected on the same day by the surgeon; afterwards it is a record. Cancelling needs a reason. Everything is audited. |
| Print | A4 protocol on the letterhead with the surgeon's signature. |
| Roles | New role template **Jarroh / Surgeon** = doctor + `OPERATIONS_WORK` (new clinics; existing ones can add the permission to a role). |
| Payment | Unchanged: Reception orders the operation's price-list service and the cashier takes the money. |

## 17. Telegram reports (2026-12)

The Admin connects the clinic's own bot (token from @BotFather; checked with Telegram, stored AES-GCM encrypted with
the local secret key, never shown or logged again). Anyone with `REPORTS_VIEW` links their own Telegram with a
one-time code (15 minutes, `/start CODE`); access is re-checked before every message (deactivated or demoted staff stop
receiving). A daily summary goes out at the chosen time (default 21:00 Tashkent, sent late if the server was off);
`/bugun`, `/kecha`, `/oy` answer on demand. Private chats only.

Privacy: only totals leave the clinic (income by method, discounts, refunds, expenses, net, visit/patient counts, top
5 services) — never patient names or data. Network: the clinic server needs outbound HTTPS to `api.telegram.org`
(short polling every 5 s; no inbound port). Exception to "no user-facing text in the backend": bot messages have no
screen of ours to translate codes, so they live in `resources/telegram/<lang>.properties` (uz-Latn, uz-Cyrl, ru).

## 18. Security review (2026-12)

Checked across both apps:

| Area | State |
|---|---|
| Permissions | Every endpoint checks a permission (method or controller level); public ones are login/CSRF/me, the login-page settings and logo, first-run setup (refused once done), device API (device credential) and pairing claim (rate-limited). |
| Data scoping | Doctors see only paid services, their own and room queues; lab work only for the lab; reports only with `REPORTS_VIEW`. |
| SQL | All values are bound parameters; dynamic SQL uses fixed fragments only. |
| XSS / browser | React escaping, no raw HTML; CSP `default-src 'self'`, `frame-ancestors 'none'`, same-origin referrer; uploads accept PNG/JPEG by content only (no SVG). |
| Sessions | CSRF (SPA mode), HttpOnly cookies (Secure in production), idle + absolute timeouts, screen lock on shared PCs. |
| Passwords | Delegating encoder (bcrypt); clinic min 4 (owner's decision), vendor min 8; login lock after 5 failures per login / 20 per IP for 15 min. |
| Secrets | Vendor device token and Telegram token AES-GCM encrypted with a local key file; never logged; errors return codes only, no stack traces or messages. |
| Logs | No patient data or secrets in log lines. |
| Fixed now | Vendor API description (`/v3/api-docs`) was public on the internet-facing platform → off unless enabled; clinic license status showed clinic name, plan and user limit before sign-in → state only. |

Handled by the installer (§22): HTTPS on the clinic LAN (the clinic's own name-constrained CA, trusted once per staff PC);
PostgreSQL listening on localhost only; Windows firewall allowing the web ports from the local subnet only; the app
running as LocalService. Done in the app: encrypted nightly backups with an offline recovery key (§13a);
client addresses from the connection only (`forward-headers-strategy: none`: no proxy in front, so a LAN computer
cannot fake `X-Forwarded-For` to dodge the per-computer login limit or change the audit log). Still open: the secret
key file protected with DPAPI on top of the NTFS ACL; short passwords → keep the lockout, consider alerting the Admin (Telegram) on repeated lockouts;
dependency updates.

## 19. Owner dashboard (2026-12)

For `REPORTS_VIEW`, the home page starts with: today's income (with % against yesterday), today by payment type,
today's visits and new patients, occupied beds, today's operations; the month's income and net with a 30-day income
bar chart; the month's top 5 doctors and services by income. Refreshes every minute. Data: `GET /api/v1/reports/dashboard`
(reports module, using the cashier, inpatient and operations `api` interfaces).


## 20. Stock (consumables)

Kept deliberately simple: one list of items (name, unit, minimum), each with a balance that only movements change.

- **Kirim (in)**: quantity, optional unit price and "from whom / invoice".
- **Chiqim (out)**: quantity and, required, "to whom or where" (room, nurse). It never goes below zero (`stock.not_enough` with the balance left).
- **Sanoq (count)**: the quantity found on the shelf becomes the balance; the history stores the difference with a required reason.
- An item at or below its minimum is marked "Kam qoldi" (low), and the list can be filtered to low items only.
- Only an empty item can be deleted (`stock.not_empty`); an inactive item takes counts only. Names are unique per branch (`stock.item_exists`).
- Every change writes an audit row; each item keeps its last 200 movements with who and when.
- Permission `STOCK_MANAGE` (Admin by default; give it to a nurse or storekeeper role as needed). Patient data is not involved.
- Not included on purpose: automatic write-off per service, suppliers directory, batches/expiry dates. ASSUMPTION: add them only when the clinic asks.

## 21. Salary (2026-12)

- **Fixed monthly pay is the default**: each person has one agreed monthly amount ("Kelishilgan oylik"), 0 until the
  Admin sets it.
- **Paid for the days worked** (owner's decision, 2026-12-19, for a month someone joined or left part-way): the month's fixed pay = agreed × days worked ÷ days in the month (half up), counted
  from the registration date and stopping on deactivation; re-activation starts a new period. Employment periods are
  kept in `staff_employment` by a trigger on `staff`, so they cannot drift from the staff record. The sheet shows
  "days/days in month" under the amount when it is not a full month.
- **Resigned staff are deactivated or soft-deleted, never removed**: a database trigger refuses `DELETE` on `staff` and
  `staff_employment`, so their name stays on visits, payments, audit and salary history. The Admin's "Delete"
  (`DELETE /api/v1/staff/{id}?version=`, not oneself, not the last Admin, not the vendor's support account) sets
  `deleted_at` and deactivates: the account leaves the staff list, cannot sign in, and its login becomes free for someone
  new. The Admin may also change anyone's login (`PUT /api/v1/staff/{id}` with `login`); the person is signed out and
  signs in with the new one.
- **Optional share of services**, ticked per person: a percentage of what patients paid for their services, or a sum per
  paid service. It is the same pay rule the doctors' report uses (`doctor_pay_rule`), so both always agree; refunded
  services do not count.
- **Inpatient pay** (owner, 2026-12-23), separate from the share of services and set by the Admin per doctor
  (`inpatient_pay_rule`, V42): a percentage of each paid bed-day, or a sum per paid bed-day, of the stays where
  Reception chose that doctor as the one who sent the patient in (§14). Bed-days paid in the month count, refunded ones
  do not; they are never counted as the doctor's services. Changing the stay's doctor moves its days to the new doctor.
- **Per month**: bonuses (+), advances (−, already paid out) and fines (−). Advances and fines need a note. Entries
  are soft-deleted and audited with who/when.
- **Sheet**: Pay = fixed (for the days worked) + share + inpatient pay + bonuses − advances − fines; a negative total is shown as it is. Rows: all active
  staff (the vendor's account never), plus anyone who worked part of that month or still has money in it. Excel export in the
  Admin's language with a total row.
- **Months**: only the current and the previous month can be changed; older months are history; future months do not
  exist. The month comes from the server's clock, not the PC's.
- **Permission** `SALARY_MANAGE` (Admin by default) for reading and changing: pay is private.
- Shows only the agreed amounts: no tax/INPS withholding. Advances are not taken from the cash drawer automatically
  (the cashier records the cash expense as today).
- **No work-day accounting** (owner's decision, 2026-12-18): staff have a monthly contract; days off, holidays and
  sick leave are not tracked and never reduce the pay. Only a month someone joined or left part-way is counted by
  calendar days (above).

## 22. Windows installer (2026-12)

Staff computers install nothing: the server serves the web app; staff open its address in Chrome/Edge. The installer is
only for the one server computer.

| Topic | As built |
|---|---|
| Build | `deploy/windows/installer/build.ps1` on Windows (CI: `.github/workflows/windows-installer.yml`) → `MedClinicServer-Setup-<version>.exe`. Third-party parts are pinned with SHA-256 in `components.psd1`: Temurin JRE 21, PostgreSQL 17 binaries (bin/lib/share only), WinSW 2.12. A release build refuses an empty license keyring (`-AllowNoLicenseKeys` only for test builds). |
| Folders | Programs in `C:\Program Files\MedClinic` (`server\`, `pgsql\`); data in `C:\ProgramData\MedClinic` (`pgdata\`, `config\`, `data\`, `backups\`, `logs\`, `pre-update\`). |
| Services | `MedClinicDB` (PostgreSQL, NetworkService, `listen_addresses = localhost`, port 5432 or the next free one) and `MedClinicServer` (the app via WinSW, LocalService, restarts on failure, depends on the database). Both start automatically. |
| Power cut / crash | Both services start with Windows (no sign-in needed). Windows restarts either service after a crash (10 s, 30 s, then every 60 s; `Set-RestartOnFailure`, set by the installer as Administrator). PostgreSQL replays its log after an unclean stop; committed work is kept, an unfinished click is not. CI kills the app (back in ~22 s) and the database with its service process (back in ~15 s, crash recovery in the PostgreSQL log, data kept). Not covered: if only the PostgreSQL main process dies, its service (pg_ctl) reports a normal stop and Windows does not restart it (rare; a reboot or starting "MedClinicDB" fixes it). The machine itself must switch on when power returns: BIOS/UEFI "Restore on AC power loss" = On (name varies by maker), plus a UPS so most cuts never reach the server. |
| Database | Created with `--locale-provider=icu --icu-locale=und` (UTF-8): Cyrillic/Latin lower-casing and sorting work the same on every Windows language. Random passwords; the app's password is in `config\clinic.properties`, the superuser's in `config\db-admin.properties` (Administrators only). |
| Permissions | Data folder: SYSTEM and Administrators; the app account may read `config` and write `data`, `backups`, `logs`; only the database account may write `pgdata`. Accounts are set by SID, so Russian/Uzbek Windows works. |
| Network | **https** on 443 (else 8443), address `https://<server-ip>`; plain http (80, or the port an existing install used) only redirects to it (`clinic.tls.http-redirect-port`, `HttpsRedirectConfig`). Firewall rule allows the local subnet only. A desktop shortcut on the server; the finish page lists the addresses for staff PCs. A new install gets https; an existing one keeps what it had until setup.exe runs with `/HTTPS=on` (or `/HTTPS=off` to go back to http). |
| HTTPS certificate | `scripts\tls.ps1`. The server makes its own CA (LocalMachine\My, key not exportable, 10 years, **name constraints: only `localhost` and private addresses 10/8, 172.16/12, 192.168/16, 127/8**, so a stolen CA key cannot impersonate real websites) and a server certificate signed by it for `localhost`, 127.0.0.1 and the server's private IPv4 addresses (825 days) in `config\tls\server.p12`; no server key stays in the store. The CA is trusted on the server itself; for staff PCs `C:\Users\Public\Documents\MedClinic` holds `MedClinic-CA.cer` and `install-clinic-certificate.cmd` (run once per PC as administrator). The scheduled task *MedClinic certificate renewal* (SYSTEM, weekly and at startup) renews it under 180 days left or when the IP changed; the app reloads the file without a restart (`spring.ssl.bundle.jks.clinic.reload-on-update`). The login cookie is `Secure`. Give the server a fixed IP (DHCP reservation): a new IP is covered only after the renewal task ran. ASSUMPTION: Chrome/Edge accept 825-day certificates from a locally installed CA (the shorter limits are for public CAs); Firefox needs `security.enterprise_roots.enabled`. |
| Update | Run a newer setup.exe: the app stops, the database is copied to `pre-update\` (two newest kept), program files are swapped (old ones kept as `server.previous`), the app starts and migrates. If it is not healthy within 10 minutes, the copy and the old files are restored and the old version is started again. The PostgreSQL major version is never changed in place (the setup refuses). |
| Uninstall | Removes services, firewall rule, shortcut and programs; **never the data folder** (installing again reuses it). |
| Bulk price list and lab forms | On the server, as the Admin: `deploy\windows\add-services.bat` adds the non-lab services of `price-lists\services.json` (price 0, inactive until priced in "Narxlar"); `add-lab-forms.bat` adds the lab sections and result forms of `price-lists\lab-forms.json` (rows, units and the norms printed on the clinic's own forms; rows with no printed norm have none), each priced at 0 as a whole form or per row and saved inactive until the lab sets prices and switches it on. Existing names are skipped, so both can run again (`clinic-api.ps1` is their shared client). `LabFormsDataApiTest` checks the shipped forms against the server's own validation. A stopgap until the price-list Excel import (§5) is built. |
| Vendor on the same server | The Vendor Platform has its own setup (`build.ps1 -Product Vendor`, `deploy/vendor/README.md`): its own folders, services (`MedClinicVendor`, `MedClinicVendorDB`) and PostgreSQL, 127.0.0.1:8080 only. Database, update and rollback steps are shared (`scripts\setup-lib.ps1`). CI installs both on one Windows Server, the clinic built with the key the vendor setup made, and licenses the clinic end to end. |
| Settings | `config\clinic.properties`; the installer rewrites its own keys on each run but keeps the web ports, the keystore password, the backup folder and any line added by hand (e.g. `clinic.backup.mirror-directory`). Point `clinic.backup.directory` at the second disk and give LocalService modify rights there. |
| Tested (CI, Windows Server 2022) | fresh install, web app and health reachable over https, http redirect, certificate checked by Windows (chain, name constraints), CA key not exportable, renewal (skipped while valid; forced renewal served without an app restart), service accounts, ICU, update over itself, a broken update rolling back, uninstall keeping data, reinstall over kept data. |

Open points: each staff PC must trust the clinic CA once (until then the browser warns); pre-update copies are unencrypted but readable by Administrators only, like
the database itself; automatic updates from the Vendor Platform are not built yet (updates = run the new setup.exe).
