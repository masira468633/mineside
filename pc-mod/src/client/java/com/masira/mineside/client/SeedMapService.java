package com.masira.mineside.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

/**
 * Carte seed : calcule cote PC des tuiles de biomes depuis les vraies classes de generation
 * de Minecraft (BiomeSource + RandomState du serveur integre), en quarts (1 quart = 4 blocs).
 * Supporte les tuiles LOD (spanQuarts = etendue reelle de la tuile), un cache LRU et plusieurs
 * workers (un resolveur de biomes par thread). La graine n'est disponible qu'en solo.
 */
final class SeedMapService {
	private static final Logger LOGGER = LoggerFactory.getLogger("mineside");
	private static final int WORKERS = 3;
	private static final long TIMEOUT_MS = 5000L;
	private static final int MAX_TILE_CACHE = 2048;

	private static final class Habitat {
		final BiomeSource source;
		final RandomState randomState;
		final NoiseBiomeResolver resolver;

		Habitat(BiomeSource source, RandomState randomState, NoiseBiomeResolver resolver) {
			this.source = source;
			this.randomState = randomState;
			this.resolver = resolver;
		}
	}

	private record Pending(LocalServer server, LocalServer.ClientSession session, Messages.SeedMapRequest request,
			long createdAt) {
	}

	private record TileKey(String dimension, int quartX, int quartZ, int quartY, int size, int spanQuarts,
			int sourceId, int randomId) {
	}

	private final ConcurrentLinkedQueue<Pending> queue = new ConcurrentLinkedQueue<>();
	private final ThreadPoolExecutor executor;
	private final AtomicLong epoch = new AtomicLong();
	private final ThreadLocal<Map<String, Habitat>> habitats = ThreadLocal.withInitial(HashMap::new);
	private final ThreadLocal<Long> workerEpoch = ThreadLocal.withInitial(() -> -1L);
	private volatile long lastServerId = 0L;
	private final Map<TileKey, Messages.SeedMapTile> tileCache = new LinkedHashMap<>(256, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<TileKey, Messages.SeedMapTile> eldest) {
			return size() > MAX_TILE_CACHE;
		}
	};

	SeedMapService() {
		executor = new ThreadPoolExecutor(WORKERS, WORKERS, 0L, TimeUnit.MILLISECONDS,
				new ArrayBlockingQueue<>(256), r -> {
					Thread t = new Thread(r, "mineside-seedmap");
					t.setDaemon(true);
					return t;
				}, new ThreadPoolExecutor.DiscardPolicy());
	}

	void submit(LocalServer server, LocalServer.ClientSession session, Messages.SeedMapRequest request) {
		if (request == null || session == null) {
			return;
		}
		if (queue.size() >= 96 || executor.getQueue().size() + executor.getActiveCount() >= 256) {
			return;
		}
		queue.offer(new Pending(server, session, request, System.currentTimeMillis()));
	}

	/** Appele au tick client : resout le serveur integre et la dimension puis calcule hors thread client. */
	void tick(Minecraft mc) {
		Pending p;
		long now = System.currentTimeMillis();
		IntegratedServer integrated = mc.getSingleplayerServer();
		if (integrated == null) {
			// Retour au menu titre / serveur en cours de fermeture : invalide caches et resolveurs.
			if (lastServerId != 0L) {
				lastServerId = 0L;
				epoch.incrementAndGet();
			}
			synchronized (tileCache) {
				tileCache.clear();
			}
			queue.clear();
			return;
		}
		long serverId = System.identityHashCode(integrated);
		if (serverId != lastServerId) {
			lastServerId = serverId;
			epoch.incrementAndGet();
			synchronized (tileCache) {
				tileCache.clear();
			}
		}
		while ((p = queue.poll()) != null) {
			LocalServer.ClientSession session = p.session();
			if (session == null || session.closed.get() || !session.ready || now - p.createdAt() > TIMEOUT_MS) {
				continue;
			}
			Messages.SeedMapRequest req = p.request();
			ServerLevel level = null;
			try {
				Identifier id = Identifier.parse(req.dimension());
				ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, id);
				level = integrated.getLevel(key);
			} catch (Throwable ignored) {
				level = null;
			}
			if (level == null) {
				sendTile(p.server(), session, unavailable(req));
				continue;
			}
			final BiomeSource source;
			final RandomState randomState;
			try {
				source = level.getChunkSource().getGenerator().getBiomeSource();
				randomState = level.getChunkSource().randomState();
			} catch (Throwable t) {
				sendTile(p.server(), session, unavailable(req));
				continue;
			}
			if (source == null || randomState == null) {
				sendTile(p.server(), session, unavailable(req));
				continue;
			}
			final String dim = level.dimension().identifier().toString();
			final LocalServer server = p.server();
			final long createdAt = p.createdAt();
			final long myEpoch = epoch.get();
			final int sourceId = System.identityHashCode(source);
			final int randomId = System.identityHashCode(randomState);
			executor.execute(() -> {
				try {
					if (session.closed.get() || !session.ready || System.currentTimeMillis() - createdAt > TIMEOUT_MS) {
						return;
					}
					Messages.SeedMapTile tile = compute(server, session, req, dim, source, randomState, sourceId,
							randomId, myEpoch);
					sendTile(server, session, tile);
				} catch (Throwable t) {
					LOGGER.warn("Carte seed : echec du calcul ({}, {}): {}", req.dimension(), req.requestId(),
							t.toString());
					sendTile(server, session, unavailable(req));
				}
			});
		}
	}

	private Messages.SeedMapTile compute(LocalServer server, LocalServer.ClientSession session,
			Messages.SeedMapRequest req, String dim, BiomeSource source, RandomState randomState, int sourceId,
			int randomId, long myEpoch) {
		TileKey key = new TileKey(dim, req.quartX(), req.quartZ(), req.quartY(), req.size(), req.spanQuarts(),
				sourceId, randomId);
		synchronized (tileCache) {
			Messages.SeedMapTile cached = tileCache.get(key);
			if (cached != null && (cached.flags() & Protocol.SEED_MAP_UNAVAILABLE) == 0) {
				return new Messages.SeedMapTile(req.requestId(), cached.dimension(), cached.quartX(), cached.quartZ(),
						cached.quartY(), cached.size(), cached.flags(), cached.palette(), cached.indices(),
						cached.extFlags(), cached.spanQuarts());
			}
		}
		Map<String, Habitat> local = habitats.get();
		if (!Long.valueOf(myEpoch).equals(workerEpoch.get())) {
			local.clear();
			workerEpoch.set(myEpoch);
		}
		Habitat habitat = local.get(dim);
		if (habitat == null || habitat.source != source || habitat.randomState != randomState) {
			NoiseBiomeResolver resolver = source.createResolver(
					randomState.createClimateSampler(SamplerContext.builder().enableCaches().build()));
			habitat = new Habitat(source, randomState, resolver);
			local.put(dim, habitat);
		}
		Messages.SeedMapTile tile = buildTile(habitat.resolver, req.requestId(), dim, req.quartX(), req.quartZ(),
				req.quartY(), req.size(), req.spanQuarts());
		if (myEpoch != epoch.get()) {
			// Monde change pendant le calcul : ne pas polluer le cache du nouveau monde.
			return unavailable(req);
		}
		synchronized (tileCache) {
			tileCache.put(key, tile);
		}
		return tile;
	}

	private static void sendTile(LocalServer server, LocalServer.ClientSession session, Messages.SeedMapTile tile) {
		if (server == null || session == null || session.closed.get() || !session.ready) {
			return;
		}
		try {
			byte[] payload = LocalServer.encode(tile);
			// File sortante pleine : trame abandonnee, le telephone redemande la tuile.
			server.sendMap(session, Protocol.SEED_MAP_TILE, payload);
		} catch (Throwable ignored) {
		}
	}

	static Messages.SeedMapTile unavailable(Messages.SeedMapRequest req) {
		return new Messages.SeedMapTile(req.requestId(), req.dimension(), req.quartX(), req.quartZ(),
				req.quartY(), req.size(), Protocol.SEED_MAP_UNAVAILABLE, List.of(), new byte[0], 0,
				req.spanQuarts());
	}

	/** Tuile de biomes v1 (span = size, un echantillon par quart). */
	public static Messages.SeedMapTile buildTile(NoiseBiomeResolver resolver, int requestId, String dimension,
			int quartX, int quartZ, int quartY, int size) {
		return buildTile(resolver, requestId, dimension, quartX, quartZ, quartY, size, size);
	}

	/**
	 * Echantillonne une tuile size x size points repartis sur spanQuarts quarts (step = span / size)
	 * avec le vrai resolveur de biomes de Minecraft. Indices row-major (z * size + x), 1 octet par
	 * point, palette <= 256 entrees colorisees.
	 */
	public static Messages.SeedMapTile buildTile(NoiseBiomeResolver resolver, int requestId, String dimension,
			int quartX, int quartZ, int quartY, int size, int spanQuarts) {
		int span = spanQuarts < size ? size : spanQuarts;
		int step = Math.max(1, span / size);
		int n = size * size;
		byte[] indices = new byte[n];
		List<Messages.BiomeEntry> palette = new ArrayList<>();
		Map<Identifier, Integer> index = new HashMap<>();
		for (int j = 0; j < size; j++) {
			int qz = quartZ + j * step;
			for (int i = 0; i < size; i++) {
				Holder<Biome> holder = resolver.getNoiseBiome(quartX + i * step, quartY, qz);
				Identifier id = holder != null ? holder.unwrapKey().map(k -> k.identifier()).orElse(null) : null;
				if (id == null) {
					continue;
				}
				Integer pi = index.get(id);
				if (pi == null) {
					if (palette.size() >= Protocol.SEED_MAP_MAX_PALETTE) {
						continue;
					}
					pi = palette.size();
					int rgb = biomeColor(id);
					palette.add(new Messages.BiomeEntry(id.toString(), (rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF));
					index.put(id, pi);
				}
				indices[j * size + i] = (byte) (pi & 0xFF);
			}
		}
		return new Messages.SeedMapTile(requestId, dimension, quartX, quartZ, quartY, size, 0,
				List.copyOf(palette), indices, 0, span);
	}

	/** Couleur stable et lisible par biome (oceans bleus, neiges claires, Nether rouge, etc.). */
	static int biomeColor(Identifier id) {
		String p = id.getPath();
		int h;
		double s;
		double v;
		int hash = p.hashCode();
		if (p.contains("ocean") || p.contains("river")) {
			h = 206 + Math.floorMod(hash, 14);
			s = 0.55;
			v = (p.contains("deep") || p.contains("frozen") || p.contains("cold")) ? 0.44 : 0.58;
		} else if (p.contains("frozen") || p.contains("snow") || p.contains("ice") || p.contains("peaks")
				|| p.contains("grove") || p.equals("ice_caves")) {
			h = 198;
			s = 0.13;
			v = 0.92;
		} else if (p.contains("desert") || p.contains("badlands") || p.contains("savanna") || p.contains("beach")) {
			h = 36 + Math.floorMod(hash, 16);
			s = 0.52;
			v = 0.84;
		} else if (p.startsWith("end_") || p.equals("the_end") || p.equals("small_end_islands")
				|| p.equals("end_barrens") || p.equals("end_highlands") || p.equals("end_midlands")) {
			h = 52;
			s = 0.28;
			v = 0.90;
		} else if (p.contains("warped")) {
			h = 168;
			s = 0.45;
			v = 0.62;
		} else if (p.contains("nether") || p.contains("crimson") || p.contains("soul") || p.contains("basalt")) {
			h = 348 + Math.floorMod(hash, 12);
			s = 0.55;
			v = 0.52;
		} else if (p.contains("swamp") || p.contains("mangrove")) {
			h = 92 + Math.floorMod(hash, 14);
			s = 0.42;
			v = 0.42;
		} else if (p.contains("jungle") || p.contains("bamboo")) {
			h = 104 + Math.floorMod(hash, 14);
			s = 0.55;
			v = 0.52;
		} else if (p.contains("mushroom")) {
			h = 290 + Math.floorMod(hash, 20);
			s = 0.38;
			v = 0.66;
		} else if (p.contains("cherry")) {
			h = 335;
			s = 0.42;
			v = 0.82;
		} else if (p.contains("deep_dark")) {
			h = 220;
			s = 0.30;
			v = 0.24;
		} else if (p.contains("dripstone") || p.contains("lush") || p.contains("cave")) {
			h = 150 + Math.floorMod(hash, 40);
			s = 0.34;
			v = 0.58;
		} else if (p.contains("taiga") || p.contains("forest") || p.contains("dark_forest")) {
			h = 128 + Math.floorMod(hash, 22);
			s = 0.40;
			v = 0.44;
		} else if (p.contains("plains") || p.contains("meadow") || p.contains("hills")
				|| p.contains("windswept") || p.contains("field")) {
			h = 96 + Math.floorMod(hash, 24);
			s = 0.42;
			v = 0.66;
		} else {
			h = Math.floorMod(hash, 360);
			s = 0.48;
			v = 0.68;
		}
		return hsvToRgb(h % 360, s, v) & 0xFFFFFF;
	}

	private static int hsvToRgb(int hue, double sat, double val) {
		double c = val * sat;
		double x = c * (1.0 - Math.abs(((hue / 60.0) % 2.0) - 1.0));
		double m = val - c;
		double r;
		double g;
		double b;
		if (hue < 60) { r = c; g = x; b = 0; }
		else if (hue < 120) { r = x; g = c; b = 0; }
		else if (hue < 180) { r = 0; g = c; b = x; }
		else if (hue < 240) { r = 0; g = x; b = c; }
		else if (hue < 300) { r = x; g = 0; b = c; }
		else { r = c; g = 0; b = x; }
		int ri = (int) Math.round((r + m) * 255.0);
		int gi = (int) Math.round((g + m) * 255.0);
		int bi = (int) Math.round((b + m) * 255.0);
		return (ri << 16) | (gi << 8) | bi;
	}
}
