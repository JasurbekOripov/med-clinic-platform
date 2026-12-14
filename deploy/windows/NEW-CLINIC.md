# New clinic server — runbook and session prompt

Use this for every new clinic. Start a **new** Claude Code session for each clinic (one clinic = one session), attached
to the clinic's server computer through Remote Control, and paste the prompt below. Facts that differ per clinic go in
the "Clinic facts" block; leave a line empty if you don't know it yet: the session will ask.

## Only once: the Vendor Platform (first clinic's server)

The vendor runs on the first clinic's server as a Windows service, without Docker (`deploy/vendor/README.md`). It must be
installed before that clinic, because the clinic installer has to trust the vendor's license key:

1. Run `MedClinicVendor-Setup-<version>.exe` on the server (CI artifact `MedClinicVendor-Setup`). It finishes with the
   console at `http://localhost:8080` (this computer only) and the first sign-in in
   `C:\ProgramData\MedClinicVendor\first-login.txt`.
2. Copy `C:\ProgramData\MedClinicVendor\keys` to a USB stick and keep it off the server.
3. Send the one line from `keys\keyring-line.txt` (public key, safe to share) to be committed into the clinic keyring;
   then the clinic release below is built with it. Never send `vendor-license.pem`.
4. Sign in, set your own password, then continue below with the vendor URL `http://localhost:8080`.

## Before the visit (vendor side)

1. A release `MedClinicServer-Setup-<version>.exe` built with the license keyring (CI workflow
   `.github/workflows/windows-installer.yml`, or `deploy\windows\installer\build.ps1` on Windows).
2. In the Vendor Platform: the clinic, its branch and a license (plan, modules, users, dates).
3. A pairing code for the branch (valid for a limited time; make it on the day).

## On the server (once, by a person)

1. Windows Server 2016+ or Windows 10/11, 64-bit; 4+ cores, 16 GB RAM, two disks (second one for backups), UPS.
2. Fixed IP (DHCP reservation on the router).
3. Install the Claude desktop app, sign in, turn on Remote Control and share a working folder (e.g. `C:\MedClinicSetup`)
   containing the setup.exe.

## Prompt (paste into the new session)

```text
You are setting up the on-prem Clinic Server for a new clinic on the Windows computer attached through Remote Control.
Repository: JasurbekOripov/med-clinic-platform. Read CLAUDE.md, docs/clinic-server.md §1, §13, §13a, §22 and
deploy/windows/NEW-CLINIC.md before doing anything. Never invent facts (laws, hardware, network): mark ASSUMPTION and ask me.
Patient data never leaves this server. Never print or commit passwords, keys or pairing codes; tell me where they are stored.
Ask before every step that changes the server (install, firewall, folders, services) and report what you did after it.

Clinic facts:
- Clinic name:
- Vendor Platform address:
- Pairing code: (I will paste it when you reach that step)
- Setup file: (path on the server)
- Backup disk/folder: (e.g. D:\MedClinicBackups)
- Mirror backup folder (another PC/NAS share, optional):
- Number of staff PCs and which have printers:
- Telegram reports wanted (yes/no):

Steps:
1. Check the server: Windows version and edition, CPU, RAM, free disk space per drive, current IP and whether it is
   reserved, whether ports 80/8081 are free, clock and its sync (the license clock guard needs a correct time), antivirus present.
   Report a table and stop if anything is below docs/clinic-server.md §1.
2. Run the setup.exe silently or interactively as I choose; then verify both services (MedClinicDB, MedClinicServer)
   are running and automatic, /actuator/health is UP, and the firewall rule allows only the local subnet.
3. Point backups to the backup disk (config\clinic.properties: clinic.backup.directory, optional
   clinic.backup.mirror-directory), grant LocalService modify rights there, restart the app service.
4. Open the web app on the server and walk me through first-run setup: pairing (Vendor Platform address + pairing
   code), then the first Admin. I type the passwords myself.
5. Backups: help me create the backup encryption key (§13a) and make sure I saved the recovery key offline; run one
   manual backup and confirm it appears in the backup folder (and the mirror, if set).
6. Clinic settings and data: clinic name, address, phone, letterhead, receipt texts, working hours; staff and roles;
   price list (offer Excel import where it exists); lab sections, tubes and forms with the lab's own normal ranges.
   Ask me for the real data; never use demo data on a real clinic.
7. Staff PCs: give me the address to open (http://<server-ip>) and the shortcut steps; list what I must check on each PC
   (current Chrome/Edge, same network).
8. Optional: Telegram reports (§17).
9. Final check: a test patient → visit → payment → receipt → queue → lab result → print, then delete/cancel the test
   data as the app allows; confirm the license and vendor heartbeat show OK on both sides.
10. Write a short handover note for the clinic (addresses, who is Admin, where backups go, what to do if the server
    does not start) and save it on the server desktop. No passwords in it.
```

## After the visit

- Vendor Platform shows the device as paired and the heartbeat as fresh.
- The first backup exists and the recovery key is stored offline by the clinic owner.
