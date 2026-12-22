# Journal des versions

Toutes les versions notables de MineSide sont documentées dans ce fichier.
Le format suit [Keep a Changelog](https://keepachangelog.com/fr/1.1.0/) et le projet adhère au [versionnage sémantique](https://semver.org/lang/fr/).

## [0.1.0] — 2026-12-22

Première version publique (pré-version logicielle). Le code, les tests unitaires et les builds sont verts ; la validation complète sur smartphone réel reste en cours pour les jalons P2 à P6.

### Ajouté

- **Mod Fabric client-only** (Minecraft 26.4.1, Java 25) : serveur local TCP dans TLS 1.3 sur le port `27431`, certificat ECDSA P-256 auto-signé, appairage par code à 6 chiffres, jetons d'appareil hachés, commandes `/mineside pair|status|devices|revoke|stats`.
- **Protocole binaire v1** documenté et testé par vecteurs golden Java/Kotlin : état du monde et du joueur, inventaire complet et deltas, entités, points automatiques, chat, chunks de carte, carte de graine (biomes, structures, terrain, relief, recherches avancées).
- **Application Android** (Kotlin, Jetpack Compose, Android 13+) : connexion Wi-Fi et USB, appairage épinglé SPKI, stockage SQLite local.
- **Compagnon** : coordonnées, biome, heure, HUD, armure et main gauche, mini-carte temps réel avec rotation, entités et waypoints.
- **Carte explorée** : surface, grottes multi-couches et mode automatique, textures de blocs, styles de couleurs, waypoints avancés, sets, import/export, partage chat, points automatiques, radar d'entités.
- **Carte de graine façon Chunkbase** : biomes réels Surface/Nether/End, structures déterministes, terrain texturé à fort zoom, calque relief, grille, mesure A/B, aller à des coordonnées, recherche avancée à 4 modes, fiche structure.
- **Inventaire** : 41 slots, durabilité, icônes 3D isométriques.
- **Outils** : scripts PowerShell de build, déploiement, liaison USB et extraction des assets Minecraft.
- **Documentation** : architecture, protocole v1, feuille de route, référence carte de graine.

### Sécurité

- Liaison TLS 1.3 obligatoire, épinglage SPKI, appairage limité à 5 tentatives par session, chat distant encadré (1 message/tick, file bornée), bornes de coordonnées et de trames.

### Notes

- L'APK release est signé avec la clé debug tant que `android/keystore.properties` n'est pas fourni.
- Les assets Minecraft inclus dans l'application restent la propriété de Mojang Studios / Microsoft (voir `THIRD_PARTY_NOTICES.md`).
