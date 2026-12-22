package com.masira.mineside.protocol;

import java.util.ArrayList;
import java.util.List;

/** Messages applicatifs MineSide v1 (encodage/décodage du payload). */
public final class Messages {
	private Messages() {
	}

	private static final int MAX_EFFECTS = 64;
	private static final int MAX_TOKEN = 64;
	/** Bornes de coordonnees acceptees (blocs) pour eviter les debordements de calcul. */
	private static final int MAX_BLOCK_COORD = 30_000_000;
	private static final int MAX_QUART_COORD = MAX_BLOCK_COORD / 4;
	private static final int MAX_CHUNK_COORD = MAX_BLOCK_COORD / 16;
	private static final int MAX_CELL_COORD = 65_536;

	private static void checkBound(int value, int limit, String label) {
		if (value < -limit || value > limit) {
			throw new ProtocolException(label + " hors bornes: " + value);
		}
	}

	// ---------------------------------------------------------------- session

	public record Hello(int protoMax, String appVersion, String deviceId, String deviceName, int authMode) {
		public void encode(PayloadWriter w) {
			w.writeU8(protoMax).writeString(appVersion).writeString(deviceId).writeString(deviceName).writeU8(authMode);
		}

		public static Hello decode(PayloadReader r) {
			return new Hello(r.readU8(), r.readString(), r.readString(), r.readString(), r.readU8());
		}
	}

	public record HelloAck(int proto, String modVersion, String serverName, boolean pairingOpen, int capabilities) {
		public void encode(PayloadWriter w) {
			// u16 depuis P4 (CAP_SEED_MAP = bit 8) ; un ancien t�l�phone ne lit que l'octet bas et ignore le reste.
			w.writeU8(proto).writeString(modVersion).writeString(serverName).writeBool(pairingOpen)
				// u16 little-endian : l'octet bas d'abord pour qu'un ancien client (u8) lise les 8 caps P3.
				.writeU8(capabilities & 0xFF).writeU8((capabilities >>> 8) & 0xFF);
		}

		public static HelloAck decode(PayloadReader r) {
			int proto = r.readU8();
			String modVersion = r.readString(), serverName = r.readString();
			boolean pairingOpen = r.readBool();
			int capabilities = 0;
		if (r.remaining() >= 1) {
			int low = r.readU8();
			int high = r.remaining() >= 1 ? r.readU8() : 0;
			capabilities = low | (high << 8);
		}
			return new HelloAck(proto, modVersion, serverName, pairingOpen, capabilities);
		}
	}

	public record Pair(String code, String deviceName) {
		public void encode(PayloadWriter w) {
			w.writeString(code).writeString(deviceName);
		}

		public static Pair decode(PayloadReader r) {
			return new Pair(r.readString(), r.readString());
		}
	}

	public record PairOk(byte[] token, String deviceId) {
		public void encode(PayloadWriter w) {
			w.writeBytes(token).writeString(deviceId);
		}

		public static PairOk decode(PayloadReader r) {
			byte[] token = r.readBytes();
			if (token.length == 0 || token.length > MAX_TOKEN) {
				throw new ProtocolException("Taille de jeton invalide: " + token.length);
			}
			return new PairOk(token, r.readString());
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof PairOk p && java.util.Arrays.equals(token, p.token)
					&& java.util.Objects.equals(deviceId, p.deviceId);
		}

		@Override
		public int hashCode() {
			return 31 * java.util.Arrays.hashCode(token) + java.util.Objects.hashCode(deviceId);
		}
	}

	public record Auth(String deviceId, byte[] token) {
		public void encode(PayloadWriter w) {
			w.writeString(deviceId).writeBytes(token);
		}

		public static Auth decode(PayloadReader r) {
			String id = r.readString();
			byte[] token = r.readBytes();
			if (token.length == 0 || token.length > MAX_TOKEN) {
				throw new ProtocolException("Taille de jeton invalide: " + token.length);
			}
			return new Auth(id, token);
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof Auth a && java.util.Arrays.equals(token, a.token)
					&& java.util.Objects.equals(deviceId, a.deviceId);
		}

		@Override
		public int hashCode() {
			return 31 * java.util.Arrays.hashCode(token) + java.util.Objects.hashCode(deviceId);
		}
	}

	public record AuthOk(int proto, String modVersion) {
		public void encode(PayloadWriter w) {
			w.writeU8(proto).writeString(modVersion);
		}

		public static AuthOk decode(PayloadReader r) {
			return new AuthOk(r.readU8(), r.readString());
		}
	}

	public record Error(int code, String message) {
		public void encode(PayloadWriter w) {
			w.writeU16(code).writeString(message);
		}

		public static Error decode(PayloadReader r) {
			return new Error(r.readU16(), r.readString());
		}
	}

	public record PingPong(long timestampMs) {
		public void encode(PayloadWriter w) {
			w.writeI64(timestampMs);
		}

		public static PingPong decode(PayloadReader r) {
			return new PingPong(r.readI64());
		}
	}

	public record Bye(String reason) {
		public void encode(PayloadWriter w) {
			w.writeString(reason);
		}

		public static Bye decode(PayloadReader r) {
			return new Bye(r.readString());
		}
	}

	// ---------------------------------------------------------------- monde / joueur

	public record WorldState(String worldKey, String worldName, String serverAddress, String dimension,
			long dayTime, long gameTime, String biome, int flags, int difficulty, int seaLevel, long seed) {
		public void encode(PayloadWriter w) {
			w.writeString(worldKey).writeString(worldName).writeString(serverAddress).writeString(dimension)
					.writeI64(dayTime).writeI64(gameTime).writeString(biome).writeU8(flags).writeU8(difficulty).writeI32(seaLevel)
					.writeI64(seed);
		}

		public static WorldState decode(PayloadReader r) {
			String worldKey = r.readString(), worldName = r.readString(), serverAddress = r.readString(), dimension = r.readString();
			long dayTime = r.readI64(), gameTime = r.readI64();
			String biome = r.readString();
			int flags = r.readU8(), difficulty = r.readU8(), seaLevel = r.readI32();
			long seed = r.remaining() >= 8 ? r.readI64() : 0L; // champ ajouté en fin de payload (v1)
			return new WorldState(worldKey, worldName, serverAddress, dimension, dayTime, gameTime, biome, flags, difficulty, seaLevel, seed);
		}
	}

	// ---------------------------------------------------------------- carte

	public record PaletteEntry(String blockId, int r, int g, int b, int kindFlags) {
		public void encode(PayloadWriter w) {
			w.writeString(blockId).writeU8(r).writeU8(g).writeU8(b).writeU8(kindFlags);
		}

		public static PaletteEntry decode(PayloadReader r) {
			return new PaletteEntry(r.readString(), r.readU8(), r.readU8(), r.readU8(), r.readU8());
		}
	}

	public record BiomeEntry(String id, int r, int g, int b) {
		public void encode(PayloadWriter w) {
			w.writeString(id).writeU8(r).writeU8(g).writeU8(b);
		}

		public static BiomeEntry decode(PayloadReader r) {
			return new BiomeEntry(r.readString(), r.readU8(), r.readU8(), r.readU8());
		}
	}

	/**
	 * Chunk de carte : palette de blocs (id + couleur + drapeaux), palette de biomes (id + teinte) et
	 * 256 colonnes fixes de 6 octets : i16 topY, u16 paletteIndex, u8 biomeIndex, u8 colFlags (ordre z*16+x).
	 */
	public record MapChunk(String dimension, int chunkX, int chunkZ, int kind, List<PaletteEntry> palette,
			List<BiomeEntry> biomes, byte[] columns, int y) {
		public MapChunk(String dimension, int chunkX, int chunkZ, int kind, List<PaletteEntry> palette,
				List<BiomeEntry> biomes, byte[] columns) {
			this(dimension, chunkX, chunkZ, kind, palette, biomes, columns, 0);
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof MapChunk m && chunkX == m.chunkX && chunkZ == m.chunkZ && kind == m.kind
					&& y == m.y && java.util.Objects.equals(dimension, m.dimension)
					&& java.util.Objects.equals(palette, m.palette) && java.util.Objects.equals(biomes, m.biomes)
					&& java.util.Arrays.equals(columns, m.columns);
		}

		@Override
		public int hashCode() {
			int h = java.util.Objects.hash(dimension, chunkX, chunkZ, kind, palette, biomes, y);
			return 31 * h + java.util.Arrays.hashCode(columns);
		}

		public void encode(PayloadWriter w) {
			w.writeString(dimension).writeI32(chunkX).writeI32(chunkZ).writeU8(kind);
			w.writeVarInt(palette.size());
			for (PaletteEntry e : palette) {
				e.encode(w);
			}
			w.writeVarInt(biomes.size());
			for (BiomeEntry b : biomes) {
				b.encode(w);
			}
			w.writeRaw(columns);
			w.writeI32(y); // champ ajouté en fin de payload (v1) : tranche Y (grottes)
		}

		public static MapChunk decode(PayloadReader r) {
			String dimension = r.readString();
			int chunkX = r.readI32(), chunkZ = r.readI32(), kind = r.readU8();
			int paletteLen = r.readVarInt();
			if (paletteLen < 0 || paletteLen > Protocol.MAP_MAX_PALETTE) {
				throw new ProtocolException("Palette de chunk invalide: " + paletteLen);
			}
			List<PaletteEntry> palette = new ArrayList<>(paletteLen);
			for (int i = 0; i < paletteLen; i++) {
				palette.add(PaletteEntry.decode(r));
			}
			int biomeLen = r.readVarInt();
			if (biomeLen < 0 || biomeLen > Protocol.MAP_MAX_BIOMES) {
				throw new ProtocolException("Palette de biomes invalide: " + biomeLen);
			}
			List<BiomeEntry> biomes = new ArrayList<>(biomeLen);
			for (int i = 0; i < biomeLen; i++) {
				biomes.add(BiomeEntry.decode(r));
			}
			byte[] columns = r.readRaw(Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES);
			int y = r.remaining() >= 4 ? r.readI32() : 0;
			return new MapChunk(dimension, chunkX, chunkZ, kind, List.copyOf(palette), List.copyOf(biomes), columns, y);
		}
	}

	public record ChunkUnload(String dimension, int chunkX, int chunkZ, int kind, int y) {
		public ChunkUnload(String dimension, int chunkX, int chunkZ) {
			this(dimension, chunkX, chunkZ, Protocol.MAP_KIND_SURFACE, 0);
		}

		public ChunkUnload(String dimension, int chunkX, int chunkZ, int kind) {
			this(dimension, chunkX, chunkZ, kind, 0);
		}

		public void encode(PayloadWriter w) {
			w.writeString(dimension).writeI32(chunkX).writeI32(chunkZ).writeU8(kind);
			w.writeI32(y); // champ ajouté en fin de payload (v1) : tranche Y (grottes)
		}

		public static ChunkUnload decode(PayloadReader r) {
			String dimension = r.readString();
			int chunkX = r.readI32(), chunkZ = r.readI32();
			int kind = r.remaining() >= 1 ? r.readU8() : Protocol.MAP_KIND_SURFACE;
			int y = r.remaining() >= 4 ? r.readI32() : 0;
			return new ChunkUnload(dimension, chunkX, chunkZ, kind, y);
		}
	}

	/** Entité proche du joueur (radar de la carte). flags = ENTITY_* de Protocol. */
	public record EntityEntry(int id, double x, double y, double z, String typeId, int flags, String name) {
		public void encode(PayloadWriter w) {
			w.writeI32(id).writeF64(x).writeF64(y).writeF64(z).writeString(typeId).writeU8(flags).writeString(name);
		}

		public static EntityEntry decode(PayloadReader r) {
			return new EntityEntry(r.readI32(), r.readF64(), r.readF64(), r.readF64(), r.readString(), r.readU8(),
					r.readString());
		}
	}

	/** Métadonnées ajoutées en fin de ENTITIES : couleur d'équipe (RGB 0xFFFFFF = aucune) et détail (id d'objet pour un item). */
	public record EntityExtra(int teamColor, String detail) {
		public void encode(PayloadWriter w) {
			w.writeI32(teamColor).writeString(detail);
		}

		public static EntityExtra decode(PayloadReader r) {
			return new EntityExtra(r.readI32(), r.readString());
		}
	}

	/** Instantané périodique des entités autour du joueur (message ENTITIES). */
	public record Entities(String dimension, List<EntityEntry> entities, List<EntityExtra> extras) {
		public static final int MAX_ENTITIES = 128;

		public Entities(String dimension, List<EntityEntry> entities) {
			this(dimension, entities, List.of());
		}

		public void encode(PayloadWriter w) {
			w.writeString(dimension).writeVarInt(entities.size());
			for (EntityEntry e : entities) {
				e.encode(w);
			}
			int n = extras.size();
			w.writeVarInt(n);
			for (int i = 0; i < n; i++) {
				extras.get(i).encode(w);
			}
		}

		public static Entities decode(PayloadReader r) {
			String dimension = r.readString();
			int n = r.readVarInt();
			if (n < 0 || n > MAX_ENTITIES) {
				throw new ProtocolException("Trop d'entités: " + n);
			}
			List<EntityEntry> list = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				list.add(EntityEntry.decode(r));
			}
			List<EntityExtra> extras = new ArrayList<>();
			if (r.remaining() >= 1) {
				int m = r.readVarInt();
				if (m < 0 || m > MAX_ENTITIES) {
					throw new ProtocolException("Trop d'extras d'entités: " + m);
				}
				for (int i = 0; i < m; i++) {
					extras.add(EntityExtra.decode(r));
				}
			}
			return new Entities(dimension, List.copyOf(list), List.copyOf(extras));
		}
	}

	/** Point automatique découvert côté mod (mort, lit/ancre, portail, bannière, magnétite). */
	public record MarkEntry(int kind, double x, double y, double z, String name) {
		public void encode(PayloadWriter w) {
			w.writeU8(kind).writeF64(x).writeF64(y).writeF64(z).writeString(name);
		}

		public static MarkEntry decode(PayloadReader r) {
			return new MarkEntry(r.readU8(), r.readF64(), r.readF64(), r.readF64(), r.readString());
		}
	}

	/** Liste de points automatiques d'une dimension (message AUTO_MARKS). */
	public record AutoMarks(String dimension, List<MarkEntry> marks) {
		public static final int MAX_MARKS = 256;

		public void encode(PayloadWriter w) {
			w.writeString(dimension).writeVarInt(marks.size());
			for (MarkEntry m : marks) {
				m.encode(w);
			}
		}

		public static AutoMarks decode(PayloadReader r) {
			String dimension = r.readString();
			int n = r.readVarInt();
			if (n < 0 || n > MAX_MARKS) {
				throw new ProtocolException("Trop de points automatiques: " + n);
			}
			List<MarkEntry> list = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				list.add(MarkEntry.decode(r));
			}
			return new AutoMarks(dimension, List.copyOf(list));
		}
	}

	public record Effect(String id, int amplifier, int durationTicks) {
		public void encode(PayloadWriter w) {
			w.writeString(id).writeU8(amplifier).writeI32(durationTicks);
		}

		public static Effect decode(PayloadReader r) {
			return new Effect(r.readString(), r.readU8(), r.readI32());
		}
	}

	public record PlayerState(int flags, double x, double y, double z, float yaw, float pitch,
			float health, float maxHealth, float absorption, int food, float saturation, int armor,
			int xpLevel, float xpProgress, int air, List<Effect> effects, int skyAccess) {
		public PlayerState(int flags, double x, double y, double z, float yaw, float pitch,
				float health, float maxHealth, float absorption, int food, float saturation, int armor,
				int xpLevel, float xpProgress, int air, List<Effect> effects) {
			this(flags, x, y, z, yaw, pitch, health, maxHealth, absorption, food, saturation, armor, xpLevel,
					xpProgress, air, effects, 0);
		}

		public void encode(PayloadWriter w) {
			w.writeI32(flags).writeF64(x).writeF64(y).writeF64(z).writeF32(yaw).writeF32(pitch)
					.writeF32(health).writeF32(maxHealth).writeF32(absorption)
					.writeU8(food).writeF32(saturation).writeU8(armor)
					.writeVarInt(xpLevel).writeF32(xpProgress).writeU16(air);
			w.writeVarInt(effects.size());
			for (Effect e : effects) {
				e.encode(w);
			}
			w.writeU8(skyAccess); // champ ajouté en fin de payload (v1) : 1 si le joueur voit le ciel
		}

		public static PlayerState decode(PayloadReader r) {
			int flags = r.readI32();
			double x = r.readF64(), y = r.readF64(), z = r.readF64();
			float yaw = r.readF32(), pitch = r.readF32();
			float health = r.readF32(), maxHealth = r.readF32(), absorption = r.readF32();
			int food = r.readU8();
			float saturation = r.readF32();
			int armor = r.readU8();
			int xpLevel = r.readVarInt();
			float xpProgress = r.readF32();
			int air = r.readU16();
			int n = r.readVarInt();
			if (n < 0 || n > MAX_EFFECTS) {
				throw new ProtocolException("Nombre d'effets invalide: " + n);
			}
			List<Effect> effects = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				effects.add(Effect.decode(r));
			}
			int skyAccess = r.remaining() >= 1 ? r.readU8() : 0;
			return new PlayerState(flags, x, y, z, yaw, pitch, health, maxHealth, absorption, food, saturation, armor,
					xpLevel, xpProgress, air, List.copyOf(effects), skyAccess);
		}
	}

	// ---------------------------------------------------------------- inventaire

	public record Slot(int index, String itemId, int count, int damage, int maxDamage, int flags, String customName) {
		public boolean empty() {
			return itemId.isEmpty() || count <= 0;
		}

		public void encode(PayloadWriter w) {
			w.writeU8(index).writeString(itemId).writeU8(count).writeI16(damage).writeI16(maxDamage)
					.writeU16(flags).writeString(customName);
		}

		public static Slot decode(PayloadReader r) {
			return new Slot(r.readU8(), r.readString(), r.readU8(), r.readI16(), r.readI16(), r.readU16(), r.readString());
		}
	}

	public record InventoryFull(int syncId, List<Slot> slots) {
		public void encode(PayloadWriter w) {
			w.writeVarInt(syncId).writeVarInt(slots.size());
			for (Slot s : slots) {
				s.encode(w);
			}
		}

		public static InventoryFull decode(PayloadReader r) {
			int syncId = r.readVarInt();
			int n = r.readVarInt();
			if (n != Protocol.INVENTORY_SLOTS) {
				throw new ProtocolException("Inventaire complet invalide: " + n + " slots");
			}
			List<Slot> slots = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				Slot s = Slot.decode(r);
				if (s.index() != i) {
					throw new ProtocolException("Slot hors séquence: " + s.index() + " au lieu de " + i);
				}
				slots.add(s);
			}
			return new InventoryFull(syncId, List.copyOf(slots));
		}
	}

	public record InventorySlot(int syncId, Slot slot) {
		public void encode(PayloadWriter w) {
			w.writeVarInt(syncId);
			slot.encode(w);
		}

		public static InventorySlot decode(PayloadReader r) {
			return new InventorySlot(r.readVarInt(), Slot.decode(r));
		}
	}

	// ---------------------------------------------------------------- commandes téléphone

	public record Subscriptions(boolean mapEnabled, int mapRadiusChunks, int stateRateHz, boolean eventsEnabled,
			boolean inventoryEnabled, int mapMode, boolean entitiesEnabled, int mapY) {
		public Subscriptions(boolean mapEnabled, int mapRadiusChunks, int stateRateHz, boolean eventsEnabled,
				boolean inventoryEnabled, int mapMode, boolean entitiesEnabled) {
			this(mapEnabled, mapRadiusChunks, stateRateHz, eventsEnabled, inventoryEnabled, mapMode, entitiesEnabled,
					Protocol.MAP_Y_AUTO);
		}

		public Subscriptions(boolean mapEnabled, int mapRadiusChunks, int stateRateHz, boolean eventsEnabled,
				boolean inventoryEnabled) {
			this(mapEnabled, mapRadiusChunks, stateRateHz, eventsEnabled, inventoryEnabled, Protocol.MAP_KIND_SURFACE,
					false, Protocol.MAP_Y_AUTO);
		}

		public void encode(PayloadWriter w) {
			w.writeBool(mapEnabled).writeU8(mapRadiusChunks).writeU16(stateRateHz).writeBool(eventsEnabled)
					.writeBool(inventoryEnabled).writeU8(mapMode).writeBool(entitiesEnabled);
			w.writeI32(mapY); // champ ajouté en fin de payload (v1) : tranche Y demandée (grottes)
		}

		public static Subscriptions decode(PayloadReader r) {
			boolean mapEnabled = r.readBool();
			int radius = r.readU8();
			int rate = r.readU16();
			boolean events = r.readBool();
			boolean inventory = r.readBool();
			int mapMode = r.remaining() >= 1 ? r.readU8() : Protocol.MAP_KIND_SURFACE;
			boolean entities = r.remaining() >= 1 ? r.readBool() : false;
			int mapY = r.remaining() >= 4 ? r.readI32() : Protocol.MAP_Y_AUTO;
			Subscriptions s = new Subscriptions(mapEnabled, radius, rate, events, inventory, mapMode, entities, mapY);
			if (s.stateRateHz() < 1 || s.stateRateHz() > 10) {
				throw new ProtocolException("stateRateHz hors bornes: " + s.stateRateHz());
			}
			if (s.mapRadiusChunks() > 32) {
				throw new ProtocolException("mapRadiusChunks hors bornes: " + s.mapRadiusChunks());
			}
			if (s.mapMode() != Protocol.MAP_KIND_SURFACE && s.mapMode() != Protocol.MAP_KIND_CAVE
					&& s.mapMode() != Protocol.MAP_KIND_AUTO) {
				throw new ProtocolException("mapMode inconnu: " + s.mapMode());
			}
			if (s.mapMode() != Protocol.MAP_KIND_CAVE && s.mapY() != Protocol.MAP_Y_AUTO && s.mapY() != 0) {
				throw new ProtocolException("mapY inattendu: " + s.mapY());
			}
			return s;
		}

		public static Subscriptions defaults() {
			return new Subscriptions(false, 0, 10, false, true, Protocol.MAP_KIND_SURFACE, false,
					Protocol.MAP_Y_AUTO);
		}
	}

	/** Demande de tuile de carte seed (t�l�phone -> PC) : origines en quarts, taille en quarts. */
	public record SeedMapRequest(int requestId, String dimension, int quartX, int quartZ, int quartY, int size,
			int extFlags, int spanQuarts) {
		/** Constructeur v1 (span = size, pas de LOD). */
		public SeedMapRequest(int requestId, String dimension, int quartX, int quartZ, int quartY, int size) {
			this(requestId, dimension, quartX, quartZ, quartY, size, 0, size);
		}

		public void encode(PayloadWriter w) {
			w.writeI32(requestId).writeString(dimension).writeI32(quartX).writeI32(quartZ).writeI32(quartY)
					.writeU16(size);
			// Champs ajoutes en fin de payload (v2) : ignores par un ancien mod.
			w.writeU8(extFlags).writeU16(spanQuarts);
		}

		public static SeedMapRequest decode(PayloadReader r) {
			int requestId = r.readI32();
			String dimension = r.readString();
			int qx = r.readI32(), qz = r.readI32(), qy = r.readI32();
			int size = r.readU16();
			if (size < 1 || size > Protocol.SEED_MAP_MAX_SIZE) {
				throw new ProtocolException("Taille de tuile seed invalide: " + size);
			}
			if (dimension.isEmpty() || dimension.length() > 128) {
				throw new ProtocolException("Dimension seed invalide");
			}
			checkBound(qx, MAX_QUART_COORD, "quartX");
			checkBound(qz, MAX_QUART_COORD, "quartZ");
			checkBound(qy, 2_000_000, "quartY");
			int extFlags = 0;
			int span = size;
			if (r.remaining() >= 3) {
				extFlags = r.readU8();
				span = r.readU16();
			}
			if (span < size || span > Protocol.SEED_MAP_MAX_SPAN_QUARTS || span % size != 0) {
				throw new ProtocolException("Etendue de tuile seed invalide: " + span + " (size " + size + ")");
			}
			return new SeedMapRequest(requestId, dimension, qx, qz, qy, size, extFlags, span);
		}
	}

	/**
	 * Tuile de biomes de la carte seed (PC -> t�l�phone) : palette de biomes color�s et indices
	 * (1 octet par quart, ordre z*size+x). Si flags bit0 (SEED_MAP_UNAVAILABLE) : palette et indices vides.
	 */
	public record SeedMapTile(int requestId, String dimension, int quartX, int quartZ, int quartY, int size,
			int flags, List<BiomeEntry> palette, byte[] indices, int extFlags, int spanQuarts) {
		/** Constructeur v1 (span = size). */
		public SeedMapTile(int requestId, String dimension, int quartX, int quartZ, int quartY, int size,
				int flags, List<BiomeEntry> palette, byte[] indices) {
			this(requestId, dimension, quartX, quartZ, quartY, size, flags, palette, indices, 0, size);
		}

		public void encode(PayloadWriter w) {
			w.writeI32(requestId).writeString(dimension).writeI32(quartX).writeI32(quartZ).writeI32(quartY)
					.writeU16(size).writeU8(flags);
			w.writeVarInt(palette.size());
			for (BiomeEntry b : palette) {
				b.encode(w);
			}
			w.writeRaw(indices);
			// Champs ajoutes en fin de payload (v2) : ignores par un ancien client.
			w.writeU8(extFlags).writeU16(spanQuarts);
		}

		public static SeedMapTile decode(PayloadReader r) {
			int requestId = r.readI32();
			String dimension = r.readString();
			int qx = r.readI32(), qz = r.readI32(), qy = r.readI32();
			int size = r.readU16();
			if (size < 1 || size > Protocol.SEED_MAP_MAX_SIZE) {
				throw new ProtocolException("Taille de tuile seed invalide: " + size);
			}
			int flags = r.readU8();
			int paletteLen = r.readVarInt();
			if (paletteLen < 0 || paletteLen > Protocol.SEED_MAP_MAX_PALETTE) {
				throw new ProtocolException("Palette de tuile seed invalide: " + paletteLen);
			}
			List<BiomeEntry> palette = new ArrayList<>(paletteLen);
			for (int i = 0; i < paletteLen; i++) {
				palette.add(BiomeEntry.decode(r));
			}
			int indexCount = (flags & Protocol.SEED_MAP_UNAVAILABLE) != 0 ? 0 : size * size;
			byte[] indices = indexCount == 0 ? new byte[0] : r.readRaw(indexCount);
			int extFlags = 0;
			int span = size;
			if (r.remaining() >= 3) {
				extFlags = r.readU8();
				span = r.readU16();
			}
			if (span < size || span > Protocol.SEED_MAP_MAX_SPAN_QUARTS || span % size != 0) {
				span = size;
			}
			return new SeedMapTile(requestId, dimension, qx, qz, qy, size, flags, List.copyOf(palette), indices,
					extFlags, span);
		}

		@Override
		public boolean equals(Object o) {
			if (this == o) {
				return true;
			}
			if (!(o instanceof SeedMapTile that)) {
				return false;
			}
			return requestId == that.requestId && size == that.size && flags == that.flags
					&& extFlags == that.extFlags && spanQuarts == that.spanQuarts
					&& quartX == that.quartX && quartZ == that.quartZ && quartY == that.quartY
					&& java.util.Objects.equals(dimension, that.dimension)
					&& java.util.Objects.equals(palette, that.palette)
					&& java.util.Arrays.equals(indices, that.indices);
		}

		@Override
		public int hashCode() {
			int h = java.util.Objects.hash(requestId, dimension, quartX, quartZ, quartY, size, flags, palette,
					extFlags, spanQuarts);
			return 31 * h + java.util.Arrays.hashCode(indices);
		}
	}

	/** Demande des structures deterministes d'une cellule (cellX/cellZ en cellules de 512 blocs). */
	public record SeedStructuresRequest(int requestId, String dimension, int cellX, int cellZ) {
		public void encode(PayloadWriter w) {
			w.writeI32(requestId).writeString(dimension).writeI32(cellX).writeI32(cellZ);
		}

		public static SeedStructuresRequest decode(PayloadReader r) {
			int requestId = r.readI32();
			String dimension = r.readString();
			int cellX = r.readI32(), cellZ = r.readI32();
			if (dimension.isEmpty() || dimension.length() > 128) {
				throw new ProtocolException("Dimension seed invalide");
			}
			checkBound(cellX, MAX_CELL_COORD, "cellX");
			checkBound(cellZ, MAX_CELL_COORD, "cellZ");
			return new SeedStructuresRequest(requestId, dimension, cellX, cellZ);
		}
	}

	public record StructureEntry(String id, int chunkX, int chunkZ, int locateX, int locateZ, int minX, int minY,
			int minZ, int maxX, int maxY, int maxZ) {
		public void encode(PayloadWriter w) {
			w.writeString(id).writeI32(chunkX).writeI32(chunkZ).writeI32(locateX).writeI32(locateZ)
					.writeI32(minX).writeI32(minY).writeI32(minZ).writeI32(maxX).writeI32(maxY).writeI32(maxZ);
		}

		public static StructureEntry decode(PayloadReader r) {
			return new StructureEntry(r.readString(), r.readI32(), r.readI32(), r.readI32(), r.readI32(),
					r.readI32(), r.readI32(), r.readI32(), r.readI32(), r.readI32(), r.readI32());
		}
	}

	public record SeedStructures(int requestId, String dimension, int cellX, int cellZ, int flags,
			List<StructureEntry> structures) {
		public void encode(PayloadWriter w) {
			w.writeI32(requestId).writeString(dimension).writeI32(cellX).writeI32(cellZ).writeU8(flags);
			w.writeVarInt(structures.size());
			for (StructureEntry e : structures) {
				e.encode(w);
			}
		}

		public static SeedStructures decode(PayloadReader r) {
			int requestId = r.readI32();
			String dimension = r.readString();
			int cellX = r.readI32(), cellZ = r.readI32();
			if (dimension.isEmpty() || dimension.length() > 128) {
				throw new ProtocolException("Dimension seed invalide");
			}
			int flags = r.readU8();
			int count = r.readVarInt();
			if (count < 0 || count > 8192) {
				throw new ProtocolException("Nombre de structures invalide: " + count);
			}
			List<StructureEntry> out = new ArrayList<>(count);
			for (int i = 0; i < count; i++) {
				out.add(StructureEntry.decode(r));
			}
			return new SeedStructures(requestId, dimension, cellX, cellZ, flags, List.copyOf(out));
		}
	}

	/** Demande du terrain de surface (1 bloc par colonne) d'un chunk de la carte seed. */
	public record SeedTerrainRequest(int requestId, String dimension, int chunkX, int chunkZ) {
		public void encode(PayloadWriter w) {
			w.writeI32(requestId).writeString(dimension).writeI32(chunkX).writeI32(chunkZ);
		}

		public static SeedTerrainRequest decode(PayloadReader r) {
			int requestId = r.readI32();
			String dimension = r.readString();
			int cx = r.readI32(), cz = r.readI32();
			if (dimension.isEmpty() || dimension.length() > 128) {
				throw new ProtocolException("Dimension seed invalide");
			}
			checkBound(cx, MAX_CHUNK_COORD, "chunkX");
			checkBound(cz, MAX_CHUNK_COORD, "chunkZ");
			return new SeedTerrainRequest(requestId, dimension, cx, cz);
		}
	}

	/**
	 * Terrain de surface d'un chunk de la carte seed : palette de blocs (couleurs de repli + kindFlags),
	 * biomes (couleur de teinte herbe/feuillage) et colonnes au meme format que MAP_CHUNK
	 * (i16 topY, u16 paletteIndex, u8 biomeIndex, u8 colFlags). flags bit0 = indisponible.
	 */
	public record SeedTerrainChunk(int requestId, String dimension, int chunkX, int chunkZ, int flags,
			List<PaletteEntry> palette, List<BiomeEntry> biomes, byte[] columns) {
		@Override
		public boolean equals(Object o) {
			return o instanceof SeedTerrainChunk t && requestId == t.requestId && chunkX == t.chunkX
					&& chunkZ == t.chunkZ && flags == t.flags
					&& java.util.Objects.equals(dimension, t.dimension)
					&& java.util.Objects.equals(palette, t.palette) && java.util.Objects.equals(biomes, t.biomes)
					&& java.util.Arrays.equals(columns, t.columns);
		}

		@Override
		public int hashCode() {
			int h = java.util.Objects.hash(requestId, dimension, chunkX, chunkZ, flags, palette, biomes);
			return 31 * h + java.util.Arrays.hashCode(columns);
		}

		public void encode(PayloadWriter w) {
			w.writeI32(requestId).writeString(dimension).writeI32(chunkX).writeI32(chunkZ).writeU8(flags);
			w.writeVarInt(palette.size());
			for (PaletteEntry p : palette) {
				p.encode(w);
			}
			w.writeVarInt(biomes.size());
			for (BiomeEntry b : biomes) {
				b.encode(w);
			}
			w.writeRaw(columns);
		}

		public static SeedTerrainChunk decode(PayloadReader r) {
			int requestId = r.readI32();
			String dimension = r.readString();
			int cx = r.readI32(), cz = r.readI32();
			if (dimension.isEmpty() || dimension.length() > 128) {
				throw new ProtocolException("Dimension seed invalide");
			}
			int flags = r.readU8();
			int paletteLen = r.readVarInt();
			if (paletteLen < 0 || paletteLen > Protocol.SEED_TERRAIN_MAX_PALETTE) {
				throw new ProtocolException("Palette de terrain invalide: " + paletteLen);
			}
			List<PaletteEntry> palette = new ArrayList<>(paletteLen);
			for (int i = 0; i < paletteLen; i++) {
				palette.add(PaletteEntry.decode(r));
			}
			int biomesLen = r.readVarInt();
			if (biomesLen < 0 || biomesLen > Protocol.MAP_MAX_BIOMES) {
				throw new ProtocolException("Biomes de terrain invalides: " + biomesLen);
			}
			List<BiomeEntry> biomes = new ArrayList<>(biomesLen);
			for (int i = 0; i < biomesLen; i++) {
				biomes.add(BiomeEntry.decode(r));
			}
			int colsLen = (flags & Protocol.SEED_TERRAIN_UNAVAILABLE) != 0 ? 0
					: Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES;
			byte[] columns = colsLen == 0 ? new byte[0] : r.readRaw(colsLen);
			return new SeedTerrainChunk(requestId, dimension, cx, cz, flags, List.copyOf(palette),
					List.copyOf(biomes), columns);
		}
	}

	/** Demande d'une tuile de relief : spanBlocks x spanBlocks blocs echantillonnes en size x size points. */
	public record SeedReliefRequest(int requestId, String dimension, int blockX, int blockZ, int spanBlocks, int size) {
		public void encode(PayloadWriter w) {
			w.writeI32(requestId).writeString(dimension).writeI32(blockX).writeI32(blockZ).writeU16(spanBlocks)
					.writeU16(size);
		}

		public static SeedReliefRequest decode(PayloadReader r) {
			int requestId = r.readI32();
			String dimension = r.readString();
			int bx = r.readI32(), bz = r.readI32();
			int span = r.readU16();
			int size = r.readU16();
			if (dimension.isEmpty() || dimension.length() > 128) {
				throw new ProtocolException("Dimension relief invalide");
			}
			if (size < 1 || size > Protocol.SEED_RELIEF_MAX_SIZE) {
				throw new ProtocolException("Taille de relief invalide: " + size);
			}
			if (span < size || span > Protocol.SEED_RELIEF_MAX_SPAN_BLOCKS || span % size != 0) {
				throw new ProtocolException("Etendue de relief invalide: " + span + " (size " + size + ")");
			}
			checkBound(bx, MAX_BLOCK_COORD, "blockX");
			checkBound(bz, MAX_BLOCK_COORD, "blockZ");
			return new SeedReliefRequest(requestId, dimension, bx, bz, span, size);
		}
	}

	/**
	 * Relief d'une tuile de la carte seed : hauteurs absolues (Y) en i16 row-major (z*size+x).
	 * flags bit0 (SEED_RELIEF_UNAVAILABLE) : aucune hauteur.
	 */
	public record SeedRelief(int requestId, String dimension, int blockX, int blockZ, int spanBlocks, int size,
			int flags, int minY, int maxY, short[] heights) {
		public void encode(PayloadWriter w) {
			w.writeI32(requestId).writeString(dimension).writeI32(blockX).writeI32(blockZ).writeU16(spanBlocks)
					.writeU16(size).writeU8(flags).writeI16(minY).writeI16(maxY);
			if ((flags & Protocol.SEED_RELIEF_UNAVAILABLE) == 0) {
				for (short h : heights) {
					w.writeI16(h);
				}
			}
		}

		public static SeedRelief decode(PayloadReader r) {
			int requestId = r.readI32();
			String dimension = r.readString();
			int bx = r.readI32(), bz = r.readI32();
			int span = r.readU16();
			int size = r.readU16();
			if (dimension.isEmpty() || dimension.length() > 128) {
				throw new ProtocolException("Dimension relief invalide");
			}
			if (size < 1 || size > Protocol.SEED_RELIEF_MAX_SIZE) {
				throw new ProtocolException("Taille de relief invalide: " + size);
			}
			if (span < size || span > Protocol.SEED_RELIEF_MAX_SPAN_BLOCKS || span % size != 0) {
				throw new ProtocolException("Etendue de relief invalide: " + span + " (size " + size + ")");
			}
			int flags = r.readU8();
			int minY = r.readI16();
			int maxY = r.readI16();
			int n = (flags & Protocol.SEED_RELIEF_UNAVAILABLE) != 0 ? 0 : size * size;
			short[] heights = new short[n];
			for (int i = 0; i < n; i++) {
				heights[i] = (short) r.readI16();
			}
			return new SeedRelief(requestId, dimension, bx, bz, span, size, flags, minY, maxY, heights);
		}

		@Override
		public boolean equals(Object o) {
			if (this == o) {
				return true;
			}
			if (!(o instanceof SeedRelief that)) {
				return false;
			}
			return requestId == that.requestId && blockX == that.blockX && blockZ == that.blockZ
					&& spanBlocks == that.spanBlocks && size == that.size && flags == that.flags
					&& minY == that.minY && maxY == that.maxY
					&& java.util.Objects.equals(dimension, that.dimension)
					&& java.util.Arrays.equals(heights, that.heights);
		}

		@Override
		public int hashCode() {
			int h = java.util.Objects.hash(requestId, dimension, blockX, blockZ, spanBlocks, size, flags, minY, maxY);
			return 31 * h + java.util.Arrays.hashCode(heights);
		}
	}

	/** Demande de recherche avancee dans la carte seed (voir SEED_SEARCH_*). */
	public record SeedSearchRequest(int requestId, int kind, String dimension, int originX, int originZ,
			int maxRadius, String primary, String secondary, int maxDistance, int minRadius) {
		public void encode(PayloadWriter w) {
			w.writeI32(requestId).writeU8(kind).writeString(dimension).writeI32(originX).writeI32(originZ)
					.writeI32(maxRadius).writeString(primary).writeString(secondary).writeI32(maxDistance)
					.writeI32(minRadius);
		}

		public static SeedSearchRequest decode(PayloadReader r) {
			int requestId = r.readI32();
			int kind = r.readU8();
			String dimension = r.readString();
			int originX = r.readI32(), originZ = r.readI32();
			int maxRadius = r.readI32();
			String primary = r.readString();
			String secondary = r.readString();
			int maxDistance = r.readI32();
			int minRadius = r.readI32();
			if (dimension.isEmpty() || dimension.length() > 128) {
				throw new ProtocolException("Dimension recherche invalide");
			}
			if (kind < Protocol.SEED_SEARCH_NEAREST_STRUCTURE || kind > Protocol.SEED_SEARCH_TERRAIN) {
				throw new ProtocolException("Type de recherche invalide: " + kind);
			}
			if (maxRadius < 1 || maxRadius > Protocol.SEED_SEARCH_MAX_RADIUS) {
				throw new ProtocolException("Rayon de recherche invalide: " + maxRadius);
			}
			if (primary.length() > 128 || secondary.length() > 128) {
				throw new ProtocolException("Filtre de recherche trop long");
			}
			if (maxDistance < 0 || maxDistance > Protocol.SEED_SEARCH_MAX_RADIUS) {
				throw new ProtocolException("Distance de recherche invalide: " + maxDistance);
			}
			if (minRadius < 0 || minRadius > 1024) {
				throw new ProtocolException("Rayon de plat invalide: " + minRadius);
			}
			checkBound(originX, MAX_BLOCK_COORD, "originX");
			checkBound(originZ, MAX_BLOCK_COORD, "originZ");
			return new SeedSearchRequest(requestId, kind, dimension, originX, originZ, maxRadius, primary,
					secondary, maxDistance, minRadius);
		}
	}

	public record SearchResult(int x, int z, int x2, int z2, int distance, String id, String id2, int extra) {
		public void encode(PayloadWriter w) {
			w.writeI32(x).writeI32(z).writeI32(x2).writeI32(z2).writeI32(distance).writeString(id)
					.writeString(id2).writeI32(extra);
		}

		public static SearchResult decode(PayloadReader r) {
			return new SearchResult(r.readI32(), r.readI32(), r.readI32(), r.readI32(), r.readI32(),
					r.readString(), r.readString(), r.readI32());
		}
	}

	/** Resultat de recherche avancee : flags bit0 = indisponible, message lisible, resultats tries. */
	public record SeedSearch(int requestId, int kind, int flags, String message, List<SearchResult> results) {
		public void encode(PayloadWriter w) {
			w.writeI32(requestId).writeU8(kind).writeU8(flags).writeString(message);
			w.writeVarInt(results.size());
			for (SearchResult e : results) {
				e.encode(w);
			}
		}

		public static SeedSearch decode(PayloadReader r) {
			int requestId = r.readI32();
			int kind = r.readU8();
			int flags = r.readU8();
			String message = r.readString();
			if (message.length() > 512) {
				throw new ProtocolException("Message de recherche trop long");
			}
			int count = r.readVarInt();
			if (count < 0 || count > Protocol.SEED_SEARCH_MAX_RESULTS) {
				throw new ProtocolException("Nombre de resultats invalide: " + count);
			}
			List<SearchResult> out = new ArrayList<>(count);
			for (int i = 0; i < count; i++) {
				out.add(SearchResult.decode(r));
			}
			return new SeedSearch(requestId, kind, flags, message, List.copyOf(out));
		}
	}

	public record RequestSync(int flags) {
		public void encode(PayloadWriter w) {
			w.writeU8(flags);
		}

		public static RequestSync decode(PayloadReader r) {
			return new RequestSync(r.readU8());
		}
	}

	public record SendChat(String text) {
		public void encode(PayloadWriter w) {
			w.writeString(text);
		}

		public static SendChat decode(PayloadReader r) {
			return new SendChat(r.readString());
		}
	}
}
