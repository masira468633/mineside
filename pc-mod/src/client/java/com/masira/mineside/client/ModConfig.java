package com.masira.mineside.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import net.fabricmc.loader.api.FabricLoader;

/** Configuration du mod : config/mineside/config.json. */
final class ModConfig {
	int port = 27431;
	boolean enabled = true;
	int stateRateHz = 10;
	boolean allowRemoteChat = false;
	int mapRadiusChunks = 8;
	int mapStreaming = 1; // 0 = désactivé, 1 = actif (carte P2)

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	static Path configDir() {
		return FabricLoader.getInstance().getConfigDir().resolve("mineside");
	}

	static ModConfig load() {
		Path file = configDir().resolve("config.json");
		ModConfig config = new ModConfig();
		if (Files.isRegularFile(file)) {
			try {
				ModConfig parsed = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), ModConfig.class);
				if (parsed != null) {
					config = parsed;
				}
			} catch (IOException | JsonParseException e) {
				MineSideClient.LOGGER.warn("Config MineSide illisible, valeurs par défaut utilisées: {}", e.getMessage());
			}
		}
		config.sanitize();
		config.save();
		return config;
	}

	void sanitize() {
		if (port < 1024 || port > 65535) {
			port = 27431;
		}
		stateRateHz = Math.max(1, Math.min(10, stateRateHz));
		mapRadiusChunks = Math.max(0, Math.min(32, mapRadiusChunks));
		mapStreaming = mapStreaming == 1 ? 1 : 0;
	}

	void save() {
		try {
			Files.createDirectories(configDir());
			Files.writeString(configDir().resolve("config.json"), GSON.toJson(this) + System.lineSeparator(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			MineSideClient.LOGGER.warn("Impossible d'écrire la config MineSide: {}", e.getMessage());
		}
	}
}
