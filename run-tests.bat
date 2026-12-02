@echo off
setlocal
REM Usage:
REM   run-tests.bat                      (runs 26.3-neoforge, all suites)
REM   run-tests.bat 1.21.1-neoforge      (runs specific target)
REM   run-tests.bat all                  (runs 26.3, 1.21.11, 1.21.1 NeoForge + Fabric)
set TARGET=%~1
if "%TARGET%"=="" set TARGET=26.3-neoforge
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0run-tests.ps1" -Targets "%TARGET%"
pause
