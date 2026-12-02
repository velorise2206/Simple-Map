param(
    [string[]]$Targets = @("26.3-neoforge"),
    [string]$Suites = "all"
)

$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

function Resolve-Jdk25 {
    $val = [Environment]::GetEnvironmentVariable("JAVA25_HOME")
    if ($val -and (Test-Path (Join-Path $val "bin\java.exe"))) { return $val }
    $patterns = @(
        "C:\Program Files\Eclipse Adoptium\jdk-25*",
        "C:\Program Files\Java\jdk-25*",
        "C:\Program Files\Microsoft\jdk-25*",
        "C:\Program Files\Zulu\zulu-25*",
        "C:\Program Files\Amazon Corretto\jdk25*",
        "$env:LOCALAPPDATA\Programs\Eclipse Adoptium\jdk-25*",
        "$env:USERPROFILE\.jdks\*25*"
    )
    foreach ($pat in $patterns) {
        $match = Get-ChildItem -Path $pat -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
        if ($match -and (Test-Path (Join-Path $match.FullName "bin\java.exe"))) { return $match.FullName }
    }
    return $null
}

$jdk25 = Resolve-Jdk25
if ($jdk25) {
    $env:JAVA_HOME = $jdk25
    $env:PATH = "$jdk25\bin;$env:PATH"
}

if ($Targets.Count -eq 1 -and $Targets[0] -eq "all") {
    $Targets = @("26.3-neoforge", "1.21.11-neoforge", "1.21.1-neoforge", "26.3", "1.21.11", "1.21.1")
}

$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$reportDir = Join-Path $root "test-reports"
$stageDir = Join-Path $reportDir "stage-$stamp"
New-Item -ItemType Directory -Force -Path $stageDir | Out-Null

$env:SIMPLEMAP_TESTS = $Suites
$overallLines = @("Velorise Simple Map Automated Test Report ($stamp)", "Suites: $Suites", "")

foreach ($t in $Targets) {
    Write-Host ""
    Write-Host "============================================================" -ForegroundColor Cyan
    Write-Host " Running Client GameTest: :${t}:runClientGameTest" -ForegroundColor Cyan
    Write-Host "============================================================" -ForegroundColor Cyan

    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    & "$root\gradlew.bat" ":${t}:runClientGameTest" "--no-daemon" "-Dsimplemap.debug=true" "-Dsimplemap.tests=$Suites"
    $rc = $LASTEXITCODE
    $sw.Stop()

    $status = if ($rc -eq 0) { "PASS" } else { "FAIL (exit $rc)" }
    $overallLines += "[$status] $t ($([math]::Round($sw.Elapsed.TotalSeconds, 1))s)"

    # Locate the run directory (Fabric Loom vs ModDevGradle)
    $candidates = @(
        (Join-Path $root "versions\$t\build\run\clientGameTest"),
        (Join-Path $root "versions\$t\build\run\client"),
        (Join-Path $root "versions\$t\run")
    )
    $runDir = $candidates | Where-Object { Test-Path $_ } | Select-Object -First 1

    if ($runDir) {
        $dst = Join-Path $stageDir $t
        New-Item -ItemType Directory -Force -Path $dst | Out-Null

        foreach ($f in @("simplemap-test-summary.txt", "gameshim-result.txt")) {
            $fp = Join-Path $runDir $f
            if (Test-Path $fp) { Copy-Item $fp (Join-Path $dst $f) -Force }
        }

        $shotSrc = Join-Path $runDir "screenshots\simplemap-tests"
        if (Test-Path $shotSrc) {
            Copy-Item $shotSrc (Join-Path $dst "screenshots") -Recurse -Force
        }

        $logSrc = Join-Path $runDir "logs\latest.log"
        if (Test-Path $logSrc) {
            New-Item -ItemType Directory -Force -Path (Join-Path $dst "logs") | Out-Null
            Copy-Item $logSrc (Join-Path $dst "logs\latest.log") -Force
        }

        $dbgSrc = Join-Path $runDir "simplemap-debug"
        if (Test-Path $dbgSrc) {
            Copy-Item $dbgSrc (Join-Path $dst "simplemap-debug") -Recurse -Force
        }
    } else {
        $overallLines += "  (Warning: run directory not found for $t)"
    }
}

$overallLines -join "`r`n" | Set-Content (Join-Path $stageDir "REPORT_INDEX.txt") -Encoding UTF8

$zipPath = Join-Path $reportDir "simplemap-test-report-$stamp.zip"
if (Test-Path $zipPath) { Remove-Item $zipPath -Force }
Compress-Archive -Path "$stageDir\*" -DestinationPath $zipPath -Force
Remove-Item $stageDir -Recurse -Force

Write-Host ""
Write-Host "============================================================" -ForegroundColor Green
Write-Host " DONE! Report bundle saved to:" -ForegroundColor Green
Write-Host "   $zipPath" -ForegroundColor Yellow
Write-Host "============================================================" -ForegroundColor Green
