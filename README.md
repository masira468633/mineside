# MineSide

Écosystème compagnon entre **Minecraft Java Edition 26.4.1** sur PC Windows et un **téléphone Android** : le téléphone sert d'écran secondaire et de moteur pour les traitements annexes (carte, coordonnées, stats, inventaire, outils), pendant que Minecraft garde la simulation et le rendu.

- **100 % local** : Wi-Fi (LAN) ou USB (`adb reverse`). Aucun serveur externe, aucun compte, aucun Internet en jeu, zéro télémétrie.
- **Gratuit et open source** (MIT).
- **Léger côté PC** : un mod client Fabric minimal, sans rendu ni interface lourde ; les fonctions coûteuses vivent sur le téléphone.
- **Personnalisable** : tableau de bord composé de tuiles, thème sombre, réglages par appareil.

> Nom : **MineSide**. Dossier : `Documents\projet opencode en cours\mineside`.

## État

**P1 — validé sur matériel réel** (2026-12-21 : Minecraft 26.4.1 + Fabric, appairage, Wi-Fi et USB).
**P2 — code écrit, tests + builds verts** (2026-12-21 : carte, waypoints, vue monde) ; validation sur matériel réel restante. Décisions verrouillées :
- téléphone **Android 13+** → `minSdk 33`, TLS 1.3 et Compose sans rétrocompatibilité ;
- **Wi-Fi et USB dès P1** ;
- **Fabric** (Loader 0.20.1) ;
- premier MVP : **tableau de bord + inventaire**, puis carte/waypoints (P2) ;
- Minecraft installé via **SKLauncher** (à installer avec Java 25, puis instance Fabric 26.4.1).

Où en est le code :
- `pc-mod/` : mod Fabric client-only (Java 25) — protocole v1 + tests, serveur TLS 1.3 (`LocalServer`), identité/certificat auto-signé (`Identity`), config `config/mineside/config.json`, collecteur d'état monde/joueur/inventaire (`GameCollector`), extraction carte (`ChunkExtractor` : palette + 256 colonnes, 1 chunk/100 ms, `MAP_CHUNK`/`CHUNK_UNLOAD`, backpressure), commandes `/mineside pair|status|devices|revoke|stats` (stats tick + carte). Build : `gradlew test build` avec JDK 25 (Loom 1.20-SNAPSHOT, Gradle 9.9.4). Jar : `pc-mod/build/libs/mineside-0.1.0.jar`.
- `android/` : app Kotlin + Compose - protocole + tests, TLS 1.3 épinglé SPKI + appairage, connexion Wi-Fi/USB. Écran principal **compagnon paysage** style Minecraft (textures/icônes/police/objets FR extraits du jar par `tools/extract-mc-assets.ps1`) : coordonnées, HUD cœur/armure/faim, 4 pièces d'armure + durabilité, main gauche + durabilité, mini-carte carrée à droite (ouvrir la carte complète au toucher/bouton CARTE) ; accès carte complète (Canvas 16×16 par chunk, zoom/pan, marqueur orienté, waypoints) et inventaire (41 slots). Build : `gradlew :app:testDebugUnitTest :app:assembleDebug` avec JDK 21 et `ANDROID_HOME`. APK : `android/app/build/outputs/apk/debug/app-debug.apk`.
- `tools/usb-connect.ps1` : `adb reverse tcp:27431 tcp:27431` ; `tools/build-mod.ps1` (`-Deploy`), `tools/build-android.ps1` (`-Install`), `tools/extract-mc-assets.ps1` (assets Minecraft → `android/app/src/main/assets/mc`).
- Test réel P1 : jar `mineside-0.1.0.jar` + `fabric-api-0.170.0+26.4.1.jar` dans `.minecraft\mods`, APK debug installé sur le téléphone, appairage `/mineside pair`, tableau de bord et inventaire OK en Wi-Fi et USB ; `/mineside stats` affiche le coût du mod par tick.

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
├── docs/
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
