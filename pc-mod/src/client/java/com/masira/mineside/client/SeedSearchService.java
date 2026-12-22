package com.masira.mineside.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

/**
 * Recherches avancees de la carte seed, calculees cote PC depuis la graine reelle :
 * structure/biome le plus proche, combinaison de deux structures proches, conditions de terrain
 * (biome precis + relief relativement plat). Un worker unique, timeout long, resultats caches.
 */
final class SeedSearchService {
	private static final Logger LOGGER = LoggerFactory.getLogger("mineside");
	private static final long TIMEOUT_MS = 20000L;
	private static final int MAX_CACHE = 64;
	private static final int QUART_Y = 16;
	private static final int SEA_LEVEL = 63;
	private static final int MAX_STRUCT_CELLS = 2400;
	private static final int MAX_TERRAIN_CANDIDATES = 30000;
	private static final long WORK_BUDGET_MS = 16000L;

	private record Pending(LocalServer server, LocalServer.ClientSession session, Messages.SeedSearchRequest request,
			long createdAt) {
	}

	private record Key(String dimension, int kind, int originX, int originZ, int maxRadius, String primary,
			String secondary, int maxDistance, int minRadius, int randomId) {
	}

	private record Hit(Messages.StructureEntry entry, int distance) {
	}

	private final SeedStructureService structures;
	private final ConcurrentLinkedQueue<Pending> queue = new ConcurrentLinkedQueue<>();
	private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
			new ArrayBlockingQueue<>(16), r -> {
				Thread t = new Thread(r, "mineside-seedsearch");
				t.setDaemon(true);
				return t;
			}, new ThreadPoolExecutor.AbortPolicy());
	private final Map<Key, Messages.SeedSearch> cache = new LinkedHashMap<>(32, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Key, Messages.SeedSearch> eldest) {
			return size() > MAX_CACHE;
		}
	};
	private volatile long lastServerId = 0L;

	SeedSearchService(SeedStructureService structures) {
		this.structures = structures;
	}

	void submit(LocalServer server, LocalServer.ClientSession session, Messages.SeedSearchRequest request) {
		if (request == null || session == null) {
			return;
		}
		if (queue.size() >= 8 || executor.getQueue().size() + executor.getActiveCount() >= 8) {
			send(server, session, unavailable(request, "Trop de recherches en cours, reessaie dans un instant"));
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
			Messages.SeedSearchRequest req = p.request();
			ServerLevel level = resolveLevel(integrated, req.dimension());
			if (level == null) {
				send(p.server(), session, unavailable(req, "Dimension indisponible"));
				continue;
			}
			final LocalServer server = p.server();
			final long createdAt = p.createdAt();
			try {
				executor.execute(() -> {
					try {
						if (session.closed.get() || !session.ready) {
							return;
						}
						Messages.SeedSearch out = compute(level, req, createdAt + WORK_BUDGET_MS);
						send(server, session, out);
					} catch (Throwable t) {
						LOGGER.warn("Carte seed : echec recherche ({}, {}): {}", req.kind(), req.dimension(),
								t.toString());
						send(server, session, unavailable(req, "Recherche impossible"));
					}
				});
			} catch (java.util.concurrent.RejectedExecutionException e) {
				send(server, session, unavailable(req, "Recherche annulee : file pleine"));
			}
		}
	}

	private Messages.SeedSearch compute(ServerLevel level, Messages.SeedSearchRequest req, long deadline) {
		String dim = level.dimension().identifier().toString();
		long seed = level.getChunkSource().getGeneratorState().getLevelSeed();
		Key key = new Key(dim, req.kind(), req.originX(), req.originZ(), req.maxRadius(), req.primary(),
				req.secondary(), req.maxDistance(), req.minRadius(),
				System.identityHashCode(level.getChunkSource().randomState()) ^ (int) seed);
		synchronized (cache) {
			Messages.SeedSearch cached = cache.get(key);
			if (cached != null) {
				return new Messages.SeedSearch(req.requestId(), cached.kind(), cached.flags(), cached.message(),
						cached.results());
			}
		}
		Messages.SeedSearch built = switch (req.kind()) {
			case Protocol.SEED_SEARCH_NEAREST_STRUCTURE -> nearestStructure(level, req, deadline);
			case Protocol.SEED_SEARCH_NEAREST_BIOME -> nearestBiome(level, req, deadline);
			case Protocol.SEED_SEARCH_STRUCTURE_COMBO -> structureCombo(level, req, deadline);
			case Protocol.SEED_SEARCH_TERRAIN -> terrainCondition(level, req, deadline);
			default -> unavailable(req, "Type de recherche inconnu");
		};
		if (built.flags() == 0) {
			synchronized (cache) {
				cache.put(key, built);
			}
		}
		return new Messages.SeedSearch(req.requestId(), built.kind(), built.flags(), built.message(),
				built.results());
	}

	// ------------------------------------------------------------ structure la plus proche

	private Messages.SeedSearch nearestStructure(ServerLevel level, Messages.SeedSearchRequest req, long deadline) {
		String filter = normalize(req.primary());
		if (filter.isEmpty()) {
			return result(req, "Structure requise", List.of());
		}
		int ox = req.originX(), oz = req.originZ();
		int radius = req.maxRadius();
		int cell = Protocol.SEED_STRUCTURE_CELL_BLOCKS;
		int ocx = Math.floorDiv(ox, cell), ocz = Math.floorDiv(oz, cell);
		int maxRing = Math.min(48, (radius + cell - 1) / cell);
		Messages.StructureEntry best = null;
		double bestDist = Double.MAX_VALUE;
		int evaluated = 0;
		boolean limited = false;
		outer:
		for (int r = 0; r <= maxRing; r++) {
			for (int dz = -r; dz <= r; dz++) {
				for (int dx = -r; dx <= r; dx++) {
					if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
						continue;
					}
					if (evaluated >= MAX_STRUCT_CELLS || System.currentTimeMillis() > deadline) {
						limited = true;
						break outer;
					}
					evaluated++;
					for (Messages.StructureEntry e : structures.cellStructures(level, ocx + dx, ocz + dz)) {
						if (!matchesId(e.id(), filter)) {
							continue;
						}
						double d = Math.hypot((double) e.locateX() - ox, (double) e.locateZ() - oz);
						if (d <= radius && d < bestDist) {
							bestDist = d;
							best = e;
						}
					}
				}
			}
			if (best != null && (r * (long) cell - (cell - 1)) > bestDist) {
				break;
			}
		}
		if (best == null) {
			return result(req, limited
					? "Recherche partielle (limite atteinte) : aucune structure trouvee jusque-la, reduis le rayon"
					: "Aucune structure trouvee dans le rayon", List.of());
		}
		return result(req, limited ? "Resultat partiel : la recherche s'est arretee avant la fin du rayon" : "",
				List.of(new Messages.SearchResult(best.locateX(), best.locateZ(), 0, 0,
						(int) Math.round(bestDist), best.id(), "", 0)));
	}

	// ------------------------------------------------------------ biome le plus proche

	private Messages.SeedSearch nearestBiome(ServerLevel level, Messages.SeedSearchRequest req, long deadline) {
		String filter = normalize(req.primary());
		if (filter.isEmpty()) {
			return result(req, "Biome requis", List.of());
		}
		int ox = req.originX(), oz = req.originZ();
		int radius = req.maxRadius();
		int step = Math.max(32, ((radius + 79) / 80 + 3) / 4 * 4);
		int fineStep = 4;
		int qr = Math.max(1, step / 8);
		int reach = qr * fineStep;
		int maxRing = Math.max(1, (radius + reach) / step + 1);
		ChunkGenerator generator = level.getChunkSource().getGenerator();
		BiomeSource source = generator.getBiomeSource();
		RandomState randomState = level.getChunkSource().randomState();
		SamplerContext ctx = SamplerContext.builder().enableCaches().build();
		int bestX = 0, bestZ = 0;
		String bestId = null;
		double bestDist = Double.MAX_VALUE;
		boolean timedOut = false;
		try {
			NoiseBiomeResolver resolver = source.createResolver(randomState.createClimateSampler(ctx));
			scan:
			for (int r = 0; r <= maxRing; r++) {
				for (int dz = -r; dz <= r; dz++) {
					if ((dz & 7) == 0 && System.currentTimeMillis() > deadline) {
						timedOut = true;
						break scan;
					}
					for (int dx = -r; dx <= r; dx++) {
						if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
							continue;
						}
						int cbx = ox + dx * step, cbz = oz + dz * step;
						double coarseDist = Math.hypot((double) cbx - ox, (double) cbz - oz);
						// Le point affine le plus proche est a coarseDist - reach : inutile de raffiner au-dela.
						if (bestId != null && coarseDist - reach * 1.5 > bestDist) {
							continue;
						}
						String cid = biomeAt(resolver, cbx, cbz);
						if (cid == null || !matchesId(cid, filter)) {
							continue;
						}
						for (int qz = -qr; qz <= qr; qz++) {
							if (System.currentTimeMillis() > deadline) {
								timedOut = true;
								break scan;
							}
							for (int qx = -qr; qx <= qr; qx++) {
								int bx = cbx + qx * fineStep, bz = cbz + qz * fineStep;
								String id = biomeAt(resolver, bx, bz);
								if (id == null || !matchesId(id, filter)) {
									continue;
								}
								double d = Math.hypot((double) bx - ox, (double) bz - oz);
								if (d <= radius && d < bestDist) {
									bestDist = d;
									bestX = bx;
									bestZ = bz;
									bestId = id;
									if (bestDist <= 0.0) {
										break scan;
									}
								}
							}
						}
					}
				}
				// Les anneaux suivants sont a au moins (r+1)*step - reach de l'origine.
				if (bestId != null && ((r + 1L) * step - reach) >= bestDist) {
					break;
				}
			}
		} finally {
			ctx.clearCaches();
		}
		if (bestId != null) {
			return result(req, "", List.of(new Messages.SearchResult(bestX + 2, bestZ + 2, 0, 0,
					(int) Math.round(bestDist), bestId, "", 0)));
		}
		if (timedOut) {
			return result(req, "Recherche de biome interrompue (delai depasse) : reduis le rayon", List.of());
		}
		return result(req, "Aucun biome trouve dans le rayon", List.of());
	}

	private static String biomeAt(NoiseBiomeResolver resolver, int blockX, int blockZ) {
		try {
			Holder<Biome> holder = resolver.getNoiseBiome(Math.floorDiv(blockX, 4), QUART_Y, Math.floorDiv(blockZ, 4));
			return holder != null ? holder.unwrapKey().map(k -> k.identifier().toString()).orElse(null) : null;
		} catch (Throwable ignored) {
			return null;
		}
	}

	// ------------------------------------------------------------ combinaison de structures proches

	private Messages.SeedSearch structureCombo(ServerLevel level, Messages.SeedSearchRequest req, long deadline) {
		String filterA = normalize(req.primary());
		String filterB = normalize(req.secondary());
		if (filterA.isEmpty() || filterB.isEmpty()) {
			return result(req, "Deux structures requises", List.of());
		}
		int ox = req.originX(), oz = req.originZ();
		int radius = req.maxRadius();
		int maxPair = Math.max(1, req.maxDistance());
		int cell = Protocol.SEED_STRUCTURE_CELL_BLOCKS;
		int ocx = Math.floorDiv(ox, cell), ocz = Math.floorDiv(oz, cell);
		int maxRing = Math.min(48, (radius + maxPair + cell - 1) / cell);
		List<Hit> as = new ArrayList<>();
		List<Hit> bs = new ArrayList<>();
		int evaluated = 0;
		List<Messages.SearchResult> pairs = List.of();
		int bestScore = Integer.MAX_VALUE;
		boolean limited = false;
		outer:
		for (int r = 0; r <= maxRing; r++) {
			boolean changed = false;
			for (int dz = -r; dz <= r; dz++) {
				for (int dx = -r; dx <= r; dx++) {
					if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
						continue;
					}
					if (evaluated >= MAX_STRUCT_CELLS || System.currentTimeMillis() > deadline) {
						limited = true;
						break outer;
					}
					evaluated++;
					for (Messages.StructureEntry e : structures.cellStructures(level, ocx + dx, ocz + dz)) {
						double d = Math.hypot((double) e.locateX() - ox, (double) e.locateZ() - oz);
						if (matchesId(e.id(), filterA) && d <= radius) {
							as.add(new Hit(e, (int) Math.round(d)));
							changed = true;
						}
						if (matchesId(e.id(), filterB) && d <= radius + maxPair) {
							bs.add(new Hit(e, (int) Math.round(d)));
							changed = true;
						}
					}
				}
			}
			if (changed && !as.isEmpty() && !bs.isEmpty()) {
				// Produit cartesien trop grand : garder les structures les plus proches de l'origine.
				if ((long) as.size() * (long) bs.size() > 60000L) {
					as.sort(Comparator.comparingInt(Hit::distance));
					bs.sort(Comparator.comparingInt(Hit::distance));
					as = new ArrayList<>(as.subList(0, Math.min(as.size(), 300)));
					bs = new ArrayList<>(bs.subList(0, Math.min(bs.size(), 200)));
				}
				List<Messages.SearchResult> found = new ArrayList<>();
				java.util.Set<String> seen = new java.util.HashSet<>();
				int ringBest = Integer.MAX_VALUE;
				for (Hit a : as) {
					for (Hit b : bs) {
						if (sameStructure(a, b)) {
							continue;
						}
						double d = Math.hypot((double) a.entry().locateX() - b.entry().locateX(),
								(double) a.entry().locateZ() - b.entry().locateZ());
						if (d > maxPair) {
							continue;
						}
						String dedupe = a.entry().locateX() + ":" + a.entry().locateZ() + ":"
								+ b.entry().locateX() + ":" + b.entry().locateZ();
						if (!seen.add(dedupe)) {
							continue;
						}
						int score = Math.min(a.distance(), b.distance());
						ringBest = Math.min(ringBest, score);
						found.add(new Messages.SearchResult(a.entry().locateX(), a.entry().locateZ(),
								b.entry().locateX(), b.entry().locateZ(), score, a.entry().id(), b.entry().id(),
								(int) Math.round(d)));
					}
				}
				if (!found.isEmpty()) {
					found.sort(Comparator.comparingInt(Messages.SearchResult::distance)
							.thenComparingInt(Messages.SearchResult::extra));
					pairs = found.size() > 16 ? found.subList(0, 16) : found;
					bestScore = Math.min(bestScore, ringBest);
				}
			}
			// Une paire meilleure exige A ou B plus proche que bestScore ; B peut etre jusqu'a maxPair de A.
			if (bestScore != Integer.MAX_VALUE
					&& ((r + 1L) * cell) > (long) bestScore + maxPair) {
				break;
			}
		}
		if (pairs.isEmpty()) {
			return result(req, limited
					? "Recherche partielle (limite atteinte) : aucune combinaison trouvee jusque-la, reduis le rayon"
					: "Aucune combinaison trouvee dans le rayon", List.of());
		}
		return result(req, limited ? "Resultat partiel : la recherche s'est arretee avant la fin du rayon" : "",
				List.copyOf(pairs));
	}

	// ------------------------------------------------------------ conditions de terrain

	private Messages.SeedSearch terrainCondition(ServerLevel level, Messages.SeedSearchRequest req, long deadline) {
		String filter = normalize(req.primary());
		int minRadius = req.minRadius() > 0 ? req.minRadius() : 48;
		int maxDelta = req.maxDistance() > 0 ? req.maxDistance() : 5;
		int ox = req.originX(), oz = req.originZ();
		int radius = req.maxRadius();
		int step = Math.max(16, minRadius / 2);
		int maxRing = Math.max(1, radius / step);
		ChunkGenerator generator = level.getChunkSource().getGenerator();
		BiomeSource source = generator.getBiomeSource();
		RandomState randomState = level.getChunkSource().randomState();
		SamplerContext ctx = SamplerContext.builder().enableCaches().build();
		int candidates = 0;
		boolean limited = false;
		try {
			NoiseBiomeResolver resolver = source.createResolver(randomState.createClimateSampler(ctx));
			for (int r = 0; r <= maxRing; r++) {
				if (System.currentTimeMillis() > deadline) {
					limited = true;
					break;
				}
				List<Messages.SearchResult> found = new ArrayList<>();
				for (int dz = -r; dz <= r; dz++) {
					for (int dx = -r; dx <= r; dx++) {
						if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
							continue;
						}
						if (candidates++ >= MAX_TERRAIN_CANDIDATES || System.currentTimeMillis() > deadline) {
							limited = true;
							break;
						}
						int bx = ox + dx * step, bz = oz + dz * step;
						String centerBiome = biomeAt(resolver, bx, bz);
						if (centerBiome == null) {
							continue;
						}
						if (!filter.isEmpty() && !matchesId(centerBiome, filter)) {
							continue;
						}
						if (!filter.isEmpty()) {
							String c1 = biomeAt(resolver, bx - minRadius, bz - minRadius);
							String c2 = biomeAt(resolver, bx + minRadius, bz - minRadius);
							String c3 = biomeAt(resolver, bx - minRadius, bz + minRadius);
							String c4 = biomeAt(resolver, bx + minRadius, bz + minRadius);
							boolean cornersOk = c1 != null && c2 != null && c3 != null && c4 != null
									&& matchesId(c1, filter) && matchesId(c2, filter)
									&& matchesId(c3, filter) && matchesId(c4, filter);
							if (!cornersOk) {
								continue;
							}
						}
						int minH = Integer.MAX_VALUE, maxH = Integer.MIN_VALUE, centerH = 0;
						for (int j = -1; j <= 1; j++) {
							for (int i = -1; i <= 1; i++) {
								int px = bx + i * minRadius, pz = bz + j * minRadius;
								int h;
								try {
									h = generator.getFirstOccupiedHeight(px, pz, Heightmap.Types.WORLD_SURFACE_WG,
											level, randomState);
								} catch (Throwable ignored) {
									h = SEA_LEVEL;
								}
								if (i == 0 && j == 0) {
									centerH = h;
								}
								if (h < minH) {
									minH = h;
								}
								if (h > maxH) {
									maxH = h;
								}
							}
						}
						// getFirstOccupiedHeight renvoie le Y du bloc occupe le plus haut : un sommet a 63
						// (niveau de mer) est emerge, seuls les sommets sous 63 sont sous l'eau.
						if (centerH < SEA_LEVEL && !isWaterBiome(centerBiome)) {
							continue;
						}
						int delta = maxH - minH;
						if (delta > maxDelta) {
							continue;
						}
						double d = Math.hypot((double) bx - ox, (double) bz - oz);
						if (d <= radius) {
							found.add(new Messages.SearchResult(bx, bz, 0, 0, (int) Math.round(d),
									centerBiome, "", delta));
						}
					}
				}
				if (!found.isEmpty()) {
					found.sort(Comparator.comparingInt(Messages.SearchResult::distance)
							.thenComparingInt(Messages.SearchResult::extra));
					return result(req, limited ? "Resultat partiel : la recherche s'est arretee avant la fin du rayon" : "",
							found.size() > 16 ? List.copyOf(found.subList(0, 16)) : List.copyOf(found));
				}
			}
		} finally {
			ctx.clearCaches();
		}
		return result(req, limited
				? "Recherche partielle (limite atteinte) : aucun terrain trouve jusque-la, reduis le rayon"
				: "Aucun terrain correspondant dans le rayon", List.of());
	}

	// ------------------------------------------------------------ utilitaires

	private static boolean sameStructure(Hit a, Hit b) {
		if (a == b) {
			return true;
		}
		return a.entry().locateX() == b.entry().locateX() && a.entry().locateZ() == b.entry().locateZ()
				&& a.entry().id().equals(b.entry().id());
	}

	private static boolean isWaterBiome(String id) {
		String path = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
		return path.contains("ocean") || path.contains("river");
	}

	private static String normalize(String s) {
		if (s == null) {
			return "";
		}
		String f = s.trim().toLowerCase(Locale.ROOT);
		if (f.startsWith("minecraft:")) {
			f = f.substring("minecraft:".length());
		}
		return f;
	}

	static boolean matchesId(String id, String filter) {
		if (id == null) {
			return false;
		}
		if (filter == null || filter.isEmpty()) {
			return true;
		}
		String path = id.toLowerCase(Locale.ROOT);
		if (path.startsWith("minecraft:")) {
			path = path.substring("minecraft:".length());
		}
		return path.equals(filter) || path.contains(filter);
	}

	private static Messages.SeedSearch result(Messages.SeedSearchRequest req, String message,
			List<Messages.SearchResult> results) {
		return new Messages.SeedSearch(req.requestId(), req.kind(), 0, message, results);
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

	private static Messages.SeedSearch unavailable(Messages.SeedSearchRequest req, String message) {
		return new Messages.SeedSearch(req.requestId(), req.kind(), Protocol.SEED_SEARCH_UNAVAILABLE, message,
				List.of());
	}

	private static void send(LocalServer server, LocalServer.ClientSession session, Messages.SeedSearch msg) {
		if (server == null || session == null || session.closed.get() || !session.ready) {
			return;
		}
		try {
			server.sendMap(session, Protocol.SEED_SEARCH, LocalServer.encode(msg));
		} catch (Throwable ignored) {
		}
	}
}
