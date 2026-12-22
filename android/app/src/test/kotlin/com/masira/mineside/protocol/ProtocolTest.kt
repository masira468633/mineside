package com.masira.mineside.protocol

import com.masira.mineside.net.Tls
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProtocolTest {

    @Test
    fun frameRoundTrip() {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val frame = FrameCodec.Frame(Protocol.PING, 0, 42, payload)
        val encoded = FrameCodec.encode(frame)
        assertEquals(Protocol.HEADER_SIZE + payload.size, encoded.size)
        assertEquals('C'.code.toByte(), encoded[0])
        assertEquals('S'.code.toByte(), encoded[1])
        assertEquals(Protocol.VERSION.toByte(), encoded[2])
        assertEquals(Protocol.PING.toByte(), encoded[3])

        val decoded = FrameCodec.read(ByteArrayInputStream(encoded))!!
        assertEquals(frame.type, decoded.type)
        assertEquals(frame.seq, decoded.seq)
        assertArrayEquals(payload, decoded.payload)
        assertNull(FrameCodec.read(ByteArrayInputStream(ByteArray(0))))
    }

    @Test
    fun frameStreamAndCompression() {
        val big = ByteArray(2000) { i -> (i % 7).toByte() }
        val compressed = FrameCodec.compressIfUseful(Protocol.INVENTORY_FULL, 7, big, 64)
        assertTrue(compressed.compressed)
        assertTrue(compressed.payload.size < big.size)
        val out = ByteArrayOutputStream()
        out.write(FrameCodec.encode(compressed))
        out.write(FrameCodec.encode(FrameCodec.Frame(Protocol.BYE, 0, 8, ByteArray(0))))
        val input = ByteArrayInputStream(out.toByteArray())
        val first = FrameCodec.read(input)!!
        assertArrayEquals(big, first.payload)
        assertTrue(first.compressed)
        val second = FrameCodec.read(input)!!
        assertEquals(Protocol.BYE, second.type)
        assertNull(FrameCodec.read(input))
    }

    @Test
    fun rejectsBadFrames() {
        val badMagic = FrameCodec.encode(FrameCodec.Frame(Protocol.PING, 0, 0, ByteArray(0)))
        badMagic[0] = 'X'.code.toByte()
        try {
            FrameCodec.read(ByteArrayInputStream(badMagic))
            fail("magic invalide accepté")
        } catch (expected: ProtocolException) {
            // ok
        }
        val huge = FrameCodec.encode(FrameCodec.Frame(Protocol.PING, 0, 0, ByteArray(0)))
        huge[10] = 0x7F
        try {
            FrameCodec.read(ByteArrayInputStream(huge))
            fail("trame géante acceptée")
        } catch (expected: ProtocolException) {
            // ok
        }
    }

    private fun <T> roundTrip(payload: ByteArray, decoder: (PayloadReader) -> T): T {
        val reader = PayloadReader(payload)
        val value = decoder(reader)
        assertEquals("octets non consommés", 0, reader.remaining())
        return value
    }

    private fun encode(block: (PayloadWriter) -> Unit): ByteArray {
        val w = PayloadWriter()
        block(w)
        return w.toByteArray()
    }

    @Test
    fun sessionMessagesRoundTrip() {
        val p = ByteArray(64) { it.toByte() }
        val hello = Messages.Hello(1, "0.1.0", "device-uuid", "Pixel", 1)
        assertEquals(hello, roundTrip(encode { hello.encode(it) }, Messages.Hello::decode))

        val ack = Messages.HelloAck(1, "0.1.0", "MineSide", true, Protocol.CAP_INVENTORY)
        assertEquals(ack, roundTrip(encode { ack.encode(it) }, Messages.HelloAck::decode))

        val pair = Messages.Pair("123456", "Pixel")
        assertEquals(pair, roundTrip(encode { pair.encode(it) }, Messages.Pair::decode))

        val pairOk = Messages.PairOk(p, "device-uuid")
        val decodedPairOk = roundTrip(encode { pairOk.encode(it) }, Messages.PairOk::decode)
        assertArrayEquals(p, decodedPairOk.token)
        assertEquals("device-uuid", decodedPairOk.deviceId)

        val auth = Messages.Auth("device-uuid", p)
        assertEquals(auth, roundTrip(encode { auth.encode(it) }, Messages.Auth::decode))

        val authOk = Messages.AuthOk(1, "0.1.0")
        assertEquals(authOk, roundTrip(encode { authOk.encode(it) }, Messages.AuthOk::decode))

        val err = Messages.Error(Protocol.ERR_PAIR_BAD_CODE, "Code incorrect")
        assertEquals(err, roundTrip(encode { err.encode(it) }, Messages.Error::decode))

        val ping = Messages.PingPong(1_797_000_000_123L)
        assertEquals(ping, roundTrip(encode { ping.encode(it) }, Messages.PingPong::decode))

        val bye = Messages.Bye("déconnexion")
        assertEquals(bye, roundTrip(encode { bye.encode(it) }, Messages.Bye::decode))
    }

    @Test
    fun stateMessagesRoundTrip() {
        val world = Messages.WorldState(
            "wk-1", "Monde", "", "minecraft:overworld", 6000L, 123456L,
            "minecraft:plains", Protocol.WORLD_DAY, 2, 63, 123456789L,
        )
        assertEquals(world, roundTrip(encode { world.encode(it) }, Messages.WorldState::decode))

        val columns = ByteArray(Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES) { i -> (i * 7).toByte() }
        val mapChunk = Messages.MapChunk(
            "minecraft:overworld", -12, 34, Protocol.MAP_KIND_SURFACE,
            listOf(
                Messages.PaletteEntry("minecraft:grass_block", 100, 160, 80, Protocol.MAP_BLOCK_VEGETATION),
                Messages.PaletteEntry("minecraft:stone", 125, 125, 125, 0),
            ),
            listOf(Messages.BiomeEntry("minecraft:plains", 143, 191, 106)),
            columns,
        )
        val decodedChunk = roundTrip(encode { mapChunk.encode(it) }, Messages.MapChunk::decode)
        assertEquals(mapChunk, decodedChunk)
        assertEquals(-12, decodedChunk.chunkX)
        assertEquals(34, decodedChunk.chunkZ)
        assertEquals(mapChunk.key, decodedChunk.key)
        assertEquals(mapChunk.topY(5), decodedChunk.topY(5))
        assertEquals(mapChunk.paletteIndex(5), decodedChunk.paletteIndex(5))
        assertEquals(mapChunk.biomeIndex(5), decodedChunk.biomeIndex(5))
        assertEquals(mapChunk.colFlags(5), decodedChunk.colFlags(5))

        val unload = Messages.ChunkUnload("minecraft:the_nether", 5, -6, Protocol.MAP_KIND_CAVE)
        assertEquals(unload, roundTrip(encode { unload.encode(it) }, Messages.ChunkUnload::decode))

        val effects = listOf(
            Messages.Effect("minecraft:speed", 1, 200),
            Messages.Effect("minecraft:night_vision", 0, 6000),
        )
        val player = Messages.PlayerState(
            Protocol.PLAYER_SPRINTING or Protocol.PLAYER_ON_GROUND,
            1.5, 64.0, -3.25, 90.0f, -12.5f, 18.5f, 20.0f, 4.0f, 17, 3.5f, 12, 30, 0.45f, 300, effects,
        )
        assertEquals(player, roundTrip(encode { player.encode(it) }, Messages.PlayerState::decode))

        val slots = ArrayList<Messages.Slot>()
        for (i in 0 until Protocol.INVENTORY_SLOTS) {
            slots.add(
                when (i) {
                    0 -> Messages.Slot(i, "minecraft:diamond_pickaxe", 1, 120, 1561, Protocol.SLOT_ENCHANTED, "")
                    36 -> Messages.Slot(i, "minecraft:iron_boots", 1, 5, 195, 0, "")
                    40 -> Messages.Slot(i, "minecraft:torch", 64, 0, 0, 0, "")
                    8 -> Messages.Slot(i, "minecraft:oak_planks", 32, 0, 0, Protocol.SLOT_CUSTOM_NAME, "Réserve")
                    else -> Messages.Slot(i, "", 0, 0, 0, 0, "")
                },
            )
        }
        val inv = Messages.InventoryFull(3, slots)
        val decodedInv = roundTrip(encode { inv.encode(it) }, Messages.InventoryFull::decode)
        assertEquals(3, decodedInv.syncId)
        assertEquals(41, decodedInv.slots.size)
        assertEquals(slots[0], decodedInv.slots[0])
        assertEquals(slots[36], decodedInv.slots[36])
        assertEquals(slots[40], decodedInv.slots[40])
        assertTrue(decodedInv.slots[1].empty)
        assertTrue(decodedInv.slots[1].itemId.isEmpty())

        val changed = Messages.Slot(8, "minecraft:oak_planks", 31, 0, 0, 0, "")
        val delta = Messages.InventorySlot(3, changed)
        assertEquals(delta, roundTrip(encode { delta.encode(it) }, Messages.InventorySlot::decode))

        val sub = Messages.Subscriptions(true, 8, 10, false, true, Protocol.MAP_KIND_CAVE, true)
        assertEquals(sub, roundTrip(encode { sub.encode(it) }, Messages.Subscriptions::decode))

        val entities = Messages.Entities(
            "minecraft:overworld",
            listOf(
                Messages.EntityEntry(42, 12.5, 64.0, -3.25, "minecraft:zombie", Protocol.ENTITY_HOSTILE, ""),
                Messages.EntityEntry(7, 1.0, 70.0, 2.0, "minecraft:player", Protocol.ENTITY_PLAYER, "Alex"),
            ),
        )
        assertEquals(entities, roundTrip(encode { entities.encode(it) }, Messages.Entities::decode))

        val req = Messages.RequestSync(Protocol.SYNC_WORLD or Protocol.SYNC_INVENTORY)
        assertEquals(req, roundTrip(encode { req.encode(it) }, Messages.RequestSync::decode))
    }

    @Test
    fun rejectsMalformedPayloads() {
        try {
            PayloadReader(byteArrayOf(1, 2)).readI32()
            fail("lecture hors bornes acceptée")
        } catch (expected: ProtocolException) {
            // ok
        }
        try {
            val r = PayloadReader(byteArrayOf(1, 1, 0, 15, 's'.code.toByte(), 't'.code.toByte(), 'o'.code.toByte(), 'n'.code.toByte(), 'e'.code.toByte(), 1, 0, 0, 0, 0, 0, 0, 0))
            Messages.InventoryFull.decode(r)
            fail("inventaire incomplet accepté")
        } catch (expected: ProtocolException) {
            // ok
        }
    }

    @Test
    fun seedMapMessagesRoundTrip() {
        val ack = Messages.HelloAck(1, "0.1.0", "MineSide", true, Protocol.CAP_MAP or Protocol.CAP_SEED_MAP)
        assertEquals(ack, roundTrip(encode { ack.encode(it) }, Messages.HelloAck::decode))

        val req = Messages.SeedMapRequest(7, "minecraft:overworld", 16, -8, 16, 4)
        val reqBytes = encode { req.encode(it) }
        assertEquals("0000000700136d696e6563726166743a6f766572776f726c6400000010fffffff8000000100004000004", FrameCodec.hex(reqBytes))
        assertEquals(req, roundTrip(reqBytes, Messages.SeedMapRequest::decode))
        // Compatibilité v1 : payload sans queue (extFlags/spanQuarts) => span = size.
        val legacyReq = Messages.SeedMapRequest.decode(PayloadReader(FrameCodec.unhex(
            "0000000700136d696e6563726166743a6f766572776f726c6400000010fffffff8000000100004",
        )))
        assertEquals(Messages.SeedMapRequest(7, "minecraft:overworld", 16, -8, 16, 4, 0, 4), legacyReq)

        val lodReq = Messages.SeedMapRequest(9, "minecraft:overworld", -64, 128, 16, 64, 1, 256)
        assertEquals(lodReq, roundTrip(encode { lodReq.encode(it) }, Messages.SeedMapRequest::decode))
        try {
            Messages.SeedMapRequest.decode(PayloadReader(FrameCodec.unhex(
                "0000000700136d696e6563726166743a6f766572776f726c6400000010fffffff8000000100004000003",
            )))
            fail("span non multiple de size accepte")
        } catch (expected: ProtocolException) {
            // ok
        }

        val palette = listOf(Messages.BiomeEntry("minecraft:plains", 1, 2, 3))
        val tile = Messages.SeedMapTile(7, "minecraft:overworld", 16, -8, 16, 2, 0, palette, byteArrayOf(0, 0, 0, 1), 0, 8)
        assertEquals(tile, roundTrip(encode { tile.encode(it) }, Messages.SeedMapTile::decode))
        // Compatibilité v1 : payload sans queue => span = size.
        val legacyTileBytes = encode { w ->
            w.writeI32(7).writeString("minecraft:overworld").writeI32(16).writeI32(-8).writeI32(16).writeU16(2).writeU8(0)
            w.writeVarInt(1)
            palette[0].encode(w)
            w.writeRaw(byteArrayOf(0, 0, 0, 1))
        }
        val legacyTile = Messages.SeedMapTile.decode(PayloadReader(legacyTileBytes))
        assertEquals(2, legacyTile.spanQuarts)
        assertArrayEquals(byteArrayOf(0, 0, 0, 1), legacyTile.indices)

        val unavailable = Messages.SeedMapTile(
            8, "minecraft:overworld", 0, 0, 16, 2, Protocol.SEED_MAP_UNAVAILABLE, emptyList(), ByteArray(0),
        )
        assertEquals(unavailable, roundTrip(encode { unavailable.encode(it) }, Messages.SeedMapTile::decode))

        val sreq = Messages.SeedStructuresRequest(11, "minecraft:overworld", -2, 3)
        assertEquals(sreq, roundTrip(encode { sreq.encode(it) }, Messages.SeedStructuresRequest::decode))
        val structs = Messages.SeedStructures(
            11, "minecraft:overworld", -2, 3, 0,
            listOf(Messages.StructureEntry("minecraft:village_plains", 12, -48, 198, -756, 180, 60, -780, 230, 90, -730)),
        )
        assertEquals(structs, roundTrip(encode { structs.encode(it) }, Messages.SeedStructures::decode))

        val treq = Messages.SeedTerrainRequest(12, "minecraft:overworld", 5, -6)
        assertEquals(treq, roundTrip(encode { treq.encode(it) }, Messages.SeedTerrainRequest::decode))
        val cols = ByteArray(Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES).also { it[0] = 0x40 }
        val terrain = Messages.SeedTerrainChunk(
            12, "minecraft:overworld", 5, -6, 0,
            listOf(Messages.PaletteEntry("minecraft:grass_block", 1, 2, 3, 0)), palette, cols,
        )
        val decodedTerrain = roundTrip(encode { terrain.encode(it) }, Messages.SeedTerrainChunk::decode)
        assertEquals(12, decodedTerrain.requestId)
        assertEquals(5, decodedTerrain.chunkX)
        assertEquals(-6, decodedTerrain.chunkZ)
        assertEquals(1, decodedTerrain.palette.size)
        assertArrayEquals(cols, decodedTerrain.columns)

        val rreq = Messages.SeedReliefRequest(13, "minecraft:overworld", -512, 1024, 1024, 32)
        assertEquals(rreq, roundTrip(encode { rreq.encode(it) }, Messages.SeedReliefRequest::decode))
        val relief = Messages.SeedRelief(13, "minecraft:overworld", -512, 1024, 4, 2, 0, -1, 100, shortArrayOf(63, 64, -1, 100))
        assertEquals(relief, roundTrip(encode { relief.encode(it) }, Messages.SeedRelief::decode))
        val noRelief = Messages.SeedRelief(14, "minecraft:overworld", 0, 0, 4, 2, Protocol.SEED_RELIEF_UNAVAILABLE, 0, 0, shortArrayOf())
        assertEquals(noRelief, roundTrip(encode { noRelief.encode(it) }, Messages.SeedRelief::decode))

        val qureq = Messages.SeedSearchRequest(15, Protocol.SEED_SEARCH_TERRAIN, "minecraft:overworld", 120, -340, 8000, "plains", "", 5, 48)
        assertEquals(qureq, roundTrip(encode { qureq.encode(it) }, Messages.SeedSearchRequest::decode))
        val search = Messages.SeedSearch(
            15, Protocol.SEED_SEARCH_TERRAIN, 0, "1 resultat",
            listOf(Messages.SearchResult(512, -1024, 0, 0, 1234, "minecraft:plains", "", 3)),
        )
        assertEquals(search, roundTrip(encode { search.encode(it) }, Messages.SeedSearch::decode))
        try {
            val bad = Messages.SeedSearchRequest(15, 9, "minecraft:overworld", 0, 0, 8000, "", "", 0, 0)
            Messages.SeedSearchRequest.decode(PayloadReader(encode { bad.encode(it) }))
            fail("type de recherche invalide accepte")
        } catch (expected: ProtocolException) {
            // ok
        }
        try {
            Messages.SeedMapRequest.decode(PayloadReader(FrameCodec.unhex(
                "0000000100136d696e6563726166743a6f766572776f726c640000000000000000000000000000",
            )))
            fail("taille de tuile nulle acceptee")
        } catch (expected: ProtocolException) {
            // ok
        }
    }

    @Test
    fun goldenBytesMatchPcMod() {
        // Vecteurs identiques à ProtocolTest.java (mod PC) : tout écart casse l'interopérabilité.
        val hello = Messages.Hello(1, "0.1.0", "dev-1", "Pixel", 0)
        assertEquals("010005302e312e3000056465762d310005506978656c00", FrameCodec.hex(encode { hello.encode(it) }))

        val world = Messages.WorldState(
            "wk-1", "Monde", "", "minecraft:overworld", 6000L, 123456L,
            "minecraft:plains", Protocol.WORLD_DAY, 2, 63, 123456789L,
        )
        assertEquals(
            "0004776b2d3100054d6f6e6465000000136d696e6563726166743a6f766572776f726c640000000000001770000000000001e24000106d696e6563726166743a706c61696e7304020000003f00000000075bcd15",
            FrameCodec.hex(encode { world.encode(it) }),
        )

        val unload = Messages.ChunkUnload("minecraft:overworld", 1, -2)
        assertEquals("00136d696e6563726166743a6f766572776f726c6400000001fffffffe0000000000", FrameCodec.hex(encode { unload.encode(it) }))

        val sub = Messages.Subscriptions(true, 8, 10, false, true, Protocol.MAP_KIND_CAVE, true, -32)
        assertEquals(sub, roundTrip(encode { sub.encode(it) }, Messages.Subscriptions::decode))

        val entities = Messages.Entities(
            "minecraft:overworld",
            listOf(Messages.EntityEntry(42, 12.5, 64.0, -3.25, "minecraft:zombie", Protocol.ENTITY_HOSTILE, "")),
            listOf(Messages.EntityExtra(0x55FFFF, "")),
        )
        assertEquals(entities, roundTrip(encode { entities.encode(it) }, Messages.Entities::decode))

        val marks = Messages.AutoMarks(
            "minecraft:overworld",
            listOf(Messages.MarkEntry(Protocol.MARK_DEATH, 1.0, 64.0, -2.0, "Mort")),
        )
        assertEquals(marks, roundTrip(encode { marks.encode(it) }, Messages.AutoMarks::decode))
        assertEquals(
            Messages.SendChat("salut"),
            roundTrip(encode { Messages.SendChat("salut").encode(it) }, Messages.SendChat::decode),
        )
    }

    @Test
    fun pairingCodeDerivationMatchesPc() {
        // Le code est dérivé des 3 premiers octets de SHA-256(SPKI) modulo 1_000_000.
        assertEquals("000000", Tls.pairingCodeFromSpki(byteArrayOf(0, 0, 0)))
        assertEquals("999999", Tls.pairingCodeFromSpki(byteArrayOf(0x0F, 0x42, 0x3F))) // 0x0F423F = 999999
        assertEquals("040000", Tls.pairingCodeFromSpki(byteArrayOf(0x00, 0x9C.toByte(), 0x40))) // 0x009C40 = 40000
        assertEquals("193046", Tls.pairingCodeFromSpki(byteArrayOf(0x12, 0x34, 0x56))) // 0x123456 = 1193046 % 1e6
    }
}
