package com.masira.mineside.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.masira.mineside.protocol.Messages;
import com.masira.mineside.protocol.Protocol;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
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
 * Le calcul tourne sur un thread dedie, une tuile a la fois ; la graine n'est disponible
 * qu'en solo (integrated server), sinon on repond SEED_MAP_UNAVAILABLE.
 */
final class SeedMapService {
	private static final Logger LOGGER = LoggerFactory.getLogger("mineside");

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

	private final ConcurrentLinkedQueue<Pending> queue = new ConcurrentLinkedQueue<>();
	// Thread dedie + file bornee : au-dela de 48 tuiles en attente, les demandes sont abandonnees
	// (le telephone redemande les tuiles manquantes apres 6 s).
	private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
			1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(48), r -> {
				Thread t = new Thread(r, "mineside-seedmap");
				t.setDaemon(true);
				return t;
			}, new ThreadPoolExecutor.DiscardPolicy());
	private final Map<String, Habitat> habitats = new ConcurrentHashMap<>();

	void submit(LocalServer server, LocalServer.ClientSession session, Messages.SeedMapRequest request) {
		if (request == null || session == null) {
			return;
		}
		// File bornee : le telephone redemande les tuiles manquantes (timeout 6 s), on ne stocke pas plus.
		if (queue.size() >= 32 || executor.getQueue().size() + executor.getActiveCount() >= 48) {
			return;
		}
		queue.offer(new Pending(server, session, request, System.currentTimeMillis()));
	}

	/** Appele au tick client : resout le serveur integre et la dimension puis calcule hors thread client. */
	void tick(Minecraft mc) {
		Pending p;
		long now = System.currentTimeMillis();
		while ((p = queue.poll()) != null) {
			LocalServer.ClientSession session = p.session();
			if (session == null || session.closed.get() || !session.ready || now - p.createdAt() > 8000L) {
				continue;
			}
			Messages.SeedMapRequest req = p.request();
			IntegratedServer integrated = mc.getSingleplayerServer();
			if (integrated == null) {
				// Retour au menu titre / serveur en cours de fermeture : purge le cache de resolveurs.
				try {
					executor.execute(habitats::clear);
				} catch (Throwable ignored) {
				}
				continue;
			}
			ServerLevel level = null;
			if (integrated != null) {
				try {
					Identifier id = Identifier.parse(req.dimension());
					ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, id);
					level = integrated.getLevel(key);
				} catch (Throwable ignored) {
					level = null;
				}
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
			executor.execute(() -> {
				try {
					if (session.closed.get() || !session.ready || System.currentTimeMillis() - createdAt > 8000L) {
						return;
					}
					Messages.SeedMapTile tile = compute(server, session, req, dim, source, randomState);
					sendTile(server, session, tile);
				} catch (Throwable t) {
					LOGGER.warn("Carte seed : echec du calcul ({}, {}): {}", req.dimension(), req.requestId(), t.toString());
					sendTile(server, session, unavailable(req));
				}
			});
		}
	}

	private Messages.SeedMapTile compute(LocalServer server, LocalServer.ClientSession session,
			Messages.SeedMapRequest req, String dim, BiomeSource source, RandomState randomState) {
		Habitat habitat = habitats.get(dim);
		if (habitat == null || habitat.source != source || habitat.randomState != randomState) {
			NoiseBiomeResolver resolver = source.createResolver(
					randomState.createClimateSampler(SamplerContext.builder().enableCaches().build()));
			habitat = new Habitat(source, randomState, resolver);
			habitats.put(dim, habitat);
		}
		return buildTile(habitat.resolver, req.requestId(), dim, req.quartX(), req.quartZ(),
				req.quartY(), req.size());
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
				req.quartY(), req.size(), Protocol.SEED_MAP_UNAVAILABLE, List.of(), new byte[0]);
	}

	/**
	 * Echantillonne une tuile size x size quarts avec le vrai resolveur de biomes de Minecraft.
	 * Indices row-major (z * size + x), 1 octet par quart, palette <= 256 entrees colorisees.
	 */
	public static Messages.SeedMapTile buildTile(NoiseBiomeResolver resolver, int requestId, String dimension,
			int quartX, int quartZ, int quartY, int size) {
		int n = size * size;
		byte[] indices = new byte[n];
		List<Messages.BiomeEntry> palette = new ArrayList<>();
		Map<Identifier, Integer> index = new HashMap<>();
		for (int j = 0; j < size; j++) {
			int qz = quartZ + j;
			for (int i = 0; i < size; i++) {
				Holder<Biome> holder = resolver.getNoiseBiome(quartX + i, quartY, qz);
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
				List.copyOf(palette), indices);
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
