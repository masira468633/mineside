param(
    [switch]$Install,
    [string]$Jdk21 = 'C:\Users\Eleve\Tools\jdk-21.0.13.1+2',
    [string]$AndroidHome = (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
)

# MineSide - build de l'app Android (tests unitaires + APK debug). -Install installe sur le telephone via adb.
# Prerequis pour -Install : debogage USB active et telephone autorise (adb devices).

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

if (-not (Test-Path (Join-Path $Jdk21 'bin\java.exe'))) {
    Write-Host "JDK 21 introuvable : $Jdk21" -ForegroundColor Red
    exit 1
}
if (-not (Test-Path $AndroidHome)) {
    Write-Host "Android SDK introuvable : $AndroidHome" -ForegroundColor Red
    exit 1
}

$env:JAVA_HOME = $Jdk21
$env:ANDROID_HOME = $AndroidHome
Push-Location $root
try {
    & (Join-Path $root 'android\gradlew.bat') -p (Join-Path $root 'android') :app:testDebugUnitTest :app:assembleDebug --no-daemon
    if ($LASTEXITCODE -ne 0) {
        Write-Host "Build Android en echec." -ForegroundColor Red
        exit $LASTEXITCODE
    }
    $apk = Join-Path $root 'android\app\build\outputs\apk\debug\app-debug.apk'
    if (-not (Test-Path $apk)) {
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
