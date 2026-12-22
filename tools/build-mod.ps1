param(
    [switch]$Deploy,
    [string]$Jdk25 = $(if (Test-Path 'C:\Program Files\Eclipse Adoptium\jdk-25.0.5.10002-hotspot\bin\java.exe') { 'C:\Program Files\Eclipse Adoptium\jdk-25.0.5.10002-hotspot' } elseif ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { $env:JAVA_HOME } else { 'C:\Program Files\Eclipse Adoptium\jdk-25.0.5.10002-hotspot' }),
    [string]$ModsDir = (Join-Path $env:APPDATA '.minecraft\mods')
)

# MineSide - build du mod Fabric (tests + jar). -Deploy copie le jar dans .minecraft\mods.
# Ne pas lancer en parallele avec build-android.ps1 (PC 8 Go, builds Gradle lourds).

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

if (-not (Test-Path (Join-Path $Jdk25 'bin\java.exe'))) {
    Write-Host "JDK 25 introuvable : $Jdk25 (passe -Jdk25 <chemin> ou definis JAVA_HOME)" -ForegroundColor Red
    exit 1
}

$env:JAVA_HOME = $Jdk25
Push-Location $root
try {
    & (Join-Path $root 'pc-mod\gradlew.bat') -p (Join-Path $root 'pc-mod') test build --no-daemon
    if ($LASTEXITCODE -ne 0) {
        Write-Host "Build du mod en echec." -ForegroundColor Red
        exit $LASTEXITCODE
    }
    # Version attendue depuis gradle.properties (source de verite cote mod).
    $props = Get-Content (Join-Path $root 'pc-mod\gradle.properties') -Encoding UTF8
    $versionLine = $props | Where-Object { $_ -match '^\s*version\s*=' } | Select-Object -First 1
    $version = if ($versionLine) { ($versionLine -split '=', 2)[1].Trim() } else { '' }
    $expected = if ($version) { "mineside-$version.jar" } else { $null }
    $dir = Join-Path $root 'pc-mod\build\libs'
    $jar = if ($expected -and (Test-Path (Join-Path $dir $expected))) {
        Get-Item (Join-Path $dir $expected)
    } else {
        Get-ChildItem $dir -Filter 'mineside-*.jar' |
            Where-Object { $_.Name -notmatch '-sources\.jar$' } |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1
    }
    if (-not $jar) {
        Write-Host "Jar introuvable dans pc-mod\build\libs." -ForegroundColor Red
        exit 1
    }
    Write-Host "OK : $($jar.FullName) ($([math]::Round($jar.Length / 1KB, 1)) Ko)" -ForegroundColor Green
    if ($Deploy) {
        New-Item -ItemType Directory -Force -Path $ModsDir | Out-Null
        Get-ChildItem $ModsDir -Filter 'mineside-*.jar' -ErrorAction SilentlyContinue | Remove-Item -Force
        Copy-Item $jar.FullName (Join-Path $ModsDir $jar.Name) -Force
        Write-Host "Deploye : $(Join-Path $ModsDir $jar.Name)" -ForegroundColor Green
    }
} finally {
    Pop-Location
}
