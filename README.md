<p align="center">
  <img src="docs/logo.svg" width="112" alt="Logo MineSide">
</p>

<h1 align="center">MineSide</h1>

<p align="center">
  <strong>Le compagnon Android de Minecraft Java Edition.</strong><br>
  Écran secondaire, mini-carte, carte des grottes, carte de graine façon Chunkbase et inventaire —<br>
  calculés sur le téléphone, en Wi-Fi ou en USB, sans serveur ni compte.
</p>

<p align="center">
  <a href="https://github.com/masira468633/mineside/actions/workflows/ci.yml"><img src="https://github.com/masira468633/mineside/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="https://github.com/masira468633/mineside/releases"><img src="https://img.shields.io/github/v/release/masira468633/mineside?include_prereleases&label=release&color=35e0d8" alt="Release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/licence-MIT-3da639" alt="Licence MIT"></a>
  <img src="https://img.shields.io/badge/Minecraft-26.4.1-62b47a" alt="Minecraft 26.4.1">
  <img src="https://img.shields.io/badge/Fabric-0.20.1-dbd0b4" alt="Fabric 0.20.1">
  <img src="https://img.shields.io/badge/Java-25-e76f00" alt="Java 25">
  <img src="https://img.shields.io/badge/Android-13%2B-3ddc84" alt="Android 13+">
  <img src="https://img.shields.io/badge/Kotlin-2.3-7f52ff" alt="Kotlin 2.3">
</p>

---

## En bref

**MineSide** relie **Minecraft Java Edition 26.4.1** (PC Windows, Fabric) à un **téléphone Android 13+**.
Le mod côté PC reste volontairement mince : il pousse l'état du joueur et des chunks compressés. L'application Android stocke, calcule et affiche tout le reste.

- **100 % local** — Wi-Fi (LAN) ou USB (`adb reverse`). Aucun serveur externe, aucun compte, aucune télémétrie.
- **Gratuit et open source** — licence MIT pour le code.
- **Léger côté PC** — mod Fabric client uniquement, sans rendu ni interface lourde.
- **Riche côté téléphone** — mini-carte temps réel, carte persistante, carte des grottes, carte de graine, waypoints, radar d'entités, inventaire complet.

> MineSide est un projet communautaire non officiel, non affilié à Mojang Studios ni à Microsoft.

## Fonctionnalités

| Sur le téléphone | Détails |
|---|---|
| **Compagnon** | Coordonnées, biome, heure, HUD vie/armure/faim/XP, armure et main gauche avec durabilité, mini-carte temps réel (ronde ou carrée, rotation selon le lacet, entités, waypoints). |
| **Carte explorée** | Rendu persistant des chunks reçus (surface, grottes multi-couches, mode automatique), zoom/pan, marqueur joueur orienté, grille, styles de couleurs, textures de blocs réelles. |
| **Waypoints** | Icônes, groupes, sets, waypoints temporaires, recherche/tri, fiche au toucher, suivi avec flèche, création par coordonnées, import/export JSON, partage dans le chat. |
| **Points automatiques** | Morts, lits/ancres, portails, bannières, magnétites. |
| **Radar d'entités** | Joueurs, hostiles, passifs, objets et boss avec visages/icônes, filtres et équipes. |
| **Carte de graine** | Biomes réels de la graine (Surface, Nether, End), structures déterministes, terrain texturé à fort zoom, calque relief, grille, mesure A/B, recherche avancée (structure, biome, combinaison, conditions de terrain). |
| **Inventaire** | 41 slots, durabilité, détail d'objet, icônes 3D isométriques fidèles au jeu. |
| **Interface** | Habillage Minecraft maison (police bitmap, panneaux, boutons, dialogues, icônes). |

## Architecture

```mermaid
flowchart LR
    subgraph PC["PC Windows"]
        MC["Minecraft Java 26.4.1 + Fabric"] --> MOD["Mod MineSide<br/>client uniquement"]
        MOD --> SRV["LocalServer<br/>TCP 27431 · TLS 1.3"]
    end

    subgraph PHONE["Téléphone Android 13+"]
        APP["App Kotlin / Compose"] <--> DB[("SQLite<br/>chunks · waypoints · graine")]
        APP --> UI["Compagnon · Carte · Carte seed · Inventaire"]
    end

    SRV <-->|"Wi-Fi ou USB (adb reverse)<br/>trames binaires v1"| APP
```

Le PC **pousse** un flux d'état compact ; le téléphone **stocke, calcule et affiche**. Le téléphone ne renvoie que des commandes légères (abonnements, réglages, chat). Voir [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) et [`docs/PROTOCOL.md`](docs/PROTOCOL.md).

## Prérequis

| Élément | Version |
|---|---|
| Minecraft Java Edition | **26.4.1** |
| Runtime Minecraft | **Java 25** |
| Mod loader | **Fabric** Loader 0.20.1 + Fabric API 0.170.0+26.4.1 |
| PC | Windows, JDK 25 pour compiler |
| Téléphone | **Android 13+** (`minSdk 33`) |
| Build Android | JDK 21, Android SDK (plateforme 36, build-tools) |
| Réseau | Même Wi-Fi, ou USB avec débogage USB et `adb` |

## Démarrage rapide

### 1. Compiler et installer le mod PC

```powershell
# Tests + jar ; -Deploy copie le jar dans .minecraft\mods
powershell -ExecutionPolicy Bypass -File tools\build-mod.ps1 -Deploy
```

Ou directement avec Gradle :

```powershell
.\pc-mod\gradlew.bat -p pc-mod test build
```

Le jar est produit dans `pc-mod/build/libs/mineside-0.1.0.jar`. Place-le dans le dossier `mods` de ton instance Fabric avec **Fabric API**.

### 2. Compiler et installer l'application Android

```powershell
# Tests + APK debug ; -Install installe via adb
powershell -ExecutionPolicy Bypass -File tools\build-android.ps1 -Install

# Variante release (R8/shrink)
powershell -ExecutionPolicy Bypass -File tools\build-android.ps1 -Release
```

APK généré : `android/app/build/outputs/apk/debug/app-debug.apk` (ou `release/app-release.apk`).
Sans `android/keystore.properties`, la variante release est signée avec la clé debug ; crée ce fichier (ignoré par git) avec `storeFile`, `storePassword`, `keyAlias` et `keyPassword` pour une vraie signature.

### 3. Connecter le téléphone

1. Lance Minecraft avec le mod et Fabric API.
2. Dans le chat : `/mineside pair` — un code à 6 chiffres s'affiche (valable 120 s).
3. Dans l'app (écran **Connexion**), saisis l'IP du PC (Wi-Fi) ou `127.0.0.1:27431` (USB), puis le code d'appairage.
4. **USB** : exécute d'abord `powershell -ExecutionPolicy Bypass -File tools\usb-connect.ps1` (lance `adb reverse tcp:27431 tcp:27431`).

### Commandes en jeu

| Commande | Effet |
|---|---|
| `/mineside pair` | Ouvre une fenêtre d'appairage (code à 6 chiffres, 120 s). |
| `/mineside status` | État du serveur local, appareils, coût CPU/tick, statistiques carte. |
| `/mineside devices` | Liste les appareils appairés. |
| `/mineside revoke <id>` | Révoque un appareil. |
| `/mineside stats` | Statistiques détaillées (tick, chunks, temps d'extraction). |

## Structure du dépôt

```text
mineside/
├── pc-mod/                 # Mod Fabric client-only (Java 25)
│   └── src/
│       ├── main/           # Protocole binaire v1 (partagé Android)
│       ├── client/         # Serveur local TLS, collecteur, carte, seed
│       └── test/           # Tests golden Java
├── android/                # App Kotlin + Jetpack Compose (Android 13+)
│   └── app/src/
│       ├── main/           # UI, carte, protocole, SQLite, assets MC
│       └── test/           # Tests protocole, carte, waypoints
├── tools/                  # Scripts PowerShell : build, USB, extraction assets
├── docs/                   # Architecture, protocole, roadmap, référence seed
├── .github/                # CI, modèles d'issues et de PR
├── LICENSE                 # MIT (code)
└── THIRD_PARTY_NOTICES.md  # Assets Minecraft et bibliothèques tierces
```

## Documentation

- [Architecture](docs/ARCHITECTURE.md) — composants, répartition PC/téléphone, budgets, sécurité.
- [Protocole v1](docs/PROTOCOL.md) — trame binaire, session, messages.
- [Feuille de route](docs/ROADMAP.md) — jalons P0 → P6 et critères d'acceptation.
- [Référence carte de graine](docs/SEED_MAP_REFERENCE.md) — analyse fonctionnelle du modèle Chunkbase.
- [Contribuer](CONTRIBUTING.md) · [Sécurité](SECURITY.md) · [Journal des versions](CHANGELOG.md)

## État du projet

| Jalon | Contenu | Statut |
|---|---|---|
| **P1** | Liaison locale TLS, appairage, tableau de bord, inventaire, Wi-Fi + USB | ✅ Validé sur matériel réel |
| **P2** | Carte, waypoints, vue monde, carte des grottes | ✅ Tests et builds verts |
| **P3** | Carte avancée, waypoints enrichis, radar, apparence, gestion | ✅ Tests et builds verts |
| **P4** | Carte de graine (biomes réels), waypoints par coordonnées, suivi | ✅ Tests et builds verts |
| **P5** | Carte de graine v2, textures de blocs, structures, relief texturé | ✅ Tests et builds verts |
| **P6** | Carte de graine v3 : relief, recherches avancées, mesure, grille, fiche structure | ✅ Tests et builds verts |

Les jalons P2 à P6 disposent de tests unitaires et de builds verts (debug et release R8) ; leur validation sur téléphone réel reste à compléter. Le détail est dans [`docs/ROADMAP.md`](docs/ROADMAP.md).

## Sécurité et vie privée

- Transport **TLS 1.3** obligatoire sur le port `27431`, certificat ECDSA P-256 auto-signé généré localement.
- Épinglage **SPKI** côté téléphone et appairage par code à 6 chiffres dérivé du certificat.
- Jetons d'appareil aléatoires (256 bits), stockés **hachés** côté PC ; révocation par `/mineside revoke`.
- Aucune donnée ne quitte le PC ou le téléphone ; aucun appel Internet.

Pour signaler une vulnérabilité, suis [`SECURITY.md`](SECURITY.md).

## Licence et mentions tierces

Le code est distribué sous **MIT** (voir [`LICENSE`](LICENSE)).

Les textures, polices, sons et traductions extraits du client Minecraft (`android/app/src/main/assets/mc`) restent la propriété de **Mojang Studios / Microsoft** et ne sont pas couverts par la licence MIT. Voir [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
