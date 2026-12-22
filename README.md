# MineSide

Écosystème compagnon entre **Minecraft Java Edition 26.4.1** sur PC Windows et un **téléphone Android** : le téléphone sert d'écran secondaire et de moteur pour les traitements annexes (carte, coordonnées, stats, inventaire, outils), pendant que Minecraft garde la simulation et le rendu.

- **100 % local** : Wi-Fi (LAN) ou USB (`adb reverse`). Aucun serveur externe, aucun compte, aucun Internet en jeu, zéro télémétrie.
- **Gratuit et open source** (MIT).
- **Léger côté PC** : un mod client Fabric minimal, sans rendu ni interface lourde ; les fonctions coûteuses vivent sur le téléphone.
- **Personnalisable** : tableau de bord composé de tuiles, thème sombre, réglages par appareil.

> Nom : **MineSide**. Dossier : `Documents\projet opencode en cours\mineside`.

## État

**P1 — validé sur matériel réel** (2026-12-21 : Minecraft 26.4.1 + Fabric, appairage, Wi-Fi et USB).
**P2 + P3 + P4 + P5 + P6 (carte seed v3 façon Chunkbase) — code écrit, tests + builds verts (debug et release R8)** (2026-12-22 : calque Relief et recherches avancées calculés par le mod depuis la graine réelle, grille de coordonnées, mesure ligne droite/Manhattan, aller à des coordonnées, fiche structure au toucher, filtres par famille de structures ; s'ajoute à P5 : vraies textures de blocs sur la carte et la carte seed, structures déterministes, LOD/parallélisme du calcul seed, mini-carte Recentrée en blocs, visages/icônes améliorés). **P2 + P3 + P4 — tests + builds verts** (2026-12-21 : carte, waypoints avancés, vue monde, carte des grottes multi-couches + mode AUTO, mise à jour temps réel des constructions, radar d'entités à visages/icônes, points automatiques morts/lits/portails/bannières/magnétites, apparence et gestion de la carte, import/export/partage chat, icônes Minecraft complètes, UI toute en style MC, carte seed plein écran depuis la graine réelle avec cache SQLite, waypoints par coordonnées et suivi, icônes d'entités corrigées sans ronds noirs) ; validation sur matériel réel restante. Décisions verrouillées :
- téléphone **Android 13+** → `minSdk 33`, TLS 1.3 et Compose sans rétrocompatibilité ;
- **Wi-Fi et USB dès P1** ;
- **Fabric** (Loader 0.20.1) ;
- premier MVP : **tableau de bord + inventaire**, puis carte/waypoints (P2) ;
- Minecraft installé via **SKLauncher** (à installer avec Java 25, puis instance Fabric 26.4.1).

Où en est le code :
- `pc-mod/` : mod Fabric client-only (Java 25) — protocole v1 + tests, serveur TLS 1.3 (`LocalServer`), identité/certificat auto-signé (`Identity`), config `config/mineside/config.json`, collecteur d'état monde/joueur/inventaire/entités (`GameCollector`, message `ENTITIES` enrichi couleur d'équipe + objet au sol, `AUTO_MARKS` morts/lits/portails/bannières/magnétites, `SEND_CHAT` sécurisé), extraction carte (`ChunkExtractor` : palette + 256 colonnes, surface ou couches grotte par tranche Y de 16 blocs, mode AUTO selon `skyAccess`, 1 chunk/50 ms, re-vérification par empreinte pour les constructions en temps réel, `MAP_CHUNK`/`CHUNK_UNLOAD` avec `y`, backpressure), carte seed (`SeedMapService` : biomes réels de la graine via le générateur du serveur intégré, LOD 64/256/1024 quarts sur 3 workers + cache LRU 2048, `SEED_MAP_TILE`/`SEED_MAP_REQUEST` avec `spanQuarts`, `CAP_SEED_MAP_V2` ; `SeedStructureService` : structures déterministes par cellule de 512 blocs, `SEED_STRUCTURES`/`SEED_STRUCTURES_REQUEST`, `CAP_SEED_STRUCTURES` ; `SeedTerrainService` : terrain de surface réel d'un chunk pour le rendu texturé, `SEED_TERRAIN`/`SEED_TERRAIN_REQUEST`, `CAP_SEED_TERRAIN` ; `SeedReliefService` : tuiles d'altitudes réelles (calque Elevation, 32×32 points sur 1024/4096/8192 blocs), `SEED_RELIEF`/`SEED_RELIEF_REQUEST`, `CAP_SEED_RELIEF` ; `SeedSearchService` : structure/biome le plus proche, combinaison de structures, conditions de terrain (biome + relief plat), `SEED_SEARCH`/`SEED_SEARCH_REQUEST`, `CAP_SEED_SEARCH`), commandes `/mineside pair|status|devices|revoke|stats` (stats tick + carte). Build : `gradlew test build` avec JDK 25 (Loom 1.20-SNAPSHOT, Gradle 9.9.4). Jar : `pc-mod/build/libs/mineside-0.1.0.jar`.
- `android/` : app Kotlin + Compose - protocole + tests, TLS 1.3 épinglé SPKI + appairage, connexion Wi-Fi/USB. Toutes les pages en style Minecraft (police bitmap, panneaux/boutons/champs/dialogues issus du jar par `tools/extract-mc-assets.ps1`, icônes complètes : 1686/1686 objets du jeu dont bouclier 3D réel, 402 blocs isométriques, 746 textures d'entités pour les visages). Écran principal **compagnon paysage** : coordonnées, HUD cœur/armure/faim agrandi, 4 pièces d'armure + durabilité, main gauche + durabilité, mini-carte (ronde/carrée, rotation selon lacet, cardinaux, visages/icônes d'entités, équipes, radar filtré, waypoints auto, apparence réglable, modes Surface/Grotte/Auto + Y) ; carte complète (Canvas 16×16 par chunk, modes Surface/Grotte/Auto et tranches Y ±16, aperçu des biomes réels de la graine, marqueur orienté, waypoints avancés icônes/groupes/sets/temporaires/recherche/tri/fiche au toucher/suivi fléché/création par coordonnées/gestion des sets/modification/annulation/export-import/partage chat, points auto, entités au toucher, styles, gestion base sauvegarde/restauration/compactage/effacement), carte seed plein écran (zoom 0,05–16 px/bloc, Surface/Nether/End, LOD streamé, structures déterministes avec marqueurs/légende/bascule, terrain texturé à fort zoom, légende/recherche de biome, cache SQLite v6 tuiles+structures+terrain+relief WAL ; P6 : calque Relief (hypsométrie + ombrage, altitude sous le centre), grille de coordonnées adaptative, outil de mesure A/B ligne droite + Manhattan + ΔX/ΔZ, aller à des coordonnées, recherche avancée à 4 modes avec résultats cliquables/marqueurs, filtres par famille de structures dans la légende, masquage des structures au dézoome, fiche structure au toucher), rendu texturé par les vraies textures de blocs (`MapTextures`, teinte biome/relief/eau, carte principale et seed), mini-carte Recentrée sur les blocs (portée réglable 64–384 blocs) et inventaire (41 slots en grille, détail objet). Build : `gradlew :app:testDebugUnitTest :app:assembleDebug` avec JDK 21 et `ANDROID_HOME` (ou `tools/build-android.ps1`, `-Release` pour l'APK R8). APK debug : `android/app/build/outputs/apk/debug/app-debug.apk` ; APK release : `android/app/build/outputs/apk/release/app-release.apk`.
- `tools/usb-connect.ps1` : `adb reverse tcp:27431 tcp:27431` ; `tools/build-mod.ps1` (`-Deploy`), `tools/build-android.ps1` (`-Install`), `tools/extract-mc-assets.ps1` (assets Minecraft → `android/app/src/main/assets/mc`).
- Test réel P1 : jar `mineside-0.1.0.jar` + `fabric-api-0.170.0+26.4.1.jar` dans `.minecraft\mods`, APK debug installé sur le téléphone, appairage `/mineside pair`, tableau de bord et inventaire OK en Wi-Fi et USB ; `/mineside stats` affiche le coût du mod par tick.

## Build et installation

```powershell
# Mod PC : tests + jar (ajoute -Deploy pour copier dans .minecraft\mods)
powershell -ExecutionPolicy Bypass -File tools\build-mod.ps1 -Deploy

# Android : tests + APK debug (ajoute -Install pour installer via adb)
powershell -ExecutionPolicy Bypass -File tools\build-android.ps1
powershell -ExecutionPolicy Bypass -File tools\build-android.ps1 -Release
```

Le mod se construit avec **JDK 25** ; l'app Android avec **JDK 21** + `ANDROID_HOME`. L'APK release est signé avec la clé debug tant que `android/keystore.properties` est absent ; pour une vraie signature, créer ce fichier (ignoré par git) avec `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.

## Licence

Code sous **MIT** (`LICENSE`). Les textures, polices et sons extraits de Minecraft restent la propriété de Mojang/Microsoft et ne sont pas couverts par la licence du projet : voir [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md). Logo : [`docs/logo.svg`](docs/logo.svg).

## Cibles techniques

| Élément | Valeur (vérifiée le 2026-12-20) |
|---|---|
| Minecraft | Java Edition **26.4.1** (protocole 779, sorti le 17/12/2026) |
| Runtime Minecraft | **Java 25** obligatoire |
| Mod loader | **Fabric** Loader `0.20.1`, Fabric API `0.170.0+26.4.1` (Loom `1.20-SNAPSHOT`, Gradle wrapper `9.9.4`) |
| PC | Mod client uniquement, `src/client` (aucun mod côté serveur requis) |
| Android | Kotlin natif, Jetpack Compose, `minSdk 33` (Android 13+), cible Android 16/17 |
| Transport | TCP `27431` dans TLS 1.3, certificat auto-signé épinglé ; Wi-Fi direct ou USB via `adb reverse` |
| Build PC | JDK 25 + Gradle wrapper (Loom télécharge Minecraft déobfusqué) |
| Build Android | JDK 21 (présent) + Android SDK ligne de commande + Gradle wrapper, sans Android Studio |
| Lanceur Minecraft | SKLauncher (à installer) + instance Fabric 26.4.1 + Java 25 |

## Arborescence

```
mineside/
├── README.md
├── LICENSE               # MIT (code)
├── THIRD_PARTY_NOTICES.md # assets Mojang
├── docs/
│   ├── logo.svg          # logo de l'app
│   ├── ARCHITECTURE.md   # composants, répartition PC/téléphone, perfs, sécurité
│   ├── PROTOCOL.md       # protocole binaire MineSide v1
│   └── ROADMAP.md        # jalons P0→P4 et critères d'acceptation
├── pc-mod/               # mod Fabric client-only (Java 25)
├── android/              # app Android (Kotlin + Compose)
└── tools/                # scripts dev/USB (adb reverse, build, install)
```

## Ce que le projet fait

- **Écran secondaire** : mini-carte en temps réel (rendue sur le téléphone), coordonnées, biome, heure du monde, santé/faim/armure/XP, effets, inventaire, statistiques de session.
- **Déport des traitements** : rendu et stockage de la carte, index des minerais, statistiques, recherche d'objets, calculateurs (Nether, enchantement, craft, durabilité), waypoints et marqueurs de mort — tout est calculé et conservé sur le téléphone.
- **Extensible** : protocole documenté et messages typés, pensé pour ajouter des tuiles/outils sans toucher au mod.

## Ce que le projet ne fait pas

- Il ne réduit pas la RAM de base de Minecraft : la simulation, les chunks, les entités et le rendu restent sur le PC.
- Il n'offre pas de mods lourds côté PC : le gain vient du remplacement des mods annexes (carte, JEI, stats) par le téléphone, et d'un mod au budget mémoire/CPU strictement borné.
- Il ne fonctionne pas hors ligne sans le mod côté client, ni sur les éditions Bedrock.
- Il n'envoie rien vers Internet et n'utilise aucun service Google/Mojang en jeu.

## Documents

- [Architecture](docs/ARCHITECTURE.md)
- [Protocole v1](docs/PROTOCOL.md)
- [Feuille de route](docs/ROADMAP.md)
- [Licence MIT](LICENSE) · [Mentions tierces](THIRD_PARTY_NOTICES.md)
