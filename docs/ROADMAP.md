# Feuille de route — MineSide

Chaque phase se termine par un livrable testable sur le PC et le téléphone réels.

## P0 — Cadrage et squelette (fait le 2026-12-20)
- [x] Dossier `mineside/`, README, architecture, protocole v1 brouillon, roadmap, dépôt Git local.
- [x] Décisions : **MineSide**, Android 13+ (`minSdk 33`), Wi-Fi + USB dès P1, **Fabric**, MVP tableau de bord + inventaire, SKLauncher.
- [x] Installer SKLauncher + Java 25 + instance Fabric 26.4.1 ; JDK 25 et Android SDK (hors code).

## P1 — Prototype de liaison locale + tableau de bord + inventaire (fait le 2026-12-21)
Objectif : voir l'état du joueur et l'inventaire sur le téléphone, en Wi-Fi **et** en USB.
- **Validé sur matériel réel** (2026-12-21) : Minecraft 26.4.1 + Fabric 0.20.1 (SKLauncher), jar + Fabric API dans `.minecraft\mods`, appairage, tableau de bord et inventaire en Wi-Fi et USB ; coût thread client mesuré par `/mineside stats` (moyenne/pic ms par tick, cible ≤ 1 ms).

- **Mod** `pc-mod/` : Fabric 26.4.1 (Loom 1.20-SNAPSHOT, Gradle 9.9.4, Java 25, sans Yarn), config, `/mineside pair|status|devices|revoke|stats`, serveur TCP + TLS 1.3 avec certificat auto-signé, appairage par code à 6 chiffres, `WORLD_STATE`, `PLAYER_STATE`, `INVENTORY_FULL`/`INVENTORY_SLOT`, `PING/PONG` — **écrit, tests + jar verts**.
- **Android** `android/` : projet Kotlin + Compose (`minSdk 33`, AGP 9.0.1, Kotlin 2.3.20), écran connexion (Wi-Fi / USB), épinglage + appairage, tableau de bord (coordonnées, vie/faim/armure/XP, effets, biome/heure, RTT), écran inventaire (grille hotbar/inventaire + armure + main secondaire, durabilité, détail) — **écrit, 8 tests + APK debug verts**.
- **Outils** : `tools/usb-connect.ps1` (`adb reverse`), `tools/build-mod.ps1` (`-Deploy` copie le jar dans `.minecraft\mods`), `tools/build-android.ps1` (`-Install` via adb) — **fait**.
- **Critères d'acceptation** :
  - le téléphone affiche position, santé, faim, armure, XP, effets, biome et heure à ≤ 10 Hz de rafraîchissement, avec < 2 s de latence de bout en bout ;
  - inventaire correct (41 slots, deltas, changement de monde/dimension), recherche et durabilité fonctionnelles ;
  - connexion Wi-Fi et connexion USB fonctionnelles sur le téléphone cible ;
  - appairage : un téléphone non appairé est refusé, la révocation coupe l'accès ;
  - CPU du mod mesuré : ≤ 1 ms/tick moyen sur le thread client (cible), 0 allocation de chunk ;
  - APK debug installé par `adb install`, jar dans le dossier `mods` de l'instance SKLauncher Fabric.

## P2 — Carte, waypoints, monde, carte des grottes, temps réel, entités (code écrit, tests + builds verts le 2026-12-21 ; validation matériel à faire)
- **Mod** : `ChunkExtractor` (palette + 256 colonnes, tranche surface ou tranche grotte au niveau Y du joueur avec flag `MAP_COL_CAVE`, 1 chunk/50 ms, chunks les plus proches d'abord puis re-vérification round-robin par empreinte FNV-1a 64 pour les constructions en temps réel), `MAP_CHUNK`/`CHUNK_UNLOAD` (avec `kind`), `ENTITIES` (`0x17` : joueurs, passifs, hostiles, objets, boss dans 64 blocs, ≤ 128, ~4 Hz), abonnements (`SET_SUBSCRIPTIONS` + `mapMode` + `entitiesEnabled`), `CAP_MAP_CAVE` + `CAP_ENTITIES` dans `HELLO_ACK`, `REQUEST_SYNC` flag carte, backpressure, `mapStreaming=1` par défaut, `seed` en fin de `WORLD_STATE`, stats carte dans `/mineside stats` — **fait**.
- **Android** : rendu de carte (Canvas + bitmap 16×16 par chunk mis à l'échelle sans interpolation, zoom/pan, marqueur joueur orienté + cône de vision, ombrage relief, teinte « grotte » sombre + cavités éclaircies), stockage persistant par monde/dimension/mode en SQLite brut `mineside_map.db` v2 (table `chunks` PK `(world, dim, cx, cz, kind)`, migration v1→v2), waypoints (ajout par appui long ou « Waypoint ici », couleurs, centrage, suppression ; `kind=1` prêt pour les marqueurs de mort), entités affichées sur mini-carte et carte complète (couleur par catégorie, nom des joueurs), bascule Surface/Grotte et radar d'entités, indicateur LIVE + compteur de chunks, vue monde (biome, heure, météo, difficulté, graine), onglet Carte, abonnement carte actif seulement quand l'onglet est visible, **toutes les pages en style Minecraft** (police bitmap, panneaux/boutons/champs/dialogues MC, icônes générées pour 1686/1686 objets — bouclier, bannières, lits, têtes, etc. — dans l'inventaire et le HUD) — **fait**.
- **Reste à valider sur matériel réel** :
  - [ ] carte explorée persistante après redémarrage de l'app et reconnexion ;
  - [ ] constructions visibles en temps réel (placement/casse d'un bloc reflété sur le téléphone) ;
  - [ ] carte des grottes (tranche Y courante, changement de tranche) et radar d'entités (couleurs, ~4 Hz) ;
  - [ ] déplacement fluide sur 500+ chunks stockés ;
  - [ ] extraction ≤ 1 chunk / 50 ms en régime temps réel, pas de saccade perceptible dans Minecraft (frametime avant/après, `/mineside stats`) ;
  - [ ] Wi-Fi : débit carte mesuré et documenté.

## P3 — Carte avancée, waypoints, radar, apparence, gestion (code écrit, tests + builds verts le 2026-12-21 ; validation matériel à faire)
- **Mod** : carte des grottes multi-couches (`MAP_CHUNK.y`, `CHUNK_UNLOAD.y`, tranches de 16 blocs, bascule automatique surface/grotte via `skyAccess` du `PLAYER_STATE`, mode `AUTO`, `mapY` transmis par `SET_SUBSCRIPTIONS`), extraction robuste (`bestChunk` corrigé, groupes par couche, round-robin ~50 ms), `ENTITIES` enrichi (`teamColor` d'équipe, `detail` id d'objet au sol), `AUTO_MARKS` (`0x18` : mort, lit/ancre, portail, bannière, magnétite scannés dans 6 chunks toutes les 4 s), `SEND_CHAT` transmis au chat Minecraft (refus des textes vides, > 256 car. ou commençant par `/`), caps `CAP_CAVE_LAYERS` + `CAP_AUTO_MARKS` — **fait**.
- **Android** : base carte v3 (`chunks` PK `(world, dim, cx, cz, kind, y)` + migration v2→v3, waypoints avec icône/groupe/set/temporaire), couches Y multiples + contrôles `SURFACE / GROTTE / AUTO` et `Y ± 16 / Y AUTO`, arrivée sur waypoint temporaire (suppression auto), points automatiques (morts persistés en waypoints `skull` sans doublon) ; waypoints avancés : recherche, tri nom/distance/groupe, sets activables, icônes (drapeau, maison, tête, lit, portail, bannière, magnétite, étoile, visages d'entités), groupes, temporaires, modification, annulation de suppression, export/import JSON presse-papiers, partage chat (waypoint + position) ; aperçu du terrain non exploré à partir de la graine (atténué) ; gestion de la carte (stats, compacter, sauvegarde/restauration, effacer dimension/monde avec confirmation) ; apparence (styles Minecraft/Atlas/Satellite/Nuit, forme ronde/carrée, taille mini-carte, opacité, échelle texte, antialias, couleur du cadre, masquer dans les menus, aperçu graine) ; radar (filtres joueurs/hostiles/passifs/objets, nombre max, atténuation par hauteur) ; mini-carte : rotation selon le lacet, points cardinaux N/E/S/O tournants (N en rouge), icônes/visages d'entités au lieu de simples points, noms, équipes ; carte complète : icônes et noms d'entités au toucher (fiche + waypoint), équipes, waypoints icônes ; assets Minecraft refondus (bouclier réel, 402 blocs en 3D isométrique, 746 textures d'entités pour les visages) — **fait**.
- **Reste à valider sur matériel réel** : multi-couches Y, bascule AUTO en entrant/sortant d'une grotte, `AUTO_MARKS`, rotation mini-carte, import/export et partage chat, lisibilité des styles apparence/aperçu graine, sauvegarde/restauration et effacement.

## P4 — Carte seed (biomes réels de la graine), waypoints enrichis, icônes d'entités corrigées (code écrit, tests + builds verts le 2026-12-21 ; validation matériel à faire)
- **Mod** : `SeedMapService` (thread `mineside-seedmap`) échantillonne la graine avec le vrai générateur (`ServerLevel.getChunkSource().getGenerator().getBiomeSource()` + `randomState().createClimateSampler(...)` → `BiomeSource.createResolver(...)`), cache `NoiseBiomeResolver` par dimension, tuiles 64 quarts (256 blocs) palette ≤ 256 + indices 1 octet/quart, `SEED_MAP_TILE` (`0x19`) / `SEED_MAP_REQUEST` (`0x24`), cap `CAP_SEED_MAP` (bit8), `HELLO_ACK.capabilities` en `u16`, `SEED_MAP_UNAVAILABLE` hors serveur intégré ou dimension inconnue — **fait** (benchmark ~25 ms/tuile 64 à chaud).
- **Android** : `SeedMapScreen` plein écran (bouton `CARTE SEED` de l'onglet carte) zoom 0,05–8 px/bloc, pan, Surface/Nether/End, marqueur joueur + flèche de suivi, waypoints, réticule + biome sous le centre, légende avec recherche ; tuiles streamées par lots bornés (délai de relance 800 ms, timeout 6 s, dédup mémoire/en vol, 6 max en vol), cache SQLite v4 `seed_tiles` par monde + graine, aperçu atténué des biomes sous la carte explorée ; waypoints : logique pure `WaypointLogic` (filtres/tri/sets/distance/direction) + tests, fiche au toucher (distance + cardinal, centrer/suivre/modifier/partager/supprimer), suivi avec HUD et flèche, création par coordonnées X/Y/Z, création/renommage/suppression de sets (sets vides conservés), boutons SUIVRE/ARRÊTER dans la liste ; icônes d'entités : recadrage corrigé (UV `(u+d, v+d, w, h)` vérifiée sur les textures réelles, têtes 16×16 directes, alias), suppression des ronds d'ombre noirs (épingles waypoint et anneaux clairs d'entités) — **fait**.
- **Reste à valider sur matériel réel** : exactitude de la carte seed vs le jeu, débit/perf sur plusieurs centaines de tuiles, pan/zoom multi-touch, Nether/End, graine indisponible en multi distant.

## P5 — Carte seed v2, vraies textures de blocs, structures, mini-carte, icônes (code écrit 2026-12-22 ; non validé sur matériel)
- **Mod** : `SeedMapService` LOD 3 workers + cache LRU 2048 (tuile `size × size` échantillonnée sur `spanQuarts` quarts, `0x19`/`0x24` queue `extFlags/spanQuarts`), `SeedStructureService` (1 worker, cache LRU 256 cellules, `0x1A`/`0x25`, cellules de 512 blocs, toutes les structures déterministes sauf spawners via `RandomSpread`/`ConcentricRings`/`DimensionOrigin` et `StructureSet.tryGenerateStartInChunk`, timeout 5 s), `SeedTerrainService` (2 workers, cache LRU 384 chunks, `0x1B`/`0x26`, `ProtoChunk` → biomes → `buildTerrain` sans features ni lumière, colonnes format `MAP_CHUNK`), caps `CAP_SEED_MAP_V2`/`CAP_SEED_STRUCTURES`/`CAP_SEED_TERRAIN` — **fait, tests mod verts** (jamais testé en jeu).
- **Android** : `MapTextures` (rendu 8 px/bloc des chunks avec les vraies textures de blocs extraites du jar, teinte biome/feuille/eau, relief, sous-l'eau, cache LRU), intégré à la carte principale et à la carte seed (`SEED_TERRAIN` à fort zoom, zoom max 16 px/bloc) ; marqueurs de structures colorés + légende + bascule `STRUCTURES` dans `SeedMapScreen` (`SeedStructureIcons`) ; ordonnanceur LOD continu dans la VM (64/256/1024 quarts, 16 en vol, relance à réception, debounce pan/zoom, invalidation hors vue) ; `MapStore` v5 (`seed_tiles.span`, `seed_structures`, `seed_terrain`, WAL) ; `MapAppearance.minimapBlocks` (64–384 blocs, réglage dans `APPARENCE`) ; refonte mini-carte/waypoints (échelle en blocs, tri stable, dessin optimisé, `McPixelLabelPainter`) ; visages d'entités meilleure résolution et icônes d'inventaire (extraction `blocktex.json`) — **fait, à valider sur matériel**.
## P3+ — Statistiques, recherche de minerais, outils (hors périmètre v1 actuel — non implémenté)
- **Mod** : `GAME_EVENT` (blocs, morts, kills, dégâts, advancements), flags « minerai » dans les palettes (déjà présents pour la teinte), `/mineside stats` (octets, chunks, temps passé).
- **Android** :
  - statistiques de session (distance parcourue, blocs minés/posés, morts, kills, temps de jeu, XP/h) ; historique par session ;
  - index des minerais dans les chunks reçus + recherche du plus proche (filtres, distance, coordonnées) ;
  - calculateurs et aide-mémoire embarqués : Nether ↔ Overworld, enchantement, craft, aliments, durabilité ;
  - alertes locales (faim basse, durabilité faible, mort, waypoint proche).
- **Critères** : stats exactes sur un scénario scripté (session de test), recherche de minerai instantanée (< 50 ms sur 1 000 chunks), aucune donnée envoyée hors PC↔téléphone.

## P6 — Carte seed v3 façon Chunkbase : relief, recherches avancées, mesure, grille, fiche structure (code écrit 2026-12-22 ; tests + builds verts debug/release, non validé sur matériel)

- **Mod** : `SeedReliefService` (2 workers, cache LRU 512, timeout 5 s ; hauteurs réelles `getFirstOccupiedHeight(WORLD_SURFACE_WG)` sur grille `size × size` répartie sur `spanBlocks` blocs, 1024/4096/8192) et `SeedSearchService` (1 worker, budget 16 s, cache LRU 64 ; kind 1 structure la plus proche via `SeedStructureService.cellStructures` partagé, kind 2 biome le plus proche via `NoiseBiomeResolver` grossier + raffinement, kind 3 combinaison de deux structures, kind 4 biome + relief plat sur 9 hauteurs), messages `SEED_RELIEF` (`0x1C`)/`SEED_RELIEF_REQUEST` (`0x27`) et `SEED_SEARCH` (`0x1D`)/`SEED_SEARCH_REQUEST` (`0x28`), caps `CAP_SEED_RELIEF` (bit 12) et `CAP_SEED_SEARCH` (bit 13) — **fait, compile + tests mod verts** (services non testés unitairement, jamais testés en jeu).
- **Android** : `SeedReliefTile` (rendu hypsométrique + ombrage, plage -64..320, mer 63, `heightAt`), `MapStore` v6 (`seed_relief`), VM (`setSeedReliefActive`, tuiles relief LOD 1024/4096/8192 blocs, 4 en vol, `searchSeed` 4 modes, handlers `SEED_RELIEF`/`SEED_SEARCH`, rechargement stocké), écran seed enrichi : calque `RELIEF`, `GRILLE` adaptative avec labels, `MESURE` A/B (ligne droite + Manhattan + ΔX/ΔZ), `ALLER A` coordonnées, panneau `RECHERCHE` (4 modes, résultats cliquables, marqueurs numérotés, liaisons des combos), filtres par famille dans la légende, masquage des structures au dézoome (< 0,22 px/bloc), fiche structure au toucher, altitude sous le centre — **fait, tests Android verts (décodage relief), à valider sur matériel**.
- **Non inclus (choix utilisateur)** : climat, grottes Overworld, cavités Nether, hauteur des biomes, presets de recherche, visitée/terminée, trajets multi-segments, polygones/zones et partage, autre seed, palettes/ombrage, autre version/édition.

## Reste pour la v1 finale
- [ ] Validation matérielle P2 → P6 (carte, carte seed, relief, recherches, mesure, migration v6) et test réel PC ↔ téléphone Wi-Fi/USB.
- [ ] Documentation utilisateur (installation Fabric, APK, Wi-Fi, USB) et notes de version.
- [ ] APK release avec une vraie clé de signature (R8/shrink activés ; l'APK release actuel est signé avec la clé debug tant que `android/keystore.properties` est absent) ; jar publiable ; dépôt GitHub public.
- [ ] Audit perf PC + téléphone (CPU, RAM, batterie), tests de robustesse (déconnexions, changement de dimension, redémarrage du jeu, plusieurs mondes).
- [ ] Tuiles réordonnables/activables, thèmes, tailles, mode paysage, multi-appareils.
- [ ] Réglages du mod en jeu (écran de config ou fichier + commande), statut HUD discret optionnel, journal de diagnostic.
- [ ] i18n FR/EN (l'UI est actuellement en français en dur).

## Plus tard (hors v1)
- Navigateur de recettes côté téléphone (type JEI déporté) à partir des données du client.
- Inventaire des conteneurs ouverts (coffres, shulkers) avec consentement.
- API de plugins/tuiles pour la communauté.
- Support d'autres chargeurs (NeoForge/Forge) si un besoin réel apparaît.
- Écran de configuration graphique côté mod (Mod Menu / Cloth Config ou écran maison).
