package com.masira.mineside.client;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;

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
	private static final double ENTITY_RADIUS = 64.0;
	private static final int SLOT_COUNT = Protocol.INVENTORY_SLOTS;
	private static final int MAX_EFFECTS = 64;
	private static final int MAX_NAME_CHARS = 128;

	private record PendingSync(LocalServer.ClientSession session, int flags) {
	}

	private static final int TICK_SAMPLES = 1200; // ~60 s à 20 t/t

	private final ModConfig config;
	private final ConcurrentLinkedQueue<PendingSync> pending = new ConcurrentLinkedQueue<>();
	private final List<Messages.Slot> sentSlots = new ArrayList<>(SLOT_COUNT);
	private final ChunkExtractor map = new ChunkExtractor();
	private final long[] tickNanos = new long[TICK_SAMPLES];
	private int tickIndex;
	private int tickSamples;

	private LocalServer server;
	private boolean inGame;
	private boolean slotsReady;
	private int syncId;
	private long lastWorldAt;
	private long lastPlayerAt;
	private long lastInventoryAt;
	private long lastEntitiesAt;
	private volatile String worldLabel = "";
	private volatile String currentWorldKey = "";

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
		MineSideClient.LOGGER.info("Téléphone prêt: {} ({})", session.deviceName, session.shortId());
	}

	@Override
	public void onSubscriptions(LocalServer.ClientSession session, Messages.Subscriptions subscriptions) {
		// Les abonnements assainis sont déjà stockés dans session.subscriptions.
	}

	@Override
	public void onRequestSync(LocalServer.ClientSession session, int flags) {
		if ((flags & Protocol.SYNC_MAP) != 0) {
			map.onRequestMap(session);
		}
		int wanted = flags & (Protocol.SYNC_WORLD | Protocol.SYNC_PLAYER | Protocol.SYNC_INVENTORY);
		if (wanted != 0 || (flags & Protocol.SYNC_MAP) == 0) {
			if (wanted == 0) {
				wanted = Protocol.SYNC_PLAYER;
			}
			pending.add(new PendingSync(session, wanted));
		}
	}

	@Override
	public void onSessionClosed(LocalServer.ClientSession session) {
		pending.removeIf(p -> p.session() == session);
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
			lastWorldAt = 0L;
			lastPlayerAt = 0L;
			lastInventoryAt = 0L;
			lastEntitiesAt = 0L;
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
			if ((flags & Protocol.SYNC_WORLD) != 0) {
				server.send(session, Protocol.WORLD_STATE, LocalServer.encode(buildWorld(mc, level, player)));
				lastWorldAt = now;
			}
			if ((flags & Protocol.SYNC_PLAYER) != 0) {
				server.send(session, Protocol.PLAYER_STATE, LocalServer.encode(buildPlayer(player)));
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

		int rate = effectiveRate(sessions);
		if (now - lastWorldAt >= WORLD_HEARTBEAT_MS) {
			byte[] payload = LocalServer.encode(buildWorld(mc, level, player));
			for (LocalServer.ClientSession session : sessions) {
				server.send(session, Protocol.WORLD_STATE, payload);
			}
			lastWorldAt = now;
		}
		if (now - lastPlayerAt >= 1000L / rate) {
			byte[] payload = LocalServer.encode(buildPlayer(player));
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
		if (config.mapStreaming == 1) {
			map.tick(level, player, sessions, server, currentWorldKey, level.dimension().identifier().toString());
		}
	}

	private void reset() {
		inGame = false;
		slotsReady = false;
		sentSlots.clear();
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
			try {
				IntegratedServer integrated = mc.getSingleplayerServer();
				if (integrated != null && integrated.overworld() != null) {
					seed = integrated.overworld().getSeed();
				}
			} catch (Throwable ignored) {
				// graine indisponible
			}
		}
		return new Messages.WorldState(worldKey, worldName, serverAddress, dimension, dayTime, gameTime, biome, flags,
				difficulty, level.getSeaLevel(), seed);
	}

	private Messages.Entities buildEntities(ClientLevel level, LocalPlayer player) {
		List<Messages.EntityEntry> list = new ArrayList<>();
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
			list.add(new com.masira.mineside.protocol.Messages.EntityEntry(entity.getId(), ex, entity.getY(), ez, typeId,
					flags, name));
			if (list.size() >= Messages.Entities.MAX_ENTITIES) {
				break;
			}
		}
		return new Messages.Entities(dimension, List.copyOf(list));
	}

	private static Messages.PlayerState buildPlayer(LocalPlayer player) {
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
				List.copyOf(effects));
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
