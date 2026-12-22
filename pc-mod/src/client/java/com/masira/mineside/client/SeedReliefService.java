package com.masira.mineside.client;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.masira.mineside.protocol.Messages;
import com.masira.mineside.protocol.Protocol;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Relief (calque Elevation) de la carte seed : echantillonne les hauteurs de surface reelles
 * (colonne de base du generateur, sans carvers/features) sur une grille size x size repartie
 * sur spanBlocks blocs. Meme schema de file/workers/cache que les tuiles de biomes.
 */
final class SeedReliefService {
	private static final Logger LOGGER = LoggerFactory.getLogger("mineside");
	private static final int WORKERS = 2;
	private static final long TIMEOUT_MS = 5000L;
	private static final int MAX_CACHE = 512;

	private record Pending(LocalServer server, LocalServer.ClientSession session, Messages.SeedReliefRequest request,
			long createdAt) {
	}

	private record Key(String dimension, int blockX, int blockZ, int spanBlocks, int size, int randomId) {
	}

	private final ConcurrentLinkedQueue<Pending> queue = new ConcurrentLinkedQueue<>();
	private final ThreadPoolExecutor executor = new ThreadPoolExecutor(WORKERS, WORKERS, 0L, TimeUnit.MILLISECONDS,
			new ArrayBlockingQueue<>(128), r -> {
				Thread t = new Thread(r, "mineside-seedrelief");
				t.setDaemon(true);
				return t;
			}, new ThreadPoolExecutor.DiscardPolicy());
	private final Map<Key, Messages.SeedRelief> cache = new LinkedHashMap<>(128, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Key, Messages.SeedRelief> eldest) {
			return size() > MAX_CACHE;
		}
	};
	private volatile long lastServerId = 0L;

	void submit(LocalServer server, LocalServer.ClientSession session, Messages.SeedReliefRequest request) {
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
			Messages.SeedReliefRequest req = p.request();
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
					Messages.SeedRelief out = compute(level, req);
					if (System.currentTimeMillis() - createdAt > TIMEOUT_MS) {
						return;
					}
					send(server, session, out);
				} catch (Throwable t) {
					LOGGER.warn("Carte seed : echec relief ({}, {}, {}): {}", req.dimension(), req.blockX(),
							req.blockZ(), t.toString());
					send(server, session, unavailable(req));
				}
			});
		}
	}

	private Messages.SeedRelief compute(ServerLevel level, Messages.SeedReliefRequest req) {
		String dim = level.dimension().identifier().toString();
		RandomState randomState = level.getChunkSource().randomState();
		Key key = new Key(dim, req.blockX(), req.blockZ(), req.spanBlocks(), req.size(),
				System.identityHashCode(randomState));
		synchronized (cache) {
			Messages.SeedRelief cached = cache.get(key);
			if (cached != null) {
				return new Messages.SeedRelief(req.requestId(), dim, req.blockX(), req.blockZ(), req.spanBlocks(),
						req.size(), cached.flags(), cached.minY(), cached.maxY(), cached.heights());
			}
		}
		Messages.SeedRelief built = sample(level, dim, req.blockX(), req.blockZ(), req.spanBlocks(), req.size(),
				randomState);
		synchronized (cache) {
			cache.put(key, built);
		}
		return new Messages.SeedRelief(req.requestId(), dim, req.blockX(), req.blockZ(), req.spanBlocks(),
				req.size(), built.flags(), built.minY(), built.maxY(), built.heights());
	}

	private static Messages.SeedRelief sample(ServerLevel level, String dim, int blockX, int blockZ, int span,
			int size, RandomState randomState) {
		ChunkGenerator generator = level.getChunkSource().getGenerator();
		int step = Math.max(1, span / size);
		short[] heights = new short[size * size];
		int minY = Integer.MAX_VALUE;
		int maxY = Integer.MIN_VALUE;
		int i = 0;
		for (int j = 0; j < size; j++) {
			int z = blockZ + j * step + step / 2;
			for (int k = 0; k < size; k++) {
				int x = blockX + k * step + step / 2;
				int h;
				try {
					h = generator.getFirstOccupiedHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level,
							randomState);
				} catch (Throwable ignored) {
					h = 63;
				}
				h = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, h));
				heights[i++] = (short) h;
				if (h < minY) {
					minY = h;
				}
				if (h > maxY) {
					maxY = h;
				}
			}
		}
		if (minY == Integer.MAX_VALUE) {
			minY = 0;
			maxY = 0;
		}
		return new Messages.SeedRelief(0, dim, blockX, blockZ, span, size, 0, minY, maxY, heights);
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

	private static Messages.SeedRelief unavailable(Messages.SeedReliefRequest req) {
		return new Messages.SeedRelief(req.requestId(), req.dimension(), req.blockX(), req.blockZ(),
				req.spanBlocks(), req.size(), Protocol.SEED_RELIEF_UNAVAILABLE, 0, 0, new short[0]);
	}

	private static void send(LocalServer server, LocalServer.ClientSession session, Messages.SeedRelief msg) {
		if (server == null || session == null || session.closed.get() || !session.ready) {
			return;
		}
		try {
			server.sendMap(session, Protocol.SEED_RELIEF, LocalServer.encode(msg));
		} catch (Throwable ignored) {
		}
	}
}
