@echo off
rem Sells Biokimyo, Gormonlar, Onkomarkerlar, TORCH, Ekspress-test and Revmoproba one test per line, each at price 0
rem until the Admin types its price (price-lists\lab-per-test.json).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0lab-per-test.ps1" %*
pause
