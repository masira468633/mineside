# Feuille de route — MineSide

Chaque jalon produit un livrable testable sur PC et téléphone réels. Le code et les tests unitaires sont verts pour P1 → P6 ; la validation sur smartphone réel est faite pour P1 et reste à compléter pour P2 → P6.

| Jalon | Thème | État |
|---|---|---|
| P0 | Cadrage et squelette | ✅ Terminé |
| P1 | Liaison locale TLS, appairage, tableau de bord, inventaire | ✅ Validé sur matériel réel (2026-12-21) |
| P2 | Carte, waypoints, carte des grottes, entités | ✅ Code + tests + builds verts · validation matériel à faire |
| P3 | Carte avancée, waypoints enrichis, radar, apparence, gestion | ✅ Code + tests + builds verts · validation matériel à faire |
| P4 | Carte de graine (biomes réels), waypoints par coordonnées, suivi | ✅ Code + tests + builds verts · validation matériel à faire |
| P5 | Carte de graine v2, textures de blocs, structures, terrain texturé | ✅ Code + tests + builds verts · validation matériel à faire |
| P6 | Carte de graine v3 : relief, recherches avancées, mesure, grille, fiche structure | ✅ Code + tests + builds verts · validation matériel à faire |

## P0 — Cadrage (2026-12-20)

- Nom **MineSide**, Android 13+ (`minSdk 33`), Wi-Fi et USB dès P1, mod **Fabric client-only**, MVP tableau de bord + inventaire.
- Architecture, protocole binaire v1 et arborescence du dépôt.

## P1 — Liaison locale, tableau de bord, inventaire (validé le 2026-12-21)

- **Mod** : serveur local TCP dans TLS 1.3 (port `27431`), certificat ECDSA P-256 auto-signé, appairage par code à 6 chiffres, jetons hachés, commandes `/mineside pair|status|devices|revoke|stats`, messages `WORLD_STATE`, `PLAYER_STATE`, `INVENTORY_FULL`, `INVENTORY_SLOT`, `PING`/`PONG`.
- **Android** : connexion Wi-Fi ou USB (`127.0.0.1:27431`), épinglage SPKI, appairage, tableau de bord (coordonnées, vie/faim/armure/XP, effets, biome/heure), inventaire (41 slots, durabilité, détail d'objet).
- **Outils** : `tools/usb-connect.ps1`, `tools/build-mod.ps1`, `tools/build-android.ps1`.
- **Validation réelle** : appairage, tableau de bord et inventaire fonctionnels en Wi-Fi et en USB ; coût CPU mesuré via `/mineside stats` (cible ≤ 1 ms/tick).

## P2 — Carte, waypoints, carte des grottes, entités

- **Mod** : `ChunkExtractor` (palette + colonnes 16×16, surface ou tranche de grotte, 1 chunk/50 ms, re-vérification par empreinte FNV-1a 64 pour les constructions en temps réel), `MAP_CHUNK`/`CHUNK_UNLOAD`, `ENTITIES` (joueurs, passifs, hostiles, objets, boss dans 64 blocs), `CAP_MAP_CAVE`, `CAP_ENTITIES`, backpressure.
- **Android** : carte persistante en SQLite (`mineside_map.db`), zoom/pan, marqueur orienté + cône de vision, waypoints, entités, mode Surface/Grotte, toasts et style Minecraft (police bitmap, panneaux, boutons, dialogues, icônes d'objets).

## P3 — Carte avancée, waypoints enrichis, radar, apparence, gestion

- **Mod** : couches Y multiples (tranches de 16 blocs), mode `AUTO` via `skyAccess`, `AUTO_MARKS` (morts, lits/ancres, portails, bannières, magnétites), chat distant encadré (`SEND_CHAT`), `teamColor` et détail d'objet dans `ENTITIES`, caps `CAP_CAVE_LAYERS`/`CAP_AUTO_MARKS`.
- **Android** : mode Surface/Grotte/Auto et sélection Y, points automatiques, waypoints avancés (icônes, groupes, sets, temporaires, recherche/tri, édition, annulation, export/import JSON, partage chat, création par coordonnées), aperçu de la graine, radar d'entités avec visages, styles de carte, gestion de la base (stats, compactage, sauvegarde/restauration, effacement), apparence (mini-carte ronde/carrée, taille, opacité, cadre, échelle).
- **Assets** : 1686 icônes d'objets, 402 blocs isométriques, 746 textures d'entités, sprites GUI et police du jeu.

## P4 — Carte de graine, waypoints enrichis, icônes d'entités

- **Mod** : `SeedMapService` (biomes réels de la graine via le générateur du serveur intégré), tuiles 64 quarts (`SEED_MAP_TILE`/`SEED_MAP_REQUEST`), `CAP_SEED_MAP`, cache par dimension.
- **Android** : `SeedMapScreen` plein écran (Surface/Nether/End, zoom/pan, marqueur joueur, waypoints, réticule et biome sous le centre, légende avec recherche), cache SQLite `seed_tiles` par monde et graine, logique de waypoints testée (`WaypointLogic`), fiche au toucher, suivi avec flèche, icônes d'entités recadrées proprement.

## P5 — Carte de graine v2, textures de blocs, structures

- **Mod** : LOD streamé 64/256/1024 quarts sur 3 workers (`CAP_SEED_MAP_V2`), `SeedStructureService` (structures déterministes par cellule de 512 blocs), `SeedTerrainService` (terrain de surface réel par chunk), caps `CAP_SEED_STRUCTURES` et `CAP_SEED_TERRAIN`.
- **Android** : `MapTextures` (rendu 8 px/bloc avec les vraies textures de blocs, teinte biome/eau/feuille, relief), marqueurs et légende des structures, ordonnanceur LOD continu, `MapStore` v5 avec WAL (`seed_tiles.span`, `seed_structures`, `seed_terrain`), mini-carte recentrée sur les blocs (64–384 blocs), visages d'entités 32×32.

## P6 — Carte de graine v3 façon Chunkbase

- **Mod** : `SeedReliefService` (altitudes réelles sur grilles 32×32 pour 1024/4096/8192 blocs, `SEED_RELIEF`) et `SeedSearchService` (structure la plus proche, biome le plus proche, combinaison de deux structures, conditions de terrain biome + relief plat, `SEED_SEARCH`), caps `CAP_SEED_RELIEF` et `CAP_SEED_SEARCH`.
- **Android** : calque relief hypsométrique avec ombrage, grille de coordonnées adaptative, mesure A/B (ligne droite + Manhattan + ΔX/ΔZ), aller à des coordonnées, recherche avancée à 4 modes avec marqueurs cliquables, filtres par famille de structures, fiche structure au toucher, altitude sous le centre, `MapStore` v6 (`seed_relief`).

## Validation restante avant v1.0

- [ ] Validation matérielle P2 → P6 (carte, carte seed, relief, recherches, mesure, migration v6) et test réel PC ↔ téléphone en Wi-Fi et USB.
- [ ] APK release signé avec une vraie clé (R8/shrink actifs ; sans `android/keystore.properties`, l'APK est signé avec la clé debug).
- [ ] Audit performances PC + téléphone (CPU, RAM, batterie) et tests de robustesse (déconnexions, changement de dimension, redémarrage du jeu, plusieurs mondes).
- [ ] Notes d'installation détaillées (Fabric, APK, Wi-Fi, USB).
- [ ] Réglages du mod en jeu et journal de diagnostic.
- [ ] i18n FR/EN (l'interface est actuellement en français).

## Hors périmètre v1

- Statistiques de session, index et recherche de minerais, calculateurs (Nether, enchantement, craft, durabilité), alertes locales.
- Tuiles réordonnables, thèmes de l'application, multi-appareils.
- Navigateur de recettes (type JEI déporté), inventaire des conteneurs ouverts, API de plugins.
- Support d'autres chargeurs (NeoForge/Forge) et écran de configuration graphique côté mod.
