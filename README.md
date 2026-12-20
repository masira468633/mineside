# MineSide

Écosystème compagnon entre **Minecraft Java Edition 26.4.1** sur PC Windows et un **téléphone Android** : le téléphone sert d'écran secondaire et de moteur pour les traitements annexes (carte, coordonnées, stats, inventaire, outils), pendant que Minecraft garde la simulation et le rendu.

- **100 % local** : Wi-Fi (LAN) ou USB (`adb reverse`). Aucun serveur externe, aucun compte, aucun Internet en jeu, zéro télémétrie.
- **Gratuit et open source** (MIT).
- **Léger côté PC** : un mod client Fabric minimal, sans rendu ni interface lourde ; les fonctions coûteuses vivent sur le téléphone.
- **Personnalisable** : tableau de bord composé de tuiles, thème sombre, réglages par appareil.

> Nom : **MineSide**. Dossier : `Documents\projet opencode en cours\mineside`.

## État

**Cadrage validé** (2026-12-20) — docs et squelette prêts, aucun code encore. Décisions verrouillées :
- téléphone **Android 13+** → `minSdk 33`, TLS 1.3 et Compose sans rétrocompatibilité ;
- **Wi-Fi et USB dès P1** ;
- **Fabric** (Loader 0.20.1) ;
- premier MVP : **tableau de bord + inventaire**, puis carte/waypoints (P2) ;
- Minecraft installé via **SKLauncher** (à installer avec Java 25, puis instance Fabric 26.4.1).

## Cibles techniques

| Élément | Valeur (vérifiée le 2026-12-20) |
|---|---|
| Minecraft | Java Edition **26.4.1** (protocole 779, sorti le 17/12/2026) |
| Runtime Minecraft | **Java 25** obligatoire |
| Mod loader | **Fabric** Loader `0.20.1`, Fabric API `0.170.0+26.4.1` (Loom `1.19`, Gradle `9.8.0`) |
| PC | Mod client uniquement, `src/client` (aucun mod côté serveur requis) |
| Android | Kotlin natif, Jetpack Compose, `minSdk 33` (Android 13+), cible Android 16/17 |
| Transport | TCP `27431` dans TLS 1.3, certificat auto-signé épinglé ; Wi-Fi direct ou USB via `adb reverse` |
| Build PC | JDK 25 + Gradle wrapper (Loom télécharge Minecraft déobfusqué) |
| Build Android | JDK 21 (présent) + Android SDK ligne de commande + Gradle wrapper, sans Android Studio |
| Lanceur Minecraft | SKLauncher (à installer) + instance Fabric 26.4.1 + Java 25 |

## Arborescence prévue

```
mineside/
├── README.md
├── docs/
│   ├── ARCHITECTURE.md   # composants, répartition PC/téléphone, perfs, sécurité
│   ├── PROTOCOL.md       # protocole binaire MineSide v1 (brouillon)
│   └── ROADMAP.md        # jalons P0→P4 et critères d'acceptation
├── pc-mod/               # mod Fabric (Java 25) — à créer en P1
├── android/              # app Android (Kotlin) — à créer en P1
└── tools/                # scripts dev/USB (adb reverse, build, install) — à créer en P1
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
