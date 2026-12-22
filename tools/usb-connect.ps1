param(
    [int]$Port = 27431
)

# MineSide - liaison USB (adb reverse).
# Redirige le port du telephone (127.0.0.1:$Port) vers le PC ($Port) ou ecoute le mod MineSide.
# Prerequis : debogage USB active sur le telephone, cable branche, telephone autorise sur le PC.

$ErrorActionPreference = 'Stop'

$adb = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe' } else { '' }
if (-not $adb -or -not (Test-Path $adb)) { $adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe' }
if (-not (Test-Path $adb)) {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { $adb = $cmd.Source } else {
        Write-Host "adb introuvable. Installe les platform-tools Android ou ajoute adb au PATH." -ForegroundColor Red
        exit 1
    }
}

& $adb start-server | Out-Null

$lines = & $adb devices | Where-Object { $_ -match "^\S+\s+device$" }
if (-not $lines) {
    Write-Host "Aucun telephone autorise detecte." -ForegroundColor Yellow
    Write-Host "1. Active les options de developpeur et le debogage USB sur le telephone."
    Write-Host "2. Branche le cable USB puis accepte l'autorisation 'Autoriser le debogage USB'."
    Write-Host "3. Relance ce script."
    & $adb devices
    exit 1
}

foreach ($line in $lines) {
    $serial = ($line -split "\s+")[0]
    & $adb -s $serial reverse "tcp:$Port" "tcp:$Port" | Out-Null
    if ($LASTEXITCODE -ne 0) {
        Write-Host "adb reverse a echoue pour l'appareil $serial." -ForegroundColor Red
        exit 1
    }
    Write-Host "OK [$serial] : le telephone joint le PC sur 127.0.0.1:$Port via USB." -ForegroundColor Green
}

Write-Host "Dans l'app MineSide : choisis USB, puis 'Se connecter'."
Write-Host "Rappel : Minecraft doit tourner avec le mod MineSide (serveur local sur le port $Port)."
