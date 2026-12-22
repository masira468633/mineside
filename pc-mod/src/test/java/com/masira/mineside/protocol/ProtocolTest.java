package com.masira.mineside.protocol;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

import com.masira.mineside.protocol.FrameCodec.Frame;
import com.masira.mineside.protocol.Messages.Auth;
import com.masira.mineside.protocol.Messages.AuthOk;
import com.masira.mineside.protocol.Messages.BiomeEntry;
import com.masira.mineside.protocol.Messages.Bye;
import com.masira.mineside.protocol.Messages.ChunkUnload;
import com.masira.mineside.protocol.Messages.AutoMarks;
import com.masira.mineside.protocol.Messages.Entities;
import com.masira.mineside.protocol.Messages.EntityEntry;
import com.masira.mineside.protocol.Messages.EntityExtra;
import com.masira.mineside.protocol.Messages.MarkEntry;
import com.masira.mineside.protocol.Messages.MapChunk;
import com.masira.mineside.protocol.Messages.PaletteEntry;
import com.masira.mineside.protocol.Messages.SeedMapRequest;
import com.masira.mineside.protocol.Messages.SeedStructures;
import com.masira.mineside.protocol.Messages.SeedStructuresRequest;
import com.masira.mineside.protocol.Messages.SeedTerrainChunk;
import com.masira.mineside.protocol.Messages.SeedTerrainRequest;
import com.masira.mineside.protocol.Messages.StructureEntry;
import com.masira.mineside.protocol.Messages.SeedMapTile;
import com.masira.mineside.protocol.Messages.SeedRelief;
import com.masira.mineside.protocol.Messages.SeedReliefRequest;
import com.masira.mineside.protocol.Messages.SeedSearch;
import com.masira.mineside.protocol.Messages.SeedSearchRequest;
import com.masira.mineside.protocol.Messages.SearchResult;
import com.masira.mineside.protocol.Messages.SendChat;
import com.masira.mineside.protocol.Messages.Effect;
import com.masira.mineside.protocol.Messages.Error;
import com.masira.mineside.protocol.Messages.Hello;
import com.masira.mineside.protocol.Messages.HelloAck;
import com.masira.mineside.protocol.Messages.InventoryFull;
import com.masira.mineside.protocol.Messages.InventorySlot;
import com.masira.mineside.protocol.Messages.Pair;
import com.masira.mineside.protocol.Messages.PairOk;
import com.masira.mineside.protocol.Messages.PingPong;
import com.masira.mineside.protocol.Messages.PlayerState;
import com.masira.mineside.protocol.Messages.RequestSync;
import com.masira.mineside.protocol.Messages.Slot;
import com.masira.mineside.protocol.Messages.Subscriptions;
import com.masira.mineside.protocol.Messages.WorldState;

public class ProtocolTest {
	@Test
	public void frameRoundTrip() throws Exception {
		byte[] payload = {1, 2, 3, 4, 5};
		Frame frame = new Frame(Protocol.PING, 0, 42, payload);
		byte[] encoded = FrameCodec.encode(frame);
		assertEquals(Protocol.HEADER_SIZE + payload.length, encoded.length);
		assertEquals('C', encoded[0]);
		assertEquals('S', encoded[1]);
		assertEquals(Protocol.VERSION, encoded[2]);
		assertEquals(Protocol.PING, encoded[3]);

		Frame decoded = FrameCodec.read(new ByteArrayInputStream(encoded));
		assertEquals(frame.type(), decoded.type());
		assertEquals(frame.seq(), decoded.seq());
		assertArrayEquals(payload, decoded.payload());
		assertNull(FrameCodec.read(new ByteArrayInputStream(new byte[0])));
	}

	@Test
	public void frameStreamAndCompression() throws Exception {
		byte[] big = new byte[2000];
		for (int i = 0; i < big.length; i++) {
			big[i] = (byte) (i % 7);
		}
		Frame compressed = FrameCodec.compressIfUseful(Protocol.INVENTORY_FULL, 7, big, 64);
		assertTrue(compressed.compressed());
		assertTrue(compressed.payload().length < big.length);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		FrameCodec.write(out, compressed);
		FrameCodec.write(out, new Frame(Protocol.BYE, 0, 8, new byte[0]));
		ByteArrayInputStream in = new ByteArrayInputStream(out.toByteArray());
		Frame first = FrameCodec.read(in);
		assertArrayEquals(big, first.payload());
		assertTrue(first.compressed());
		Frame second = FrameCodec.read(in);
		assertEquals(Protocol.BYE, second.type());
		assertNull(FrameCodec.read(in));
	}

	@Test
	public void rejectsBadFrames() {
		byte[] encoded = FrameCodec.encode(new Frame(Protocol.PING, 0, 0, new byte[0]));
		encoded[0] = 'X';
		try {
			FrameCodec.read(new ByteArrayInputStream(encoded));
			fail("magic invalide accepté");
		} catch (Exception expected) {
			// ok
		}
		byte[] huge = FrameCodec.encode(new Frame(Protocol.PING, 0, 0, new byte[0]));
		huge[10] = 0x7F;
		try {
			FrameCodec.read(new ByteArrayInputStream(huge));
			fail("trame géante acceptée");
		} catch (Exception expected) {
			// ok
		}
	}

	private static <T> T roundTrip(int type, byte[] payload, Decoder<T> decoder) {
		PayloadReader reader = new PayloadReader(payload);
		T value = decoder.decode(reader);
		assertEquals("octets non consommés pour le type " + type, 0, reader.remaining());
		return value;
	}

	private interface Decoder<T> {
		T decode(PayloadReader r);
	}

	@Test
	public void sessionMessagesRoundTrip() {
		byte[] p = new byte[64];
		for (int i = 0; i < p.length; i++) {
			p[i] = (byte) i;
		}
		Hello hello = new Hello(1, "0.1.0", "device-uuid", "Pixel", 1);
		PayloadWriter w = new PayloadWriter();
		hello.encode(w);
		assertEquals(hello, roundTrip(Protocol.HELLO, w.toByteArray(), Hello::decode));

		HelloAck ack = new HelloAck(1, "0.1.0", "MineSide", true, Protocol.CAP_INVENTORY);
		w = new PayloadWriter();
		ack.encode(w);
		assertEquals(ack, roundTrip(Protocol.HELLO_ACK, w.toByteArray(), HelloAck::decode));

		Pair pair = new Pair("123456", "Pixel");
		w = new PayloadWriter();
		pair.encode(w);
		assertEquals(pair, roundTrip(Protocol.PAIR, w.toByteArray(), Pair::decode));

		PairOk pairOk = new PairOk(p, "device-uuid");
		w = new PayloadWriter();
		pairOk.encode(w);
		PairOk decodedPairOk = roundTrip(Protocol.PAIR_OK, w.toByteArray(), PairOk::decode);
		assertArrayEquals(p, decodedPairOk.token());
		assertEquals("device-uuid", decodedPairOk.deviceId());

		Auth auth = new Auth("device-uuid", p);
		w = new PayloadWriter();
		auth.encode(w);
		assertArrayEquals(p, roundTrip(Protocol.AUTH, w.toByteArray(), Auth::decode).token());

		AuthOk authOk = new AuthOk(1, "0.1.0");
		w = new PayloadWriter();
		authOk.encode(w);
		assertEquals(authOk, roundTrip(Protocol.AUTH_OK, w.toByteArray(), AuthOk::decode));

		Error err = new Error(Protocol.ERR_PAIR_BAD_CODE, "Code incorrect");
		w = new PayloadWriter();
		err.encode(w);
		assertEquals(err, roundTrip(Protocol.ERROR, w.toByteArray(), Error::decode));

		PingPong ping = new PingPong(1_797_000_000_123L);
		w = new PayloadWriter();
		ping.encode(w);
		assertEquals(ping, roundTrip(Protocol.PING, w.toByteArray(), PingPong::decode));

		Bye bye = new Bye("déconnexion");
		w = new PayloadWriter();
		bye.encode(w);
		assertEquals(bye, roundTrip(Protocol.BYE, w.toByteArray(), Bye::decode));
	}

	@Test
	public void stateMessagesRoundTrip() {
		WorldState world = new WorldState("wk-1", "Monde", "", "minecraft:overworld", 6000L, 123456L,
				"minecraft:plains", Protocol.WORLD_DAY, 2, 63, 123456789L);
		PayloadWriter w = new PayloadWriter();
		world.encode(w);
		assertEquals(world, roundTrip(Protocol.WORLD_STATE, w.toByteArray(), WorldState::decode));

		byte[] columns = new byte[Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES];
		for (int i = 0; i < columns.length; i++) {
			columns[i] = (byte) (i * 7);
		}
		MapChunk mapChunk = new MapChunk("minecraft:overworld", -12, 34, Protocol.MAP_KIND_CAVE,
				List.of(new PaletteEntry("minecraft:grass_block", 100, 160, 80, Protocol.MAP_BLOCK_VEGETATION),
						new PaletteEntry("minecraft:stone", 125, 125, 125, 0)),
				List.of(new BiomeEntry("minecraft:plains", 143, 191, 106)), columns, -32);
		w = new PayloadWriter();
		mapChunk.encode(w);
		MapChunk decodedChunk = roundTrip(Protocol.MAP_CHUNK, w.toByteArray(), MapChunk::decode);
		assertEquals("minecraft:overworld", decodedChunk.dimension());
		assertEquals(-12, decodedChunk.chunkX());
		assertEquals(34, decodedChunk.chunkZ());
		assertEquals(Protocol.MAP_KIND_CAVE, decodedChunk.kind());
		assertEquals(-32, decodedChunk.y());
		assertEquals(mapChunk.palette(), decodedChunk.palette());
		assertEquals(mapChunk.biomes(), decodedChunk.biomes());
		assertArrayEquals(columns, decodedChunk.columns());

		ChunkUnload unload = new ChunkUnload("minecraft:the_nether", 5, -6, Protocol.MAP_KIND_CAVE, -32);
		w = new PayloadWriter();
		unload.encode(w);
		assertEquals(unload, roundTrip(Protocol.CHUNK_UNLOAD, w.toByteArray(), ChunkUnload::decode));

		List<Effect> effects = List.of(new Effect("minecraft:speed", 1, 200),
				new Effect("minecraft:night_vision", 0, 6000));
		PlayerState player = new PlayerState(
				Protocol.PLAYER_SPRINTING | Protocol.PLAYER_ON_GROUND,
				1.5, 64.0, -3.25, 90.0f, -12.5f, 18.5f, 20.0f, 4.0f, 17, 3.5f, 12, 30, 0.45f, 300, effects, 1);
		w = new PayloadWriter();
		player.encode(w);
		assertEquals(player, roundTrip(Protocol.PLAYER_STATE, w.toByteArray(), PlayerState::decode));

		List<Slot> slots = new ArrayList<>();
		for (int i = 0; i < Protocol.INVENTORY_SLOTS; i++) {
			if (i == 0) {
				slots.add(new Slot(i, "minecraft:diamond_pickaxe", 1, 120, 1561, Protocol.SLOT_ENCHANTED, ""));
			} else if (i == 36) {
				slots.add(new Slot(i, "minecraft:iron_boots", 1, 5, 195, 0, ""));
			} else if (i == 40) {
				slots.add(new Slot(i, "minecraft:torch", 64, 0, 0, 0, ""));
			} else if (i == 8) {
				slots.add(new Slot(i, "minecraft:oak_planks", 32, 0, 0, Protocol.SLOT_CUSTOM_NAME, "Réserve"));
			} else {
				slots.add(new Slot(i, "", 0, 0, 0, 0, ""));
			}
		}
		InventoryFull inv = new InventoryFull(3, slots);
		w = new PayloadWriter();
		inv.encode(w);
		InventoryFull decodedInv = roundTrip(Protocol.INVENTORY_FULL, w.toByteArray(), InventoryFull::decode);
		assertEquals(3, decodedInv.syncId());
		assertEquals(41, decodedInv.slots().size());
		assertEquals(slots.get(0), decodedInv.slots().get(0));
		assertEquals(slots.get(36), decodedInv.slots().get(36));
		assertEquals(slots.get(40), decodedInv.slots().get(40));
		assertTrue(decodedInv.slots().get(1).itemId().isEmpty());

		Slot changed = new Slot(8, "minecraft:oak_planks", 31, 0, 0, 0, "");
		InventorySlot delta = new InventorySlot(3, changed);
		w = new PayloadWriter();
		delta.encode(w);
		assertEquals(delta, roundTrip(Protocol.INVENTORY_SLOT, w.toByteArray(), InventorySlot::decode));

		Subscriptions sub = new Subscriptions(true, 8, 10, false, true, Protocol.MAP_KIND_CAVE, true, -32);
		w = new PayloadWriter();
		sub.encode(w);
		assertEquals(sub, roundTrip(Protocol.SET_SUBSCRIPTIONS, w.toByteArray(), Subscriptions::decode));

		Entities entities = new Entities("minecraft:overworld", List.of(
				new EntityEntry(42, 12.5, 64.0, -3.25, "minecraft:zombie", Protocol.ENTITY_HOSTILE, ""),
				new EntityEntry(7, 1.0, 70.0, 2.0, "minecraft:player", Protocol.ENTITY_PLAYER, "Alex")),
				List.of(new EntityExtra(0xFFFFFF, ""), new EntityExtra(0x00FF00, "")));
		w = new PayloadWriter();
		entities.encode(w);
		assertEquals(entities, roundTrip(Protocol.ENTITIES, w.toByteArray(), Entities::decode));

		AutoMarks marks = new AutoMarks("minecraft:overworld", List.of(
				new MarkEntry(Protocol.MARK_DEATH, 1.5, 64.0, -2.5, "Mort 1"),
				new MarkEntry(Protocol.MARK_PORTAL, 10.5, 40.0, 20.5, "Portail du Nether")));
		w = new PayloadWriter();
		marks.encode(w);
		assertEquals(marks, roundTrip(Protocol.AUTO_MARKS, w.toByteArray(), AutoMarks::decode));

		SendChat chat = new SendChat("waypoint maison");
		w = new PayloadWriter();
		chat.encode(w);
		assertEquals(chat, roundTrip(Protocol.SEND_CHAT, w.toByteArray(), SendChat::decode));

		RequestSync req = new RequestSync(Protocol.SYNC_WORLD | Protocol.SYNC_INVENTORY);
		w = new PayloadWriter();
		req.encode(w);
		assertEquals(req, roundTrip(Protocol.REQUEST_SYNC, w.toByteArray(), RequestSync::decode));
	}

	@Test
	public void rejectsMalformedPayloads() {
		try {
			new PayloadReader(new byte[] {1, 2}).readI32();
			fail("lecture hors bornes acceptée");
		} catch (ProtocolException expected) {
			// ok
		}
		try {
			new InventoryFull(1, List.of(new Slot(0, "minecraft:stone", 1, 0, 0, 0, ""))).encode(new PayloadWriter());
			PayloadReader r = new PayloadReader(new byte[] {1, 1, 0, 15, 's', 't', 'o', 'n', 'e', 1, 0, 0, 0, 0, 0, 0, 0});
			InventoryFull.decode(r);
			fail("inventaire incomplet accepté");
		} catch (ProtocolException expected) {
			// ok
		}
	}

	@Test
	public void seedMapMessagesRoundTrip() {
		HelloAck ack = new HelloAck(1, "0.1.0", "MineSide", true, Protocol.CAP_MAP | Protocol.CAP_SEED_MAP);
		PayloadWriter w = new PayloadWriter();
		ack.encode(w);
		assertEquals(ack, roundTrip(Protocol.HELLO_ACK, w.toByteArray(), HelloAck::decode));

		SeedMapRequest req = new SeedMapRequest(7, "minecraft:overworld", 16, -8, 16, 4);
		w = new PayloadWriter();
		req.encode(w);
		assertEquals("0000000700136d696e6563726166743a6f766572776f726c6400000010fffffff8000000100004000004",
				FrameCodec.hex(w.toByteArray()));
		assertEquals(req, roundTrip(Protocol.SEED_MAP_REQUEST, w.toByteArray(), SeedMapRequest::decode));
		// Compatibilite v1 : payload sans queue (extFlags/spanQuarts) => span = size.
		SeedMapRequest legacyReq = SeedMapRequest.decode(new PayloadReader(FrameCodec.unhex(
				"0000000700136d696e6563726166743a6f766572776f726c6400000010fffffff8000000100004")));
		assertEquals(new SeedMapRequest(7, "minecraft:overworld", 16, -8, 16, 4, 0, 4), legacyReq);

		SeedMapRequest lodReq = new SeedMapRequest(9, "minecraft:overworld", -64, 128, 16, 64, 1, 256);
		w = new PayloadWriter();
		lodReq.encode(w);
		assertEquals(lodReq, roundTrip(Protocol.SEED_MAP_REQUEST, w.toByteArray(), SeedMapRequest::decode));
		try {
			SeedMapRequest.decode(new PayloadReader(FrameCodec.unhex(
					"0000000700136d696e6563726166743a6f766572776f726c6400000010fffffff8000000100004000003")));
			fail("span non multiple de size accepte");
		} catch (ProtocolException expected) {
			// ok
		}

		List<BiomeEntry> palette = List.of(new BiomeEntry("minecraft:plains", 1, 2, 3));
		SeedMapTile tile = new SeedMapTile(7, "minecraft:overworld", 16, -8, 16, 2, 0, palette,
				new byte[] {0, 0, 0, 1}, 0, 8);
		w = new PayloadWriter();
		tile.encode(w);
		assertEquals(tile, roundTrip(Protocol.SEED_MAP_TILE, w.toByteArray(), SeedMapTile::decode));
		// Compatibilite v1 : payload sans queue => span = size.
		PayloadWriter lw = new PayloadWriter();
		lw.writeI32(7).writeString("minecraft:overworld").writeI32(16).writeI32(-8).writeI32(16).writeU16(2).writeU8(0);
		lw.writeVarInt(1);
		palette.get(0).encode(lw);
		lw.writeRaw(new byte[] {0, 0, 0, 1});
		SeedMapTile legacyTile = SeedMapTile.decode(new PayloadReader(lw.toByteArray()));
		assertEquals(new SeedMapTile(7, "minecraft:overworld", 16, -8, 16, 2, 0, palette,
				new byte[] {0, 0, 0, 1}), legacyTile);
		assertEquals(2, legacyTile.spanQuarts());

		SeedMapTile unavailable = new SeedMapTile(8, "minecraft:overworld", 0, 0, 16, 2,
				Protocol.SEED_MAP_UNAVAILABLE, List.of(), new byte[0]);
		w = new PayloadWriter();
		unavailable.encode(w);
		assertEquals(unavailable, roundTrip(Protocol.SEED_MAP_TILE, w.toByteArray(), SeedMapTile::decode));

		SeedStructuresRequest sreq = new SeedStructuresRequest(11, "minecraft:overworld", -2, 3);
		w = new PayloadWriter();
		sreq.encode(w);
		assertEquals(sreq, roundTrip(Protocol.SEED_STRUCTURES_REQUEST, w.toByteArray(), SeedStructuresRequest::decode));
		SeedStructures structs = new SeedStructures(11, "minecraft:overworld", -2, 3, 0, List.of(
				new StructureEntry("minecraft:village_plains", 12, -48, 198, -756, 180, 60, -780, 230, 90, -730)));
		w = new PayloadWriter();
		structs.encode(w);
		assertEquals(structs, roundTrip(Protocol.SEED_STRUCTURES, w.toByteArray(), SeedStructures::decode));

		SeedTerrainRequest treq = new SeedTerrainRequest(12, "minecraft:overworld", 5, -6);
		w = new PayloadWriter();
		treq.encode(w);
		assertEquals(treq, roundTrip(Protocol.SEED_TERRAIN_REQUEST, w.toByteArray(), SeedTerrainRequest::decode));
		byte[] cols = new byte[Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES];
		cols[0] = 0x40;
		SeedTerrainChunk terrain = new SeedTerrainChunk(12, "minecraft:overworld", 5, -6, 0,
				List.of(new PaletteEntry("minecraft:grass_block", 1, 2, 3, 0)), palette, cols);
		w = new PayloadWriter();
		terrain.encode(w);
		SeedTerrainChunk decodedTerrain = roundTrip(Protocol.SEED_TERRAIN, w.toByteArray(),
				SeedTerrainChunk::decode);
		assertEquals(12, decodedTerrain.requestId());
		assertEquals(5, decodedTerrain.chunkX());
		assertEquals(-6, decodedTerrain.chunkZ());
		assertEquals(1, decodedTerrain.palette().size());
		assertEquals(0x40, decodedTerrain.columns()[0]);

		SeedReliefRequest rreq = new SeedReliefRequest(13, "minecraft:overworld", -512, 1024, 1024, 32);
		w = new PayloadWriter();
		rreq.encode(w);
		assertEquals(rreq, roundTrip(Protocol.SEED_RELIEF_REQUEST, w.toByteArray(), SeedReliefRequest::decode));
		short[] heights = new short[] { 63, 64, -1, 100 };
		SeedRelief relief = new SeedRelief(13, "minecraft:overworld", -512, 1024, 4, 2, 0, -1, 100, heights);
		w = new PayloadWriter();
		relief.encode(w);
		assertEquals(relief, roundTrip(Protocol.SEED_RELIEF, w.toByteArray(), SeedRelief::decode));
		SeedRelief noRelief = new SeedRelief(14, "minecraft:overworld", 0, 0, 4, 2,
				Protocol.SEED_RELIEF_UNAVAILABLE, 0, 0, new short[0]);
		w = new PayloadWriter();
		noRelief.encode(w);
		assertEquals(noRelief, roundTrip(Protocol.SEED_RELIEF, w.toByteArray(), SeedRelief::decode));

		SeedSearchRequest qureq = new SeedSearchRequest(15, Protocol.SEED_SEARCH_TERRAIN,
				"minecraft:overworld", 120, -340, 8000, "plains", "", 5, 48);
		w = new PayloadWriter();
		qureq.encode(w);
		assertEquals(qureq, roundTrip(Protocol.SEED_SEARCH_REQUEST, w.toByteArray(), SeedSearchRequest::decode));
		SeedSearch search = new SeedSearch(15, Protocol.SEED_SEARCH_TERRAIN, 0, "1 resultat",
				List.of(new SearchResult(512, -1024, 0, 0, 1234, "minecraft:plains", "", 3)));
		w = new PayloadWriter();
		search.encode(w);
		assertEquals(search, roundTrip(Protocol.SEED_SEARCH, w.toByteArray(), SeedSearch::decode));
		try {
			SeedMapRequest.decode(new PayloadReader(FrameCodec.unhex(
					"0000000100136d696e6563726166743a6f766572776f726c640000000000000000000000000000")));
			fail("taille de tuile nulle acceptee");
		} catch (ProtocolException expected) {
			// ok
		}
	}

	@Test
	public void goldenBytesForAndroid() {
		// Vecteurs de référence à recopier dans ProtocolTest.kt côté Android.
		Hello hello = new Hello(1, "0.1.0", "dev-1", "Pixel", 0);
		PayloadWriter w = new PayloadWriter();
		hello.encode(w);
		assertEquals("010005302e312e3000056465762d310005506978656c00", FrameCodec.hex(w.toByteArray()));

		WorldState world = new WorldState("wk-1", "Monde", "", "minecraft:overworld", 6000L, 123456L,
				"minecraft:plains", Protocol.WORLD_DAY, 2, 63, 123456789L);
		w = new PayloadWriter();
		world.encode(w);
		assertEquals(
				"0004776b2d3100054d6f6e6465000000136d696e6563726166743a6f766572776f726c640000000000001770000000000001e24000106d696e6563726166743a706c61696e7304020000003f00000000075bcd15",
				FrameCodec.hex(w.toByteArray()));

		ChunkUnload unload = new ChunkUnload("minecraft:overworld", 1, -2);
		w = new PayloadWriter();
		unload.encode(w);
		assertEquals("00136d696e6563726166743a6f766572776f726c6400000001fffffffe0000000000", FrameCodec.hex(w.toByteArray()));
	}
}
