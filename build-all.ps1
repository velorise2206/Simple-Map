$ErrorActionPreference = 'Stop'
$Root = $PSScriptRoot
$OutDir = Join-Path (Split-Path -Parent $Root) 'mods\simplemap'
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

function Resolve-Jdk25 {
    $val = [Environment]::GetEnvironmentVariable('JAVA25_HOME')
    if ($val -and (Test-Path (Join-Path $val 'bin\java.exe'))) { return $val }
    $patterns = @(
        'C:\Program Files\Eclipse Adoptium\jdk-25*',
        'C:\Program Files\Java\jdk-25*',
        'C:\Program Files\Microsoft\jdk-25*',
        'C:\Program Files\Zulu\zulu-25*',
        'C:\Program Files\Amazon Corretto\jdk25*',
        "$env:LOCALAPPDATA\Programs\Eclipse Adoptium\jdk-25*",
        "$env:USERPROFILE\.jdks\*25*"
    )
    foreach ($pat in $patterns) {
        $match = Get-ChildItem -Path $pat -Directory -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
        if ($match -and (Test-Path (Join-Path $match.FullName 'bin\java.exe'))) { return $match.FullName }
    }
    return $null
}

$jdk25 = Resolve-Jdk25
if (-not $jdk25) { throw 'Missing JDK 25. Set JAVA25_HOME or install JDK 25.' }

Write-Host "=== Building all 14 Simple Map Stonecutter ports with $jdk25 ===" -ForegroundColor Cyan
Push-Location $Root
try {
    $env:JAVA_HOME = $jdk25
    $env:PATH = "$jdk25\bin;$env:PATH"
    & .\gradlew.bat build --stacktrace
    if ($LASTEXITCODE -ne 0) { throw 'Stonecutter build failed' }
} finally {
    Pop-Location
}

$targets = @(
    @{ Label = 'Fabric 1.20.1';    Dir = '1.20.1' },
    @{ Label = 'Forge 1.20.1';     Dir = '1.20.1-forge' },
    @{ Label = 'Fabric 1.21.1';    Dir = '1.21.1' },
    @{ Label = 'NeoForge 1.21.1';  Dir = '1.21.1-neoforge' },
    @{ Label = 'Fabric 1.21.11';   Dir = '1.21.11' },
    @{ Label = 'NeoForge 1.21.11'; Dir = '1.21.11-neoforge' },
    @{ Label = 'Fabric 26.1';      Dir = '26.1' },
    @{ Label = 'NeoForge 26.1';    Dir = '26.1-neoforge' },
    @{ Label = 'Fabric 26.2';      Dir = '26.2' },
    @{ Label = 'NeoForge 26.2';    Dir = '26.2-neoforge' },
    @{ Label = 'Fabric 26.3';      Dir = '26.3' },
    @{ Label = 'NeoForge 26.3';    Dir = '26.3-neoforge' },
    @{ Label = 'Fabric 26.4';      Dir = '26.4' },
    @{ Label = 'NeoForge 26.4';    Dir = '26.4-neoforge' }
)

$buildResults = [System.Collections.Generic.List[PSCustomObject]]::new()
foreach ($t in $targets) {
    $libsDir = Join-Path $Root "versions\$($t.Dir)\build\libs"
    $jar = Get-ChildItem -Path (Join-Path $libsDir 'simplemap-*.jar') -ErrorAction SilentlyContinue | Where-Object {
        $_.Name -notmatch 'sources|dev|javadoc'
    } | Sort-Object LastWriteTime -Descending | Select-Object -First 1

    if (-not $jar) {
        throw "No output jar found in $libsDir"
    }

    Copy-Item $jar.FullName -Destination $OutDir -Force
    Write-Host "[OK] Copied $($jar.Name) -> $OutDir" -ForegroundColor Green
    $buildResults.Add([PSCustomObject]@{
        Target = $t.Label
        Jar    = $jar.Name
        Size   = "$([math]::Round($jar.Length / 1MB, 2)) MB"
        Status = 'OK'
    })
}

Write-Host "`nAll 14 Simple Map builds completed! Output: $OutDir" -ForegroundColor Green
$buildResults | Format-Table -AutoSize
