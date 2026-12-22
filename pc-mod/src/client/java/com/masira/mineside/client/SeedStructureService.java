package com.masira.mineside.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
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
import net.minecraft.core.HolderGetter;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.DimensionOriginStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

/**
 * Enumere les structures deterministes d'une cellule (512 blocs = 32 chunks) depuis la graine
 * reelle, sans generer ni ecrire de chunk : StructureSet.tryGenerateStartInChunk en memoire.
 */
final class SeedStructureService {
	private static final Logger LOGGER = LoggerFactory.getLogger("mineside");
	private static final long TIMEOUT_MS = 5000L;
	private static final int MAX_CACHE = 256;

	private record Pending(LocalServer server, LocalServer.ClientSession session,
			Messages.SeedStructuresRequest request, long createdAt) {
	}

	private record CellKey(String dimension, int cellX, int cellZ, int randomId, long seed) {
	}

	private final ConcurrentLinkedQueue<Pending> queue = new ConcurrentLinkedQueue<>();
	private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
			new ArrayBlockingQueue<>(128), r -> {
				Thread t = new Thread(r, "mineside-seedstruct");
				t.setDaemon(true);
				return t;
			}, new ThreadPoolExecutor.DiscardPolicy());
	private final Map<CellKey, List<Messages.StructureEntry>> cache = new LinkedHashMap<>(64, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<CellKey, List<Messages.StructureEntry>> eldest) {
			return size() > MAX_CACHE;
		}
	};
	private final Set<Class<?>> unknownPlacements = new HashSet<>();
	private final Object ensureLock = new Object();
	private ChunkGeneratorStructureState ensuredState;
	private volatile long lastServerId = 0L;
	private final AtomicLong generation = new AtomicLong();

	void submit(LocalServer server, LocalServer.ClientSession session, Messages.SeedStructuresRequest request) {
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
				generation.incrementAndGet();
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
			generation.incrementAndGet();
			synchronized (cache) {
				cache.clear();
			}
			synchronized (unknownPlacements) {
				unknownPlacements.clear();
			}
		}
		Pending p;
		long now = System.currentTimeMillis();
		while ((p = queue.poll()) != null) {
			LocalServer.ClientSession session = p.session();
			if (session == null || session.closed.get() || !session.ready || now - p.createdAt() > TIMEOUT_MS) {
				continue;
			}
			Messages.SeedStructuresRequest req = p.request();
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
					Messages.SeedStructures out = compute(level, req);
					if (System.currentTimeMillis() - createdAt > TIMEOUT_MS) {
						return;
					}
					send(server, session, out);
				} catch (Throwable t) {
					LOGGER.warn("Carte seed : echec structures ({}, {}, {}): {}", req.dimension(), req.cellX(),
							req.cellZ(), t.toString());
					send(server, session, unavailable(req));
				}
			});
		}
	}

	private Messages.SeedStructures compute(ServerLevel level, Messages.SeedStructuresRequest req) {
		String dim = level.dimension().identifier().toString();
		List<Messages.StructureEntry> copy = cellStructures(level, req.cellX(), req.cellZ());
		return new Messages.SeedStructures(req.requestId(), dim, req.cellX(), req.cellZ(), 0, copy);
	}

	/** Structures deterministes d'une cellule (512 blocs), avec cache partage (carte + recherche). */
	List<Messages.StructureEntry> cellStructures(ServerLevel level, int cellX, int cellZ) {
		String dim = level.dimension().identifier().toString();
		ServerChunkCache source = level.getChunkSource();
		RandomState randomState = source.randomState();
		long seed = source.getGeneratorState().getLevelSeed();
		CellKey key = new CellKey(dim, cellX, cellZ, System.identityHashCode(randomState), seed);
		synchronized (cache) {
			List<Messages.StructureEntry> cached = cache.get(key);
			if (cached != null) {
				return cached;
			}
		}
		List<Messages.StructureEntry> found = findAll(level, cellX, cellZ);
		List<Messages.StructureEntry> copy = List.copyOf(found);
		synchronized (cache) {
			cache.put(key, copy);
		}
		return copy;
	}

	/**
	 * generatePositions/ensureStructuresGenerated n'est pas synchronise : a executer sur le thread
	 * serveur, une seule fois par etat de generateur (sinon chaque cellule coute un tick serveur).
	 */
	private void ensureStructuresGenerated(ServerLevel level, ChunkGeneratorStructureState state) {
		synchronized (ensureLock) {
			if (ensuredState == state) {
				return;
			}
		}
		try {
			level.getServer().submit(state::ensureStructuresGenerated).get(5, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Generation des structures interrompue", e);
		} catch (Exception e) {
			throw new IllegalStateException("Generation des structures impossible", e);
		}
		synchronized (ensureLock) {
			ensuredState = state;
		}
	}

	private List<Messages.StructureEntry> findAll(ServerLevel level, int cellX, int cellZ) {
		if (!level.getServer().getWorldGenSettings().options().generateStructures()) {
			return List.of();
		}
		ServerChunkCache source = level.getChunkSource();
		ChunkGenerator generator = source.getGenerator();
		ChunkGeneratorStructureState state = source.getGeneratorState();
		ensureStructuresGenerated(level, state);
		long seed = state.getLevelSeed();
		Registry<Structure> structureRegistry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		StructureTemplateManager templates = level.getStructureTemplateManager();
		RandomState randomState = state.randomState();
		int cellBlocks = Protocol.SEED_STRUCTURE_CELL_BLOCKS;
		int cellChunks = cellBlocks / 16;
		int cx0 = cellX * cellChunks;
		int cz0 = cellZ * cellChunks;
		int cx1 = cx0 + cellChunks - 1;
		int cz1 = cz0 + cellChunks - 1;
		List<Messages.StructureEntry> out = new ArrayList<>();
		SamplerContext samplerContext = SamplerContext.builder().enableCaches().build();
		try {
			Climate.Sampler climate = randomState.createClimateSampler(samplerContext);
			HolderGetter.Provider registries = level.registryAccess();
			for (Holder<StructureSet> setHolder : state.possibleStructureSets()) {
				StructureSet set = setHolder.value();
				StructurePlacement placement = set.placement();
				if (placement instanceof RandomSpreadStructurePlacement spread) {
					int spacing = Math.max(1, spread.spacing());
					int gx0 = Math.floorDiv(cx0, spacing);
					int gx1 = Math.floorDiv(cx1, spacing);
					int gz0 = Math.floorDiv(cz0, spacing);
					int gz1 = Math.floorDiv(cz1, spacing);
					for (int gx = gx0; gx <= gx1; gx++) {
						for (int gz = gz0; gz <= gz1; gz++) {
							ChunkPos candidate = spread.getPotentialStructureChunk(seed, gx * spacing, gz * spacing);
							if (!inRange(candidate, cx0, cz0, cx1, cz1)
									|| !spread.isStructureChunk(state, candidate.x(), candidate.z())) {
								continue;
							}
							collect(set, placement, generator, registries, state, candidate, level, templates, climate,
									structureRegistry, out);
						}
					}
				} else if (placement instanceof ConcentricRingsStructurePlacement rings) {
					List<ChunkPos> positions = state.getRingPositionsFor(rings);
					if (positions == null) {
						continue;
					}
					for (ChunkPos candidate : positions) {
						if (!inRange(candidate, cx0, cz0, cx1, cz1)
								|| !rings.isStructureChunk(state, candidate.x(), candidate.z())) {
							continue;
						}
						collect(set, placement, generator, registries, state, candidate, level, templates, climate,
								structureRegistry, out);
					}
				} else if (placement instanceof DimensionOriginStructurePlacement) {
					ChunkPos origin = state.getDimensionOrigin();
					if (inRange(origin, cx0, cz0, cx1, cz1)
							&& placement.isStructureChunk(state, origin.x(), origin.z())) {
						collect(set, placement, generator, registries, state, origin, level, templates, climate,
								structureRegistry, out);
					}
				} else {
					synchronized (unknownPlacements) {
						if (unknownPlacements.add(placement.getClass())) {
							LOGGER.info("Carte seed : placement de structure non gere: {}",
									placement.getClass().getName());
						}
					}
				}
			}
		} finally {
			samplerContext.clearCaches();
		}
		out.sort(Comparator.comparingInt(Messages.StructureEntry::chunkX)
				.thenComparingInt(Messages.StructureEntry::chunkZ)
				.thenComparing(Messages.StructureEntry::id));
		return out;
	}

	private static void collect(StructureSet set, StructurePlacement placement, ChunkGenerator generator,
			HolderGetter.Provider registries, ChunkGeneratorStructureState state, ChunkPos pos, ServerLevel level,
			StructureTemplateManager templates, Climate.Sampler climate, Registry<Structure> structureRegistry,
			List<Messages.StructureEntry> out) {
		try {
			StructureStart start = set.tryGenerateStartInChunk(generator, registries, state, pos, level, templates,
					level.dimension(), climate);
			if (start == null) {
				return;
			}
			BoundingBox box = start.getBoundingBox();
			BlockPos locate = placement.getLocatePos(pos);
			Identifier id = structureRegistry.getKey(start.getStructure());
			String sid = id != null ? id.toString() : start.getStructure().toString();
			out.add(new Messages.StructureEntry(sid, pos.x(), pos.z(), locate.getX(), locate.getZ(),
					box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()));
		} catch (Throwable t) {
			LOGGER.debug("Carte seed : structure ignoree en ({}, {}): {}", pos.x(), pos.z(), t.toString());
		}
	}

	private static boolean inRange(ChunkPos pos, int minX, int minZ, int maxX, int maxZ) {
		return pos.x() >= minX && pos.x() <= maxX && pos.z() >= minZ && pos.z() <= maxZ;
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

	private static Messages.SeedStructures unavailable(Messages.SeedStructuresRequest req) {
		return new Messages.SeedStructures(req.requestId(), req.dimension(), req.cellX(), req.cellZ(),
				Protocol.SEED_STRUCTURES_UNAVAILABLE, List.of());
	}

	private static void send(LocalServer server, LocalServer.ClientSession session, Messages.SeedStructures msg) {
		if (server == null || session == null || session.closed.get() || !session.ready) {
			return;
		}
		try {
			server.sendMap(session, Protocol.SEED_STRUCTURES, LocalServer.encode(msg));
		} catch (Throwable ignored) {
		}
	}
}
