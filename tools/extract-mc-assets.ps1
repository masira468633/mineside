param(
    [string]$McJar = "$env:APPDATA\.minecraft\versions\26.4.1\26.4.1.jar",
    [string]$OutDir = "$PSScriptRoot\..\android\app\src\main\assets\mc"
)

# MineSide - extrait les ressources Minecraft (icônes d'objets/blocs, sprites GUI, police pixélisée, noms FR)
# depuis le jar client 26.4.1 et le stockage d'assets du launcher, vers android/app/src/main/assets/mc.
# Relancer après une mise à jour de Minecraft ou pour régénérer les assets.

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

if (-not (Test-Path $McJar)) { throw "Jar Minecraft introuvable : $McJar" }
$OutDir = [System.IO.Path]::GetFullPath($OutDir)
if (Test-Path $OutDir) { Remove-Item -Recurse -Force $OutDir }
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

$zip = [System.IO.Compression.ZipFile]::OpenRead($McJar)
$count = 0

function Save-Entry([string]$entryPath, [string]$destRel) {
    $e = $zip.GetEntry($entryPath)
    if (-not $e) { Write-Warning "Absent du jar : $entryPath"; return }
    $dest = Join-Path $OutDir $destRel
    New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null
    $in = $e.Open()
    $out = [System.IO.File]::Create($dest)
    try { $in.CopyTo($out) } finally { $out.Dispose(); $in.Dispose() }
    $script:count++
}

try {
    # Icônes d'objets (toutes : nécessaire pour la main gauche / l'inventaire).
    foreach ($e in $zip.Entries) {
        if ($e.FullName -match '^assets/minecraft/textures/item/(.+)\.png$') {
            Save-Entry $e.FullName ("item/" + $Matches[1] + ".png")
        } elseif ($e.FullName -match '^assets/minecraft/textures/block/(.+)\.png$') {
            Save-Entry $e.FullName ("block/" + $Matches[1] + ".png")
        }
    }

    # Sprites GUI utiles (boutons, emplacements, HUD, armes/armures).
    $gui = @{
        'assets/minecraft/textures/gui/sprites/widget/button.png'             = 'gui/button.png'
        'assets/minecraft/textures/gui/sprites/widget/button_highlighted.png' = 'gui/button_highlighted.png'
        'assets/minecraft/textures/gui/sprites/widget/button_disabled.png'    = 'gui/button_disabled.png'
        'assets/minecraft/textures/gui/sprites/container/slot.png'            = 'gui/slot.png'
        'assets/minecraft/textures/gui/sprites/widget/slot_frame.png'         = 'gui/slot_frame.png'
        'assets/minecraft/textures/gui/sprites/hud/hotbar.png'                = 'gui/hotbar.png'
        'assets/minecraft/textures/gui/sprites/hud/hotbar_selection.png'      = 'gui/hotbar_selection.png'
        'assets/minecraft/textures/gui/sprites/hud/hotbar_offhand_left.png'   = 'gui/hotbar_offhand_left.png'
        'assets/minecraft/textures/gui/sprites/hud/heart/full.png'            = 'gui/heart_full.png'
        'assets/minecraft/textures/gui/sprites/hud/heart/half.png'            = 'gui/heart_half.png'
        'assets/minecraft/textures/gui/sprites/hud/heart/container.png'       = 'gui/heart_empty.png'
        'assets/minecraft/textures/gui/sprites/hud/armor_full.png'            = 'gui/armor_full.png'
        'assets/minecraft/textures/gui/sprites/hud/armor_half.png'            = 'gui/armor_half.png'
        'assets/minecraft/textures/gui/sprites/hud/armor_empty.png'           = 'gui/armor_empty.png'
        'assets/minecraft/textures/gui/sprites/hud/food_full.png'             = 'gui/food_full.png'
        'assets/minecraft/textures/gui/sprites/hud/food_half.png'             = 'gui/food_half.png'
        'assets/minecraft/textures/gui/sprites/hud/food_empty.png'            = 'gui/food_empty.png'
        'assets/minecraft/textures/gui/sprites/hud/experience_bar_background.png' = 'gui/xp_bg.png'
        'assets/minecraft/textures/gui/sprites/hud/experience_bar_progress.png'   = 'gui/xp_fill.png'
        'assets/minecraft/textures/gui/menu_background.png'                   = 'gui/menu_background.png'
        'assets/minecraft/textures/font/ascii.png'                            = 'font/ascii.png'
    }
    foreach ($k in $gui.Keys) { Save-Entry $k $gui[$k] }

    # Ancien layout (pour d'éventuels resource packs) : texture d'inventaire.
    Save-Entry 'assets/minecraft/textures/gui/container/inventory.png' 'gui/inventory.png'

    # Noms français des objets/blocs : fichier de langue de l'index d'assets (sinon en_us du jar).
    $langDest = Join-Path $OutDir 'lang/fr_fr.json'
    New-Item -ItemType Directory -Force -Path (Split-Path $langDest) | Out-Null
    $langBytes = $null
    $objects = Join-Path $env:APPDATA '.minecraft\assets\objects'
    $indexes = Join-Path $env:APPDATA '.minecraft\assets\indexes'
    if ((Test-Path $objects) -and (Test-Path $indexes)) {
        foreach ($idxFile in Get-ChildItem $indexes -Filter '*.json') {
            try {
                $idx = Get-Content $idxFile.FullName -Raw | ConvertFrom-Json
                $prop = $idx.objects.PSObject.Properties['minecraft/lang/fr_fr.json']
                if ($prop) {
                    $h = $prop.Value.hash
                    $cands = @(
                        (Join-Path $objects ($h.Substring(0, 2))),
                        (Join-Path $objects $h)
                    )
                    foreach ($dir in $cands) {
                        $f = Get-ChildItem $dir -File -ErrorAction SilentlyContinue | Where-Object { $_.Name -in @($h.Substring(2), $h) } | Select-Object -First 1
                        if ($f) { $langBytes = [System.IO.File]::ReadAllBytes($f.FullName); break }
                    }
                }
            } catch { }
            if ($langBytes) { break }
        }
    }
    if (-not $langBytes) {
        Write-Warning "fr_fr.json introuvable dans les assets du launcher : repli sur en_us.json du jar."
        $e = $zip.GetEntry('assets/minecraft/lang/en_us.json')
        $in = $e.Open(); $ms = New-Object System.IO.MemoryStream; $in.CopyTo($ms); $in.Dispose()
        $langBytes = $ms.ToArray()
    }
    [System.IO.File]::WriteAllBytes($langDest, $langBytes)
    Write-Host "Langue : $([math]::Round($langBytes.Length / 1KB)) Ko"
} finally {
    $zip.Dispose()
}

Write-Host "Assets Minecraft extraits : $count fichiers PNG -> $OutDir"
