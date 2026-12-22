param(
    [switch]$Deploy,
    [string]$Jdk25 = '',
    [string]$ModsDir = (Join-Path $env:APPDATA '.minecraft\mods')
)

# MineSide - build du mod Fabric (tests + jar). -Deploy copie le jar dans .minecraft\mods.
# Ne pas lancer en parallele avec build-android.ps1 (PC 8 Go, builds Gradle lourds).

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

function Test-Jdk25([string]$Dir) {
    $java = Join-Path $Dir 'bin\java.exe'
    if (-not (Test-Path $java)) { return $false }
    $release = Join-Path $Dir 'release'
    if (Test-Path $release) {
        $line = Get-Content $release -ErrorAction SilentlyContinue | Where-Object { $_ -match '^JAVA_VERSION=' } | Select-Object -First 1
        if ($line -and $line -match '"(\d+)') { return ([int]$Matches[1] -ge 25) }
    }
    return $true
}

function Find-Jdk25() {
    $candidates = @()
    foreach ($base in @(
        (Join-Path $env:ProgramFiles 'Eclipse Adoptium\jdk-25*'),
        (Join-Path $env:ProgramFiles 'Java\jdk-25*'),
        (Join-Path $env:ProgramFiles 'Microsoft\jdk-25*'),
        (Join-Path $env:USERPROFILE 'Tools\jdk-25*')
    )) {
        $candidates += Get-ChildItem -Path $base -Directory -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }
    }
    if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }
    foreach ($dir in $candidates) {
        if (Test-Jdk25 $dir) { return $dir }
    }
    return ''
}

if (-not $Jdk25) { $Jdk25 = Find-Jdk25 }

if (-not $Jdk25 -or -not (Test-Jdk25 $Jdk25)) {
    Write-Host "JDK 25 introuvable (passe -Jdk25 <chemin> ou definis JAVA_HOME)" -ForegroundColor Red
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
