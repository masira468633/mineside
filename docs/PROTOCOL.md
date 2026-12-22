# Protocole MineSide v1

Statut : **v1 implémenté et gelé** (mod PC Java + client Android Kotlin, compatibles P1→P6). Évolutions compatibles uniquement par ajout de champs en fin de payload (le récepteur ignore le reliquat) ; vecteurs de test golden et tests round-trip partagés Java/Kotlin (`ProtocolTest`).

## 1. Transport et découverte

- **TCP** sur le port `27431` (configurable côté mod), flux unique, messages framing binaire ci-dessous.
- **TLS 1.3** obligatoire avant tout message applicatif (pas de repli TLS 1.2 : Android 13+ et Java 25 le supportent en natif).
- **Certificat serveur** : ECDSA P-256 auto-signé, généré au premier lancement du mod, clé privée + certificat dans `config/mineside/identity.key` et `config/mineside/identity.crt` (permissions utilisateur). Le téléphone épingle le hash SHA-256 de la clé publique SPKI (SubjectPublicKeyInfo).
- **Code d'appairage** : `code = (3 premiers octets de SHA-256(SPKI)) mod 1 000 000`, formaté en 6 chiffres avec zéros initiaux. Affiché par le PC et recalculé par le téléphone depuis le certificat reçu : si les deux codes diffèrent, l'utilisateur refuse (protection anti-MITM à l'appairage).
- **Découverte Wi-Fi** : non implémentée à ce jour ; l'IP et le port sont saisis à la main dans l'application.
- **USB** : `adb reverse tcp:27431 tcp:27431` côté PC ; le téléphone se connecte à `127.0.0.1:27431` (même protocole, TLS compris).

## 2. Trame

Tous les entiers sont en **gros-boutiste** (network order), **sauf** `HELLO_ACK.capabilities` (u16 little-endian, octet bas d'abord, pour la rétrocompatibilité P3 — voir §3).

```
 0        1        2        3        4        5        6        7
+--------+--------+--------+--------+--------+--------+--------+--------+
|  'C'   |  'S'   |  ver   |  type  | flags  | rsvd=0 |                                               |
+--------+--------+--------+--------+--------+--------+        seq (u32)                              |
|                              seq (u32, suite)                        |                               |
+--------+--------+--------+--------+--------+--------+--------+--------+
|                             length (u32)                              |
+--------+--------+--------+--------+--------+--------+--------+--------+
|                             payload (length octets)                   |
+-----------------------------------------------------------------------+
```

En-tête = **14 octets** : magic `43 53`, `ver=0x01`, `type`, `flags`, `rsvd`, `seq` (u32), `length` (u32).
- `seq` : numéro de trame croissant par sens, commence à 0 après le handshake ; sert au diagnostic et à la détection de perte (TCP : pas de perte, mais permet de repérer un bug).
- `length` : ≤ 1 048 576 octets. Au-delà : erreur `FRAME_TOO_LARGE` et fermeture.
- `flags` : `0x01` = payload compressé zlib (Deflate, niveau 1) ; `0x02` = réservé (fragment, non utilisé en v1) ; autres bits réservés à 0.
- Un message inconnu (type non géré) est **ignoré** sans fermer la session (compatibilité ascendante).
- Encodage du payload : primitives séquentielles —
  - `u8`, `i16`, `u16`, `i32`, `u32`, `i64`, `f32`, `f64` : tailles fixes, big-endian ;
  - `varint` : LEB128 non signé (7 bits par octet, bit de continuation) ;
  - `string` : `u16` longueur en octets UTF-8 + octets (≤ 65 535) ;
  - `bytes` : `u32` longueur + octets ;
  - `list<T>` : `varint` nombre d'éléments + éléments ;
  - `bool` : `u8` 0/1.

## 3. Session et appairage

États : `CONNECTING → TLS → HELLO → (PAIR | AUTH) → READY → BYE`.

1. **TLS** : le téléphone vérifie l'épinglage SPKI s'il existe ; sinon mode appairage (certificat accepté temporairement pour calculer le code).
2. **C→S `HELLO`** (`0x01`) : `u8 protoMax`, `string appVersion`, `string deviceId` (UUID aléatoire stable de l'app), `string deviceName`, `u8 authMode` (`0` = nouveau terminal, `1` = jeton existant).
3. **S→C `HELLO_ACK`** (`0x02`) : `u8 proto`, `string modVersion`, `string serverName`, `bool pairingOpen`, `u16 capabilities` (bits : bit0 carte, bit1 inventaire, bit2 événements, bit3 chat, bit4 carte grotte `CAP_MAP_CAVE`, bit5 radar d'entités `CAP_ENTITIES`, bit6 couches Y multiples `CAP_CAVE_LAYERS`, bit7 points automatiques `CAP_AUTO_MARKS`, bit8 carte seed `CAP_SEED_MAP`, bit9 carte seed LOD + extensions `CAP_SEED_MAP_V2`, bit10 structures déterministes `CAP_SEED_STRUCTURES`, bit11 terrain seed texturé `CAP_SEED_TERRAIN`, bit12 relief de la carte seed `CAP_SEED_RELIEF`, bit13 recherches avancées de la carte seed `CAP_SEED_SEARCH`). Champ passé de `u8` à `u16` little-endian en P4 (octet bas écrit en premier) : un client P3 qui lit un `u8` lit l'octet bas et conserve tous ses caps, puis ignore le reliquat.
4. **Appairage** (authMode 0) — le PC doit avoir `/mineside pair` actif (fenêtre 120 s) :
   - **C→S `PAIR`** (`0x03`) : `string code` (6 chiffres), `string deviceName`.
   - Le PC vérifie : fenêtre ouverte, code correct, pas de doublon `deviceId`. Il génère un jeton `token` (32 octets aléatoires), stocke `SHA-256(deviceId || 0x00 || token)` (hexadécimal) dans `devices.json`, répond :
   - **S→C `PAIR_OK`** (`0x04`) : `bytes token(32)`, `string deviceId`. La session passe immédiatement `READY`.
   - En cas d'échec : `ERROR` (`0x05`) code `PAIR_DENIED` / `PAIR_EXPIRED` / `PAIR_BAD_CODE`, puis fermeture.
5. **Authentification** (authMode 1) :
   - **C→S `AUTH`** (`0x06`) : `string deviceId`, `bytes token(32)`.
   - **S→C `AUTH_OK`** (`0x07`) : `u8 proto`, `string modVersion`, ou `ERROR` code `AUTH_FAILED` puis fermeture.
6. **READY** : le PC envoie `WORLD_STATE` puis `PLAYER_STATE` et `INVENTORY_FULL` ; le téléphone envoie ses abonnements (`SET_SUBSCRIPTIONS`).
7. **`PING`** (`0x08`) / **`PONG`** (`0x09`) : `u64 timestampMs` ; le téléphone calcule le RTT (affiché, diagnostic).
8. **`BYE`** (`0x0A`) : `string reason` ; fermeture propre.
9. **`ERROR`** (`0x05`) : `u16 code`, `string message`.

Codes d'erreur : `1 PROTOCOL_UNSUPPORTED`, `2 AUTH_FAILED`, `3 PAIR_DENIED`, `4 PAIR_EXPIRED`, `5 PAIR_BAD_CODE`, `6 FRAME_TOO_LARGE`, `7 RATE_LIMITED`, `8 INTERNAL`, `9 NOT_READY`.

## 4. Messages de données (PC → téléphone)

### 4.1 `WORLD_STATE` — `0x10`
Envoyé à la connexion, au changement de monde/dimension et 1 Hz si changement (heartbeat 5 s).
`string worldKey` (hash stable : monde solo ou adresse serveur + dimension), `string worldName`, `string serverAddress` (vide en solo), `string dimension`, `i64 dayTime`, `i64 gameTime`, `string biome`, `u8 flags` (bit0 pluie, bit1 orage, bit2 plein jour), `u8 difficulty`, `i32 seaLevel`, `i64 seed` (graine du monde, `0` si inconnue ; champ ajouté en fin de payload en v1, un récepteur ancien ignore le reliquat).

### 4.2 `PLAYER_STATE` — `0x11`
Envoyé sur changement, max 10 Hz, heartbeat 1 Hz.
`u32 flags` (bit0 sprint, 1 sneak, 2 flying, 3 onGround, 4 inWater, 5 creative, 6 spectateur, 7 invulnérable), `f64 x`, `f64 y`, `f64 z`, `f32 yaw`, `f32 pitch`, `f32 health`, `f32 maxHealth`, `f32 absorption`, `u8 food`, `f32 saturation`, `u8 armor`, `varint xpLevel`, `f32 xpProgress`, `u16 air`, `list<Effect>` où `Effect = { string id, u8 amplifier, i32 durationTicks }`, `u8 skyAccess` (1 si le joueur voit le ciel, ajouté en fin de payload v1 ; utilisé par le mode carte `AUTO`).

### 4.3 `INVENTORY_FULL` — `0x12`
`varint syncId` (incrémenté à chaque envoi complet), `list<Slot>`.
`Slot = { u8 index, string itemId (vide = vide), u8 count, i16 damage (0 si aucun), i16 maxDamage (0 si aucun), u16 flags (bit0 enchanté, bit1 objet custom), string customName (vide si aucun) }`.
Index : `0..8` hotbar, `9..35` inventaire, `36..39` armure (pieds→tête), `40` main secondaire. Longueur fixe 41 entrées (slots vides inclus).

### 4.4 `INVENTORY_SLOT` — `0x13`
`varint syncId`, puis un `Slot` complet (`u8 index`, `string itemId`, `u8 count`, `i16 damage`, `i16 maxDamage`, `u16 flags`, `string customName`). Appliqué seulement si `syncId` correspond au dernier `INVENTORY_FULL`.

### 4.5 `MAP_CHUNK` — `0x14`
Le payload est compressé (`flags & 0x01`) au-delà de 64 octets.
`string dimension`, `i32 chunkX`, `i32 chunkZ`, `u8 kind` (`0` = surface, `1` = grotte), `varint paletteLen`, `list<PaletteEntry>`, `varint biomePaletteLen`, `list<BiomeEntry>`, `256 × Column`, `i32 y` (tranche Y de la carte des grottes, multiple de 16, ajouté en fin de payload v1 ; `0` en surface).
- `kind = 1` (carte des grottes, `CAP_MAP_CAVE`, `CAP_CAVE_LAYERS`) : couche horizontale de 16 blocs de haut à la tranche `y` (plusieurs couches coexistent côté téléphone). Pour chaque colonne : si le bloc au niveau `y` du joueur est non-air, il est retenu sans flag ; sinon le premier bloc plein en dessous est retenu et `colFlags` bit2 (`MAP_COL_CAVE`) marque une cavité ouverte. Le téléphone assombrit les parois et éclaircit les cavités ouvertes.
- `PaletteEntry = { string blockId, u8 r, u8 g, u8 b, u8 kindFlags }` — `blockId` ex. `minecraft:diamond_ore` ; couleur carte RVB ; `kindFlags` : bit0 minerai, bit1 liquide, bit2 végétation, bit3 tronc/bûche, bit4 neige/glace, bit5 autre intéressant (à préciser).
- `BiomeEntry = { string id, u8 r, u8 g, u8 b }` — couleur de teinte herbe/feuillage.
- `Column = { i16 topY, u16 paletteIndex, u8 biomeIndex, u8 colFlags }` — ordre `z * 16 + x` ; `topY` = Y du bloc le plus haut non-air (liquides inclus) ; `paletteIndex` = bloc de cette colonne ; `colFlags` : bit0 colonne vide (vide/au-delà du monde), bit1 sous l'eau, bit2 en grotte/plafonné.
- Sémantique : un chunk n'est envoyé que s'il est chargé côté client et dans le rayon demandé. Une fois le rayon initial envoyé, le PC revérifie en round-robin un chunk déjà envoyé (budget partagé, ~1 chunk / 50 ms) et renvoie un `MAP_CHUNK` si l'empreinte (FNV-1a 64 du payload) a changé (construction, destruction) — la carte se met à jour en temps réel (~5 s pour un rayon de 6 chunks). Le téléphone remplace la ligne `(worldKey, dimension, chunkX, chunkZ, kind)` et met à jour son index de minerais.

### 4.6 `CHUNK_UNLOAD` — `0x15`
`string dimension`, `i32 chunkX`, `i32 chunkZ`, `u8 kind` (optionnel en fin de payload : `0` surface par défaut, `1` grotte), `i32 y` (optionnel, tranche Y pour les grottes, `0` par défaut) — le PC n'a plus ce chunk en rayon (ou a changé de mode / de tranche Y en grotte) ; le téléphone **conserve** les données en base (carte explorée) et les retire seulement de la mémoire de rendu de la couche courante.

### 4.7 `GAME_EVENT` — `0x16`
**Format défini mais non émis par le mod à ce jour** (réservé P3+ : le téléphone ignore les messages inconnus). `u8 eventType`, `i64 clientTimeMs`, puis selon le type :
- `1 BLOCK_BROKEN` : `f64 x, f64 y, f64 z, string blockId` ;
- `2 BLOCK_PLACED` : idem ;
- `3 PLAYER_DEATH` : `f64 x, f64 y, f64 z, string message` ;
- `4 ENTITY_KILLED` : `string entityId, f64 x, f64 y, f64 z` ;
- `5 PLAYER_HURT` : `f32 amount, string source` ;
- `6 ADVANCEMENT` : `string advancementId` ;
- `7 CHAT` : `string text` (option `allowRemoteChat` : en multijoueur, le chat venu du téléphone n'est envoyé que si l'option est activée ; en solo, toujours) ;
- `8 ITEM_CRAFTED` (optionnel P3) : `string itemId, varint count` ;
- `9 SESSION_START` / `10 SESSION_END` : `string worldKey`.
Les événements sont best-effort et peuvent être agrégés (ex. compteurs) ; le téléphone doit tolérer leur perte sans casser ses stats (recalcul sur `INVENTORY_FULL`/`PLAYER_STATE` quand possible).

### 4.8 `ENTITIES` — `0x17`
Instantané périodique (~4 Hz) des entités proches, envoyé uniquement si une session a `entitiesEnabled=1` (`CAP_ENTITIES`).
`string dimension`, `varint count` (≤ 128), puis `count × EntityEntry` :
`i32 id` (id réseau de l'entité), `f64 x`, `f64 y`, `f64 z`, `string typeId` (clé registre ex. `minecraft:zombie`), `u8 flags` (bit0 `ENTITY_HOSTILE`, bit1 `ENTITY_PASSIVE`, bit2 `ENTITY_PLAYER`, bit3 `ENTITY_ITEM`, bit4 `ENTITY_BOSS`), `string name` (nom du joueur, vide sinon), puis (ajout v1) `varint extrasCount` et `extrasCount × EntityExtra` : `i32 teamColor` (couleur d'équipe RVB du joueur, `0xFFFFFF` sinon), `string detail` (id d'objet pour les objets au sol, vide sinon).
Filtre PC : entités vivantes dans ~64 blocs du joueur, hors joueur local ; joueurs, objets au sol et entités vivantes uniquement. Le téléphone affiche des icônes Minecraft (visage/tête de l'entité, icône d'objet) et des points colorés par catégorie (joueur couleur d'équipe, passif vert, hostile rouge, objet jaune, boss magenta) sur la mini-carte et la carte complète, avec filtres radar, nombre max et atténuation par hauteur.

### 4.9 `AUTO_MARKS` — `0x18`
Liste des points automatiques découverts côté mod (mort, lit/ancre de réapparition, portail du Nether, bannière, magnétite) pour une dimension, envoyée après scan (rayon 6 chunks, toutes les 4 s, plafonnée à 256) si le cap `CAP_AUTO_MARKS` est présent.
`string dimension`, `varint count` (≤ 256), `count × MarkEntry` : `u8 kind` (`1` mort, `2` réapparition, `3` portail, `4` bannière, `5` magnétite), `f64 x`, `f64 y`, `f64 z`, `string name`. Le téléphone les affiche comme waypoints temporaires et persiste les points de mort comme waypoints (`kind=1`, icône `skull`), sans doublon à moins de 1,5 bloc.

### 4.10 `SEED_MAP_TILE` — `0x19`
Tuile de biomes calculée par le PC depuis la graine réelle du serveur intégré (mêmes classes que le générateur Minecraft : `BiomeSource.createResolver(RandomState.createClimateSampler(...))`). 1 échantillon = 1 quart (4 blocs).
`i32 requestId`, `string dimension`, `i32 quartX`, `i32 quartZ`, `i32 quartY`, `u16 size` (1–128), `u8 flags` (bit0 `SEED_MAP_UNAVAILABLE`), `varint paletteLen` (≤ 256), `paletteLen × BiomeEntry` (`string id`, `u8 r`, `u8 g`, `u8 b`), puis `size × size` octets d'indices row-major (`z * size + x`) dans la palette.
Si `SEED_MAP_UNAVAILABLE` : palette vide, aucun octet d'indice (serveur multijoueur distant sans graine, dimension inconnue, mod sans serveur intégré). Le téléphone conserve les tuiles en base (`seed_tiles`, clé monde + graine) et les redemande à la demande ; tuile par défaut 64 quarts (256 blocs), budget PC ~25 ms/tuile.
Queue P5 (LOD, absente en v1) : `u8 extFlags`, `u16 spanQuarts` (étendue réelle de la tuile en quarts, multiple de `size`, ≤ 4096). Le PC échantillonne `size × size` points espacés de `step = spanQuarts / size` quarts à partir de `quartX/quartZ` ; un client v1 sans queue lit le même payload et ignore le reliquat. Un `spanQuarts` invalide dans la queue est ramené à `size`.

### 4.11 `SEED_STRUCTURES` — `0x1A`
Structures déterministes d'une cellule de 512 blocs (32 chunks) calculées depuis la graine réelle (mêmes classes que le générateur : `RandomSpread`/`ConcentricRings`, `StructureSet.tryGenerateStartInChunk`, origine de dimension), hors spawners.
`i32 requestId`, `string dimension`, `i32 cellX`, `i32 cellZ`, `u8 flags` (bit0 `SEED_STRUCTURES_UNAVAILABLE`), `varint count` (≤ 8192), puis `count × StructureEntry` : `string id` (clé registre, ex. `minecraft:village_plains`), `i32 chunkX`, `i32 chunkZ`, `i32 locateX`, `i32 locateZ` (coordonnées en blocs à afficher), `i32 minX`, `i32 minY`, `i32 minZ`, `i32 maxX`, `i32 maxY`, `i32 maxZ` (emprise en blocs). Si indisponible : `count = 0`. Le téléphone met en cache les cellules (y compris vides) en SQLite (`seed_structures`) et ignore les réponses dont le `requestId` n'est plus en vol.

### 4.12 `SEED_TERRAIN` — `0x1B`
Terrain de surface d'un chunk (colonnes réelles du générateur, sans entités/features/lumière) pour le rendu texturé à fort zoom de la carte seed ; même format de colonnes que `MAP_CHUNK`.
`i32 requestId`, `string dimension`, `i32 chunkX`, `i32 chunkZ`, `u8 flags` (bit0 `SEED_TERRAIN_UNAVAILABLE`), `varint paletteLen` (≤ 256), `paletteLen × PaletteEntry` (`string id`, `u8 r`, `u8 g`, `u8 b`, `u8 kindFlags`), `varint biomesLen` (≤ 256), `biomesLen × BiomeEntry`, puis `256 × 6` octets de colonnes (format `MAP_CHUNK`). Si indisponible : palette/biomes vides, aucun octet de colonne. Le téléphone le stocke en `seed_terrain` (payload brut) et ne le demande qu'à fort zoom (≥ ~6 px/bloc, plafond 64 chunks).

### 4.13 `SEED_RELIEF` - `0x1C`
Relief (calque Elevation) d'une tuile de la carte seed : hauteurs absolues réelles de la surface échantillonnées côté PC sur une grille `size × size` répartie sur `spanBlocks` blocs (1 point = `spanBlocks / size` blocs, centre de chaque maille), sans carvers ni features.
`i32 requestId`, `string dimension`, `i32 blockX`, `i32 blockZ`, `u16 spanBlocks` (≤ 8192, multiple de `size`), `u16 size` (1-64), `u8 flags` (bit0 `SEED_RELIEF_UNAVAILABLE`), `i16 minY`, `i16 maxY`, puis si disponible `size × size` hauteurs `i16` en Y absolus (row-major `z * size + x`). Si indisponible : aucune hauteur. Le téléphone stocke le payload brut en SQLite (`seed_relief`, cache v6) et ne demande le relief que lorsque le calque Relief est actif (LOD 1024/4096/8192 blocs, 4 tuiles en vol max, timeout 6 s).

### 4.14 `SEED_SEARCH` - `0x1D`
Résultat d'une recherche avancée calculée sur le PC depuis la graine réelle.
`i32 requestId`, `u8 kind` (1 structure la plus proche, 2 biome le plus proche, 3 combinaison de deux structures, 4 conditions de terrain), `u8 flags` (bit0 `SEED_SEARCH_UNAVAILABLE`), `string message` (≤ 512, lisible), `varint count` (≤ 32), puis `count × SearchResult` : `i32 x`, `i32 z` (point principal), `i32 x2`, `i32 z2` (second point pour les combinaisons), `i32 distance` (distance à l'origine ou score), `string id`, `string id2` (identifiants de structure/biome), `i32 extra` (écart de hauteur pour le terrain, distance A-B pour les combinaisons). Les résultats sont triés par pertinence.

## 5. Messages téléphone → PC

### 5.1 `SET_SUBSCRIPTIONS` — `0x20`
`u8 mapEnabled`, `u8 mapRadiusChunks` (0 = désactivé, max 32), `u16 stateRateHz` (1–10), `u8 eventsEnabled`, `u8 inventoryEnabled`, `u8 mapMode` (`0` surface, `1` grotte, `2` auto selon `skyAccess` ; absent = `0`), `u8 entitiesEnabled` (absent = `0`), `i32 mapY` (ajout v1 : tranche Y demandée en grotte, `Integer.MIN_VALUE` = `MAP_Y_AUTO` suit le joueur ; doit valoir `MAP_Y_AUTO` ou `0` hors grotte). Remplace les abonnements précédents. Un changement de `mapMode` ou de `mapY` déclenche côté PC le déchargement de l'ancienne couche (`CHUNK_UNLOAD` avec son `kind` et son `y`) puis l'envoi de la nouvelle. Le PC assainit : rayon borné à la config, entités seulement si carte active, `mapY` ignoré hors grotte.

### 5.2 `REQUEST_SYNC` — `0x21`
`u8 flags` : bit0 monde, bit1 joueur, bit2 inventaire, bit3 carte (re-envoi forcé du rayon), bit4 événements récents. Le PC répond par les messages correspondants (respecte la backpressure).

### 5.3 `SET_OPTIONS` — `0x22` (plus tard)
Options de confort côté PC (ex. afficher un HUD « téléphone connecté »), `key/value` string. Ignoré si inconnu.

### 5.4 `SEND_CHAT` — `0x23`
`string text` (≤ 256 caractères). Le PC transmet le texte dans le chat Minecraft (une ligne, retours remplacés par des espaces) ; l'app envoie le partage de waypoint ou la position du joueur. Aucune commande n'est exécutée.

### 5.5 `SEED_MAP_REQUEST` — `0x24`
`i32 requestId`, `string dimension`, `i32 quartX`, `i32 quartZ`, `i32 quartY`, `u16 size` (1–128, défaut app 64). Le PC répond par `SEED_MAP_TILE` avec le même `requestId` ; calcul hors thread client (thread `mineside-seedmap`, file FIFO). Une tuile en vol depuis > 6 s est redemandée par le téléphone. Aucune requête n'est envoyée si `CAP_SEED_MAP` est absent ou si la graine vaut `0`.
Queue P5 (si `CAP_SEED_MAP_V2`) : `u8 extFlags`, `u16 spanQuarts` (défaut = `size` ; doit vérifier `size ≤ spanQuarts ≤ 4096` et `spanQuarts % size == 0`, sinon erreur protocolaire). L'app choisit le LOD selon l'emprise visible (64 quarts = 256 blocs au plus près, 256 quarts quasi partout, 1024 quarts dézoomé) et entretient 12–16 demandes en vol (relance à chaque réponse, debounce pan/zoom, invalidation hors vue). Le PC calcule les tuiles LOD sur 3 threads avec cache LRU (2048 entrées).

### 5.6 `SEED_STRUCTURES_REQUEST` — `0x25`
`i32 requestId`, `string dimension`, `i32 cellX`, `i32 cellZ` (cellule de 512 blocs = 32 chunks). Le PC répond par `SEED_STRUCTURES` avec le même `requestId` (thread dédié, cache LRU 256 cellules, timeout 5 s → `SEED_STRUCTURES_UNAVAILABLE`). Envoyé seulement si `CAP_SEED_STRUCTURES` est présent.

### 5.7 `SEED_TERRAIN_REQUEST` — `0x26`
`i32 requestId`, `string dimension`, `i32 chunkX`, `i32 chunkZ`. Le PC répond par `SEED_TERRAIN` avec le même `requestId` (2 workers, cache LRU 384 chunks, timeout 5 s → `SEED_TERRAIN_UNAVAILABLE`). Envoyé seulement si `CAP_SEED_TERRAIN` est présent et à fort zoom.

### 5.8 `SEED_RELIEF_REQUEST` - `0x27`
`i32 requestId`, `string dimension`, `i32 blockX`, `i32 blockZ` (coin de la tuile), `u16 spanBlocks`, `u16 size` (`size` 1-64, `spanBlocks` ≤ 8192, `spanBlocks ≥ size` et `spanBlocks % size == 0`, sinon erreur protocolaire). Le PC répond par `SEED_RELIEF` avec le même `requestId` (2 workers, cache LRU 512 tuiles, timeout 5 s → `SEED_RELIEF_UNAVAILABLE`). Envoyé seulement si `CAP_SEED_RELIEF` est présent et que le calque Relief est actif.

### 5.9 `SEED_SEARCH_REQUEST` - `0x28`
`i32 requestId`, `u8 kind` (1-4), `string dimension`, `i32 originX`, `i32 originZ`, `i32 maxRadius` (1-100000), `string primary` (≤ 128, mot-clé ou identifiant de structure/biome), `string secondary` (≤ 128), `i32 maxDistance` (0-100000 : écart de hauteur max pour le terrain, distance max entre les deux structures pour une combinaison), `i32 minRadius` (0-1024 : rayon de plat pour le terrain). Le PC répond par `SEED_SEARCH` avec le même `requestId` (1 worker, timeout 20 s, budget interne 16 s, cache LRU 64 recherches) : kind 1 parcourt les cellules de structures de 512 blocs en anneaux autour de l'origine, kind 2 échantillonne les biomes via `NoiseBiomeResolver` (grille grossière puis raffinement), kind 3 croise les cellules pour des paires de structures A/B, kind 4 vérifie biome + relief plat (9 hauteurs sur `minRadius`, écart ≤ `maxDistance`, rejet de l'eau sauf biome océan/rivière). Envoyé seulement si `CAP_SEED_SEARCH` est présent.

## 6. Débits et priorités

- Ordre de service sur le PC : `PONG`/contrôle > `ERROR` > état joueur/monde > événements > carte.
- État joueur : max 10 Hz sur changement, heartbeat 1 Hz. Monde : heartbeat 5 s. Inventaire : full à la connexion + deltas.
- Carte : max 1 chunk / 50 ms (initial ou vérification temps réel) ; file bornée ; les chunks les plus proches du joueur passent en priorité ; `CHUNK_UNLOAD` ne bloque jamais. Entités : ~4 Hz, ≤ 128 entrées par instantané.
- Backpressure : chaque session a une file sortante bornée à 1024 trames. Les trames carte (`MAP_CHUNK`, terrain, relief, seed, structures) utilisent `sendMap` : si la file dépasse 128 trames, la **nouvelle** trame carte est abandonnée (le téléphone redemande plus tard) sans fermer la session. Les autres messages (`send`/`broadcast`) ferment la session si la file est pleine plutôt que de perdre silencieusement un état.
- Limite d'entrée téléphone → PC : 5 tentatives d'appairage maximum par session (au-delà : `ERROR RATE_LIMITED` et fermeture) ; le débit des autres messages n'est pas limité (la protection réelle est la backpressure de la file d'envoi).

## 7. Évolution et tests

- `ver` majeure dans l'en-tête ; ajout de champs en fin de payload autorisé dans une même majeure (le récepteur ignore le reliquat), suppression/changement de sens = nouvelle majeure.
- Vecteurs golden : fichiers binaires hexadécimaux pour chaque type de message, testés côté Java et côté Kotlin (round-trip + décodage de référence).
- Tests d'intégration : serveur de test en Java pur (sans Minecraft) ↔ client Kotlin JVM (non en place à ce jour) ; test réel PC↔téléphone en Wi-Fi et en USB (en attente de validation matérielle).
