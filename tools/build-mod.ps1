param(
    [switch]$Deploy,
    [string]$Jdk25 = 'C:\Program Files\Eclipse Adoptium\jdk-25.0.5.10002-hotspot',
    [string]$ModsDir = (Join-Path $env:APPDATA '.minecraft\mods')
)

# MineSide - build du mod Fabric (tests + jar). -Deploy copie le jar dans .minecraft\mods.
# Ne pas lancer en parallele avec build-android.ps1 (PC 8 Go, builds Gradle lourds).

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

if (-not (Test-Path (Join-Path $Jdk25 'bin\java.exe'))) {
    Write-Host "JDK 25 introuvable : $Jdk25" -ForegroundColor Red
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
    $jar = Get-ChildItem (Join-Path $root 'pc-mod\build\libs') -Filter 'mineside-*.jar' |
        Where-Object { $_.Name -notmatch '-sources\.jar$' } | Select-Object -First 1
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
