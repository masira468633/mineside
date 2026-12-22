package com.masira.mineside.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.masira.mineside.protocol.Messages;
import com.masira.mineside.protocol.Protocol;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.material.MapColor;

/**
 * Terrain de surface de la carte seed : genere un chunk en memoire jusqu'au stade TERRAIN
 * (biomes + terrain, sans structures, features ni lumiere) avec les vraies classes de
 * generation de Minecraft, puis extrait la colonne de surface au format MAP_CHUNK.
 */
final class SeedTerrainService {
	private static final Logger LOGGER = LoggerFactory.getLogger("mineside");
	private static final int WORKERS = 2;
	private static final long TIMEOUT_MS = 5000L;
	private static final int MAX_CACHE = 384;
	private static final int MAX_PALETTE = Protocol.SEED_TERRAIN_MAX_PALETTE;
	private static final int MAX_BIOMES = Protocol.MAP_MAX_BIOMES;
	private static final String FALLBACK_BLOCK = "minecraft:stone";

	private record Pending(LocalServer server, LocalServer.ClientSession session,
			Messages.SeedTerrainRequest request, long createdAt) {
	}

	private record Key(String dimension, int chunkX, int chunkZ, int randomId, long seed) {
	}

	private final ConcurrentLinkedQueue<Pending> queue = new ConcurrentLinkedQueue<>();
	private final ThreadPoolExecutor executor = new ThreadPoolExecutor(WORKERS, WORKERS, 0L, TimeUnit.MILLISECONDS,
			new ArrayBlockingQueue<>(128), r -> {
				Thread t = new Thread(r, "mineside-seedterrain");
				t.setDaemon(true);
				return t;
			}, new ThreadPoolExecutor.DiscardPolicy());
	private final Map<Key, Messages.SeedTerrainChunk> cache = new LinkedHashMap<>(128, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Key, Messages.SeedTerrainChunk> eldest) {
			return size() > MAX_CACHE;
		}
	};
	private volatile long lastServerId = 0L;

	void submit(LocalServer server, LocalServer.ClientSession session, Messages.SeedTerrainRequest request) {
		if (request == null || session == null) {
			return;
		}
		if (queue.size() >= 64 || executor.getQueue().size() >= 128) {
			return;
		}
		queue.offer(new Pending(server, session, request, System.currentTimeMillis()));
	}

	void tick(Minecraft mc) {
		IntegratedServer integrated = mc.getSingleplayerServer();
		if (integrated == null) {
			if (lastServerId != 0L) {
				lastServerId = 0L;
				synchronized (cache) {
					cache.clear();
				}
			}
			queue.clear();
			return;
		}
		long sid = System.identityHashCode(integrated);
		if (sid != lastServerId) {
			lastServerId = sid;
			synchronized (cache) {
				cache.clear();
			}
		}
		Pending p;
		long now = System.currentTimeMillis();
		while ((p = queue.poll()) != null) {
			LocalServer.ClientSession session = p.session();
			if (session == null || session.closed.get() || !session.ready || now - p.createdAt() > TIMEOUT_MS) {
				continue;
			}
			Messages.SeedTerrainRequest req = p.request();
			ServerLevel level = resolveLevel(integrated, req.dimension());
			if (level == null) {
				send(p.server(), session, unavailable(req));
				continue;
			}
			final LocalServer server = p.server();
			final long createdAt = p.createdAt();
			executor.execute(() -> {
				try {
					if (session.closed.get() || !session.ready || System.currentTimeMillis() - createdAt > TIMEOUT_MS) {
						return;
					}
					Messages.SeedTerrainChunk out = compute(level, req);
					if (System.currentTimeMillis() - createdAt > TIMEOUT_MS) {
						return;
					}
					send(server, session, out);
				} catch (Throwable t) {
					LOGGER.warn("Carte seed : echec terrain ({}, {}, {}): {}", req.dimension(), req.chunkX(),
							req.chunkZ(), t.toString());
					send(server, session, unavailable(req));
				}
			});
		}
	}

	private Messages.SeedTerrainChunk compute(ServerLevel level, Messages.SeedTerrainRequest req) {
		String dim = level.dimension().identifier().toString();
		RandomState randomState = level.getChunkSource().randomState();
		long seed = level.getChunkSource().getGeneratorState().getLevelSeed();
		Key key = new Key(dim, req.chunkX(), req.chunkZ(), System.identityHashCode(randomState), seed);
		synchronized (cache) {
			Messages.SeedTerrainChunk cached = cache.get(key);
			if (cached != null) {
				return new Messages.SeedTerrainChunk(req.requestId(), dim, req.chunkX(), req.chunkZ(), 0,
						cached.palette(), cached.biomes(), cached.columns());
			}
		}
		Messages.SeedTerrainChunk built = generate(level, dim, req.chunkX(), req.chunkZ(), randomState);
		synchronized (cache) {
			cache.put(key, built);
		}
		return new Messages.SeedTerrainChunk(req.requestId(), dim, req.chunkX(), req.chunkZ(), built.flags(),
				built.palette(), built.biomes(), built.columns());
	}

	private static Messages.SeedTerrainChunk generate(ServerLevel level, String dim, int cx, int cz,
			RandomState randomState) {
		ChunkPos pos = new ChunkPos(cx, cz);
		ChunkGenerator generator = level.getChunkSource().getGenerator();
		BiomeSource biomeSource = generator.getBiomeSource();
		ProtoChunk chunk = new ProtoChunk(pos, UpgradeData.EMPTY, level, level.palettedContainerFactory(), null);
		Climate.Sampler climate = randomState.createClimateSampler(null);
		NoiseBiomeResolver resolver = biomeSource.createResolverForChunk(climate,
				QuartPos.fromSection(pos.x()) - 1, QuartPos.fromSection(level.getMinSectionY()) - 1,
				QuartPos.fromSection(pos.z()) - 1, 6, level.getSectionsCount() * 4 + 2, 6);
		CompletableFuture<ChunkAccess> biomesFuture = generator.createBiomes(resolver, randomState, chunk);
		biomesFuture.join();
		chunk.setPersistedStatus(ChunkStatus.BIOMES);
		Set<Holder<Biome>> possibleBiomes = chunk.collectBiomesInPalette(new HashSet<>());
		StructureManager noStructures = new StructureManager(level, level.getServer().getWorldGenSettings().options(),
				null) {
			@Override
			public List<net.minecraft.world.level.levelgen.structure.StructureStart> startsForStructure(int sectionX,
					int sectionZ, java.util.function.Predicate<net.minecraft.world.level.levelgen.structure.Structure> matcher) {
				return List.of();
			}

			@Override
			public List<net.minecraft.world.level.levelgen.structure.StructureStart> startsForStructure(int sectionX,
					int sectionZ, net.minecraft.world.level.levelgen.structure.Structure structure) {
				return List.of();
			}
		};
		generator.buildTerrain(chunk, Blender.empty(), randomState, noStructures, null, possibleBiomes).join();
		chunk.setPersistedStatus(ChunkStatus.TERRAIN);

		LevelChunkSection[] sections = chunk.getSections();
		int minY = chunk.getMinY();
		Map<String, Integer> paletteIndex = new HashMap<>();
		List<Messages.PaletteEntry> palette = new ArrayList<>();
		Map<String, Integer> biomeIndex = new HashMap<>();
		List<Messages.BiomeEntry> biomes = new ArrayList<>();
		byte[] columns = new byte[Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES];
		int baseX = cx << 4;
		int baseZ = cz << 4;
		int out = 0;
		BlockPos.MutableBlockPos worldPos = new BlockPos.MutableBlockPos();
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
				int paletteIdx;
				int biomeIdx;
				int colFlags;
				if (topState == null) {
					colFlags = Protocol.MAP_COL_EMPTY;
					topY = minY;
					paletteIdx = paletteIndexFor(FALLBACK_BLOCK, 0x808080, 0, palette, paletteIndex);
					biomeIdx = 0;
				} else {
					colFlags = 0;
					int worldX = baseX + lx;
					int worldZ = baseZ + lz;
					worldPos.set(worldX, topY, worldZ);
					Identifier blockKey = BuiltInRegistries.BLOCK.getKey(topState.getBlock());
					String blockId = blockKey != null ? blockKey.toString() : "minecraft:air";
					Integer existing = paletteIndex.get(blockId);
					if (existing != null) {
						paletteIdx = existing;
					} else if (palette.size() >= MAX_PALETTE) {
						paletteIdx = paletteIndexFor(FALLBACK_BLOCK, 0x808080, 0, palette, paletteIndex);
					} else {
						MapColor mapColor = topState.getMapColor(level, worldPos);
						int rgb = mapColor != null ? mapColor.col : 0x808080;
						int blockKind = classify(blockId, topState);
						paletteIdx = palette.size();
						palette.add(new Messages.PaletteEntry(blockId, (rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF,
								rgb & 0xFF, blockKind));
						paletteIndex.put(blockId, paletteIdx);
					}
					Holder<Biome> holder = chunk.getBiome(lx, topY, lz);
					if (holder == null || holder.unwrapKey().isEmpty()) {
						holder = level.getBiome(worldPos);
					}
					String biomeId = holder.unwrapKey().map(k -> k.identifier().toString()).orElse("minecraft:plains");
					Integer existingBiome = biomeIndex.get(biomeId);
					if (existingBiome != null) {
						biomeIdx = existingBiome;
					} else if (biomes.size() >= MAX_BIOMES) {
						biomeIdx = Math.max(0, biomes.size() - 1);
					} else {
						int grass = 0x8FBF6A;
						try {
							grass = holder.value().getGrassColor(worldX, worldZ) & 0xFFFFFF;
						} catch (Throwable ignored) {
							// teinte par defaut
						}
						biomeIdx = biomes.size();
						biomes.add(new Messages.BiomeEntry(biomeId, (grass >> 16) & 0xFF, (grass >> 8) & 0xFF,
								grass & 0xFF));
						biomeIndex.put(biomeId, biomeIdx);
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
			paletteIndexFor(FALLBACK_BLOCK, 0x808080, 0, palette, paletteIndex);
		}
		return new Messages.SeedTerrainChunk(0, dim, cx, cz, 0, List.copyOf(palette), List.copyOf(biomes),
				columns);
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

	private static ServerLevel resolveLevel(IntegratedServer server, String dimension) {
		try {
			Identifier id = Identifier.parse(dimension);
			ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, id);
			return server.getLevel(key);
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static Messages.SeedTerrainChunk unavailable(Messages.SeedTerrainRequest req) {
		return new Messages.SeedTerrainChunk(req.requestId(), req.dimension(), req.chunkX(), req.chunkZ(),
				Protocol.SEED_TERRAIN_UNAVAILABLE, List.of(), List.of(), new byte[0]);
	}

	private static void send(LocalServer server, LocalServer.ClientSession session, Messages.SeedTerrainChunk msg) {
		if (server == null || session == null || session.closed.get() || !session.ready) {
			return;
		}
		try {
			server.sendMap(session, Protocol.SEED_TERRAIN, LocalServer.encode(msg));
		} catch (Throwable ignored) {
		}
	}
}
