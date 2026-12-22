param(
    [switch]$Install,
    [switch]$Release,
    [string]$Jdk21 = '',
    [string]$AndroidHome = ''
)

# MineSide - build de l'app Android (tests unitaires + APK debug, ou APK release avec -Release).
# -Install installe l'APK sur le telephone via adb (debogage USB active et telephone autorise).

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

function Test-JdkMajor([string]$Dir, [int]$Major) {
    $java = Join-Path $Dir 'bin\java.exe'
    if (-not (Test-Path $java)) { return $false }
    $release = Join-Path $Dir 'release'
    if (Test-Path $release) {
        $line = Get-Content $release -ErrorAction SilentlyContinue | Where-Object { $_ -match '^JAVA_VERSION=' } | Select-Object -First 1
        if ($line -and $line -match '"(\d+)') { return ([int]$Matches[1] -eq $Major) }
    }
    return $true
}

function Find-Jdk([int]$Major) {
    $candidates = @()
    foreach ($base in @(
        (Join-Path $env:ProgramFiles "Eclipse Adoptium\jdk-$Major*"),
        (Join-Path $env:ProgramFiles "Java\jdk-$Major*"),
        (Join-Path $env:ProgramFiles "Microsoft\jdk-$Major*"),
        (Join-Path $env:USERPROFILE "Tools\jdk-$Major*")
    )) {
        $candidates += Get-ChildItem -Path $base -Directory -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }
    }
    if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }
    foreach ($dir in $candidates) {
        if (Test-JdkMajor $dir $Major) { return $dir }
    }
    return ''
}

if (-not $Jdk21) { $Jdk21 = Find-Jdk 21 }
if (-not $AndroidHome) {
    $AndroidHome = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
}

if (-not $Jdk21 -or -not (Test-JdkMajor $Jdk21 21)) {
    Write-Host "JDK 21 introuvable (passe -Jdk21 <chemin> ou definis JAVA_HOME)" -ForegroundColor Red
    exit 1
}
if (-not (Test-Path $AndroidHome)) {
    Write-Host "Android SDK introuvable : $AndroidHome (passe -AndroidHome <chemin> ou definis ANDROID_HOME)" -ForegroundColor Red
    exit 1
}

$env:JAVA_HOME = $Jdk21
$env:ANDROID_HOME = $AndroidHome
$task = if ($Release) { ':app:assembleRelease' } else { ':app:assembleDebug' }
Push-Location $root
try {
    & (Join-Path $root 'android\gradlew.bat') -p (Join-Path $root 'android') :app:testDebugUnitTest $task --no-daemon
    if ($LASTEXITCODE -ne 0) {
        Write-Host "Build Android en echec." -ForegroundColor Red
        exit $LASTEXITCODE
    }
    $apk = if ($Release) {
        $relDir = Join-Path $root 'android\app\build\outputs\apk\release'
        $candidates = Get-ChildItem $relDir -Filter '*.apk' -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -notmatch 'unsigned' } |
            Sort-Object LastWriteTime -Descending
        if ($candidates) { $candidates[0].FullName } else { '' }
    } else {
        Join-Path $root 'android\app\build\outputs\apk\debug\app-debug.apk'
    }
    if (-not $apk -or -not (Test-Path $apk)) {
        Write-Host "APK introuvable : $apk" -ForegroundColor Red
        exit 1
    }
    $size = [math]::Round((Get-Item $apk).Length / 1MB, 1)
    Write-Host "OK : $apk ($size Mo)" -ForegroundColor Green
    if ($Install) {
        $adb = Join-Path $AndroidHome 'platform-tools\adb.exe'
        if (-not (Test-Path $adb)) {
            $cmd = Get-Command adb -ErrorAction SilentlyContinue
            if ($cmd) { $adb = $cmd.Source } else {
                Write-Host "adb introuvable." -ForegroundColor Red
                exit 1
            }
        }
        & $adb install -r $apk
        if ($LASTEXITCODE -ne 0) {
            Write-Host "adb install a echoue (telephone branche et autorise ?)." -ForegroundColor Red
            exit $LASTEXITCODE
        }
    }
} finally {
    Pop-Location
}
