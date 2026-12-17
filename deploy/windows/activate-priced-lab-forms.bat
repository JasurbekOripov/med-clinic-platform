@echo off
rem Switches on every lab form that has a price but is still switched off, so Reception can order it.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0activate-priced-lab-forms.ps1" %*
pause
