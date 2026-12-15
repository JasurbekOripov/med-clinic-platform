@echo off
rem Adds the services listed in price-lists\lab-services.json (or the file given) to this Clinic Server.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0add-services.ps1" %*
pause
