@echo off
setlocal
REM Usage:
REM   run-tests.bat                      (runs 26.3-neoforge, all suites)
REM   run-tests.bat 1.21.1-neoforge      (runs specific target)
REM   run-tests.bat all                  (runs 6 core targets -> exact 6 clean zips in test-reports\)
REM   run-tests.bat full12               (runs all 12 Stonecutter targets -> 12 clean zips)
set TARGET=%~1
if "%TARGET%"=="" set TARGET=26.3-neoforge
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0run-tests.ps1" -Targets "%TARGET%"
pause
