@echo off
rem Adds the lab result forms of price-lists\lab-forms.json (sections, rows, norms; prices 0, forms off) to this Clinic Server.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0add-lab-forms.ps1" %*
pause
