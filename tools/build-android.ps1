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

if (-not $Jdk21) {
    $Jdk21 = if (Test-Path (Join-Path $env:USERPROFILE 'Tools\jdk-21.0.13.1+2\bin\java.exe')) {
        Join-Path $env:USERPROFILE 'Tools\jdk-21.0.13.1+2'
    } elseif ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) {
        $env:JAVA_HOME
    } else {
        'C:\Users\Eleve\Tools\jdk-21.0.13.1+2'
    }
}
if (-not $AndroidHome) {
    $AndroidHome = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
}

if (-not (Test-Path (Join-Path $Jdk21 'bin\java.exe'))) {
    Write-Host "JDK 21 introuvable : $Jdk21 (passe -Jdk21 <chemin> ou definis JAVA_HOME)" -ForegroundColor Red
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
