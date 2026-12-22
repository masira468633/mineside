package com.masira.mineside.protocol

/** Constantes du protocole MineSide v1. Chaque valeur est identique au mod PC (Protocol.java). */
object Protocol {
    const val VERSION = 1
    const val HEADER_SIZE = 14
    const val MAX_PAYLOAD = 1_048_576
    const val MAX_DECOMPRESSED = 4_194_304
    const val FLAG_COMPRESSED = 0x01

    // Contrôle / session
    const val HELLO = 0x01
    const val HELLO_ACK = 0x02
    const val PAIR = 0x03
    const val PAIR_OK = 0x04
    const val ERROR = 0x05
    const val AUTH = 0x06
    const val AUTH_OK = 0x07
    const val PING = 0x08
    const val PONG = 0x09
    const val BYE = 0x0A

    // Données PC -> téléphone
    const val WORLD_STATE = 0x10
    const val PLAYER_STATE = 0x11
    const val INVENTORY_FULL = 0x12
    const val INVENTORY_SLOT = 0x13
    const val MAP_CHUNK = 0x14
    const val CHUNK_UNLOAD = 0x15
    const val GAME_EVENT = 0x16
    const val ENTITIES = 0x17
    const val AUTO_MARKS = 0x18
    const val SEED_MAP_TILE = 0x19
    const val SEED_STRUCTURES = 0x1A
    const val SEED_TERRAIN = 0x1B
    const val SEED_RELIEF = 0x1C
    const val SEED_SEARCH = 0x1D

    // Commandes téléphone -> PC
    const val SET_SUBSCRIPTIONS = 0x20
    const val REQUEST_SYNC = 0x21
    const val SET_OPTIONS = 0x22
    const val SEND_CHAT = 0x23
    const val SEED_MAP_REQUEST = 0x24
    const val SEED_STRUCTURES_REQUEST = 0x25
    const val SEED_TERRAIN_REQUEST = 0x26
    const val SEED_RELIEF_REQUEST = 0x27
    const val SEED_SEARCH_REQUEST = 0x28

    // Codes d'erreur
    const val ERR_PROTOCOL_UNSUPPORTED = 1
    const val ERR_AUTH_FAILED = 2
    const val ERR_PAIR_DENIED = 3
    const val ERR_PAIR_EXPIRED = 4
    const val ERR_PAIR_BAD_CODE = 5
    const val ERR_FRAME_TOO_LARGE = 6
    const val ERR_RATE_LIMITED = 7
    const val ERR_INTERNAL = 8
    const val ERR_NOT_READY = 9

    // Capacités du mod (HELLO_ACK)
    const val CAP_MAP = 1
    const val CAP_INVENTORY = 2
    const val CAP_EVENTS = 4
    const val CAP_CHAT = 8
    const val CAP_MAP_CAVE = 16
    const val CAP_ENTITIES = 32
    const val CAP_CAVE_LAYERS = 64
    const val CAP_AUTO_MARKS = 128
    const val CAP_SEED_MAP = 256
    const val CAP_SEED_MAP_V2 = 512
    const val CAP_SEED_STRUCTURES = 1024
    const val CAP_SEED_TERRAIN = 2048
    const val CAP_SEED_RELIEF = 4096
    const val CAP_SEED_SEARCH = 8192

    // Masques REQUEST_SYNC
    const val SYNC_WORLD = 1
    const val SYNC_PLAYER = 2
    const val SYNC_INVENTORY = 4
    const val SYNC_MAP = 8
    const val SYNC_EVENTS = 16

    // Drapeaux PLAYER_STATE
    const val PLAYER_SPRINTING = 1
    const val PLAYER_SNEAKING = 1 shl 1
    const val PLAYER_FLYING = 1 shl 2
    const val PLAYER_ON_GROUND = 1 shl 3
    const val PLAYER_IN_WATER = 1 shl 4
    const val PLAYER_CREATIVE = 1 shl 5
    const val PLAYER_SPECTATOR = 1 shl 6
    const val PLAYER_INVULNERABLE = 1 shl 7

    // Drapeaux WORLD_STATE
    const val WORLD_RAIN = 1
    const val WORLD_THUNDER = 1 shl 1
    const val WORLD_DAY = 1 shl 2

    // Drapeaux Slot
    const val SLOT_ENCHANTED = 1
    const val SLOT_CUSTOM_NAME = 1 shl 1

    const val INVENTORY_SLOTS = 41

    // Carte
    const val MAP_KIND_SURFACE = 0
    const val MAP_KIND_CAVE = 1
    /** Mode demandé : bascule automatique surface/grotte (ciel visible ou non). */
    const val MAP_KIND_AUTO = 2
    /** Valeur de mapY : tranche automatique (section du joueur). */
    const val MAP_Y_AUTO = Int.MIN_VALUE
    /** Pas vertical des tranches de la carte des profondeurs. */
    const val MAP_SLICE = 16
    /** Types de points automatiques (AUTO_MARKS), alignés sur Waypoint.kind. */
    const val MARK_DEATH = 1
    const val MARK_RESPAWN = 2
    const val MARK_PORTAL = 3
    const val MARK_BANNER = 4
    const val MARK_LODESTONE = 5
    const val MAP_COL_EMPTY = 1
    const val MAP_COL_UNDERWATER = 1 shl 1
    const val MAP_COL_CAVE = 1 shl 2
    const val MAP_BLOCK_ORE = 1
    const val MAP_BLOCK_LIQUID = 1 shl 1
    const val MAP_BLOCK_VEGETATION = 1 shl 2
    const val MAP_BLOCK_TRUNK = 1 shl 3
    const val MAP_BLOCK_SNOW_ICE = 1 shl 4
    const val MAP_BLOCK_INTERESTING = 1 shl 5
    const val MAP_COLUMNS = 256
    const val MAP_COLUMN_BYTES = 6
    const val MAP_MAX_PALETTE = 256
    const val MAP_MAX_BIOMES = 256

    // Drapeaux des entités (message ENTITIES)
    const val ENTITY_HOSTILE = 1
    const val ENTITY_PASSIVE = 1 shl 1
    const val ENTITY_PLAYER = 1 shl 2
    const val ENTITY_ITEM = 1 shl 3
    const val ENTITY_BOSS = 1 shl 4

    // Carte seed (biomes) : tuile size x size quarts (1 quart = 4 blocs), indices de palette.
    const val SEED_MAP_MAX_SIZE = 128
    const val SEED_MAP_DEFAULT_SIZE = 64
    const val SEED_MAP_UNAVAILABLE = 1
    const val SEED_MAP_MAX_PALETTE = 256
    const val SEED_MAP_MAX_SPAN_QUARTS = 4096
    const val SEED_STRUCTURE_CELL_BLOCKS = 512
    const val SEED_STRUCTURES_UNAVAILABLE = 1
    const val SEED_TERRAIN_UNAVAILABLE = 1
    const val SEED_TERRAIN_MAX_PALETTE = 256
    // Relief (calque Elevation)
    const val SEED_RELIEF_UNAVAILABLE = 1
    const val SEED_RELIEF_DEFAULT_SIZE = 32
    const val SEED_RELIEF_MAX_SIZE = 64
    const val SEED_RELIEF_MAX_SPAN_BLOCKS = 8192
    // Recherche avancee
    const val SEED_SEARCH_UNAVAILABLE = 1
    const val SEED_SEARCH_NEAREST_STRUCTURE = 1
    const val SEED_SEARCH_NEAREST_BIOME = 2
    const val SEED_SEARCH_STRUCTURE_COMBO = 3
    const val SEED_SEARCH_TERRAIN = 4
    const val SEED_SEARCH_MAX_RADIUS = 100000
    const val SEED_SEARCH_MAX_RESULTS = 32

    // Index des slots utiles (vanilla)
    const val SLOT_CRAFT = 0
    const val SLOT_ARMOR_FEET = 36
    const val SLOT_ARMOR_LEGS = 37
    const val SLOT_ARMOR_CHEST = 38
    const val SLOT_ARMOR_HEAD = 39
    const val SLOT_OFFHAND = 40
    const val HOTBAR_START = 0
    const val HOTBAR_END = 8
    const val MAIN_START = 9
    const val MAIN_END = 35

    const val DEFAULT_PORT = 27431

    fun slotLabel(index: Int): String = when (index) {
        0 -> "Barre rapide 1"
        in 1..8 -> "Barre rapide ${index + 1}"
        in 9..35 -> "Inventaire ${index - 8}"
        36 -> "Pieds (armure)"
        37 -> "Jambes (armure)"
        38 -> "Plastron (armure)"
        39 -> "Casque (armure)"
        40 -> "Main secondaire"
        else -> "Slot $index"
    }
}
