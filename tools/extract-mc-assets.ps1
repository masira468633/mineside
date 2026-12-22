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
        } elseif ($e.FullName -match '^assets/minecraft/textures/entity/(.+)\.png$') {
            Save-Entry $e.FullName ("entity/" + $Matches[1] + ".png")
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

    # --- Icônes : résolution des définitions d'objets (items/*.json, modèles, textures) ---
    Add-Type -AssemblyName System.Drawing
    $assetDir = $OutDir

    function ConvertTo-Hash($o) {
        if ($null -eq $o) { return $null }
        if ($o -is [System.Management.Automation.PSCustomObject]) {
            $h = @{}
            foreach ($p in $o.PSObject.Properties) { $h[$p.Name] = ConvertTo-Hash $p.Value }
            return $h
        }
        if ($o -is [System.Collections.IList]) {
            $list = @()
            foreach ($i in $o) { $list += ,(ConvertTo-Hash $i) }
            return $list
        }
        return $o
    }
    function Get-McJson([string]$path) {
        $e = $zip.GetEntry($path)
        if (-not $e) { return $null }
        $sr = New-Object System.IO.StreamReader($e.Open())
        try { $txt = $sr.ReadToEnd() } finally { $sr.Dispose() }
        try { return (ConvertTo-Hash ($txt | ConvertFrom-Json)) } catch { return $null }
    }

    $defCache = @{}
    function Get-ItemDef([string]$name) {
        if ($defCache.ContainsKey($name)) { return $defCache[$name] }
        $d = Get-McJson "assets/minecraft/items/$name.json"
        $defCache[$name] = $d
        return $d
    }

    $texCache = @{}
    function Get-ModelTexMap([string]$modelPath, [int]$depth = 0) {
        if (-not $modelPath -or $depth -gt 8) { return @{} }
        $modelPath = $modelPath -replace '^minecraft:', ''
        if ($texCache.ContainsKey($modelPath)) { return $texCache[$modelPath] }
        $j = Get-McJson "assets/minecraft/models/$modelPath.json"
        $map = @{}
        if ($j) {
            if ($j['parent']) {
                $p = Get-ModelTexMap (([string]($j['parent']))) ($depth + 1)
                foreach ($k in $p.Keys) { $map[$k] = $p[$k] }
            }
            if ($j['textures']) { foreach ($k in $j['textures'].Keys) { $map[$k] = ([string]($j['textures'][$k])) } }
            foreach ($k in @($map.Keys)) {
                $v = $map[$k]; $g = 0
                while ($v.StartsWith('#') -and $g -lt 8) {
                    $ref = $v.Substring(1)
                    if ($map.ContainsKey($ref)) { $v = $map[$ref] } else { break }
                    $g++
                }
                $map[$k] = $v
            }
        }
        $texCache[$modelPath] = $map
        return $map
    }

    function Get-DefTexCandidates($def, [int]$depth = 0) {
        if ($null -eq $def -or $depth -gt 10) { return @() }
        $type = [string]$def['type']
        if ($type -eq 'minecraft:model') {
            $map = Get-ModelTexMap ([string]($def['model']))
            $order = @('layer0','layer1','side','front','north','all','texture','base','east','west','up','south','top','bottom','wool','end','particle')
            $out = @()
            foreach ($k in $order) { if ($map.ContainsKey($k)) { $out += ([string]($map[$k])) } }
            foreach ($k in $map.Keys) { if ($k -ne 'particle') { $out += ([string]($map[$k])) } }
            return $out
        }
        if ($type -eq 'minecraft:select') {
            if ($def['fallback']) { $r = Get-DefTexCandidates $def['fallback'] ($depth + 1); if ($r.Count -gt 0) { return $r } }
            foreach ($c in @($def['cases'])) { if ($c -and $c['model']) { $r = Get-DefTexCandidates $c['model'] ($depth + 1); if (@($r).Count -gt 0) { return $r } } }
        }
        if ($type -eq 'minecraft:condition') {
            foreach ($key in @('on_false','on_true')) { if ($def[$key]) { $r = Get-DefTexCandidates $def[$key] ($depth + 1); if (@($r).Count -gt 0) { return $r } } }
        }
        if ($type -eq 'minecraft:range_dispatch') {
            if ($def['fallback']) { $r = Get-DefTexCandidates $def['fallback'] ($depth + 1); if (@($r).Count -gt 0) { return $r } }
            foreach ($e in @($def['entries'])) { if ($e -and $e['model']) { $r = Get-DefTexCandidates $e['model'] ($depth + 1); if (@($r).Count -gt 0) { return $r } } }
        }
        if ($type -eq 'minecraft:composite') {
            foreach ($m in @($def['models'])) { $r = Get-DefTexCandidates $m ($depth + 1); if (@($r).Count -gt 0) { return $r } }
        }
        return @()
    }

    function Resolve-Asset([string]$tex) {
        if (-not $tex) { return $null }
        $t = $tex.Trim() -replace '^minecraft:', ''
        if ($t.StartsWith('#')) { return $null }
        if ($t -match '^textures/') { $t = $t.Substring(9) }
        if ($t -match '\.png$') { $t = $t.Substring(0, $t.Length - 4) }
        $cands = @()
        if ($t -match '^(item|block|entity)/') { $cands += "$t.png" }
        $baseName = $t -replace '^(item|block|entity)/', ''
        $cands += "item/$baseName.png"; $cands += "block/$baseName.png"; $cands += "entity/$baseName.png"
        foreach ($c in $cands) {
            if ($c.StartsWith('entity/')) {
                $entry = "assets/minecraft/textures/$c"
                if ($zip.GetEntry($entry)) { Save-Entry $entry $c; return $c }
            } elseif (Test-Path (Join-Path $assetDir $c)) { return $c }
        }
        return $null
    }

    # --- Icônes spéciales dessinées en 16x16 (bouclier, lits, bannières, coffres, tetes, pot) ---
    function Col([string]$hex) {
        $hex = $hex.TrimStart('#')
        return [System.Drawing.Color]::FromArgb(255, [Convert]::ToInt32($hex.Substring(0,2),16), [Convert]::ToInt32($hex.Substring(2,2),16), [Convert]::ToInt32($hex.Substring(4,2),16))
    }
    function Shade([System.Drawing.Color]$c, [double]$f) {
        return [System.Drawing.Color]::FromArgb(255, [Math]::Min(255,[int]($c.R * $f)), [Math]::Min(255,[int]($c.G * $f)), [Math]::Min(255,[int]($c.B * $f)))
    }
    function New-Icon { return New-Object System.Drawing.Bitmap 16, 16, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb) }
    function Px($bmp, [int]$x, [int]$y, $c) { if ($x -ge 0 -and $x -lt 16 -and $y -ge 0 -and $y -lt 16) { $bmp.SetPixel($x, $y, $c) } }
    function Fill($bmp, [int]$x0, [int]$y0, [int]$x1, [int]$y1, $c) {
        for ($y = $y0; $y -le $y1; $y++) { for ($x = $x0; $x -le $x1; $x++) { Px $bmp $x $y $c } }
    }
    function Draw-Pattern($bmp, [string[]]$rows, [hashtable]$pal) {
        for ($y = 0; $y -lt $rows.Count; $y++) {
            $row = $rows[$y]
            for ($x = 0; $x -lt $row.Length; $x++) {
                $ch = [string]$row[$x]
                if ($pal.ContainsKey($ch)) { $c = $pal[$ch]; for ($dy = 0; $dy -lt 2; $dy++) { for ($dx = 0; $dx -lt 2; $dx++) { Px $bmp ($x*2+$dx) ($y*2+$dy) $c } } }
            }
        }
    }
    function Save-Icon($bmp, [string]$rel) {
        $dest = Join-Path $assetDir $rel
        New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null
        $bmp.Save($dest, [System.Drawing.Imaging.ImageFormat]::Png)
        $bmp.Dispose()
    }

    # --- Blocs en 3D : rendu isométrique des cubes pleins à partir de leurs textures réelles ---
    $imgCache = @{}
    function Get-TexImg([string]$rel) {
        if (-not $rel) { return $null }
        if (-not $imgCache.ContainsKey($rel)) {
            $p = Join-Path $assetDir $rel
            if (-not (Test-Path $p)) { return $null }
            $imgCache[$rel] = [System.Drawing.Bitmap]::FromFile($p)
        }
        return $imgCache[$rel]
    }
    function Resolve-TexRel([string]$tex) {
        if (-not $tex) { return $null }
        $t = ([string]$tex).Trim() -replace '^minecraft:', '' -replace '^textures/', '' -replace '\.png$', ''
        $cands = @()
        if ($t.StartsWith('block/') -or $t.StartsWith('item/')) { $cands += "$t.png" }
        $base = $t -replace '^(block|item)/', ''
        $cands += "block/$base.png"; $cands += "item/$base.png"
        foreach ($c in $cands) {
            if (Test-Path (Join-Path $assetDir $c)) { return $c }
        }
        return $null
    }
    function Test-FullCubeModel([string]$modelPath, [int]$depth) {
        if (-not $modelPath -or $depth -gt 8) { return $false }
        $j = Get-McJson "assets/minecraft/models/$modelPath.json"
        if (-not $j) { return $false }
        $els = $j['elements']
        if ($els) {
            $arr = @($els)
            if ($arr.Count -eq 0) { return $false }
            foreach ($el in $arr) {
                $from = @($el['from']); $to = @($el['to'])
                if (-not $from -or -not $to -or $from.Count -lt 3 -or $to.Count -lt 3) { return $false }
                if ([double]$from[0] -ne 0 -or [double]$from[1] -ne 0 -or [double]$from[2] -ne 0) { return $false }
                if ([double]$to[0] -ne 16 -or [double]$to[1] -ne 16 -or [double]$to[2] -ne 16) { return $false }
            }
            return $true
        }
        if ($j['parent']) {
            $p = ([string]$j['parent']) -replace '^minecraft:', ''
            return (Test-FullCubeModel $p ($depth + 1))
        }
        return $false
    }
    function New-TintAttr([int]$rgb, [double]$bright) {
        $r = (([Math]::Max(0, [Math]::Min(255, ($rgb -shr 16) -band 0xFF))) / 255.0) * $bright
        $g = (([Math]::Max(0, [Math]::Min(255, ($rgb -shr 8) -band 0xFF))) / 255.0) * $bright
        $b = (([Math]::Max(0, [Math]::Min(255, $rgb -band 0xFF))) / 255.0) * $bright
        $cm = New-Object System.Drawing.Imaging.ColorMatrix
        $cm.Matrix00 = $r; $cm.Matrix11 = $g; $cm.Matrix22 = $b; $cm.Matrix33 = 1.0; $cm.Matrix44 = 1.0
        $ia = New-Object System.Drawing.Imaging.ImageAttributes
        $ia.SetColorMatrix($cm)
        return $ia
    }
    function Draw-CubeFace($g, $img, [double]$x1, [double]$y1, [double]$x2, [double]$y2, [double]$x3, [double]$y3, [int]$rgb, [double]$bright) {
        if (-not $img) { return }
        $pts = [System.Drawing.PointF[]]@(
            [System.Drawing.PointF]::new([float]$x1, [float]$y1),
            [System.Drawing.PointF]::new([float]$x2, [float]$y2),
            [System.Drawing.PointF]::new([float]$x3, [float]$y3)
        )
        $src = [System.Drawing.Rectangle]::new(0, 0, $img.Width, $img.Height)
        $attr = New-TintAttr $rgb $bright
        $g.DrawImage($img, $pts, $src, [System.Drawing.GraphicsUnit]::Pixel, $attr)
        $attr.Dispose()
    }
    function Get-CubeIcon([string]$name) {
        $def = Get-ItemDef $name
        if (-not $def) { return $null }
        $m = $def['model']
        if (-not $m -or [string]$m['type'] -ne 'minecraft:model') { return $null }
        $model = [string]$m['model']
        if (-not $model) { return $null }
        $model = $model -replace '^minecraft:', ''
        if (-not $model.StartsWith('block/')) { return $null }
        if (-not (Test-FullCubeModel $model 0)) { return $null }
        $texMap = Get-ModelTexMap $model
        $topTex = $null; $sideTex = $null; $overlayTex = $null
        foreach ($k in @('up','top','end','all','side','texture')) { if ($texMap.ContainsKey($k)) { $topTex = Resolve-TexRel $texMap[$k]; if ($topTex) { break } } }
        foreach ($k in @('side','north','front','all','east','west','up','top')) { if ($texMap.ContainsKey($k)) { $sideTex = Resolve-TexRel $texMap[$k]; if ($sideTex) { break } } }
        if ($texMap.ContainsKey('overlay')) { $overlayTex = Resolve-TexRel $texMap['overlay'] }
        if (-not $topTex -and -not $sideTex) { return $null }
        if (-not $topTex) { $topTex = $sideTex }
        if (-not $sideTex) { $sideTex = $topTex }
        $topTint = 0xFFFFFF; $sideTint = 0xFFFFFF; $overlayTint = 0xFFFFFF
        if ($m['tints']) {
            $t0 = @($m['tints'])[0]
            if ($t0) {
                $tt = [string]$t0['type']
                if ($tt -eq 'minecraft:grass') {
                    $topTint = 0x91BD59; $overlayTint = 0x91BD59
                } elseif ($tt -eq 'minecraft:foliage') {
                    $topTint = 0x71C55A; $sideTint = 0x71C55A
                } elseif ($tt -eq 'minecraft:constant') {
                    $rgb = [int](([int64]$t0['value']) -band 0xFFFFFF)
                    $topTint = $rgb; $sideTint = $rgb; $overlayTint = $rgb
                }
            }
        }
        $topImg = Get-TexImg $topTex
        $sideImg = Get-TexImg $sideTex
        $overlayImg = Get-TexImg $overlayTex
        if (-not $topImg -and -not $sideImg) { return $null }
        $bmp = New-Object System.Drawing.Bitmap 32, 32, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
        $g = [System.Drawing.Graphics]::FromImage($bmp)
        $g.Clear([System.Drawing.Color]::Transparent)
        $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::NearestNeighbor
        $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::Half
        $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::None
        # Face dessus (losange), face gauche (ombragée), face droite (plus sombre).
        Draw-CubeFace $g $topImg 16 1 30 10 2 10 $topTint 1.0
        Draw-CubeFace $g $sideImg 2 10 16 19 2 22 $sideTint 0.80
        if ($overlayImg) { Draw-CubeFace $g $overlayImg 2 10 16 19 2 22 $overlayTint 0.80 }
        Draw-CubeFace $g $sideImg 16 19 30 10 16 31 $sideTint 0.62
        if ($overlayImg) { Draw-CubeFace $g $overlayImg 16 19 30 10 16 31 $overlayTint 0.62 }
        $g.Dispose()
        $rel = "cube/$name.png"
        Save-Icon $bmp $rel
        return $rel
    }

    $dyeHex = @{
        white='F9FFFE'; orange='F9801D'; magenta='C74EBD'; light_blue='3AB3DA'; yellow='FED83D';
        lime='80C71F'; pink='F38BAA'; gray='474F52'; light_gray='9D9D97'; cyan='169C9C';
        purple='8932B8'; blue='3C44AA'; brown='835432'; green='5E7C16'; red='B02E26'; black='1D1D21'
    }
    $skullPal = @{
        skeleton='D8D8D8|9A9A9A|2A2A2A'; wither='5A5A5A|3A3A3A|101010'; zombie='4C8B3A|356427|1B3A12';
        creeper='58B558|3E8E3E|0E2A0E'; piglin='E2A18A|C07C68|3A1E1E'; dragon='2A2433|19161F|8A5BC0'; player='B5886A|3B2A1A|FFFFFF'
    }
    $skullRows = @{
        skeleton=@('..SSSS..','.SSSSSS.','SSSSSSSS','SSKSSKSS','SSKSSKSS','SSSSSSSS','.SSKKSS.','..SSSS..');
        wither=@('..SSSS..','.SSSSSS.','SSSSSSSS','SSKSSKSS','SSKSSKSS','SSSSSSSS','.SSKKSS.','..SSSS..');
        zombie=@('..SSSS..','.SSSSSS.','SSSSSSSS','SSKSSKSS','SSKSSKSS','SSSSSSSS','.SSKKSS.','..SSSS..');
        creeper=@('SSSSSSSS','SSSSSSSS','SKKSSKKS','SKKSSKKS','SSSKKSSS','SSKKKKSS','SSKKKKSS','SSSSSSSS');
        piglin=@('..SSSS..','.SSSSSS.','SSSSSSSS','SSKSSKSS','SSSSSSSS','SSSGGSGS','.SSSSSS.','..SSSS..');
        dragon=@('..SSSS..','.SSSSSS.','SSSSSSSS','SSKSSKSS','SSKSSKSS','SSSSSSSS','.SSKKSS.','..SSSS..');
        player=@('..HHHH..','.HHHHHH.','HHHHHHHH','HHSSSSHH','SSKSSKSS','SSSSSSSS','.SSMMSS.','..SSSS..')
    }
    $specialOverrides = @{
        'enchanted_golden_apple' = 'item/golden_apple.png';
        'debug_stick' = 'item/stick.png';
        'decorated_pot' = 'special/pot.png';
        'copper_golem_statue' = 'block/copper_block.png';
        'exposed_copper_golem_statue' = 'block/exposed_copper.png';
        'weathered_copper_golem_statue' = 'block/weathered_copper.png';
        'oxidized_copper_golem_statue' = 'block/oxidized_copper.png'
    }
    $chestSpecs = @{
        chest = @('A87B42','6B4A24','C9C9C9'); trapped_chest = @('A87B42','6B4A24','D9534F');
        ender_chest = @('1E3B3A','0E1F20','55FFFF'); copper_chest = @('C46B3C','8A4524','9BE3C6');
        exposed_copper_chest = @('B8744E','7A4A30','9BE3C6'); weathered_copper_chest = @('7F9B7A','4E664C','9BE3C6');
        oxidized_copper_chest = @('4FA38C','2E6B5C','9BE3C6')
    }

    $itemNames = @()
    foreach ($e in $zip.Entries) {
        if ($e.FullName -match '^assets/minecraft/items/(.+)\.json$') { $itemNames += $Matches[1] }
    }
    $itemNames = $itemNames | Sort-Object

    $iconMap = [ordered]@{}
    $unresolved = @()
    foreach ($name in $itemNames) {
        $rel = $null
        if ($name -notmatch '^(shield|air|decorated_pot|.*_banner|.*_bed|.*chest|.*_skull|.*_head)$') {
            $cubeRel = Get-CubeIcon $name
            if ($cubeRel) { $rel = $cubeRel }
        }
        if ($rel) {
            # icône de cube 3D déjà générée
        } elseif ($name -eq 'shield') {
            $rel = 'special/shield.png'
            $shieldSrc = Join-Path $assetDir 'entity/shield/shield_base_nopattern.png'
            if (-not (Test-Path $shieldSrc)) { $shieldSrc = Join-Path $assetDir 'entity/shield/shield_base.png' }
            if (Test-Path $shieldSrc) {
                $src = [System.Drawing.Bitmap]::FromFile($shieldSrc)
                $bmp = New-Object System.Drawing.Bitmap 16, 16, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
                $g = [System.Drawing.Graphics]::FromImage($bmp)
                $g.Clear([System.Drawing.Color]::Transparent)
                $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::NearestNeighbor
                $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::Half
                $g.DrawImage($src, [System.Drawing.RectangleF]::new(3.5, 0, 9, 16), [System.Drawing.RectangleF]::new(0, 0, 13, 23), [System.Drawing.GraphicsUnit]::Pixel)
                $g.Dispose(); $src.Dispose()
                Save-Icon $bmp $rel
            }
        } elseif ($name -match '^(white|orange|magenta|light_blue|yellow|lime|pink|gray|light_gray|cyan|purple|blue|brown|green|red|black)_banner$') {
            $colorName = $Matches[1]
            $rel = "special/banner_$colorName.png"
            $c = Col $dyeHex[$colorName]; $light = Shade $c 1.18; $dark = Shade $c 0.72
            $bmp = New-Icon
            $pole = Col '6B4E2E'; $poleDark = Col '4A3520'
            for ($y = 1; $y -le 14; $y++) { Px $bmp 2 $y $pole; if ($y -le 13) { Px $bmp 3 $y $poleDark } }
            for ($y = 1; $y -le 9; $y++) { for ($x = 4; $x -le 13; $x++) { Px $bmp $x $y $(if (($x -eq 13) -or ($y -eq 9)) { $dark } elseif ($y -eq 1) { $light } else { $c }) } }
            for ($y = 10; $y -le 12; $y++) {
                if ($y -eq 10) { foreach ($x in @(4,5,6,7,8,9,10,11,12,13)) { Px $bmp $x $y $dark } }
                if ($y -eq 11) { foreach ($x in @(4,5,11,12,13)) { Px $bmp $x $y $c } }
                if ($y -eq 12) { foreach ($x in @(4,12)) { Px $bmp $x $y $dark } }
            }
            for ($x = 4; $x -le 13; $x++) { if ($x -ne 4) { Px $bmp $x 1 $light } }
            Save-Icon $bmp $rel
        } elseif ($name -match '^(white|orange|magenta|light_blue|yellow|lime|pink|gray|light_gray|cyan|purple|blue|brown|green|red|black)_bed$') {
            $colorName = $Matches[1]
            $rel = "special/bed_$colorName.png"
            $c = Col $dyeHex[$colorName]; $light = Shade $c 1.15; $dark = Shade $c 0.72
            $bmp = New-Icon
            $wood = Col '8B6239'; $woodDark = Col '5A3E22'; $sheet = Col 'E4E4E4'; $pillow = Col 'FFFFFF'; $pillowShade = Col 'C9C9C9'
            Fill $bmp 1 11 2 14 $woodDark; Fill $bmp 13 11 14 14 $woodDark
            Fill $bmp 1 10 14 11 $wood; for ($x = 1; $x -le 14; $x++) { Px $bmp $x 11 $woodDark }
            Fill $bmp 1 6 14 9 $sheet
            Fill $bmp 4 5 13 9 $c; for ($y = 5; $y -le 9; $y++) { Px $bmp 13 $y $dark }; for ($x = 4; $x -le 13; $x++) { Px $bmp $x 5 $light }
            Fill $bmp 1 4 4 6 $pillow; for ($y = 4; $y -le 6; $y++) { Px $bmp 4 $y $pillowShade }; Px $bmp 1 6 $pillowShade
            for ($x = 1; $x -le 14; $x++) { Px $bmp $x 12 (Col '2A1C10') }
            Save-Icon $bmp $rel
        } elseif ($chestSpecs.ContainsKey($name)) {
            $spec = $chestSpecs[$name]
            $rel = "special/chest_$name.png"
            $base = Col $spec[0]; $dark = Col $spec[1]; $latch = Col $spec[2]; $light = Shade $base 1.18
            $bmp = New-Icon
            Fill $bmp 1 3 14 12 $base
            for ($x = 1; $x -le 14; $x++) { Px $bmp $x 3 $dark; Px $bmp $x 12 $dark; Px $bmp $x 7 $dark; Px $bmp $x 4 $light }
            for ($y = 3; $y -le 12; $y++) { Px $bmp 1 $y $dark; Px $bmp 14 $y $dark }
            Fill $bmp 7 6 8 8 $latch; Px $bmp 7 7 $dark; Px $bmp 8 7 $dark; Px $bmp 7 8 $dark; Px $bmp 8 8 $dark
            Save-Icon $bmp $rel
        } elseif ($name -match '^(skeleton_skull|wither_skeleton_skull|zombie_head|creeper_head|piglin_head|dragon_head|player_head)$') {
            $kind = switch ($name) { 'skeleton_skull' { 'skeleton' } 'wither_skeleton_skull' { 'wither' } 'zombie_head' { 'zombie' } 'creeper_head' { 'creeper' } 'piglin_head' { 'piglin' } 'dragon_head' { 'dragon' } default { 'player' } }
            $rel = "special/head_$kind.png"
            if (-not (Test-Path (Join-Path $assetDir $rel))) {
                $parts = $skullPal[$kind].Split('|')
                $pal = @{ S=(Col $parts[0]); G=(Col $parts[1]); K=(Col $parts[2]); H=(Col '3B2A1A'); M=(Col '7A4A3A') }
                $bmp = New-Icon
                Draw-Pattern $bmp $skullRows[$kind] $pal
                Save-Icon $bmp $rel
            }
        } elseif ($name -eq 'decorated_pot') {
            $rel = 'special/pot.png'
            $bmp = New-Icon
            $rows = @('..DDDD..','.DDDDDD.','..DDDD..','.BSSSSB.','.BSDSSB.','.BSSDSB.','..SSSS..','..SSSS..')
            $pal = @{ D=(Col '5A2E22'); B=(Col '7A4030'); S=(Col 'B4644A') }
            Draw-Pattern $bmp $rows $pal
            Save-Icon $bmp $rel
        } elseif ($name -eq 'air') {
            $rel = 'special/air.png'
            if (-not (Test-Path (Join-Path $assetDir $rel))) {
                $bmp = New-Icon
                Save-Icon $bmp $rel
            }
        } elseif ($name -match '^waxed_(.+)$' -and $iconMap.Contains($Matches[1])) {
            $rel = $iconMap[$Matches[1]]
        } elseif (Test-Path (Join-Path $assetDir "item/$name.png")) {
            $rel = "item/$name.png"
        } elseif (Test-Path (Join-Path $assetDir "block/$name.png")) {
            $rel = "block/$name.png"
        } else {
            $def = Get-ItemDef $name
            if ($def -and $def['model']) {
                foreach ($c in (Get-DefTexCandidates $def['model'])) {
                    $a = Resolve-Asset $c
                    if ($a) { $rel = $a; break }
                }
            }
            if (-not $rel -and $specialOverrides.ContainsKey($name)) {
                $o = $specialOverrides[$name]
                if (Test-Path (Join-Path $assetDir $o)) { $rel = $o }
            }
            if (-not $rel) {
                $bases = @($name)
                foreach ($s in @('_slab','_stairs','_wall','_fence_gate','_fence','_trapdoor','_door','_button','_pressure_plate','_sign','_hanging_sign')) {
                    if ($name.EndsWith($s)) { $bases += $name.Substring(0, $name.Length - $s.Length) }
                }
                foreach ($b in $bases) {
                    foreach ($c in @("item/$b.png","block/$b.png","block/${b}_side.png","block/${b}_top.png","block/${b}_front.png","block/${b}_planks.png")) {
                        if (Test-Path (Join-Path $assetDir $c)) { $rel = $c; break }
                    }
                    if ($rel) { break }
                }
            }
        }
        if ($rel) { $iconMap[$name] = $rel } else { $unresolved += $name }
    }
    $stillUnresolved = @()
    foreach ($n in $unresolved) {
        if ($n -match '^waxed_(.+)$' -and $iconMap.Contains($Matches[1])) { $iconMap[$n] = $iconMap[$Matches[1]] } else { $stillUnresolved += $n }
    }
    $unresolved = $stillUnresolved
    $iconsJson = $iconMap | ConvertTo-Json -Depth 3
    [System.IO.File]::WriteAllText((Join-Path $OutDir 'icons.json'), $iconsJson, [System.Text.UTF8Encoding]::new($false))

    # --- Textures de blocs pour le rendu texturé de la carte (carte principale + carte seed) ---
    $blockTexMap = [ordered]@{}
    foreach ($name in $itemNames) {
        $def = Get-ItemDef $name
        if (-not $def) { continue }
        $m = $def['model']
        if (-not $m -or [string]$m['type'] -ne 'minecraft:model') { continue }
        $model = ([string]$m['model']) -replace '^minecraft:', ''
        $isBlockModel = $model.StartsWith('block/')
        if (-not $isBlockModel -and -not $model.StartsWith('item/')) { continue }
        $texMap = Get-ModelTexMap $model
        $top = $null; $side = $null
        foreach ($k in @('up','top','end','all','side','texture','layer0','north','front')) {
            if ($texMap.ContainsKey($k)) { $r = Resolve-TexRel $texMap[$k]; if ($r) { $top = $r; break } }
        }
        foreach ($k in @('side','north','front','all','east','west','up','top','texture','layer0')) {
            if ($texMap.ContainsKey($k)) { $r = Resolve-TexRel $texMap[$k]; if ($r) { $side = $r; break } }
        }
        if (-not $top -and -not $side) { continue }
        if (-not $isBlockModel -and -not (($top -and $top.StartsWith('block/')) -or ($side -and $side.StartsWith('block/')))) { continue }
        if (-not $side) { $side = $top }
        if (-not $top) { $top = $side }
        $tint = 'none'
        if ($m['tints']) {
            $t0 = @($m['tints'])[0]
            if ($t0) {
                $tt = [string]$t0['type']
                if ($tt -eq 'minecraft:grass') { $tint = 'grass' }
                elseif ($tt -eq 'minecraft:foliage') { $tint = 'foliage' }
                elseif ($tt -eq 'minecraft:water') { $tint = 'water' }
                elseif ($tt -eq 'minecraft:constant') {
                    $rgb = [int](([int64]$t0['value']) -band 0xFFFFFF)
                    $tint = '#' + $rgb.ToString('X6')
                }
            }
        }
        $blockTexMap[$name] = [ordered]@{ top = $top; side = $side; tint = $tint }
    }
    if ((-not $blockTexMap.Contains('water')) -and (Test-Path (Join-Path $assetDir 'block/water_still.png'))) {
        $blockTexMap['water'] = [ordered]@{ top = 'block/water_still.png'; side = 'block/water_still.png'; tint = 'water' }
    }
    if ((-not $blockTexMap.Contains('lava')) -and (Test-Path (Join-Path $assetDir 'block/lava_still.png'))) {
        $blockTexMap['lava'] = [ordered]@{ top = 'block/lava_still.png'; side = 'block/lava_still.png'; tint = 'none' }
    }
    if ((-not $blockTexMap.Contains('snow')) -and (Test-Path (Join-Path $assetDir 'block/snow.png'))) {
        $blockTexMap['snow'] = [ordered]@{ top = 'block/snow.png'; side = 'block/snow.png'; tint = 'none' }
    }
    [System.IO.File]::WriteAllText((Join-Path $OutDir 'blocktex.json'), ($blockTexMap | ConvertTo-Json -Depth 3), [System.Text.UTF8Encoding]::new($false))
    Write-Host "Textures de blocs indexées : $($blockTexMap.Count)"
    foreach ($b in $imgCache.Values) { try { $b.Dispose() } catch { } }
    Write-Host "Icônes résolues : $($iconMap.Count) / $($itemNames.Count) ; non résolues : $($unresolved.Count)"
    if ($unresolved.Count -gt 0) { Write-Host ("Non résolues : " + ($unresolved -join ', ')) }
} finally {
    $zip.Dispose()
}

Write-Host "Assets Minecraft extraits : $count fichiers PNG -> $OutDir"







