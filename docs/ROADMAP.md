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

## P2 — Carte, waypoints, monde (code écrit, tests + builds verts le 2026-12-21 ; validation matériel à faire)
- **Mod** : `ChunkExtractor` (palette + 256 colonnes, 1 chunk/100 ms, chunks les plus proches d'abord), `MAP_CHUNK`/`CHUNK_UNLOAD`, abonnements (`SET_SUBSCRIPTIONS`, rayon effectif borné par la config), `REQUEST_SYNC` flag carte, backpressure (abandon des envois carte au-delà de 128 trames en file), `mapStreaming=1` par défaut, `seed` en fin de `WORLD_STATE`, stats carte dans `/mineside stats` — **fait**.
- **Android** : rendu de carte (Canvas + bitmap 16×16 par chunk mis à l'échelle sans interpolation, zoom/pan, marqueur joueur orienté, ombrage relief), stockage persistant par monde/dimension en SQLite brut `mineside_map.db` (décision : pas de Room/KSP), waypoints (ajout par appui long ou « Waypoint ici », couleurs, centrage, suppression ; `kind=1` prêt pour les marqueurs de mort branchés sur `GAME_EVENT` en P3), vue monde (biome, heure, météo, difficulté, graine sur le tableau de bord + bandeau carte), onglet Carte, abonnement carte actif seulement quand l'onglet est visible — **fait**.
- **Reste à valider sur matériel réel** :
  - [ ] carte explorée persistante après redémarrage de l'app et reconnexion ;
  - [ ] chunk jamais renvoyé sans modification ; déplacement fluide sur 500+ chunks stockés ;
  - [ ] extraction ≤ 1 chunk / 100 ms, pas de saccade perceptible dans Minecraft (frametime avant/après, `/mineside stats`) ;
  - [ ] Wi-Fi : débit carte mesuré et documenté.

## P3 — Statistiques, recherche de minerais, outils
- **Mod** : `GAME_EVENT` (blocs, morts, kills, dégâts, advancements), flags « minerai » dans les palettes, `/mineside stats` (octets, chunks, temps passé).
- **Android** :
  - statistiques de session (distance parcourue, blocs minés/posés, morts, kills, temps de jeu, XP/h) ; historique par session ;
  - index des minerais dans les chunks reçus + recherche du plus proche (filtres, distance, coordonnées) ;
  - calculateurs et aide-mémoire embarqués : Nether ↔ Overworld, enchantement, craft, aliments, durabilité ;
  - alertes locales (faim basse, durabilité faible, mort, waypoint proche).
- **Critères** : stats exactes sur un scénario scripté (session de test), recherche de minerai instantanée (< 50 ms sur 1 000 chunks), aucune donnée envoyée hors PC↔téléphone.

## P4 — Personnalisation, polish, publication
- Tuiles réordonnables/activables, thèmes, tailles, mode paysage, multi-appareils, i18n FR/EN.
- Réglages du mod en jeu (écran de config ou fichier + commande), statut HUD discret optionnel, journal de diagnostic.
- Audit perf PC + téléphone (CPU, RAM, batterie), tests de robustesse (déconnexions, changement de dimension, redémarrage du jeu, plusieurs mondes).
- Documentation utilisateur (installation Fabric, APK, Wi-Fi, USB), licence MIT, dépôt GitHub public, release jar + APK.

## Plus tard (hors v1)
- Mode grotte / couches verticales de la carte (volumes de sections, plus coûteux).
- Navigateur de recettes côté téléphone (type JEI déporté) à partir des données du client.
- Inventaire des conteneurs ouverts (coffres, shulkers) avec consentement.
- API de plugins/tuiles pour la communauté.
- Support d'autres chargeurs (NeoForge/Forge) si un besoin réel apparaît.
- Écran de configuration graphique côté mod (Mod Menu / Cloth Config ou écran maison).
