package com.masira.mineside.protocol;

import java.util.ArrayList;
import java.util.List;

/** Messages applicatifs MineSide v1 (encodage/décodage du payload). */
public final class Messages {
	private Messages() {
	}

	private static final int MAX_EFFECTS = 64;
	private static final int MAX_TOKEN = 64;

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
			w.writeU8(proto).writeString(modVersion).writeString(serverName).writeBool(pairingOpen).writeU8(capabilities);
		}

		public static HelloAck decode(PayloadReader r) {
			return new HelloAck(r.readU8(), r.readString(), r.readString(), r.readBool(), r.readU8());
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
			List<BiomeEntry> biomes, byte[] columns) {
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
			return new MapChunk(dimension, chunkX, chunkZ, kind, List.copyOf(palette), List.copyOf(biomes), columns);
		}
	}

	public record ChunkUnload(String dimension, int chunkX, int chunkZ) {
		public void encode(PayloadWriter w) {
			w.writeString(dimension).writeI32(chunkX).writeI32(chunkZ);
		}

		public static ChunkUnload decode(PayloadReader r) {
			return new ChunkUnload(r.readString(), r.readI32(), r.readI32());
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
			int xpLevel, float xpProgress, int air, List<Effect> effects) {
		public void encode(PayloadWriter w) {
			w.writeI32(flags).writeF64(x).writeF64(y).writeF64(z).writeF32(yaw).writeF32(pitch)
					.writeF32(health).writeF32(maxHealth).writeF32(absorption)
					.writeU8(food).writeF32(saturation).writeU8(armor)
					.writeVarInt(xpLevel).writeF32(xpProgress).writeU16(air);
			w.writeVarInt(effects.size());
			for (Effect e : effects) {
				e.encode(w);
			}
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
			if (n > MAX_EFFECTS) {
				throw new ProtocolException("Trop d'effets: " + n);
			}
			List<Effect> effects = new ArrayList<>(n);
			for (int i = 0; i < n; i++) {
				effects.add(Effect.decode(r));
			}
			return new PlayerState(flags, x, y, z, yaw, pitch, health, maxHealth, absorption, food, saturation, armor,
					xpLevel, xpProgress, air, List.copyOf(effects));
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
			boolean inventoryEnabled) {
		public void encode(PayloadWriter w) {
			w.writeBool(mapEnabled).writeU8(mapRadiusChunks).writeU16(stateRateHz).writeBool(eventsEnabled)
					.writeBool(inventoryEnabled);
		}

		public static Subscriptions decode(PayloadReader r) {
			Subscriptions s = new Subscriptions(r.readBool(), r.readU8(), r.readU16(), r.readBool(), r.readBool());
			if (s.stateRateHz() < 1 || s.stateRateHz() > 10) {
				throw new ProtocolException("stateRateHz hors bornes: " + s.stateRateHz());
			}
			if (s.mapRadiusChunks() > 32) {
				throw new ProtocolException("mapRadiusChunks hors bornes: " + s.mapRadiusChunks());
			}
			return s;
		}

		public static Subscriptions defaults() {
			return new Subscriptions(false, 0, 10, false, true);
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
}
