package com.masira.mineside.map

import com.masira.mineside.protocol.Messages
import com.masira.mineside.protocol.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapTileTest {

    @Test
    fun decodesColumnsAndColors() {
        val columns = ByteArray(Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES)
        // Colonne 0 : herbe (palette 0) au-dessus du niveau de la mer, biome 0, non vide.
        columns[0] = 0
        columns[1] = 64
        columns[2] = 0
        columns[3] = 0
        columns[4] = 0
        columns[5] = 0
        // Colonne 17 (x=1, z=1) : pierre (palette 1), sous l'eau.
        val o = 17 * Protocol.MAP_COLUMN_BYTES
        columns[o] = 0
        columns[o + 1] = 40
        columns[o + 2] = 0
        columns[o + 3] = 1
        columns[o + 4] = 0
        columns[o + 5] = (Protocol.MAP_COL_UNDERWATER or Protocol.MAP_COL_EMPTY).toByte()
        // Colonne 255 : vide.
        val e = 255 * Protocol.MAP_COLUMN_BYTES
        columns[e + 5] = Protocol.MAP_COL_EMPTY.toByte()

        val mc = Messages.MapChunk(
            "minecraft:overworld", 2, -3, Protocol.MAP_KIND_SURFACE,
            listOf(
                Messages.PaletteEntry("minecraft:grass_block", 127, 178, 56, Protocol.MAP_BLOCK_VEGETATION),
                Messages.PaletteEntry("minecraft:stone", 125, 125, 125, 0),
            ),
            listOf(Messages.BiomeEntry("minecraft:plains", 143, 191, 106)),
            columns,
        )
        val tile = ChunkTile.from(mc)
        assertEquals(ChunkTile.keyOf(2, -3), tile.key)
        assertEquals(64, tile.topY(0))
        assertEquals(40, tile.topY(17))
        assertEquals(0, tile.topY(255))
        // Herbe teintée par le biome (vert), pierre grise sous l'eau (plus bleutée), vide sombre.
        val grass = tile.colors[0]
        val stone = tile.colors[17]
        val empty = tile.colors[255]
        assertEquals(0xFF, (grass ushr 24) and 0xFF)
        assertEquals(0xFF, (stone ushr 24) and 0xFF)
        assertEquals(0xFF, (empty ushr 24) and 0xFF)
        assertTrue("herbe plutôt verte", ((grass shr 8) and 0xFF) > ((grass shr 16) and 0xFF))
        val stoneR = (stone shr 16) and 0xFF
        val stoneB = stone and 0xFF
        assertTrue("pierre sous l'eau plus bleue que rouge", stoneB > stoneR)
        assertNotEquals(grass, stone)
    }

    @Test
    fun caveTileShowsDarkWallsAndLighterOpenCavities() {
        val columns = ByteArray(Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES)
        // Colonne 0 : paroi pleine au niveau du joueur (pas de flag CAVE).
        columns[0] = 0
        columns[1] = 20
        columns[2] = 0
        columns[3] = 0
        columns[4] = 0
        columns[5] = 0
        // Colonne 1 : cavité ouverte (air au niveau du joueur, sol trouvé en dessous).
        val o = Protocol.MAP_COLUMN_BYTES
        columns[o] = 0
        columns[o + 1] = 15
        columns[o + 2] = 0
        columns[o + 3] = 0
        columns[o + 4] = 0
        columns[o + 5] = Protocol.MAP_COL_CAVE.toByte()
        // Colonne 255 : vide.
        columns[255 * Protocol.MAP_COLUMN_BYTES + 5] = Protocol.MAP_COL_EMPTY.toByte()

        val mc = Messages.MapChunk(
            "minecraft:overworld", 0, 0, Protocol.MAP_KIND_CAVE,
            listOf(Messages.PaletteEntry("minecraft:stone", 125, 125, 125, 0)),
            listOf(Messages.BiomeEntry("minecraft:plains", 143, 191, 106)),
            columns,
        )
        val tile = ChunkTile.from(mc)
        assertEquals(Protocol.MAP_KIND_CAVE, tile.kind)
        assertEquals(0, tile.sliceY)
        fun lum(c: Int) = ((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)
        val wall = tile.colors[0]
        val open = tile.colors[1]
        assertTrue("paroi sombre", lum(wall) < 200)
        assertTrue("cavité ouverte plus claire que la paroi", lum(open) > lum(wall) + 100)
        assertEquals(0xFF, (tile.colors[255] ushr 24) and 0xFF)
    }
}
