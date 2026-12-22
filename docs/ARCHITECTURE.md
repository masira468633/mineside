# Architecture — MineSide

## Vue d'ensemble

```
┌──────────────────────── PC Windows ────────────────────────┐        ┌──────────── Android ────────────┐
│ Minecraft Java 26.4.1 (Fabric, Java 25)                    │        │ App MineSide (Kotlin)           │
│ ┌───────────────────────────────────────────────────────┐  │  TLS   │ ┌──────────────────────────────┐ │
│ │ Mod MineSide (client only, jar mince)                │  │ 1.3    │ │ Transport (TCP + pin)        │ │
│ │  StateSampler ─ InventoryTracker ─ EventTracker       │◄─┼────────┼►│ Codec binaire v1             │ │
│ │  ChunkExtractor (thread unique, budget borné)         │  │ Wi-Fi  │ │ Room/SQLite (carte, index,   │ │
│ │  LocalServer (TCP 27431) + config + commandes        │  │ ou USB │ │   waypoints, stats)          │ │
│ └───────────────────────────────────────────────────────┘  │        │ │ Rendu carte (Canvas), UI     │ │
│   Simulation, rendu, chunks, entités : inchangés           │        │ │ Tuiles, outils, calculateurs │ │
└────────────────────────────────────────────────────────────┘        │ └──────────────────────────────┘ │
                                                                      └──────────────────────────────────┘
```

Le PC **pousse** un flux d'état compact ; le téléphone **stocke, calcule et affiche**. Le téléphone n'envoie que des commandes légères (resynchronisation, abonnement carte, réglages). Aucun des deux ne dépend d'Internet.

## Répartition des rôles

| Fonction | Où c'est calculé | Pourquoi |
|---|---|---|
| Simulation, chunks, entités, physique, rendu du jeu | PC (Minecraft) | Non déportable sans réécrire le jeu |
| Lecture de l'état joueur/monde/inventaire | PC (mod) | Données déjà en mémoire côté client |
| Extraction des colonnes de chunks (hauteur, bloc du dessus, biome, palette) | PC (mod, thread worker) | Seule la vue client est accessible |
| Rendu de la mini-carte, relief, zoom, waypoints | **Téléphone** | Coût de rendu et de stockage sorti du PC |
| Stockage des chunks explorés et index des minerais | **Téléphone** (SQLite) | Historique persistant, recherche locale |
| Statistiques de session (distance, blocs minés, morts, XP/h) | **Téléphone** | Agrégation à partir des événements |
| Inventaire : grille, tri, recherche, durabilité | **Téléphone** | UI et calculs hors du PC |
| Calculateurs (Nether, enchantement, craft, aliments) | **Téléphone** | Données embarquées, zéro coût PC |
| Alertes (faim, durabilité, mort, waypoint) | **Téléphone** | Notifications/vibreur locaux |

**Gain réel** : sur un PC à 8 Go (Athlon Silver 7120U, iGPU), on évite les mods carte/UI lourds et on sort le rendu de carte, le stockage et les calculs du jeu. Le mod lui-même doit rester sous les budgets ci-dessous. On ne promet pas de faire baisser la consommation de base de Minecraft.

## Mod PC (Fabric, client uniquement)

- **Cible** : Minecraft Java 26.4.1, Java 25, Fabric Loader 0.20.1, Fabric API 0.170.0+26.4.1. Code en `src/client` (le jeu 26.x est déobfusqué, noms Mojang officiels ; pas de mappings Yarn).
- **Aucun mod côté serveur** : fonctionne en solo, LAN et sur serveurs distants ; n'utilise que ce que le client possède déjà (aucun paquet supplémentaire au serveur, pas de triche).
- **Modules** :
  - `StateSampler` : état joueur (position, regard, vie, faim, armure, XP, effets, drapeaux) et monde (dimension, biome, heure, météo, difficulté). Échantillonnage sur le thread client, sérialisation sur le worker.
  - `InventoryTracker` : inventaire complet au changement de monde/connexion, puis deltas par slot.
  - `EventTracker` : événements utiles aux stats (bloc cassé/posé, mort, entité tuée, dégâts, advancement, chat désactivé par défaut).
  - `GameCollector` / `ChunkExtractor` : pour chaque chunk demandé (rayon autour du joueur, seulement si la carte est active), copie minimale des colonnes 16×16 : bloc du dessus (surface) ou, en mode grotte, couche horizontale de 16 blocs à la tranche Y demandée (plusieurs tranches Y coexistent ; `MAP_Y_AUTO` suit le joueur, `MAP_KIND_AUTO` bascule surface/grotte selon `skyAccess`), premier bloc plein en dessous et flag `MAP_COL_CAVE` pour une cavité ouverte ; biome, palette locale (id de bloc + couleur carte + drapeaux). Compression Deflate niveau 1. Un chunk n'est renvoyé que si son empreinte FNV-1a 64 change (mise à jour temps réel des constructions par re-vérification round-robin, ~1 chunk / 50 ms). `GameCollector` produit aussi l'instantané `ENTITIES` (~4 Hz, ≤ 128 entités dans 64 blocs : joueurs avec couleur d'équipe, passifs, hostiles, objets avec id d'objet, boss), les points automatiques `AUTO_MARKS` (morts, lits/ancres, portails, bannières, magnétites, scan 6 chunks toutes les 4 s) et transmet `SEND_CHAT` au chat Minecraft (textes refusés s'ils commencent par `/`).
  - `LocalServer` : socket TCP dans TLS 1.3, port `27431` (configurable), authentification par appareil, envoi priorisé (état > événements > carte), backpressure.
  - `SeedMapService` : carte des biomes depuis la graine réelle, calculée avec les classes du générateur (`BiomeSource.createResolver(RandomState.createClimateSampler(...))` du serveur intégré), thread dédié `mineside-seedmap`, tuiles de 64 quarts (256 blocs, 1 quart = 4 blocs) demandées par le téléphone (`SEED_MAP_REQUEST`), palette ≤ 256 + indices 1 octet/quart, cache `NoiseBiomeResolver` par dimension invalidé si la source/le `RandomState` change, `SEED_MAP_UNAVAILABLE` hors solo ou dimension inconnue.
  - `SeedStructureService` : structures déterministes par cellule de 512 blocs (toutes sauf spawners) avec les classes du générateur (`RandomSpread`/`ConcentricRings`/`DimensionOrigin`, `StructureSet.tryGenerateStartInChunk`, `state.ensureStructuresGenerated()`), thread `mineside-seedstruct`, cache LRU 256 cellules, timeout 5 s → `SEED_STRUCTURES_UNAVAILABLE`, messages `0x1A`/`0x25`, cap `CAP_SEED_STRUCTURES`.
  - `SeedTerrainService` : colonnes réelles de surface d'un chunk (ProtoChunk → `createBiomes` → `buildTerrain` sans features ni lumière, format `MAP_CHUNK`) pour le rendu texturé de la carte seed à fort zoom, 2 workers `mineside-seedterrain`, cache LRU 384 chunks, timeout 5 s → `SEED_TERRAIN_UNAVAILABLE`, messages `0x1B`/`0x26`, cap `CAP_SEED_TERRAIN`. `SeedMapService` supporte le LOD (`spanQuarts`, 3 workers, cache LRU 2048) et le cap `CAP_SEED_MAP_V2`.
  - `SeedReliefService` (P6) : relief de la carte seed (calque Elevation), hauteurs de surface réelles `getFirstOccupiedHeight(WORLD_SURFACE_WG)` échantillonnées sur une grille `size × size` (32×32) répartie sur 1024/4096/8192 blocs, 2 workers `mineside-seedrelief`, cache LRU 512 tuiles, timeout 5 s → `SEED_RELIEF_UNAVAILABLE`, messages `0x1C`/`0x27`, cap `CAP_SEED_RELIEF`.
  - `SeedSearchService` (P6) : recherches avancées côté PC (structure la plus proche via les cellules `SeedStructureService` partagées, biome le plus proche via `NoiseBiomeResolver` grossier + raffinement, combinaison de deux structures proches, conditions de terrain biome + relief plat sur 9 hauteurs), 1 worker `mineside-seedsearch`, timeout 20 s (budget interne 16 s), cache LRU 64 recherches, messages `0x1D`/`0x28`, cap `CAP_SEED_SEARCH`.
  - `MineSideCommand` : `/mineside` (statut, port, appairage, appareils, stats de perf, rechargement config).
- **Budgets à respecter et à mesurer** (objectifs, pas des promesses) :
  - Thread client : ≤ 1 ms de CPU par tick en moyenne pour le mod, aucune allocation évitable dans les chemins chauds.
  - Thread worker unique ; file de chunks bornée (ex. 64) ; au plus 1 chunk converti par 50 ms (envoi initial puis re-vérification round-robin) ; si le téléphone n'absorbe pas, on jette les mises à jour carte (l'état n'est jamais bloqué).
  - Mémoire : < 15 Mo de tas supplémentaire en régime établi, zéro tampon non borné, zéro rendu.
  - Réseau : état ≤ 10 Hz et < 1 Ko/s en mouvement ; carte à la demande (~1–2 Ko par chunk compressé).
- **Configuration** : `config/mineside.json` (actif, port, rayon carte, débit d'état, chat autorisé, appareils connus hachés). Créée au premier lancement.

## App Android

- **Stack** : Kotlin, Jetpack Compose (Material 3 réduit à l'infrastructure de thème, toutes les UI en composants Minecraft maison : police bitmap, neuf-patchs, icônes d'objets), coroutines, SQLite brut (`MapStore`, sans Room/KSP pour l'instant). `minSdk 33` (Android 13+) → TLS 1.3 natif, pas de repli TLS 1.2 à gérer.
- **Écrans** :
  - Connexion : Wi-Fi (IP + port) / USB (`127.0.0.1:27431`), appairage par code, état de connexion, journal.
  - Compagnon (écran principal paysage) : coordonnées, HUD vie/armure/faim agrandi, armure + main gauche avec durabilité, mini-carte (ronde ou carrée, taille/opacité/cadre réglables, rotation selon le lacet du joueur, points cardinaux N/E/S/O tournants, visages/icônes d'entités avec équipes et filtres radar, waypoints/points auto avec icônes et sets, cône de vision, LIVE, modes Surface/Grotte/Auto + tranche Y), boutons CARTE / SAC / SYNC / QUITTER.
  - Carte : rendu 1 px/bloc au zoom 1, marqueur joueur orienté, cône de vision, waypoints avancés (icônes, groupes, sets, temporaires, recherche/tri, fiche au toucher avec distance/direction, suivi avec flèche HUD, création par coordonnées, gestion des sets, annulation de suppression, export/import JSON, partage chat) et points automatiques (morts, lits, portails, bannières, magnétites), aperçu atténué du terrain non exploré à partir de la graine, zoom/pan, grille, modes surface/grotte/auto + tranches Y ±16, radar d'entités (visages/icônes, filtres, max, atténuation hauteur, fiche au toucher), styles de couleurs (Minecraft/Atlas/Satellite/Nuit), gestion de la base (stats, compacter, sauvegarde/restauration, effacement) ; recherche du minerai le plus proche **dans les chunks déjà reçus** (P3+).
  - Carte seed (plein écran, bouton `CARTE SEED`) : biomes réels de la graine en tuiles streamées par le PC en LOD continu (64/256/1024 quarts, 16 demandes en vol, debounce pan/zoom, invalidation hors vue), zoom 0,05-16 px/bloc, pan, sélecteur Surface/Nether/End, marqueur joueur orienté, waypoints et flèche de suivi, réticule + biome sous le centre, marqueurs de structures déterministes colorés avec légende et bascule `STRUCTURES`, terrain texturé (`SEED_TERRAIN`) à fort zoom, légende avec recherche, mise en cache SQLite v5 des tuiles/structures/terrain par monde + graine, message explicite si la graine est indisponible (multi distant). P6 : calque `RELIEF` (tuiles d'altitudes réelles 1024/4096/8192 blocs, rendu hypsométrique + ombrage directionnel, demandé seulement quand le calque est actif), `GRILLE` de coordonnées adaptative avec labels X/Z, `MESURE` (A/B au toucher : ligne droite, trajet Manhattan, ΔX/ΔZ), `ALLER A` (coordonnées X/Z), panneau `RECHERCHE` à 4 modes (structure la plus proche, biome le plus proche, combinaison de structures, conditions de terrain) avec résultats numérotés cliquables et marqueurs sur la carte, filtres par famille de structures dans la légende, masquage des marqueurs sous ~0,22 px/bloc, fiche d'une structure au toucher (position, emprise, distance joueur, centrer), altitude sous le centre affichée dans la barre d'état.
  - Inventaire : grille 9×4 + barre rapide + armure + main secondaire, détail objet, durabilité, alertes de durabilité faible (P3).
  - Outils : convertisseur Overworld/Nether, calculateur d'enchantement, aide-mémoire craft/aliments, notes, chronomètre de session (P3).
- **Stockage local** (par monde : hash stable du nom de monde/serveur + dimension) :
  - `chunks(world, dim, cx, cz, kind, y, payload, updated)` — données de colonnes compactes, `kind` 0 surface / 1 grotte et `y` tranche de 16 blocs (PK inclut `kind` et `y`, migration v1→v2→v3) ;
  - `waypoints` — waypoints et marqueurs de mort (`kind=1`) avec `icon`, `group_name`, `set_name`, `temporary` ;
  - `seed_tiles(world, dim, qx, qz, qy, size, span, seed, palette, ids, indices, updated)` - cache des tuiles de carte seed (palette ARGB + ids de biomes + indices 1 octet/quart, `span` = étendue LOD en quarts, PK monde/dimension/origine/taille/span, migration v3→v4→v5, effacé avec la dimension ou le monde) ;
  - `seed_structures(world, dim, cell_x, cell_z, seed, payload, updated)` - cellules de 512 blocs (payload `SEED_STRUCTURES` brut, y compris cellules vides) ;
  - `seed_terrain(world, dim, cx, cz, seed, payload, updated)` - chunks de terrain texturé (payload `SEED_TERRAIN` brut) ; WAL activé sur `mineside_map.db` ;
  - `seed_relief(world, dim, bx, bz, span, seed, payload, updated)` - tuiles de relief (payload `SEED_RELIEF` brut), migration v5→v6 ; WAL activé sur `mineside_map.db` ;
  - `map_palette` / `ores(world_id, dim, block_id, x, y, z, cx, cz)` pour la recherche (P3+) ;
  - `sessions`, `session_stats`, `settings` (P3+/P4).
- **Rendu de carte** : en surface, `MapTextures` rend chaque chunk exploré ou de terrain seed en 128×128 (8 px/bloc) avec les vraies textures de blocs extraites du jar (`assets/mc/block`, mapping `blocktex.json`) teintées par biome, ombrées par le relief et assombries sous l'eau (cache LRU 96 bitmaps) ; repli sur le bitmap 16×16 de palette si la source manque. En grotte, bitmap 16×16 de palette avec teinte sombre + cavités éclaircies. Filtres de style (Minecraft/Atlas/Satellite/Nuit via ColorMatrix), aperçu atténué (alpha 0,30) des tuiles de biomes réelles reçues du PC, compositions à 30 i/s max quand la carte est visible. Tout le reste (tri, index, calculs) hors thread principal.
- **Écran / batterie** : `FLAG_KEEP_SCREEN_ON` uniquement sur les écrans actifs, thème sombre par défaut, pas de réveil en arrière-plan, débit d'état adapté (10 Hz en mouvement, 1 Hz à l'arrêt).

## Transport et sécurité

- **Wi-Fi** : téléphone → `IP_LAN_DU_PC:27431`. Le mod écoute sur `0.0.0.0` (configurable). Découverte LAN optionnelle par UDP broadcast (port `27432`) ; saisie manuelle ou QR à la place.
- **USB** : `adb reverse tcp:27431 tcp:27431` exécuté sur le PC (débogage USB activé, aucune root) ; l'app se connecte à `127.0.0.1:27431`. Script `tools/usb-connect.ps1` (ou helper) pour lancer `adb reverse` et vérifier.
- **Chiffrement** : TLS 1.3, certificat ECDSA P-256 auto-signé généré au premier lancement du mod et stocké dans `config/mineside/` ; épinglage SPKI côté téléphone. Aucun trafic en clair, même sur Wi-Fi public.
- **Appairage** : `/mineside pair` ouvre une fenêtre de 2 min et affiche un code à 6 chiffres dans le chat. L'app se connecte, l'utilisateur vérifie que l'empreinte du certificat correspond au code, puis envoie le code ; le PC vérifie et délivre un jeton d'appareil (aléatoire 256 bits, stocké haché côté PC). Les connexions suivantes s'authentifient par jeton dans TLS. `/mineside devices` liste et révoque.
- **Données** : tout reste sur le PC et le téléphone. Aucune télémétrie, aucun appel sortant.

## Contraintes de la machine de dev

- PC cible/dev : Lenovo 82YT, 2 cœurs/2 threads, 8 Go, iGPU, 20 Go libres. Éviter Android Studio et l'émulateur : SDK ligne de commande + Gradle + téléphone réel.
- Outils présents : Git, Node, JDK 21, Python, Rust, .NET, winget. **Absents** : Gradle, JDK 25, Android SDK, adb, Minecraft dans `%APPDATA%\.minecraft` (à localiser/installer pour tester).
- Caches Gradle/Loom/SDK à surveiller (viser < 4 Go au total).

## Risques et parades

| Risque | Parade |
|---|---|
| Coût d'extraction des chunks côté PC | Budget strict, worker unique, mesures via `/mineside stats`, extraction limitée au rayon utile et seulement si la carte est visible |
| API Minecraft 26.4.1 mouvante | Lire les sources générées (`genSources`) avant d'écrire ; isoler les accès jeu dans quelques classes |
| Android 13+ imposé | `minSdk 33` : TLS 1.3 et Compose natifs, rien à rétroporter |
| SKLauncher (lanceur tiers) | Utiliser le site officiel, vérifier le fichier, installer Java 25 et l'instance Fabric 26.4.1 ; le mod reste un jar Fabric standard déposé dans `mods/` |
| USB sans adb | Documenter l'activation du débogage USB ; Wi-Fi reste le mode par défaut |
| 20 Go libres | Pas d'émulateur ni d'IDE lourd ; SDK minimal (platform-tools, build-tools, une plateforme) |
| Sur-ingénierie du protocole | Protocole v1 minimal (état, inventaire, carte, événements), versionné, messages inconnus ignorés |
