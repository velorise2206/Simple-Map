@echo off
setlocal enabledelayedexpansion
cd /d "%~dp0"

set "CHOICE=%~1"
if not "%CHOICE%"=="" goto :HANDLE_CHOICE

:MENU
cls
echo =====================================================================
echo                VELORISE SIMPLE MAP - CLIENT LAUNCHER
echo =====================================================================
echo   [NORMAL CLIENT RUN]
echo      1) Fabric 26.3     (Minecraft 26.3)
echo      2) NeoForge 26.3   (Minecraft 26.3)
echo      3) Fabric 26.2     (Minecraft 26.2)
echo      4) NeoForge 26.2   (Minecraft 26.2)
echo      5) Fabric 26.1     (Minecraft 26.1.2)
echo      6) NeoForge 26.1   (Minecraft 26.1.2)
echo      7) Fabric 1.21.11  (Minecraft 1.21.11)
echo      8) NeoForge 1.21.11(Minecraft 1.21.11)
echo      9) Fabric 1.21.1   (Minecraft 1.21.1)
echo     10) NeoForge 1.21.1 (Minecraft 1.21.1)
echo     11) Forge 1.20.1    (Minecraft 1.20.1)
echo     12) Fabric 1.20.1   (Minecraft 1.20.1)
echo     25) Fabric 26.4     (Minecraft 26.4)
echo     27) NeoForge 26.4   (Minecraft 26.4)
echo.
echo   [DEBUG ^& TELEMETRY CLIENT RUN]
echo     13) Fabric 26.3     (Debug)
echo     14) NeoForge 26.3   (Debug)
echo     15) Fabric 26.2     (Debug)
echo     16) NeoForge 26.2   (Debug)
echo     17) Fabric 26.1     (Debug)
echo     18) NeoForge 26.1   (Debug)
echo     19) Fabric 1.21.11  (Debug)
echo     20) NeoForge 1.21.11(Debug)
echo     21) Fabric 1.21.1   (Debug)
echo     22) NeoForge 1.21.1 (Debug)
echo     23) Forge 1.20.1    (Debug)
echo     24) Fabric 1.20.1   (Debug)
echo     26) Fabric 26.4     (Debug)
echo     28) NeoForge 26.4   (Debug)
echo.
echo      0) Exit
echo ---------------------------------------------------------------------
set /p "CHOICE=Select an option [1-28]: "

:HANDLE_CHOICE
set "TARGET_PROJ="
set "DEBUG_MODE=0"

if "%CHOICE%"=="1"  set "TARGET_PROJ=26.3"
if "%CHOICE%"=="2"  set "TARGET_PROJ=26.3-neoforge"
if "%CHOICE%"=="3"  set "TARGET_PROJ=26.2"
if "%CHOICE%"=="4"  set "TARGET_PROJ=26.2-neoforge"
if "%CHOICE%"=="5"  set "TARGET_PROJ=26.1"
if "%CHOICE%"=="6"  set "TARGET_PROJ=26.1-neoforge"
if "%CHOICE%"=="7"  set "TARGET_PROJ=1.21.11"
if "%CHOICE%"=="8"  set "TARGET_PROJ=1.21.11-neoforge"
if "%CHOICE%"=="9"  set "TARGET_PROJ=1.21.1"
if "%CHOICE%"=="10" set "TARGET_PROJ=1.21.1-neoforge"
if "%CHOICE%"=="11" set "TARGET_PROJ=1.20.1-forge"
if "%CHOICE%"=="12" set "TARGET_PROJ=1.20.1"
if "%CHOICE%"=="25" set "TARGET_PROJ=26.4"
if "%CHOICE%"=="27" set "TARGET_PROJ=26.4-neoforge"

if "%CHOICE%"=="13" ( set "TARGET_PROJ=26.3" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="14" ( set "TARGET_PROJ=26.3-neoforge" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="15" ( set "TARGET_PROJ=26.2" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="16" ( set "TARGET_PROJ=26.2-neoforge" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="17" ( set "TARGET_PROJ=26.1" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="18" ( set "TARGET_PROJ=26.1-neoforge" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="19" ( set "TARGET_PROJ=1.21.11" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="20" ( set "TARGET_PROJ=1.21.11-neoforge" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="21" ( set "TARGET_PROJ=1.21.1" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="22" ( set "TARGET_PROJ=1.21.1-neoforge" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="23" ( set "TARGET_PROJ=1.20.1-forge" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="24" ( set "TARGET_PROJ=1.20.1" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="26" ( set "TARGET_PROJ=26.4" & set "DEBUG_MODE=1" )
if "%CHOICE%"=="28" ( set "TARGET_PROJ=26.4-neoforge" & set "DEBUG_MODE=1" )

if "%CHOICE%"=="0" exit /b 0

if not defined TARGET_PROJ (
    echo Invalid selection: "%CHOICE%"
    timeout /t 2 >nul
    goto :MENU
)

call "%~dp0scripts\find-jdk.bat" 25
if errorlevel 1 (
    pause
    exit /b 1
)

if "%DEBUG_MODE%"=="1" (
    set "SIMPLEMAP_DEBUG=true"
    echo [Launcher] Launching :%TARGET_PROJ%:runClient in DEBUG ^& TELEMETRY mode...
    call "%~dp0gradlew.bat" ":%TARGET_PROJ%:runClient" -Psimplemap.debug=true "-Dsimplemap.debug=true"
    set "EXITCODE=%ERRORLEVEL%"
    set "LATEST_LOG_TXT=%~dp0versions\%TARGET_PROJ%\run\simplemap-debug\latest.txt"
    set "LATEST_DIR="
    if exist "!LATEST_LOG_TXT!" (
        for /f "usebackq delims=" %%i in ("!LATEST_LOG_TXT!") do set "LATEST_DIR=%%i"
    )
    if defined LATEST_DIR (
        echo [Telemetry Output] Latest session directory: !LATEST_DIR!
    ) else (
        echo [Telemetry Output] No recent debug folder found in versions\%TARGET_PROJ%\run\simplemap-debug\
    )
    exit /b !EXITCODE!
) else (
    echo [Launcher] Launching :%TARGET_PROJ%:runClient...
    call "%~dp0gradlew.bat" ":%TARGET_PROJ%:runClient"
    exit /b %ERRORLEVEL%
)
