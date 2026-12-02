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
} elseif ($Targets.Count -eq 1 -and $Targets[0] -eq "full12") {
    $Targets = @(
        "26.3-neoforge", "26.2-neoforge", "26.1-neoforge", "1.21.11-neoforge", "1.21.1-neoforge",
        "26.3", "26.2", "26.1", "1.21.11", "1.21.1", "1.20.1", "1.20.1-forge"
    )
}

$reportDir = Join-Path $root "test-reports"
New-Item -ItemType Directory -Force -Path $reportDir | Out-Null

# Clean old zips & staging dirs so test-reports/ only has fresh zips from this run
Get-ChildItem -Path $reportDir -Filter "*.zip" -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue
Get-ChildItem -Path $reportDir -Directory -Filter "stage-*" -ErrorAction SilentlyContinue | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue

$env:SIMPLEMAP_TESTS = $Suites
$createdZips = @()

foreach ($t in $Targets) {
    Write-Host ""
    Write-Host "============================================================" -ForegroundColor Cyan
    Write-Host " Running Client GameTest: :${t}:runClientGameTest" -ForegroundColor Cyan
    Write-Host "============================================================" -ForegroundColor Cyan

    # Clean stale test logs/screenshots in clientGameTest runDir BEFORE running (never touches versions\$t\run)
    $testRunDir = Join-Path $root "versions\$t\build\run\clientGameTest"
    if (Test-Path $testRunDir) {
        foreach ($sub in @("simplemap-debug", "screenshots\simplemap-tests", "logs\latest.log", "simplemap-test-summary.txt", "gameshim-result.txt")) {
            $p = Join-Path $testRunDir $sub
            if (Test-Path $p) { Remove-Item $p -Recurse -Force -ErrorAction SilentlyContinue }
        }
    }

    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    & "$root\gradlew.bat" ":${t}:runClientGameTest" "--no-daemon" "-Dsimplemap.debug=true" "-Dsimplemap.tests=$Suites"
    $rc = $LASTEXITCODE
    $sw.Stop()

    $status = if ($rc -eq 0) { "PASS" } else { "FAIL (exit $rc)" }
    $elapsedSec = [math]::Round($sw.Elapsed.TotalSeconds, 1)

    $stageDir = Join-Path $reportDir "stage-$t"
    New-Item -ItemType Directory -Force -Path $stageDir | Out-Null
    $dst = Join-Path $stageDir $t
    New-Item -ItemType Directory -Force -Path $dst | Out-Null

    @(
        "Velorise Simple Map Automated Test Report ($t)"
        "Suites: $Suites"
        "Result: [$status] $t (${elapsedSec}s)"
    ) -join "`r`n" | Set-Content (Join-Path $stageDir "REPORT_INDEX.txt") -Encoding UTF8

    if (Test-Path $testRunDir) {
        foreach ($f in @("simplemap-test-summary.txt", "gameshim-result.txt")) {
            $fp = Join-Path $testRunDir $f
            if (Test-Path $fp) { Copy-Item $fp (Join-Path $dst $f) -Force }
        }

        $shotSrc = Join-Path $testRunDir "screenshots\simplemap-tests"
        if (Test-Path $shotSrc) {
            Copy-Item $shotSrc (Join-Path $dst "screenshots") -Recurse -Force
        }

        $logSrc = Join-Path $testRunDir "logs\latest.log"
        if (Test-Path $logSrc) {
            New-Item -ItemType Directory -Force -Path (Join-Path $dst "logs") | Out-Null
            Copy-Item $logSrc (Join-Path $dst "logs\latest.log") -Force
        }

        $dbgSrc = Join-Path $testRunDir "simplemap-debug"
        if (Test-Path $dbgSrc) {
            Copy-Item $dbgSrc (Join-Path $dst "simplemap-debug") -Recurse -Force
        }
    } else {
        Write-Host "  (Warning: test run directory not found: $testRunDir)" -ForegroundColor Yellow
    }

    $zipPath = Join-Path $reportDir "simplemap-test-$t.zip"
    if (Test-Path $zipPath) { Remove-Item $zipPath -Force }
    Compress-Archive -Path "$stageDir\*" -DestinationPath $zipPath -Force
    Remove-Item $stageDir -Recurse -Force
    $createdZips += $zipPath
    Write-Host "  Saved: $zipPath [$status]" -ForegroundColor Green
}

Write-Host ""
Write-Host "============================================================" -ForegroundColor Green
Write-Host " DONE! Created $($createdZips.Count) clean zip(s) in ${reportDir}:" -ForegroundColor Green
foreach ($z in $createdZips) {
    $mb = [math]::Round((Get-Item $z).Length / 1MB, 2)
    Write-Host "   $z ($mb MB)" -ForegroundColor Yellow
}
Write-Host "============================================================" -ForegroundColor Green
