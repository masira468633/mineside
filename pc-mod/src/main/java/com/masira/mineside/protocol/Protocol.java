package com.masira.mineside.protocol;

/** Constantes du protocole MineSide v1. Chaque valeur doit rester synchronisée avec l'app Android. */
public final class Protocol {
	private Protocol() {
	}

	public static final int MAGIC = 0x4353; // "CS"
	public static final int VERSION = 1;
	public static final int HEADER_SIZE = 14;
	public static final int MAX_PAYLOAD = 1_048_576;
	public static final int MAX_DECOMPRESSED = 4_194_304;
	public static final int FLAG_COMPRESSED = 0x01;

	// Contrôle / session
	public static final int HELLO = 0x01;
	public static final int HELLO_ACK = 0x02;
	public static final int PAIR = 0x03;
	public static final int PAIR_OK = 0x04;
	public static final int ERROR = 0x05;
	public static final int AUTH = 0x06;
	public static final int AUTH_OK = 0x07;
	public static final int PING = 0x08;
	public static final int PONG = 0x09;
	public static final int BYE = 0x0A;

	// Données PC -> téléphone
	public static final int WORLD_STATE = 0x10;
	public static final int PLAYER_STATE = 0x11;
	public static final int INVENTORY_FULL = 0x12;
	public static final int INVENTORY_SLOT = 0x13;
	public static final int MAP_CHUNK = 0x14;
	public static final int CHUNK_UNLOAD = 0x15;
	public static final int GAME_EVENT = 0x16;
	public static final int ENTITIES = 0x17;
	public static final int AUTO_MARKS = 0x18;
	/** Tuile de biomes de la carte seed (PC -> telephone). */
	public static final int SEED_MAP_TILE = 0x19;
	/** Structures deterministes d'une cellule de la carte seed (PC -> telephone). */
	public static final int SEED_STRUCTURES = 0x1A;
	/** Terrain de surface d'un chunk de la carte seed (PC -> telephone). */
	public static final int SEED_TERRAIN = 0x1B;
	/** Relief (altitudes de surface) d'une tuile de la carte seed (PC -> telephone). */
	public static final int SEED_RELIEF = 0x1C;
	/** Resultat d'une recherche avancee de la carte seed (PC -> telephone). */
	public static final int SEED_SEARCH = 0x1D;

	// Commandes téléphone -> PC
	public static final int SET_SUBSCRIPTIONS = 0x20;
	public static final int REQUEST_SYNC = 0x21;
	public static final int SET_OPTIONS = 0x22;
	public static final int SEND_CHAT = 0x23;
	/** Demande d'une tuile de biomes calculee depuis la graine (carte seed). */
	public static final int SEED_MAP_REQUEST = 0x24;
	/** Demande des structures deterministes d'une cellule (512 blocs) de la carte seed. */
	public static final int SEED_STRUCTURES_REQUEST = 0x25;
	/** Demande du terrain de surface d'un chunk de la carte seed (textures de blocs). */
	public static final int SEED_TERRAIN_REQUEST = 0x26;
	/** Demande d'une tuile de relief (altitudes) de la carte seed. */
	public static final int SEED_RELIEF_REQUEST = 0x27;
	/** Demande de recherche avancee (structure/biome le plus proche, combinaison, terrain). */
	public static final int SEED_SEARCH_REQUEST = 0x28;

	// Codes d'erreur
	public static final int ERR_PROTOCOL_UNSUPPORTED = 1;
	public static final int ERR_AUTH_FAILED = 2;
	public static final int ERR_PAIR_DENIED = 3;
	public static final int ERR_PAIR_EXPIRED = 4;
	public static final int ERR_PAIR_BAD_CODE = 5;
	public static final int ERR_FRAME_TOO_LARGE = 6;
	public static final int ERR_RATE_LIMITED = 7;
	public static final int ERR_INTERNAL = 8;
	public static final int ERR_NOT_READY = 9;

	// Capacités du mod (HELLO_ACK)
	public static final int CAP_MAP = 1;
	public static final int CAP_INVENTORY = 2;
	public static final int CAP_EVENTS = 4;
	public static final int CAP_CHAT = 8;
	public static final int CAP_MAP_CAVE = 16;
	public static final int CAP_ENTITIES = 32;
	public static final int CAP_CAVE_LAYERS = 64;
	public static final int CAP_AUTO_MARKS = 128;
	/** Carte seed : generation de tuiles de biomes cote PC depuis la graine (bit 8). */
	public static final int CAP_SEED_MAP = 256;
	/** Carte seed v2 : tuiles LOD (spanQuarts) via champs ajoutes en fin de payload (bit 9). */
	public static final int CAP_SEED_MAP_V2 = 512;
	/** Carte seed : enumeration des structures deterministes (bit 10). */
	public static final int CAP_SEED_STRUCTURES = 1024;
	/** Carte seed : terrain de surface (blocs) pour le rendu texture (bit 11). */
	public static final int CAP_SEED_TERRAIN = 2048;
	/** Carte seed : relief (altitudes) pour le calque Elevation (bit 12). */
	public static final int CAP_SEED_RELIEF = 4096;
	/** Carte seed : recherches avancees cote PC (bit 13). */
	public static final int CAP_SEED_SEARCH = 8192;

	// Masques REQUEST_SYNC
	public static final int SYNC_WORLD = 1;
	public static final int SYNC_PLAYER = 2;
	public static final int SYNC_INVENTORY = 4;
	public static final int SYNC_MAP = 8;
	public static final int SYNC_EVENTS = 16;

	// Drapeaux PLAYER_STATE
	public static final int PLAYER_SPRINTING = 1;
	public static final int PLAYER_SNEAKING = 1 << 1;
	public static final int PLAYER_FLYING = 1 << 2;
	public static final int PLAYER_ON_GROUND = 1 << 3;
	public static final int PLAYER_IN_WATER = 1 << 4;
	public static final int PLAYER_CREATIVE = 1 << 5;
	public static final int PLAYER_SPECTATOR = 1 << 6;
	public static final int PLAYER_INVULNERABLE = 1 << 7;

	// Drapeaux WORLD_STATE
	public static final int WORLD_RAIN = 1;
	public static final int WORLD_THUNDER = 1 << 1;
	public static final int WORLD_DAY = 1 << 2;

	// Drapeaux Slot
	public static final int SLOT_ENCHANTED = 1;
	public static final int SLOT_CUSTOM_NAME = 1 << 1;

	public static final int INVENTORY_SLOTS = 41;

	// Carte
	public static final int MAP_KIND_SURFACE = 0;
	public static final int MAP_KIND_CAVE = 1;
	/** Mode demandé par le téléphone : bascule surface/grotte automatique selon le ciel visible. */
	public static final int MAP_KIND_AUTO = 2;
	/** Valeur de mapY : tranche automatique (section du joueur). */
	public static final int MAP_Y_AUTO = Integer.MIN_VALUE;
	/** Pas vertical des tranches de la carte des profondeurs. */
	public static final int MAP_SLICE = 16;
	/** Types de points automatiques envoyés par AUTO_MARKS (alignés sur Waypoint.kind). */
	public static final int MARK_DEATH = 1;
	public static final int MARK_RESPAWN = 2;
	public static final int MARK_PORTAL = 3;
	public static final int MARK_BANNER = 4;
	public static final int MARK_LODESTONE = 5;
	public static final int MAP_COL_EMPTY = 1;
	public static final int MAP_COL_UNDERWATER = 1 << 1;
	public static final int MAP_COL_CAVE = 1 << 2;
	public static final int MAP_BLOCK_ORE = 1;
	public static final int MAP_BLOCK_LIQUID = 1 << 1;
	public static final int MAP_BLOCK_VEGETATION = 1 << 2;
	public static final int MAP_BLOCK_TRUNK = 1 << 3;
	public static final int MAP_BLOCK_SNOW_ICE = 1 << 4;
	public static final int MAP_BLOCK_INTERESTING = 1 << 5;
	public static final int MAP_COLUMNS = 256;
	public static final int MAP_COLUMN_BYTES = 6; // i16 topY, u16 paletteIndex, u8 biomeIndex, u8 colFlags
	public static final int MAP_MAX_PALETTE = 256;
	public static final int MAP_MAX_BIOMES = 256;

	// Drapeaux des entités (message ENTITIES)
	public static final int ENTITY_HOSTILE = 1;
	public static final int ENTITY_PASSIVE = 1 << 1;
	public static final int ENTITY_PLAYER = 1 << 2;
	public static final int ENTITY_ITEM = 1 << 3;
	public static final int ENTITY_BOSS = 1 << 4;

	// Carte seed (biomes) : tuile de size x size quarts (1 quart = 4 blocs), indices de palette.
	public static final int SEED_MAP_MAX_SIZE = 128;
	public static final int SEED_MAP_DEFAULT_SIZE = 64;
	/** Drapeau SEED_MAP_TILE : graine indisponible (serveur distant ou dimension inconnue). */
	public static final int SEED_MAP_UNAVAILABLE = 1;
	public static final int SEED_MAP_MAX_PALETTE = 256;
	/** Etendue maximale d'une tuile seed LOD en quarts (4096 quarts = 16384 blocs). */
	public static final int SEED_MAP_MAX_SPAN_QUARTS = 4096;
	/** Cote d'une cellule de structures de la carte seed, en blocs (32 chunks). */
	public static final int SEED_STRUCTURE_CELL_BLOCKS = 512;
	public static final int SEED_STRUCTURES_UNAVAILABLE = 1;
	public static final int SEED_TERRAIN_UNAVAILABLE = 1;
	public static final int SEED_TERRAIN_MAX_PALETTE = 256;
	// Relief (calque Elevation)
	public static final int SEED_RELIEF_UNAVAILABLE = 1;
	public static final int SEED_RELIEF_DEFAULT_SIZE = 32;
	public static final int SEED_RELIEF_MAX_SIZE = 64;
	public static final int SEED_RELIEF_MAX_SPAN_BLOCKS = 8192;
	// Recherche avancee
	public static final int SEED_SEARCH_UNAVAILABLE = 1;
	public static final int SEED_SEARCH_NEAREST_STRUCTURE = 1;
	public static final int SEED_SEARCH_NEAREST_BIOME = 2;
	public static final int SEED_SEARCH_STRUCTURE_COMBO = 3;
	public static final int SEED_SEARCH_TERRAIN = 4;
	public static final int SEED_SEARCH_MAX_RADIUS = 100000;
	public static final int SEED_SEARCH_MAX_RESULTS = 32;
}
