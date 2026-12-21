package com.masira.mineside.client;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import com.masira.mineside.protocol.Protocol;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MineSideClient implements ClientModInitializer {
	public static final String MOD_ID = "mineside";
	public static final String MOD_VERSION = FabricLoader.getInstance().getModContainer(MOD_ID)
			.map(container -> container.getMetadata().getVersion().getFriendlyString()).orElse("0.1.0");
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static final DateTimeFormatter DATE_FORMAT =
			DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

	private static ModConfig config;
	private static Identity identity;
	private static LocalServer server;
	private static GameCollector collector;
	private static String startupError;

	@Override
	public void onInitializeClient() {
		config = ModConfig.load();
		if (!config.enabled) {
			LOGGER.info("MineSide désactivé dans config/mineside/config.json (enabled=false)");
		} else {
			try {
				identity = Identity.loadOrCreate(ModConfig.configDir());
				collector = new GameCollector(config);
				server = new LocalServer(config, identity, collector);
				collector.attach(server);
				server.start();
				LOGGER.info("MineSide {} prêt : TCP {} (TLS 1.3). Appairage : /mineside pair", MOD_VERSION, config.port);
			} catch (Exception | LinkageError e) {
				startupError = e.getClass().getSimpleName() + ": " + e.getMessage();
				LOGGER.error("Impossible de démarrer le serveur MineSide: {}", startupError, e);
				server = null;
			}
		}

		registerCommands();

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (collector != null) {
				try {
					collector.tick(client);
				} catch (Exception e) {
					LOGGER.warn("Erreur collecte MineSide: {}", e.toString());
				}
			}
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			if (server != null) {
				server.stop();
			}
		});
	}

	// ------------------------------------------------------------ commandes

	private static void registerCommands() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
				ClientCommands.literal("mineside")
						.executes(ctx -> {
							sendUsage(ctx.getSource());
							return 1;
						})
						.then(ClientCommands.literal("pair").executes(ctx -> {
							commandPair(ctx.getSource());
							return 1;
						}))
						.then(ClientCommands.literal("status").executes(ctx -> {
							commandStatus(ctx.getSource());
							return 1;
						}))
						.then(ClientCommands.literal("devices").executes(ctx -> {
							commandDevices(ctx.getSource());
							return 1;
						}))
						.then(ClientCommands.literal("stats").executes(ctx -> {
							commandStats(ctx.getSource());
							return 1;
						}))
						.then(ClientCommands.literal("revoke")
								.then(ClientCommands.argument("id", StringArgumentType.word())
										.suggests((ctx, builder) -> {
											if (server != null) {
												for (LocalServer.DeviceView device : server.deviceViews()) {
													builder.suggest(device.deviceId());
												}
											}
											return builder.buildFuture();
										})
										.executes(ctx -> {
											commandRevoke(ctx);
											return 1;
										})))));
	}

	private static boolean requireServer(FabricClientCommandSource source) {
		if (server != null && server.isRunning()) {
			return true;
		}
		String reason = startupError != null ? " (" + startupError + ")"
				: config != null && !config.enabled ? " (désactivé dans config.json)" : "";
		feedback(source, "Serveur indisponible" + reason + ".", ChatFormatting.RED);
		return false;
	}

	private static void sendUsage(FabricClientCommandSource source) {
		feedback(source, "Commandes : /mineside pair | status | devices | revoke <id> | stats", ChatFormatting.GOLD);
	}

	private static void commandPair(FabricClientCommandSource source) {
		if (!requireServer(source)) {
			return;
		}
		server.openPairing();
		feedback(source, String.format(Locale.ROOT,
				"Fenêtre d'appairage ouverte 120 s. Code : %s (port %d).", server.pairingCode(), server.port()),
				ChatFormatting.GREEN);
		List<String> addresses = localAddresses();
		if (!addresses.isEmpty()) {
			feedback(source, "Wi-Fi : " + String.join(" ou ", addresses) + " (port " + server.port() + ").",
					ChatFormatting.GRAY);
		}
		feedback(source, "USB : branche le téléphone puis lance tools\\usb-connect.ps1 sur le PC.",
				ChatFormatting.GRAY);
		if (collector == null || !collector.inGame()) {
			feedback(source, "Tu n'es pas en jeu : le téléphone se connectera mais ne recevra rien tant que tu n'es pas dans un monde.",
					ChatFormatting.YELLOW);
		}
	}

	private static void commandStatus(FabricClientCommandSource source) {
		if (!requireServer(source)) {
			return;
		}
		LocalServer.Stats stats = server.stats();
		feedback(source, String.format(Locale.ROOT, "MineSide %s · TCP %d · TLS 1.3 · en écoute", MOD_VERSION,
				server.port()), ChatFormatting.GOLD);
		feedback(source, "Téléphones connectés : " + stats.readyClients() + " · appareils appairés : "
				+ server.deviceViews().size(), ChatFormatting.WHITE);
		if (server.isPairingOpen()) {
			feedback(source, "Appairage ouvert encore " + server.pairingRemainingSeconds() + " s · code "
					+ server.pairingCode(), ChatFormatting.GREEN);
		} else {
			feedback(source, "Appairage fermé (tape /mineside pair) · code fixe " + server.pairingCode(),
					ChatFormatting.GRAY);
		}
		if (collector != null) {
			feedback(source, collector.inGame() ? "En jeu : " + collector.worldLabel()
					: "Pas en jeu (aucune donnée envoyée)", collector.inGame() ? ChatFormatting.WHITE : ChatFormatting.YELLOW);
		}
	}

	private static void commandDevices(FabricClientCommandSource source) {
		if (!requireServer(source)) {
			return;
		}
		List<LocalServer.DeviceView> devices = server.deviceViews();
		if (devices.isEmpty()) {
			feedback(source, "Aucun appareil appairé. Tape /mineside pair puis appaire depuis l'application.",
					ChatFormatting.YELLOW);
			return;
		}
		feedback(source, "Appareils appairés (" + devices.size() + ") :", ChatFormatting.GOLD);
		for (LocalServer.DeviceView device : devices) {
			feedback(source, String.format(Locale.ROOT, "- %s · %s · %s · ajouté %s", device.deviceId(),
					device.name().isBlank() ? "(sans nom)" : device.name(),
					device.connected() ? "connecté" : "hors ligne",
					DATE_FORMAT.format(Instant.ofEpochMilli(device.addedAt()))), ChatFormatting.WHITE);
		}
	}

	private static void commandStats(FabricClientCommandSource source) {
		if (!requireServer(source)) {
			return;
		}
		LocalServer.Stats stats = server.stats();
		feedback(source, String.format(Locale.ROOT,
				"Depuis %d s · %d trame(s) sortie(s) / %s · %d trame(s) entrée(s) / %s",
				stats.uptimeSeconds(), stats.framesOut(), humanBytes(stats.bytesOut()), stats.framesIn(),
				humanBytes(stats.bytesIn())), ChatFormatting.WHITE);
		if (collector != null) {
			feedback(source, String.format(Locale.ROOT,
					"Coût thread client : moyenne %.3f ms/tick · pic %.3f ms (sur %d ticks, cible ≤ 1 ms)",
					collector.avgTickMs(), collector.maxTickMs(), collector.tickSampleCount()), ChatFormatting.WHITE);
			ChunkExtractor map = collector.mapStats();
			feedback(source, String.format(Locale.ROOT,
					"Carte : %d chunk(s) envoyé(s) · %d extrait(s) · extraction moy %.2f ms / dernière %.2f ms · %d abandon(s) backpressure",
					map.chunksSent(), map.chunksExtracted(), map.avgExtractMs(), map.lastExtractMs(),
					map.chunksSkipped()), ChatFormatting.WHITE);
		}
	}

	private static void commandRevoke(CommandContext<FabricClientCommandSource> ctx) {
		FabricClientCommandSource source = ctx.getSource();
		if (!requireServer(source)) {
			return;
		}
		String idOrPrefix = StringArgumentType.getString(ctx, "id");
		String revoked = server.revokeDevice(idOrPrefix);
		if (revoked == null) {
			feedback(source, "Aucun appareil ne correspond à « " + idOrPrefix + " » (voir /mineside devices).",
					ChatFormatting.RED);
		} else {
			feedback(source, "Appareil révoqué : " + revoked + ". Il devra se ré-appairer.", ChatFormatting.GREEN);
		}
	}

	private static void feedback(FabricClientCommandSource source, String text, ChatFormatting color) {
		source.sendFeedback(Component.literal("[MineSide] " + text).withStyle(color));
	}

	private static List<String> localAddresses() {
		List<String> out = new ArrayList<>();
		try {
			for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
				if (!nic.isUp() || nic.isLoopback() || nic.isVirtual()) {
					continue;
				}
				for (InetAddress address : Collections.list(nic.getInetAddresses())) {
					if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
						out.add(address.getHostAddress());
					}
				}
			}
		} catch (Exception ignored) {
			// pas d'interface réseau énumérable
		}
		return out;
	}

	private static String humanBytes(long bytes) {
		if (bytes < 1024) {
			return bytes + " o";
		}
		if (bytes < 1024 * 1024) {
			return String.format(Locale.ROOT, "%.1f Ko", bytes / 1024.0);
		}
		return String.format(Locale.ROOT, "%.2f Mo", bytes / (1024.0 * 1024.0));
	}
}
