package com.masira.mineside.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.masira.mineside.protocol.Messages;
import com.masira.mineside.protocol.Protocol;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.MapColor;

/**
 * Extraction des colonnes de carte (surface et coupe grotte autour du joueur) pour la carte (P2+).
 * Tourne uniquement sur le thread client, à raison d'un chunk (nouveau ou vérifié) toutes les 50 ms,
 * uniquement pour les sessions qui ont la carte active. Aucune génération ni chargement de chunk :
 * seuls les chunks déjà chargés côté client sont lus. Les constructions (blocs modifiés) sont détectées
 * par comparaison d'empreinte du payload et renvoyées sous forme de MAP_CHUNK mis à jour.
 */
final class ChunkExtractor {
	private static final long MAP_INTERVAL_NS = 50_000_000L; // 1 chunk / 50 ms
	private static final int MAX_PALETTE = Protocol.MAP_MAX_PALETTE - 2;
	private static final int MAX_BIOMES = Protocol.MAP_MAX_BIOMES - 1;
	private static final String FALLBACK_BLOCK = "__other__";

	private long lastAttemptNs;
	private long chunksSent;
	private long chunksExtracted;
	private long chunksSkipped;
	private long chunksUnloaded;
	private long chunksUpdated;
	private long totalExtractNanos;
	private long lastExtractNanos;
	private long refreshCursor;
	private String lastWorldKey = "";

	void resetStatsTotals() {
		chunksSent = 0;
		chunksExtracted = 0;
		chunksSkipped = 0;
		chunksUnloaded = 0;
		chunksUpdated = 0;
		totalExtractNanos = 0;
		lastExtractNanos = 0;
	}

	long chunksSent() {
		return chunksSent;
	}

	long chunksExtracted() {
		return chunksExtracted;
	}

	long chunksSkipped() {
		return chunksSkipped;
	}

	long chunksUpdated() {
		return chunksUpdated;
	}

	long chunksUnloaded() {
		return chunksUnloaded;
	}

	double avgExtractMs() {
		return chunksExtracted == 0 ? 0.0 : totalExtractNanos / (double) chunksExtracted / 1_000_000.0;
	}

	double lastExtractMs() {
		return lastExtractNanos / 1_000_000.0;
	}

	void onSessionClosed(LocalServer.ClientSession session) {
		session.sentChunks.clear();
		session.chunkHashes.clear();
	}

	/** REQUEST_SYNC flag carte : force le renvoi du rayon pour cette session. */
	void onRequestMap(LocalServer.ClientSession session) {
		session.sentChunks.clear();
		session.chunkHashes.clear();
	}

	/** Clé logique d'un mode de carte : dimension + type (surface/grotte) + tranche Y pour les grottes. */
	private static String modeKey(String dimension, int kind, int yBucket) {
		return kind == Protocol.MAP_KIND_CAVE ? dimension + "|" + kind + "|" + yBucket : dimension + "|0";
	}

	private static int kindOfKey(String key) {
		int i = key.lastIndexOf('|');
		int start = key.lastIndexOf('|', i - 1);
		if (start < 0 || i < 0) {
			return Protocol.MAP_KIND_SURFACE;
		}
		try {
			return Integer.parseInt(key.substring(start + 1, i));
		} catch (NumberFormatException e) {
			return Protocol.MAP_KIND_SURFACE;
		}
	}

	private static String hashKey(String mode, long chunkKey) {
		return mode + "#" + chunkKey;
	}

	private static long fnv1a64(byte[] data) {
		long h = 0xcbf29ce484222325L;
		for (byte b : data) {
			h ^= (b & 0xFF);
			h *= 0x100000001b3L;
		}
		return h;
	}

	void tick(ClientLevel level, LocalPlayer player, List<LocalServer.ClientSession> sessions, LocalServer server,
			String worldKey, String dimension) {
		if (sessions.isEmpty()) {
			return;
		}
		if (!worldKey.equals(lastWorldKey)) {
			lastWorldKey = worldKey;
			for (LocalServer.ClientSession session : sessions) {
				clearSession(session, server);
			}
		}

		int playerCx = Math.floorDiv((int) Math.floor(player.getX()), 16);
		int playerCz = Math.floorDiv((int) Math.floor(player.getZ()), 16);
		int playerY = (int) Math.floor(player.getY());
		int yBucket = Math.floorDiv(playerY, 16);
		long now = System.nanoTime();
		boolean intervalElapsed = now - lastAttemptNs >= MAP_INTERVAL_NS;

		// Sessions abonnées à la carte : assainit les modes obsolètes, calcule le rayon max.
		int maxRadius = 0;
		boolean anyMap = false;
		boolean anyEntities = false;
		Map<LocalServer.ClientSession, String> activeModes = new LinkedHashMap<>();
		for (LocalServer.ClientSession session : sessions) {
			Messages.Subscriptions sub = session.subscriptions;
			if (sub.entitiesEnabled()) {
				anyEntities = true;
			}
			if (sub.mapEnabled() && sub.mapRadiusChunks() > 0) {
				anyMap = true;
				maxRadius = Math.max(maxRadius, Math.min(sub.mapRadiusChunks(), 32));
				activeModes.put(session, modeKey(dimension, sub.mapMode(), yBucket));
			}
			// Nettoie les modes inactifs (changement surface/grotte, tranche Y, carte désactivée).
			if (intervalElapsed) {
				cleanupModes(session, server, activeModes.get(session));
			}
		}
		if (!anyMap || maxRadius <= 0) {
			return;
		}
		if (!intervalElapsed) {
			return;
		}
		lastAttemptNs = now;

		// 1) Décharger les chunks sortis du rayon (le téléphone conserve la base, retire du rendu live).
		unloadOutOfRange(sessions, server, dimension, activeModes, playerCx, playerCz);

		// 2) Chercher le chunk non encore envoyé le plus proche du joueur (tous modes confondus).
		int bestCx = 0;
		int bestCz = 0;
		int bestKind = Protocol.MAP_KIND_SURFACE;
		int bestDist2 = Integer.MAX_VALUE;
		ChunkAccess bestChunk = null;
		for (int dz = -maxRadius; dz <= maxRadius; dz++) {
			for (int dx = -maxRadius; dx <= maxRadius; dx++) {
				int dist2 = dx * dx + dz * dz;
				if (dist2 > maxRadius * maxRadius || dist2 >= bestDist2) {
					continue;
				}
				int cx = playerCx + dx;
				int cz = playerCz + dz;
				long key = chunkKey(cx, cz);
				int neededKind = -1;
				for (int kind = Protocol.MAP_KIND_SURFACE; kind <= Protocol.MAP_KIND_CAVE; kind++) {
					boolean needed = false;
					for (LocalServer.ClientSession session : sessions) {
						Messages.Subscriptions sub = session.subscriptions;
						if (!sub.mapEnabled() || sub.mapRadiusChunks() <= 0 || sub.mapMode() != kind) {
							continue;
						}
						int r = Math.min(sub.mapRadiusChunks(), 32);
						if (dx * dx + dz * dz > r * r) {
							continue;
						}
						String desired = activeModes.get(session);
						if (desired != null && !sentSet(session, desired).contains(key)) {
							needed = true;
							break;
						}
					}
					if (needed) {
						neededKind = kind;
						break;
					}
				}
				if (neededKind < 0) {
					continue;
				}
				ChunkAccess chunk = level.getChunk(cx, cz, ChunkStatus.FULL, false);
				if (chunk == null) {
					continue;
				}
				bestDist2 = dist2;
				bestCx = cx;
				bestCz = cz;
				bestKind = neededKind;
			}
		}

		if (bestChunk != null) {
			long t0 = System.nanoTime();
			byte[] payload;
			try {
				Messages.MapChunk mapChunk = extract(level, bestChunk, bestCx, bestCz, dimension, bestKind, playerY);
				payload = LocalServer.encode(mapChunk);
			} catch (Throwable t) {
				MineSideClient.LOGGER.warn("Extraction carte impossible pour ({},{}) : {}", bestCx, bestCz, t.toString());
				return;
			}
			lastExtractNanos = System.nanoTime() - t0;
			totalExtractNanos += lastExtractNanos;
			chunksExtracted++;
			long key = chunkKey(bestCx, bestCz);
			long hash = fnv1a64(payload);
			for (LocalServer.ClientSession session : sessions) {
				Messages.Subscriptions sub = session.subscriptions;
				if (!sub.mapEnabled() || sub.mapRadiusChunks() <= 0 || sub.mapMode() != bestKind) {
					continue;
				}
				int r = Math.min(sub.mapRadiusChunks(), 32);
				int dx = bestCx - playerCx;
				int dz = bestCz - playerCz;
				if (dx * dx + dz * dz > r * r) {
					continue;
				}
				String desired = activeModes.get(session);
				if (desired == null) {
					continue;
				}
				Set<Long> sent = sentSet(session, desired);
				if (sent.contains(key)) {
					continue;
				}
				if (server.sendMap(session, Protocol.MAP_CHUNK, payload)) {
					sent.add(key);
					session.chunkHashes.put(hashKey(desired, key), hash);
					chunksSent++;
				} else {
					chunksSkipped++;
				}
			}
			return;
		}

		// 3) Aucun nouveau chunk : vérifier un chunk déjà envoyé (round-robin) pour détecter les constructions.
		List<int[]> offsets = new ArrayList<>();
		for (int dz = -maxRadius; dz <= maxRadius; dz++) {
			for (int dx = -maxRadius; dx <= maxRadius; dx++) {
				if (dx * dx + dz * dz <= maxRadius * maxRadius) {
					offsets.add(new int[] {dx, dz});
				}
			}
		}
		offsets.sort((a, b) -> Integer.compare(a[0] * a[0] + a[1] * a[1], b[0] * b[0] + b[1] * b[1]));
		int total = offsets.size();
		for (int attempt = 0; attempt < total; attempt++) {
			int[] off = offsets.get((int) ((refreshCursor++ % total + total) % total));
			int cx = playerCx + off[0];
			int cz = playerCz + off[1];
			long key = chunkKey(cx, cz);
			// Ce chunk est-il suivi par au moins une session dans le mode courant ?
			List<LocalServer.ClientSession> watchers = new ArrayList<>();
			int kind = Protocol.MAP_KIND_SURFACE;
			for (LocalServer.ClientSession session : sessions) {
				Messages.Subscriptions sub = session.subscriptions;
				if (!sub.mapEnabled() || sub.mapRadiusChunks() <= 0) {
					continue;
				}
				int r = Math.min(sub.mapRadiusChunks(), 32);
				if (off[0] * off[0] + off[1] * off[1] > r * r) {
					continue;
				}
				String desired = activeModes.get(session);
				if (desired == null || !sentSet(session, desired).contains(key)) {
					continue;
				}
				kind = sub.mapMode();
				watchers.add(session);
			}
			if (watchers.isEmpty()) {
				continue;
			}
			ChunkAccess chunk = level.getChunk(cx, cz, ChunkStatus.FULL, false);
			if (chunk == null) {
				continue;
			}
			long t0 = System.nanoTime();
			byte[] payload;
			try {
				payload = LocalServer.encode(extract(level, chunk, cx, cz, dimension, kind, playerY));
			} catch (Throwable t) {
				MineSideClient.LOGGER.warn("Vérification carte impossible pour ({},{}) : {}", cx, cz, t.toString());
				return;
			}
			lastExtractNanos = System.nanoTime() - t0;
			totalExtractNanos += lastExtractNanos;
			chunksExtracted++;
			long hash = fnv1a64(payload);
			for (LocalServer.ClientSession session : watchers) {
				String desired = activeModes.get(session);
				if (desired == null) {
					continue;
				}
				String hk = hashKey(desired, key);
				Long previous = session.chunkHashes.get(hk);
				if (previous != null && previous == hash) {
					continue;
				}
				if (server.sendMap(session, Protocol.MAP_CHUNK, payload)) {
					session.chunkHashes.put(hk, hash);
					chunksUpdated++;
				}
			}
			return;
		}
	}

	/** Retire les modes obsolètes d'une session et envoie les CHUNK_UNLOAD correspondants. */
	private void cleanupModes(LocalServer.ClientSession session, LocalServer server, String desired) {
		if (session.sentChunks.isEmpty()) {
			return;
		}
		List<String> stale = new ArrayList<>();
		for (String key : session.sentChunks.keySet()) {
			if (desired == null || !key.equals(desired)) {
				stale.add(key);
			}
		}
		for (String modeKey : stale) {
			Set<Long> set = session.sentChunks.remove(modeKey);
			if (set == null) {
				continue;
			}
			int kind = kindOfKey(modeKey);
			String dimension = modeKey.contains("|") ? modeKey.substring(0, modeKey.indexOf('|')) : "";
			for (Long key : set) {
				int cx = (int) (key >> 32);
				int cz = (int) (long) key;
				byte[] payload = LocalServer.encode(new Messages.ChunkUnload(dimension, cx, cz, kind));
				server.sendMap(session, Protocol.CHUNK_UNLOAD, payload);
			}
		}
		// Nettoie les empreintes des modes obsolètes.
		String prefix = desired == null ? null : desired + "#";
		List<String> staleHashes = new ArrayList<>();
		for (String hk : session.chunkHashes.keySet()) {
			if (prefix == null || !hk.startsWith(prefix)) {
				staleHashes.add(hk);
			}
		}
		for (String hk : staleHashes) {
			session.chunkHashes.remove(hk);
		}
	}

	private void clearSession(LocalServer.ClientSession session, LocalServer server) {
		for (String modeKey : new ArrayList<>(session.sentChunks.keySet())) {
			Set<Long> set = session.sentChunks.remove(modeKey);
			if (set == null) {
				continue;
			}
			int kind = kindOfKey(modeKey);
			String dimension = modeKey.contains("|") ? modeKey.substring(0, modeKey.indexOf('|')) : "";
			for (Long key : set) {
				int cx = (int) (key >> 32);
				int cz = (int) (long) key;
				server.sendMap(session, Protocol.CHUNK_UNLOAD,
						LocalServer.encode(new Messages.ChunkUnload(dimension, cx, cz, kind)));
			}
		}
		session.chunkHashes.clear();
	}

	private void unloadOutOfRange(List<LocalServer.ClientSession> sessions, LocalServer server, String dimension,
			Map<LocalServer.ClientSession, String> activeModes, int playerCx, int playerCz) {
		for (LocalServer.ClientSession session : sessions) {
			Messages.Subscriptions sub = session.subscriptions;
			String desired = activeModes.get(session);
			if (desired == null) {
				continue;
			}
			Set<Long> sent = sentSet(session, desired);
			if (sent.isEmpty()) {
				continue;
			}
			int radius = sub.mapEnabled() ? Math.min(sub.mapRadiusChunks(), 32) : -1;
			int kind = sub.mapMode();
			List<Long> toRemove = null;
			for (Long key : sent) {
				int cx = (int) (key >> 32);
				int cz = (int) (long) key;
				int dx = cx - playerCx;
				int dz = cz - playerCz;
				if (radius <= 0 || dx * dx + dz * dz > radius * radius) {
					if (toRemove == null) {
						toRemove = new ArrayList<>();
					}
					toRemove.add(key);
				}
			}
			if (toRemove == null) {
				continue;
			}
			for (Long key : toRemove) {
				int cx = (int) (key >> 32);
				int cz = (int) (long) key;
				sent.remove(key);
				session.chunkHashes.remove(hashKey(desired, key));
				byte[] payload = LocalServer.encode(new Messages.ChunkUnload(dimension, cx, cz, kind));
				if (server.sendMap(session, Protocol.CHUNK_UNLOAD, payload)) {
					chunksUnloaded++;
				}
			}
		}
	}

	private static Set<Long> sentSet(LocalServer.ClientSession session, String modeKey) {
		return session.sentChunks.computeIfAbsent(modeKey, d -> java.util.concurrent.ConcurrentHashMap.newKeySet());
	}

	private static long chunkKey(int cx, int cz) {
		return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
	}

	// ------------------------------------------------------------ extraction

	private static Messages.MapChunk extract(ClientLevel level, ChunkAccess chunk, int cx, int cz, String dimension,
			int kind, int playerY) {
		LevelChunkSection[] sections = chunk.getSections();
		int minY = chunk.getMinY();
		Map<String, Integer> paletteIndex = new LinkedHashMap<>();
		List<Messages.PaletteEntry> palette = new ArrayList<>();
		Map<String, Integer> biomeIndex = new LinkedHashMap<>();
		List<Messages.BiomeEntry> biomes = new ArrayList<>();
		byte[] columns = new byte[Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES];
		int baseX = cx << 4;
		int baseZ = cz << 4;
		int out = 0;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		boolean cave = kind == Protocol.MAP_KIND_CAVE;
		int levelY = playerY;

		for (int lz = 0; lz < 16; lz++) {
			for (int lx = 0; lx < 16; lx++) {
				int topY = Integer.MIN_VALUE;
				BlockState topState = null;
				int colFlags = 0;
				if (!cave) {
					search:
					for (int si = sections.length - 1; si >= 0; si--) {
						LevelChunkSection section = sections[si];
						if (section == null || section.hasOnlyAir()) {
							continue;
						}
						for (int ly = 15; ly >= 0; ly--) {
							BlockState state = section.getBlockState(lx, ly, lz);
							if (!state.isAir()) {
								topY = minY + (si << 4) + ly;
								topState = state;
								break search;
							}
						}
					}
				} else {
					// Coupe grotte : bloc au niveau Y du joueur, sinon premier bloc plein en dessous
					// (colonne marquée MAP_COL_CAVE = cavité ouverte au-dessus du sol trouvé).
					int si = Math.floorDiv(levelY - minY, 16);
					if (si >= 0 && si < sections.length) {
						LevelChunkSection sec = sections[si];
						if (sec != null && !sec.hasOnlyAir()) {
							int ly = levelY - minY - (si << 4);
							BlockState st = sec.getBlockState(lx, ly, lz);
							if (!st.isAir()) {
								topState = st;
								topY = levelY;
							}
						}
					}
					if (topState == null) {
						int topSection = Math.min(sections.length - 1, Math.floorDiv(levelY - 1 - minY, 16));
						for (int s = topSection; s >= 0 && topState == null; s--) {
							LevelChunkSection sec = sections[s];
							if (sec == null || sec.hasOnlyAir()) {
								continue;
							}
							int lyStart = s == topSection ? (levelY - 1 - minY - (s << 4)) : 15;
							if (lyStart > 15) {
								lyStart = 15;
							}
							for (int ly = lyStart; ly >= 0; ly--) {
								BlockState st = sec.getBlockState(lx, ly, lz);
								if (!st.isAir()) {
									topY = minY + (s << 4) + ly;
									topState = st;
									break;
								}
							}
						}
						if (topState != null) {
							colFlags |= Protocol.MAP_COL_CAVE;
						}
					}
				}

				int paletteIdx;
				int biomeIdx;
				if (topState == null) {
					colFlags |= Protocol.MAP_COL_EMPTY;
					topY = minY;
					paletteIdx = paletteIndexFor("minecraft:air", 0x202020, 0, palette, paletteIndex);
					biomeIdx = 0;
				} else {
					int worldX = baseX + lx;
					int worldZ = baseZ + lz;
					pos.set(worldX, topY, worldZ);
					Identifier blockKey = BuiltInRegistries.BLOCK.getKey(topState.getBlock());
					String blockId = blockKey != null ? blockKey.toString() : "minecraft:air";
					Integer existing = paletteIndex.get(blockId);
					if (existing != null) {
						paletteIdx = existing;
					} else {
						MapColor mapColor = topState.getMapColor(level, pos);
						int rgb = mapColor != null ? mapColor.col : 0x808080;
						int blockKind = classify(blockId, topState);
						if (palette.size() >= MAX_PALETTE) {
							paletteIdx = paletteIndexFor(FALLBACK_BLOCK, 0x808080, 0, palette, paletteIndex);
						} else {
							paletteIdx = palette.size();
							palette.add(new Messages.PaletteEntry(blockId, (rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF,
									rgb & 0xFF, blockKind));
							paletteIndex.put(blockId, paletteIdx);
						}
					}

					Holder<Biome> holder = level.getBiome(pos);
					String biomeId = holder.unwrapKey().map(k -> k.identifier().toString()).orElse("minecraft:plains");
					Integer existingBiome = biomeIndex.get(biomeId);
					if (existingBiome != null) {
						biomeIdx = existingBiome;
					} else {
						int grass = 0x8FBF6A;
						try {
							grass = holder.value().getGrassColor(worldX, worldZ) & 0xFFFFFF;
						} catch (Throwable ignored) {
							// teinte par défaut
						}
						if (biomes.size() >= MAX_BIOMES) {
							biomeIdx = Math.max(0, biomes.size() - 1);
						} else {
							biomeIdx = biomes.size();
							biomes.add(new Messages.BiomeEntry(biomeId, (grass >> 16) & 0xFF, (grass >> 8) & 0xFF,
									grass & 0xFF));
							biomeIndex.put(biomeId, biomeIdx);
						}
					}
					if (!topState.getFluidState().isEmpty()) {
						colFlags |= Protocol.MAP_COL_UNDERWATER;
					}
				}

				columns[out++] = (byte) (topY >> 8);
				columns[out++] = (byte) topY;
				columns[out++] = (byte) (paletteIdx >> 8);
				columns[out++] = (byte) paletteIdx;
				columns[out++] = (byte) biomeIdx;
				columns[out++] = (byte) colFlags;
			}
		}
		if (palette.isEmpty()) {
			paletteIndexFor("minecraft:air", 0x202020, 0, palette, paletteIndex);
		}
		return new Messages.MapChunk(dimension, cx, cz, kind, List.copyOf(palette), List.copyOf(biomes), columns);
	}

	private static int paletteIndexFor(String blockId, int rgb, int kind, List<Messages.PaletteEntry> palette,
			Map<String, Integer> paletteIndex) {
		Integer existing = paletteIndex.get(blockId);
		if (existing != null) {
			return existing;
		}
		int index = palette.size();
		palette.add(new Messages.PaletteEntry(blockId, (rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, kind));
		paletteIndex.put(blockId, index);
		return index;
	}

	private static int classify(String blockId, BlockState state) {
		int kind = 0;
		String path = blockId.startsWith("minecraft:") ? blockId.substring("minecraft:".length()) : blockId;
		if (path.endsWith("_ore") || path.equals("ancient_debris") || path.startsWith("raw_")) {
			kind |= Protocol.MAP_BLOCK_ORE;
		}
		if (!state.getFluidState().isEmpty()) {
			kind |= Protocol.MAP_BLOCK_LIQUID;
		}
		if (path.contains("leaves") || path.contains("grass") || path.contains("moss") || path.contains("vine")
				|| path.contains("bamboo") || path.contains("cactus") || path.contains("flower")
				|| path.contains("crop") || path.contains("sugar_cane") || path.contains("fern")
				|| path.contains("kelp") || path.contains("lily")) {
			kind |= Protocol.MAP_BLOCK_VEGETATION;
		}
		if (path.endsWith("_log") || path.endsWith("_wood") || path.endsWith("_stem") || path.endsWith("_hyphae")
				|| path.equals("mushroom_stem")) {
			kind |= Protocol.MAP_BLOCK_TRUNK;
		}
		if (path.contains("snow") || path.contains("ice")) {
			kind |= Protocol.MAP_BLOCK_SNOW_ICE;
		}
		return kind;
	}
}
