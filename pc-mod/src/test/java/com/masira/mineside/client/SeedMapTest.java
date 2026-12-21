package com.masira.mineside.client;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.junit.Test;

import com.masira.mineside.protocol.Messages;
import com.masira.mineside.protocol.Protocol;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/** Verifie que la carte seed utilise bien le vrai resolveur de biomes MC et mesure le cout par tuile. */
public class SeedMapTest {
	private record Fixture(NoiseBiomeResolver resolver, MultiNoiseBiomeSource source, RandomState state) {
	}

	private static Fixture fixture(long seed) {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		HolderLookup.Provider regs = VanillaRegistries.createWorldLookup();
		HolderGetter<NormalNoise> noises = regs.lookupOrThrow(Registries.NOISE);
		NoiseGeneratorSettings settings = regs.lookupOrThrow(Registries.NOISE_SETTINGS)
				.getOrThrow(NoiseGeneratorSettings.OVERWORLD).value();
		Holder<MultiNoiseBiomeSourceParameterList> preset = regs
				.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
				.getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
		MultiNoiseBiomeSource source = MultiNoiseBiomeSource.createFromPreset(preset);
		RandomState state = RandomState.createForTesting(noises, seed, settings);
		Climate.Sampler sampler = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
		return new Fixture(source.createResolver(sampler), source, state);
	}

	@Test
	public void buildTileUsesRealNoiseResolver() {
		Fixture f = fixture(123456789L);
		int size = 16;
		int qx = -12;
		int qz = 20;
		int qy = 16; // Y=64
		Messages.SeedMapTile tile = SeedMapService.buildTile(f.resolver(), 42, "minecraft:overworld", qx, qz, qy, size);
		assertEquals(42, tile.requestId());
		assertEquals(size * size, tile.indices().length);
		assertEquals(0, tile.flags());
		assertTrue(tile.palette().size() > 0);
		assertTrue(tile.palette().size() <= Protocol.SEED_MAP_MAX_PALETTE);

		Set<String> seen = new HashSet<>();
		for (int j = 0; j < size; j++) {
			for (int i = 0; i < size; i++) {
				Holder<Biome> direct = f.resolver().getNoiseBiome(qx + i, qy, qz + j);
				Identifier id = direct.unwrapKey().map(k -> k.identifier()).orElse(null);
				assertNotNull(id);
				seen.add(id.toString());
				int pi = tile.indices()[j * size + i] & 0xFF;
				assertTrue(pi < tile.palette().size());
				assertEquals(id.toString(), tile.palette().get(pi).id());
			}
		}
		assertEquals(seen.size(), tile.palette().size());
		for (Messages.BiomeEntry b : tile.palette()) {
			assertFalse(b.id().isEmpty());
			assertTrue(b.r() >= 0 && b.r() <= 255 && b.g() >= 0 && b.g() <= 255 && b.b() >= 0 && b.b() <= 255);
		}
		// La meme requete redonne exactement la meme tuile (deterministe).
		Messages.SeedMapTile again = SeedMapService.buildTile(f.resolver(), 42, "minecraft:overworld", qx, qz, qy, size);
		assertEquals(tile, again);
	}

	@Test
	public void unavailableTileHasEmptyPayload() {
		Messages.SeedMapRequest req = new Messages.SeedMapRequest(9, "minecraft:overworld", 4, 8, 16, 32);
		Messages.SeedMapTile tile = SeedMapService.unavailable(req);
		assertEquals(Protocol.SEED_MAP_UNAVAILABLE, tile.flags() & Protocol.SEED_MAP_UNAVAILABLE);
		assertEquals(0, tile.indices().length);
		assertEquals(0, tile.palette().size());
		assertEquals(9, tile.requestId());
	}

	@Test
	public void benchmarkTileSampling() {
		Fixture f = fixture(123456789L);
		int size = Protocol.SEED_MAP_DEFAULT_SIZE; // 64 quarts = 256 blocs
		int qy = 16;
		// Chauffe (creation des caches du sampler + compilation JIT).
		long w0 = System.nanoTime();
		for (int t = 0; t < 3; t++) {
			SeedMapService.buildTile(f.resolver(), t, "minecraft:overworld", t * size, 0, qy, size);
		}
		long w1 = System.nanoTime();
		int tiles = 4;
		double best = Double.MAX_VALUE;
		long sum = 0;
		for (int t = 0; t < tiles; t++) {
			long t0 = System.nanoTime();
			Messages.SeedMapTile tile = SeedMapService.buildTile(f.resolver(), t, "minecraft:overworld",
					t * size, -t * size, qy, size);
			long dt = System.nanoTime() - t0;
			assertEquals(size * size, tile.indices().length);
			double ms = dt / 1e6;
			sum += dt;
			best = Math.min(best, ms);
		}
		double ms = best;
		System.out.printf(Locale.ROOT, "SEEDMAP warmup=%.1fms tile%d best=%.1fms avg=%.1fms (%d quart, palette max %d)%n",
				(w1 - w0) / 1e6, size, best, (sum / 1e6) / tiles, size * size, Protocol.SEED_MAP_MAX_PALETTE);
		// Budget : une tuile 256x256 blocs doit rester sous 250 ms (large, mesure sur la plus rapide des 4).
		assertTrue("tuile seed trop lente: " + ms + " ms", ms < 250.0);
	}

	@Test
	public void biomeColorsAreDeterministicAndDistinct() {
		int ocean = SeedMapService.biomeColor(Identifier.parse("minecraft:ocean"));
		int deepOcean = SeedMapService.biomeColor(Identifier.parse("minecraft:deep_ocean"));
		int plains = SeedMapService.biomeColor(Identifier.parse("minecraft:plains"));
		int desert = SeedMapService.biomeColor(Identifier.parse("minecraft:desert"));
		int nether = SeedMapService.biomeColor(Identifier.parse("minecraft:nether_wastes"));
		assertEquals(ocean, SeedMapService.biomeColor(Identifier.parse("minecraft:ocean")));
		// Oceans bleus (composante bleue dominante), deserts chauds, Nether rougeatre.
		assertTrue(((ocean >> 0) & 0xFF) > ((ocean >> 16) & 0xFF));
		assertTrue(((deepOcean >> 0) & 0xFF) > ((deepOcean >> 16) & 0xFF));
		assertTrue(((desert >> 16) & 0xFF) > ((desert >> 0) & 0xFF));
		assertTrue(((nether >> 16) & 0xFF) > ((nether >> 0) & 0xFF));
		assertFalse(ocean == plains);
	}
}
