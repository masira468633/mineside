package com.masira.mineside.client;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Predicate;

import com.masira.mineside.protocol.Messages;
import com.masira.mineside.protocol.Protocol;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.WorldData;

/**
 * Collecte l'état du jeu côté client (thread de rendu) et l'envoie aux téléphones abonnés.
 * Les rappels de {@link LocalServer} arrivent de threads réseau : ils ne font qu'empiler des demandes,
 * traitées au tick suivant. Budget : quelques dizaines d'octets par tick au repos, jamais de blocage.
 */
final class GameCollector implements LocalServer.Listener {
	private static final long WORLD_HEARTBEAT_MS = 250L;
	private static final long INVENTORY_POLL_MS = 100L;
	private static final long ENTITIES_PUSH_MS = 250L;
	private static final long MARKS_PUSH_MS = 4000L;
	private static final double ENTITY_RADIUS = 64.0;
	private static final int SLOT_COUNT = Protocol.INVENTORY_SLOTS;
	private static final int MAX_EFFECTS = 64;
	private static final int MAX_NAME_CHARS = 128;
	private static final int MAX_CHAT_CHARS = 256;
	private static final int MARK_SCAN_RADIUS = 6;
	private static final int MAX_AUTO_MARKS = Messages.AutoMarks.MAX_MARKS - 8;
	private static final Predicate<BlockState> STRUCTURE_PREDICATE = state ->
			state.is(Blocks.NETHER_PORTAL) || state.is(Blocks.LODESTONE) || state.is(Blocks.RESPAWN_ANCHOR)
					|| state.getBlock() instanceof BedBlock;
	private static final int[][] SCAN_OFFSETS = buildScanOffsets();

	private record PendingSync(LocalServer.ClientSession session, int flags) {
	}

	private static final int TICK_SAMPLES = 1200; // ~60 s à 20 t/t

	private final ModConfig config;
	private final ConcurrentLinkedQueue<PendingSync> pending = new ConcurrentLinkedQueue<>();
	private final ConcurrentLinkedQueue<String> pendingChat = new ConcurrentLinkedQueue<>();
	private final List<Messages.Slot> sentSlots = new ArrayList<>(SLOT_COUNT);
	private final java.util.Set<LocalServer.ClientSession> inventorySynced = java.util.Collections
			.newSetFromMap(new java.util.IdentityHashMap<>());
	private final ChunkExtractor map = new ChunkExtractor();
	private final SeedMapService seedMap = new SeedMapService();
	private final SeedStructureService seedStructures = new SeedStructureService();
	private final SeedTerrainService seedTerrain = new SeedTerrainService();
	private final SeedReliefService seedRelief = new SeedReliefService();
	private final SeedSearchService seedSearch = new SeedSearchService(seedStructures);
	private final long[] tickNanos = new long[TICK_SAMPLES];
	private final Map<String, Map<String, Messages.MarkEntry>> autoMarks = new HashMap<>();
	private final Map<String, Integer> markScanCursors = new HashMap<>();
	private int tickIndex;
	private int tickSamples;

	private LocalServer server;
	private boolean inGame;
	private boolean slotsReady;
	private boolean wasDead;
	private volatile boolean marksDirty;
	private int syncId;
	private long lastWorldAt;
	private long lastPlayerAt;
	private long lastInventoryAt;
	private long lastEntitiesAt;
	private long lastMarksAt;
	private volatile String worldLabel = "";
	private volatile String currentWorldKey = "";
	private String seedWorldKey = "";
	private long seedValue;

	private static int[][] buildScanOffsets() {
		List<int[]> offsets = new ArrayList<>();
		for (int dz = -MARK_SCAN_RADIUS; dz <= MARK_SCAN_RADIUS; dz++) {
			for (int dx = -MARK_SCAN_RADIUS; dx <= MARK_SCAN_RADIUS; dx++) {
				if (dx * dx + dz * dz <= MARK_SCAN_RADIUS * MARK_SCAN_RADIUS) {
					offsets.add(new int[] {dx, dz, dx * dx + dz * dz});
				}
			}
		}
		offsets.sort((a, b) -> Integer.compare(a[2], b[2]));
		int[][] out = new int[offsets.size()][];
		for (int i = 0; i < out.length; i++) {
			out[i] = new int[] {offsets.get(i)[0], offsets.get(i)[1]};
		}
		return out;
	}

	GameCollector(ModConfig config) {
		this.config = config;
	}

	void attach(LocalServer server) {
		this.server = server;
	}

	boolean inGame() {
		return inGame;
	}

	String worldLabel() {
		return worldLabel;
	}

	// ------------------------------------------------------------ rappels réseau

	@Override
	public void onSessionReady(LocalServer.ClientSession session) {
		pending.add(new PendingSync(session, Protocol.SYNC_WORLD | Protocol.SYNC_PLAYER | Protocol.SYNC_INVENTORY));
		marksDirty = true;
		MineSideClient.LOGGER.info("Téléphone prêt: {} ({})", session.deviceName, session.shortId());
	}

	@Override
	public void onSubscriptions(LocalServer.ClientSession session, Messages.Subscriptions subscriptions) {
		// Les abonnements assainis sont déjà stockés dans session.subscriptions.
	}

	@Override
	public void onRequestSync(LocalServer.ClientSession session, int flags) {
		int wanted = flags & (Protocol.SYNC_WORLD | Protocol.SYNC_PLAYER | Protocol.SYNC_INVENTORY
				| Protocol.SYNC_MAP);
		if (wanted == 0) {
			wanted = Protocol.SYNC_PLAYER;
		}
		// Tout est traite sur le thread client au tick suivant (y compris la carte).
		pending.add(new PendingSync(session, wanted));
	}

	@Override
	public void onSendChat(LocalServer.ClientSession session, String text) {
		if (text == null) {
			return;
		}
		String clean = text.replace('\n', ' ').replace('\r', ' ').trim();
		if (clean.isEmpty() || clean.length() > MAX_CHAT_CHARS || clean.startsWith("/")) {
			return;
		}
		// File de chat bornee : au-dela, on ignore le message (jamais de spam en rafale).
		if (pendingChat.size() < 8) {
			pendingChat.offer(clean);
		}
	}

	@Override
	public void onSeedMapRequest(LocalServer.ClientSession session, Messages.SeedMapRequest request) {
		seedMap.submit(server, session, request);
	}

	@Override
	public void onSeedStructuresRequest(LocalServer.ClientSession session, Messages.SeedStructuresRequest request) {
		seedStructures.submit(server, session, request);
	}

	@Override
	public void onSeedTerrainRequest(LocalServer.ClientSession session, Messages.SeedTerrainRequest request) {
		seedTerrain.submit(server, session, request);
	}

	@Override
	public void onSeedReliefRequest(LocalServer.ClientSession session, Messages.SeedReliefRequest request) {
		seedRelief.submit(server, session, request);
	}

	@Override
	public void onSeedSearchRequest(LocalServer.ClientSession session, Messages.SeedSearchRequest request) {
		seedSearch.submit(server, session, request);
	}

	@Override
	public void onSessionClosed(LocalServer.ClientSession session) {
		pending.removeIf(p -> p.session() == session);
		inventorySynced.remove(session);
		map.onSessionClosed(session);
	}

	ChunkExtractor mapStats() {
		return map;
	}

	// ------------------------------------------------------------ mesure de coût

	void tick(Minecraft mc) {
		long start = System.nanoTime();
		try {
			tickInternal(mc);
		} finally {
			tickNanos[tickIndex] = System.nanoTime() - start;
			tickIndex = (tickIndex + 1) % TICK_SAMPLES;
			if (tickSamples < TICK_SAMPLES) {
				tickSamples++;
			}
		}
	}

	double avgTickMs() {
		if (tickSamples == 0) {
			return 0.0;
		}
		long sum = 0L;
		for (int i = 0; i < tickSamples; i++) {
			sum += tickNanos[i];
		}
		return sum / (double) tickSamples / 1_000_000.0;
	}

	double maxTickMs() {
		long max = 0L;
		for (int i = 0; i < tickSamples; i++) {
			if (tickNanos[i] > max) {
				max = tickNanos[i];
			}
		}
		return max / 1_000_000.0;
	}

	int tickSampleCount() {
		return tickSamples;
	}

	// ------------------------------------------------------------ boucle de jeu (thread client)

	private void tickInternal(Minecraft mc) {
		if (server == null || !server.isRunning()) {
			return;
		}
		// Carte seed : les demandes en attente sont resolues ici (thread client) puis calculees hors tick.
		seedMap.tick(mc);
		seedStructures.tick(mc);
		seedTerrain.tick(mc);
		seedRelief.tick(mc);
		seedSearch.tick(mc);
		LocalPlayer player = mc.player;
		ClientLevel level = mc.level;
		if (player == null || level == null) {
			if (inGame) {
				reset();
			}
			pending.clear();
			return;
		}
		long now = System.currentTimeMillis();
		if (!inGame) {
			inGame = true;
			slotsReady = false;
			sentSlots.clear();
			wasDead = false;
			lastWorldAt = 0L;
			lastPlayerAt = 0L;
			lastInventoryAt = 0L;
			lastEntitiesAt = 0L;
			lastMarksAt = 0L;
		}
		// Chat du téléphone -> chat Minecraft (toujours sur le thread client), un message par tick.
		String chat = pendingChat.poll();
		if (chat != null) {
			boolean remote = mc.getSingleplayerServer() == null;
			if (!remote || config.allowRemoteChat) {
				try {
					if (mc.player != null && mc.player.connection != null) {
						mc.player.connection.sendChat(chat);
					}
				} catch (Throwable ignored) {
					// chat indisponible (déconnexion en cours)
				}
			}
		}
		List<LocalServer.ClientSession> sessions = server.readySessions();

		// Demandes explicites : nouvelle session prête ou REQUEST_SYNC du téléphone.
		PendingSync request;
		while ((request = pending.poll()) != null) {
			LocalServer.ClientSession session = request.session();
			if (session.closed.get() || !session.ready) {
				continue;
			}
			int flags = request.flags();
			if ((flags & Protocol.SYNC_MAP) != 0) {
				map.onRequestMap(session);
			}
			if ((flags & Protocol.SYNC_WORLD) != 0) {
				server.send(session, Protocol.WORLD_STATE, LocalServer.encode(buildWorld(mc, level, player)));
				lastWorldAt = now;
			}
			if ((flags & Protocol.SYNC_PLAYER) != 0) {
				server.send(session, Protocol.PLAYER_STATE, LocalServer.encode(buildPlayer(level, player)));
				lastPlayerAt = now;
			}
			if ((flags & Protocol.SYNC_INVENTORY) != 0 && session.subscriptions.inventoryEnabled()) {
				resyncInventory(sessions, player);
				lastInventoryAt = now;
			}
		}
		if (sessions.isEmpty()) {
			return;
		}
		// Inventaire : chaque session doit recevoir un INVENTORY_FULL a sa premiere activation.
		inventorySynced.removeIf(s -> s.closed.get() || !s.subscriptions.inventoryEnabled());
		boolean inventoryMissing = false;
		for (LocalServer.ClientSession session : sessions) {
			if (session.subscriptions.inventoryEnabled() && !inventorySynced.contains(session)) {
				inventoryMissing = true;
				break;
			}
		}
		if (inventoryMissing) {
			resyncInventory(sessions, player);
		}

		int rate = effectiveRate(sessions);
		if (now - lastWorldAt >= WORLD_HEARTBEAT_MS) {
			byte[] payload = LocalServer.encode(buildWorld(mc, level, player));
			for (LocalServer.ClientSession session : sessions) {
				server.send(session, Protocol.WORLD_STATE, payload);
			}
			lastWorldAt = now;
		}
		if (now - lastPlayerAt >= 1000L / rate) {
			byte[] payload = LocalServer.encode(buildPlayer(level, player));
			for (LocalServer.ClientSession session : sessions) {
				server.send(session, Protocol.PLAYER_STATE, payload);
			}
			lastPlayerAt = now;
		}
		if (now - lastInventoryAt >= INVENTORY_POLL_MS) {
			pollInventory(sessions, player);
			lastInventoryAt = now;
		}
		if (now - lastEntitiesAt >= ENTITIES_PUSH_MS) {
			boolean anyEntities = false;
			for (LocalServer.ClientSession session : sessions) {
				if (session.subscriptions.entitiesEnabled()) {
					anyEntities = true;
					break;
				}
			}
			if (anyEntities) {
				byte[] payload = LocalServer.encode(buildEntities(level, player));
				for (LocalServer.ClientSession session : sessions) {
					if (session.subscriptions.entitiesEnabled()) {
						server.send(session, Protocol.ENTITIES, payload);
					}
				}
			}
			lastEntitiesAt = now;
		}
		String dimension = level.dimension().identifier().toString();
		// Points automatiques : mort du joueur, lit/ancre, portails, bannières, magnétites.
		trackDeath(player, currentWorldKey, dimension);
		scanMarks(level, player, currentWorldKey, dimension);
		if (marksDirty || now - lastMarksAt >= MARKS_PUSH_MS) {
			sendAutoMarks(sessions, currentWorldKey, dimension);
			lastMarksAt = now;
			marksDirty = false;
		}
		if (config.mapStreaming == 1) {
			boolean skyAccess = seesSky(level, player);
			map.tick(level, player, sessions, server, currentWorldKey, dimension, skyAccess);
		}
	}

	private void reset() {
		inGame = false;
		slotsReady = false;
		sentSlots.clear();
		inventorySynced.clear();
		seedWorldKey = "";
		worldLabel = "";
		syncId++;
	}

	private int effectiveRate(List<LocalServer.ClientSession> sessions) {
		int rate = config.stateRateHz;
		for (LocalServer.ClientSession session : sessions) {
			rate = Math.min(rate, session.subscriptions.stateRateHz());
		}
		return Math.max(1, Math.min(10, rate));
	}

	// ------------------------------------------------------------ inventaire

	private void resyncInventory(List<LocalServer.ClientSession> sessions, LocalPlayer player) {
		syncId++;
		sentSlots.clear();
		for (int i = 0; i < SLOT_COUNT; i++) {
			sentSlots.add(buildSlot(i, player.getInventory().getItem(i)));
		}
		byte[] payload = LocalServer.encode(new Messages.InventoryFull(syncId, List.copyOf(sentSlots)));
		slotsReady = true;
		for (LocalServer.ClientSession session : sessions) {
			if (session.subscriptions.inventoryEnabled()) {
				server.send(session, Protocol.INVENTORY_FULL, payload);
				inventorySynced.add(session);
			}
		}
	}

	private void pollInventory(List<LocalServer.ClientSession> sessions, LocalPlayer player) {
		boolean any = false;
		for (LocalServer.ClientSession session : sessions) {
			if (session.subscriptions.inventoryEnabled()) {
				any = true;
				break;
			}
		}
		if (!any) {
			return;
		}
		if (!slotsReady) {
			resyncInventory(sessions, player);
			return;
		}
		for (int i = 0; i < SLOT_COUNT; i++) {
			Messages.Slot fresh = buildSlot(i, player.getInventory().getItem(i));
			if (fresh.equals(sentSlots.get(i))) {
				continue;
			}
			sentSlots.set(i, fresh);
			byte[] payload = LocalServer.encode(new Messages.InventorySlot(syncId, fresh));
			for (LocalServer.ClientSession session : sessions) {
				if (session.subscriptions.inventoryEnabled()) {
					server.send(session, Protocol.INVENTORY_SLOT, payload);
				}
			}
		}
	}

	private static Messages.Slot buildSlot(int index, ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return new Messages.Slot(index, "", 0, 0, 0, 0, "");
		}
		Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
		String itemId = id != null ? id.toString() : "minecraft:air";
		int count = clamp(stack.getCount(), 0, 255);
		boolean damageable = stack.isDamageableItem();
		int damage = damageable ? clamp(stack.getDamageValue(), 0, 32767) : 0;
		int maxDamage = damageable ? clamp(stack.getMaxDamage(), 0, 32767) : 0;
		int flags = 0;
		if (stack.isEnchanted()) {
			flags |= Protocol.SLOT_ENCHANTED;
		}
		String customName = "";
		if (stack.getCustomName() != null) {
			flags |= Protocol.SLOT_CUSTOM_NAME;
			customName = truncate(stack.getHoverName().getString(), MAX_NAME_CHARS);
		}
		return new Messages.Slot(index, itemId, count, damage, maxDamage, flags, customName);
	}

	// ------------------------------------------------------------ monde / joueur

	private Messages.WorldState buildWorld(Minecraft mc, ClientLevel level, LocalPlayer player) {
		String worldKey;
		String worldName;
		String serverAddress;
		if (mc.hasSingleplayerServer()) {
			String levelName = "";
			try {
				IntegratedServer integrated = mc.getSingleplayerServer();
				if (integrated != null) {
					WorldData data = integrated.getWorldData();
					if (data != null && data.getLevelName() != null) {
						levelName = data.getLevelName();
					}
				}
			} catch (Throwable ignored) {
				// serveur intégré pas encore prêt : nom de repli
			}
			if (levelName.isBlank()) {
				levelName = "Monde solo";
			}
			worldName = truncate(levelName, MAX_NAME_CHARS);
			worldKey = "sp-" + shortHash(levelName);
			serverAddress = "";
		} else {
			ServerData serverData = mc.getCurrentServer();
			if (serverData != null) {
				serverAddress = serverData.ip == null ? "" : truncate(serverData.ip, MAX_NAME_CHARS);
				String name = serverData.name == null || serverData.name.isBlank() ? serverAddress : serverData.name;
				worldName = truncate(name, MAX_NAME_CHARS);
				worldKey = "mp-" + shortHash(serverAddress.toLowerCase(Locale.ROOT));
			} else {
				serverAddress = "";
				worldName = "Monde";
				worldKey = "sp-inconnu";
			}
		}

		String dimension = level.dimension().identifier().toString();
		long dayTime = level.getOverworldClockTime();
		long gameTime = level.getGameTime();
		String biome = "";
		try {
			BlockPos pos = player.blockPosition();
			Holder<Biome> holder = level.getBiome(pos);
			biome = holder.unwrapKey().map(key -> key.identifier().toString()).orElse("");
		} catch (Throwable ignored) {
			// biome indisponible (chunk en cours de chargement)
		}
		int flags = 0;
		if (level.isRaining()) {
			flags |= Protocol.WORLD_RAIN;
		}
		if (level.isThundering()) {
			flags |= Protocol.WORLD_THUNDER;
		}
		long dayTicks = ((dayTime % 24000L) + 24000L) % 24000L;
		if (dayTicks < 13000L) {
			flags |= Protocol.WORLD_DAY;
		}
		int difficulty = 2;
		try {
			LevelData data = level.getLevelData();
			if (data != null && data.getDifficulty() != null) {
				difficulty = data.getDifficulty().getId() & 0xFF;
			}
		} catch (Throwable ignored) {
			// difficulté indisponible : normale par défaut
		}
		worldLabel = worldName + " · " + dimension;
		currentWorldKey = worldKey;
		long seed = 0L;
		if (mc.hasSingleplayerServer()) {
			if (!worldKey.equals(seedWorldKey)) {
				try {
					IntegratedServer integrated = mc.getSingleplayerServer();
					if (integrated != null) {
						// WorldGenSettings du serveur integre : pas d'acces au ServerLevel hors de son thread.
						seed = integrated.getWorldGenSettings().options().seed();
					}
				} catch (Throwable ignored) {
					// graine indisponible
				}
				seedValue = seed;
				seedWorldKey = worldKey;
			}
			seed = seedValue;
		}
		return new Messages.WorldState(worldKey, worldName, serverAddress, dimension, dayTime, gameTime, biome, flags,
				difficulty, level.getSeaLevel(), seed);
	}

	private void trackDeath(LocalPlayer player, String worldKey, String dimension) {
		boolean dead = player.isDeadOrDying() || player.getHealth() <= 0.0f;
		if (dead && !wasDead && !worldKey.isBlank()) {
			String storeKey = worldKey + "|" + dimension;
			Map<String, Messages.MarkEntry> store = autoMarks.computeIfAbsent(storeKey, k -> new LinkedHashMap<>());
			int deaths = 0;
			for (Messages.MarkEntry m : store.values()) {
				if (m.kind() == Protocol.MARK_DEATH) {
					deaths++;
				}
			}
			double x = player.getX();
			double y = player.getY();
			double z = player.getZ();
			String key = "d#" + Math.floorDiv((int) Math.floor(x), 4) + "," + Math.floorDiv((int) Math.floor(y), 4)
					+ "," + Math.floorDiv((int) Math.floor(z), 4);
			if (!store.containsKey(key)) {
				putMark(store, key, new Messages.MarkEntry(Protocol.MARK_DEATH, x, y, z, "Mort " + (deaths + 1)));
			}
		}
		wasDead = dead;
	}

	private void putMark(Map<String, Messages.MarkEntry> store, String key, Messages.MarkEntry mark) {
		if (store.containsKey(key)) {
			return;
		}
		while (store.size() >= MAX_AUTO_MARKS) {
			var it = store.entrySet().iterator();
			if (it.hasNext()) {
				it.next();
				it.remove();
			} else {
				break;
			}
		}
		store.put(key, mark);
		marksDirty = true;
	}

	/** Scanne un chunk chargé par tick (rayon 6 chunks) : bannières, portails, magnétites, lits/ancres. */
	private void scanMarks(ClientLevel level, LocalPlayer player, String worldKey, String dimension) {
		if (worldKey.isBlank()) {
			return;
		}
		int pcx = Math.floorDiv((int) Math.floor(player.getX()), 16);
		int pcz = Math.floorDiv((int) Math.floor(player.getZ()), 16);
		String storeKey = worldKey + "|" + dimension;
		int cursor = markScanCursors.getOrDefault(storeKey, 0);
		markScanCursors.put(storeKey, cursor + 1);
		int[] off = SCAN_OFFSETS[Math.floorMod(cursor, SCAN_OFFSETS.length)];
		ChunkAccess access = level.getChunk(pcx + off[0], pcz + off[1], ChunkStatus.FULL, false);
		if (!(access instanceof LevelChunk chunk)) {
			return;
		}
		Map<String, Messages.MarkEntry> store = autoMarks.computeIfAbsent(storeKey, k -> new LinkedHashMap<>());
		int baseX = chunk.getPos().getMinBlockX();
		int baseZ = chunk.getPos().getMinBlockZ();
		for (BlockEntity be : chunk.getBlockEntities().values()) {
			if (be instanceof BannerBlockEntity banner) {
				BlockPos p = be.getBlockPos();
				String custom = "";
				try {
					var cn = banner.getCustomName();
					if (cn != null) {
						custom = cn.getString();
					}
				} catch (Throwable ignored) {
					// nom illisible
				}
				String name = custom.isBlank() ? "Bannière" : truncate(custom, 48);
				String key = "b#" + p.getX() + "," + p.getY() + "," + p.getZ();
				putMark(store, key, new Messages.MarkEntry(Protocol.MARK_BANNER, p.getX() + 0.5, p.getY(),
						p.getZ() + 0.5, name));
			}
		}
		LevelChunkSection[] sections = chunk.getSections();
		int minY = chunk.getMinY();
		for (int si = 0; si < sections.length; si++) {
			LevelChunkSection sec = sections[si];
			if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(STRUCTURE_PREDICATE)) {
				continue;
			}
			int baseY = minY + (si << 4);
			for (int ly = 0; ly < 16; ly++) {
				for (int lz = 0; lz < 16; lz++) {
					for (int lx = 0; lx < 16; lx++) {
						BlockState st = sec.getBlockState(lx, ly, lz);
						if (st.isAir()) {
							continue;
						}
						int wx = baseX + lx;
						int wy = baseY + ly;
						int wz = baseZ + lz;
						if (st.is(Blocks.NETHER_PORTAL)) {
							String key = "p#" + Math.floorDiv(wx, 4) + "," + Math.floorDiv(wy, 4) + ","
									+ Math.floorDiv(wz, 4);
							putMark(store, key, new Messages.MarkEntry(Protocol.MARK_PORTAL, wx + 0.5, wy, wz + 0.5,
									"Portail du Nether"));
						} else if (st.is(Blocks.LODESTONE)) {
							String key = "l#" + wx + "," + wy + "," + wz;
							putMark(store, key, new Messages.MarkEntry(Protocol.MARK_LODESTONE, wx + 0.5, wy, wz + 0.5,
									"Magnétite"));
						} else if (st.is(Blocks.RESPAWN_ANCHOR) || st.getBlock() instanceof BedBlock) {
							String key = "r#" + Math.floorDiv(wx, 4) + "," + Math.floorDiv(wy, 4) + ","
									+ Math.floorDiv(wz, 4);
							String name = st.is(Blocks.RESPAWN_ANCHOR) ? "Ancre de réapparition" : "Lit";
							putMark(store, key, new Messages.MarkEntry(Protocol.MARK_RESPAWN, wx + 0.5, wy, wz + 0.5,
									name));
						}
					}
				}
			}
		}
	}

	private void sendAutoMarks(List<LocalServer.ClientSession> sessions, String worldKey, String dimension) {
		if (worldKey.isBlank()) {
			return;
		}
		Map<String, List<Messages.MarkEntry>> byDim = new LinkedHashMap<>();
		byDim.put(dimension, new ArrayList<>());
		String prefix = worldKey + "|";
		for (Map.Entry<String, Map<String, Messages.MarkEntry>> e : autoMarks.entrySet()) {
			if (!e.getKey().startsWith(prefix)) {
				continue;
			}
			String dim = e.getKey().substring(prefix.length());
			byDim.computeIfAbsent(dim, k -> new ArrayList<>()).addAll(e.getValue().values());
		}
		for (Map.Entry<String, List<Messages.MarkEntry>> e : byDim.entrySet()) {
			byte[] payload = LocalServer.encode(new Messages.AutoMarks(e.getKey(), List.copyOf(e.getValue())));
			for (LocalServer.ClientSession session : sessions) {
				server.send(session, Protocol.AUTO_MARKS, payload);
			}
		}
	}

	private static boolean seesSky(ClientLevel level, LocalPlayer player) {
		try {
			return level.canSeeSky(BlockPos.containing(player.getX(), player.getEyeY(), player.getZ()));
		} catch (Throwable ignored) {
			return true;
		}
	}

	private Messages.Entities buildEntities(ClientLevel level, LocalPlayer player) {
		List<Messages.EntityEntry> list = new ArrayList<>();
		List<Messages.EntityExtra> extras = new ArrayList<>();
		String dimension = level.dimension().identifier().toString();
		double px = player.getX();
		double pz = player.getZ();
		double maxDist2 = ENTITY_RADIUS * ENTITY_RADIUS;
		for (Entity entity : level.entitiesForRendering()) {
			if (entity == null || entity == player || !entity.isAlive()) {
				continue;
			}
			double ex = entity.getX();
			double ez = entity.getZ();
			double dx = ex - px;
			double dz = ez - pz;
			if (dx * dx + dz * dz > maxDist2) {
				continue;
			}
			boolean isPlayer = entity instanceof Player;
			boolean isItem = entity instanceof ItemEntity;
			if (!isPlayer && !isItem && !(entity instanceof LivingEntity)) {
				continue;
			}
			Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
			String typeId = id != null ? id.toString() : "minecraft:unknown";
			int flags = 0;
			if (isPlayer) {
				flags |= Protocol.ENTITY_PLAYER;
			} else if (isItem) {
				flags |= Protocol.ENTITY_ITEM;
			} else if (entity instanceof Enemy) {
				flags |= Protocol.ENTITY_HOSTILE;
			} else {
				flags |= Protocol.ENTITY_PASSIVE;
			}
			if (typeId.contains("wither") || typeId.contains("ender_dragon") || typeId.contains("warden")) {
				flags |= Protocol.ENTITY_BOSS;
			}
			String name = isPlayer ? truncate(entity.getName().getString(), 48) : "";
			int teamColor = 0xFFFFFF;
			try {
				teamColor = entity.getTeamColor() & 0xFFFFFF;
			} catch (Throwable ignored) {
				// couleur d'équipe indisponible
			}
			String detail = "";
			if (isItem) {
				ItemStack stack = ((ItemEntity) entity).getItem();
				if (stack != null && !stack.isEmpty()) {
					Identifier itemKey = BuiltInRegistries.ITEM.getKey(stack.getItem());
					if (itemKey != null) {
						detail = itemKey.toString();
					}
				}
			}
			list.add(new Messages.EntityEntry(entity.getId(), ex, entity.getY(), ez, typeId, flags, name));
			extras.add(new Messages.EntityExtra(teamColor, detail));
			if (list.size() >= Messages.Entities.MAX_ENTITIES) {
				break;
			}
		}
		return new Messages.Entities(dimension, List.copyOf(list), List.copyOf(extras));
	}

	private static Messages.PlayerState buildPlayer(ClientLevel level, LocalPlayer player) {
		int flags = 0;
		if (player.isSprinting()) {
			flags |= Protocol.PLAYER_SPRINTING;
		}
		if (player.isCrouching()) {
			flags |= Protocol.PLAYER_SNEAKING;
		}
		var abilities = player.getAbilities();
		if (abilities.flying) {
			flags |= Protocol.PLAYER_FLYING;
		}
		if (player.onGround()) {
			flags |= Protocol.PLAYER_ON_GROUND;
		}
		if (player.isInWater()) {
			flags |= Protocol.PLAYER_IN_WATER;
		}
		if (player.isCreative()) {
			flags |= Protocol.PLAYER_CREATIVE;
		}
		if (player.isSpectator()) {
			flags |= Protocol.PLAYER_SPECTATOR;
		}
		if (abilities.invulnerable) {
			flags |= Protocol.PLAYER_INVULNERABLE;
		}

		var food = player.getFoodData();
		List<Messages.Effect> effects = new ArrayList<>();
		for (MobEffectInstance instance : player.getActiveEffects()) {
			if (effects.size() >= MAX_EFFECTS) {
				break;
			}
			Identifier id = BuiltInRegistries.MOB_EFFECT.getKey(instance.getEffect().value());
			if (id == null) {
				continue;
			}
			effects.add(new Messages.Effect(id.toString(), clamp(instance.getAmplifier(), 0, 255),
					instance.getDuration()));
		}
		return new Messages.PlayerState(flags, player.getX(), player.getY(), player.getZ(), player.getYRot(),
				player.getXRot(), player.getHealth(), player.getMaxHealth(), player.getAbsorptionAmount(),
				clamp(food.getFoodLevel(), 0, 255), food.getSaturationLevel(), clamp(player.getArmorValue(), 0, 255),
				player.experienceLevel, player.experienceProgress, clamp(player.getAirSupply(), 0, 65535),
				List.copyOf(effects), seesSky(level, player) ? 1 : 0);
	}

	// ------------------------------------------------------------ utilitaires

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	private static String truncate(String value, int maxChars) {
		if (value == null) {
			return "";
		}
		return value.length() <= maxChars ? value : value.substring(0, maxChars);
	}

	private static String shortHash(String value) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder(16);
			for (int i = 0; i < 8; i++) {
				sb.append(String.format(Locale.ROOT, "%02x", digest[i]));
			}
			return sb.toString();
		} catch (Exception e) {
			return Integer.toHexString(value.hashCode());
		}
	}
}
