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
 * Extraction des colonnes de surface des chunks pour la carte (P2). Tourne uniquement sur le thread client,
 * à raison d'un chunk au maximum toutes les 100 ms, uniquement pour les sessions qui ont la carte active.
 * Aucune génération ni chargement de chunk : seuls les chunks déjà chargés côté client sont lus.
 */
final class ChunkExtractor {
	private static final long MAP_INTERVAL_NS = 100_000_000L; // 1 chunk / 100 ms
	private static final int MAX_PALETTE = Protocol.MAP_MAX_PALETTE - 2;
	private static final int MAX_BIOMES = Protocol.MAP_MAX_BIOMES - 1;
	private static final String FALLBACK_BLOCK = "__other__";

	private long lastAttemptNs;
	private long chunksSent;
	private long chunksExtracted;
	private long chunksSkipped;
	private long chunksUnloaded;
	private long totalExtractNanos;
	private long lastExtractNanos;
	private String lastWorldKey = "";

	void resetStatsTotals() {
		chunksSent = 0;
		chunksExtracted = 0;
		chunksSkipped = 0;
		chunksUnloaded = 0;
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

	double avgExtractMs() {
		return chunksExtracted == 0 ? 0.0 : totalExtractNanos / (double) chunksExtracted / 1_000_000.0;
	}

	double lastExtractMs() {
		return lastExtractNanos / 1_000_000.0;
	}

	void onSessionClosed(LocalServer.ClientSession session) {
		session.sentChunks.clear();
	}

	/** REQUEST_SYNC flag carte : force le renvoi du rayon pour cette session. */
	void onRequestMap(LocalServer.ClientSession session) {
		session.sentChunks.clear();
	}

	void tick(ClientLevel level, LocalPlayer player, List<LocalServer.ClientSession> sessions, LocalServer server,
			String worldKey, String dimension) {
		if (sessions.isEmpty()) {
			return;
		}
		if (!worldKey.equals(lastWorldKey)) {
			lastWorldKey = worldKey;
			for (LocalServer.ClientSession session : sessions) {
				session.sentChunks.clear();
			}
		}

		// Sessions abonnées à la carte (rayon effectif borné par la config du mod).
		int maxRadius = 0;
		boolean anyMap = false;
		for (LocalServer.ClientSession session : sessions) {
			Messages.Subscriptions sub = session.subscriptions;
			if (sub.mapEnabled() && sub.mapRadiusChunks() > 0) {
				anyMap = true;
				maxRadius = Math.max(maxRadius, Math.min(sub.mapRadiusChunks(), 32));
			} else if (!session.sentChunks.isEmpty()) {
				// Carte désactivée : on oublie ce qui a été envoyé (renvoi complet si réactivée).
				session.sentChunks.clear();
			}
		}
		if (!anyMap || maxRadius <= 0) {
			return;
		}

		int playerCx = Math.floorDiv((int) Math.floor(player.getX()), 16);
		int playerCz = Math.floorDiv((int) Math.floor(player.getZ()), 16);

		// 1) Décharger les chunks sortis du rayon (le téléphone conserve la base, retire du rendu).
		if (System.nanoTime() - lastAttemptNs >= MAP_INTERVAL_NS) {
			unloadOutOfRange(sessions, server, dimension, playerCx, playerCz);
		}

		// 2) Extraire et envoyer au plus un chunk par intervalle, le plus proche du joueur d'abord.
		long now = System.nanoTime();
		if (now - lastAttemptNs < MAP_INTERVAL_NS) {
			return;
		}
		lastAttemptNs = now;

		int bestCx = 0;
		int bestCz = 0;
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
				boolean needed = false;
				for (LocalServer.ClientSession session : sessions) {
					Messages.Subscriptions sub = session.subscriptions;
					if (!sub.mapEnabled() || sub.mapRadiusChunks() <= 0) {
						continue;
					}
					int r = Math.min(sub.mapRadiusChunks(), 32);
					if (dx * dx + dz * dz <= r * r && !sentSet(session, dimension).contains(key)) {
						needed = true;
						break;
					}
				}
				if (!needed) {
					continue;
				}
				ChunkAccess chunk = level.getChunk(cx, cz, ChunkStatus.FULL, false);
				if (chunk == null) {
					continue;
				}
				bestDist2 = dist2;
				bestCx = cx;
				bestCz = cz;
				bestChunk = chunk;
			}
		}
		if (bestChunk == null) {
			return;
		}

		long t0 = System.nanoTime();
		Messages.MapChunk mapChunk;
		try {
			mapChunk = extract(level, bestChunk, bestCx, bestCz, dimension);
		} catch (Throwable t) {
			MineSideClient.LOGGER.warn("Extraction carte impossible pour ({},{}) : {}", bestCx, bestCz, t.toString());
			return;
		}
		lastExtractNanos = System.nanoTime() - t0;
		totalExtractNanos += lastExtractNanos;
		chunksExtracted++;
		byte[] payload = LocalServer.encode(mapChunk);
		long key = chunkKey(bestCx, bestCz);
		for (LocalServer.ClientSession session : sessions) {
			Messages.Subscriptions sub = session.subscriptions;
			if (!sub.mapEnabled() || sub.mapRadiusChunks() <= 0) {
				continue;
			}
			int r = Math.min(sub.mapRadiusChunks(), 32);
			int dx = bestCx - playerCx;
			int dz = bestCz - playerCz;
			if (dx * dx + dz * dz > r * r) {
				continue;
			}
			Set<Long> sent = sentSet(session, dimension);
			if (sent.contains(key)) {
				continue;
			}
			if (server.sendMap(session, Protocol.MAP_CHUNK, payload)) {
				sent.add(key);
				chunksSent++;
			} else {
				chunksSkipped++;
			}
		}
	}

	private void unloadOutOfRange(List<LocalServer.ClientSession> sessions, LocalServer server, String dimension,
			int playerCx, int playerCz) {
		for (LocalServer.ClientSession session : sessions) {
			Messages.Subscriptions sub = session.subscriptions;
			Set<Long> sent = sentSet(session, dimension);
			if (sent.isEmpty()) {
				continue;
			}
			int radius = sub.mapEnabled() ? Math.min(sub.mapRadiusChunks(), 32) : -1;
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
				byte[] payload = LocalServer.encode(new Messages.ChunkUnload(dimension, cx, cz));
				if (server.sendMap(session, Protocol.CHUNK_UNLOAD, payload)) {
					chunksUnloaded++;
				}
			}
		}
	}

	private static Set<Long> sentSet(LocalServer.ClientSession session, String dimension) {
		return session.sentChunks.computeIfAbsent(dimension, d -> java.util.concurrent.ConcurrentHashMap.newKeySet());
	}

	private static long chunkKey(int cx, int cz) {
		return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
	}

	// ------------------------------------------------------------ extraction

	private static Messages.MapChunk extract(ClientLevel level, ChunkAccess chunk, int cx, int cz, String dimension) {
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

		for (int lz = 0; lz < 16; lz++) {
			for (int lx = 0; lx < 16; lx++) {
				int topY = Integer.MIN_VALUE;
				BlockState topState = null;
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

				int colFlags = 0;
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
						int kind = classify(blockId, topState);
						if (palette.size() >= MAX_PALETTE) {
							paletteIdx = paletteIndexFor(FALLBACK_BLOCK, 0x808080, 0, palette, paletteIndex);
						} else {
							paletteIdx = palette.size();
							palette.add(new Messages.PaletteEntry(blockId, (rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF,
									rgb & 0xFF, kind));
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
		return new Messages.MapChunk(dimension, cx, cz, Protocol.MAP_KIND_SURFACE, List.copyOf(palette),
				List.copyOf(biomes), columns);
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
