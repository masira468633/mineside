package com.masira.mineside.map

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.masira.mineside.protocol.Protocol
import java.io.File

/**
 * Stockage persistant de la carte (SQLite brut, sans Room) :
 * - `chunks` : payload MAP_CHUNK brut indexé par (worldKey, dimension, chunkX, chunkZ, kind, y) ;
 *   kind = 0 surface, 1 grotte ; y = tranche Y (pas de 16) pour les grottes, 0 en surface ;
 * - `waypoints` : waypoints et marqueurs de mort par monde + dimension (icône, groupe, set, temporaire).
 */
class MapStore(context: Context) {
    private val appContext = context.applicationContext
    private var helper = Helper(appContext)
    private val dbFile: File get() = appContext.getDatabasePath("mineside_map.db")

    init {
        runCatching { helper.setWriteAheadLoggingEnabled(true) }
    }

    fun saveChunk(
        worldKey: String,
        dimension: String,
        chunkX: Int,
        chunkZ: Int,
        kind: Int,
        payload: ByteArray,
        y: Int = 0,
    ) {
        try {
            val cv = ContentValues().apply {
                put("world", worldKey)
                put("dim", dimension)
                put("cx", chunkX)
                put("cz", chunkZ)
                put("kind", kind)
                put("y", y)
                put("payload", payload)
                put("updated", System.currentTimeMillis())
            }
            helper.writableDatabase.insertWithOnConflict("chunks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Exception) {
            // stockage best-effort : la carte reste utilisable en mémoire
        }
    }

    fun loadChunks(
        worldKey: String,
        dimension: String,
        kind: Int = Protocol.MAP_KIND_SURFACE,
        y: Int = 0,
    ): List<Pair<Long, ByteArray>> {
        val out = ArrayList<Pair<Long, ByteArray>>()
        try {
            helper.readableDatabase.query(
                "chunks", arrayOf("cx", "cz", "payload"),
                "world = ? AND dim = ? AND kind = ? AND y = ?",
                arrayOf(worldKey, dimension, kind.toString(), y.toString()),
                null, null, "updated ASC",
            ).use { c ->
                while (c.moveToNext()) {
                    val cx = c.getInt(0)
                    val cz = c.getInt(1)
                    val payload = c.getBlob(2) ?: continue
                    out.add(ChunkTile.keyOf(cx, cz) to payload)
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    /** Nombre de chunks stockés et taille du fichier SQLite. */
    fun stats(): Pair<Int, Long> {
        var count = 0
        try {
            helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM chunks", null).use { c ->
                if (c.moveToFirst()) count = c.getInt(0)
            }
        } catch (_: Exception) {
        }
        return count to (if (dbFile.exists()) dbFile.length() else 0L)
    }

    fun clearDimension(worldKey: String, dimension: String) {
        try {
            val db = helper.writableDatabase
            db.delete("chunks", "world = ? AND dim = ?", arrayOf(worldKey, dimension))
            db.delete("seed_tiles", "world = ? AND dim = ?", arrayOf(worldKey, dimension))
            db.delete("seed_structures", "world = ? AND dim = ?", arrayOf(worldKey, dimension))
            db.delete("seed_terrain", "world = ? AND dim = ?", arrayOf(worldKey, dimension))
            db.delete("seed_relief", "world = ? AND dim = ?", arrayOf(worldKey, dimension))
            vacuum()
        } catch (_: Exception) {
        }
    }

    fun clearWorld(worldKey: String) {
        try {
            val db = helper.writableDatabase
            db.delete("chunks", "world = ?", arrayOf(worldKey))
            db.delete("seed_tiles", "world = ?", arrayOf(worldKey))
            db.delete("seed_structures", "world = ?", arrayOf(worldKey))
            db.delete("seed_terrain", "world = ?", arrayOf(worldKey))
            db.delete("seed_relief", "world = ?", arrayOf(worldKey))
            db.delete("waypoints", "world = ?", arrayOf(worldKey))
            vacuum()
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ waypoints : sets

    fun renameWaypointSet(worldKey: String, oldName: String, newName: String) {
        try {
            val cv = ContentValues().apply { put("set_name", newName) }
            helper.writableDatabase.update("waypoints", cv, "world = ? AND set_name = ?", arrayOf(worldKey, oldName))
        } catch (_: Exception) {
        }
    }

    fun deleteWaypointSet(worldKey: String, setName: String) {
        try {
            helper.writableDatabase.delete("waypoints", "world = ? AND set_name = ?", arrayOf(worldKey, setName))
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------ carte seed (tuiles de biomes)

    fun saveSeedTile(worldKey: String, worldSeed: Long, tile: SeedTile) {
        try {
            val paletteBytes = java.io.ByteArrayOutputStream(tile.palette.size * 4 + 4).use { bos ->
                java.io.DataOutputStream(bos).use { out ->
                    out.writeInt(tile.palette.size)
                    for (c in tile.palette) out.writeInt(c)
                }
                bos.toByteArray()
            }
            val cv = ContentValues().apply {
                put("world", worldKey)
                put("dim", tile.dimension)
                put("qx", tile.quartX)
                put("qz", tile.quartZ)
                put("qy", tile.quartY)
                put("size", tile.size)
                put("span", tile.spanQuarts)
                put("seed", worldSeed)
                put("palette", paletteBytes)
                put("ids", tile.biomeIds.joinToString("\n"))
                put("indices", tile.indices)
                put("updated", System.currentTimeMillis())
            }
            helper.writableDatabase.insertWithOnConflict("seed_tiles", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Exception) {
        }
    }

    fun loadSeedTiles(worldKey: String, worldSeed: Long, dimension: String): List<SeedTile> {
        val out = ArrayList<SeedTile>()
        try {
            helper.readableDatabase.query(
                "seed_tiles",
                arrayOf("dim", "qx", "qz", "qy", "size", "palette", "ids", "indices", "span"),
                "world = ? AND seed = ? AND dim = ?",
                arrayOf(worldKey, worldSeed.toString(), dimension),
                null, null, "updated ASC",
            ).use { c ->
                while (c.moveToNext()) {
                    val dim = c.getString(0) ?: continue
                    val qx = c.getInt(1)
                    val qz = c.getInt(2)
                    val qy = c.getInt(3)
                    val size = c.getInt(4)
                    val paletteBytes = c.getBlob(5) ?: continue
                    val idsRaw = c.getString(6).orEmpty()
                    val indices = c.getBlob(7) ?: continue
                    if (size < 1 || size > Protocol.SEED_MAP_MAX_SIZE) continue
                    if (indices.size < size * size) continue
                    val palette = try {
                        java.io.DataInputStream(paletteBytes.inputStream()).use { inp ->
                            val n = inp.readInt()
                            if (n < 0 || n > Protocol.SEED_MAP_MAX_PALETTE) return@use null
                            IntArray(n) { inp.readInt() }
                        }
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    val ids = if (idsRaw.isEmpty()) emptyList() else idsRaw.split('\n')
                    val spanRaw = c.getInt(8)
                    val span = if (spanRaw >= size && spanRaw <= Protocol.SEED_MAP_MAX_SPAN_QUARTS && spanRaw % size == 0) spanRaw else size
                    out.add(SeedTile(dim, qx, qz, qy, size, palette, ids, indices, span))
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    /** Compacte le fichier SQLite (fichiers plus légers après suppression). */
    // ------------------------------------------------------------ carte seed (structures / terrain)

    fun saveSeedStructure(worldKey: String, worldSeed: Long, dimension: String, cellX: Int, cellZ: Int, payload: ByteArray) {
        try {
            val cv = ContentValues().apply {
                put("world", worldKey)
                put("dim", dimension)
                put("cell_x", cellX)
                put("cell_z", cellZ)
                put("seed", worldSeed)
                put("payload", payload)
                put("updated", System.currentTimeMillis())
            }
            helper.writableDatabase.insertWithOnConflict("seed_structures", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Exception) {
        }
    }

    fun loadSeedStructures(worldKey: String, worldSeed: Long, dimension: String): List<Pair<Pair<Int, Int>, ByteArray>> {
        val out = ArrayList<Pair<Pair<Int, Int>, ByteArray>>()
        try {
            helper.readableDatabase.query(
                "seed_structures", arrayOf("cell_x", "cell_z", "payload"),
                "world = ? AND seed = ? AND dim = ?",
                arrayOf(worldKey, worldSeed.toString(), dimension),
                null, null, "updated ASC",
            ).use { c ->
                while (c.moveToNext()) {
                    val payload = c.getBlob(2) ?: continue
                    out.add((c.getInt(0) to c.getInt(1)) to payload)
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun saveSeedTerrain(worldKey: String, worldSeed: Long, dimension: String, chunkX: Int, chunkZ: Int, payload: ByteArray) {
        try {
            val cv = ContentValues().apply {
                put("world", worldKey)
                put("dim", dimension)
                put("cx", chunkX)
                put("cz", chunkZ)
                put("seed", worldSeed)
                put("payload", payload)
                put("updated", System.currentTimeMillis())
            }
            helper.writableDatabase.insertWithOnConflict("seed_terrain", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Exception) {
        }
    }

    fun loadSeedTerrain(worldKey: String, worldSeed: Long, dimension: String): List<Pair<Long, ByteArray>> {
        val out = ArrayList<Pair<Long, ByteArray>>()
        try {
            helper.readableDatabase.query(
                "seed_terrain", arrayOf("cx", "cz", "payload"),
                "world = ? AND seed = ? AND dim = ?",
                arrayOf(worldKey, worldSeed.toString(), dimension),
                null, null, "updated ASC",
            ).use { c ->
                while (c.moveToNext()) {
                    val payload = c.getBlob(2) ?: continue
                    out.add(ChunkTile.keyOf(c.getInt(0), c.getInt(1)) to payload)
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun saveSeedRelief(
        worldKey: String,
        worldSeed: Long,
        dimension: String,
        blockX: Int,
        blockZ: Int,
        spanBlocks: Int,
        payload: ByteArray,
    ) {
        try {
            val cv = ContentValues().apply {
                put("world", worldKey)
                put("dim", dimension)
                put("bx", blockX)
                put("bz", blockZ)
                put("span", spanBlocks)
                put("seed", worldSeed)
                put("payload", payload)
                put("updated", System.currentTimeMillis())
            }
            helper.writableDatabase.insertWithOnConflict("seed_relief", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Exception) {
        }
    }

    fun loadSeedRelief(worldKey: String, worldSeed: Long, dimension: String): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        try {
            helper.readableDatabase.query(
                "seed_relief", arrayOf("payload"),
                "world = ? AND seed = ? AND dim = ?",
                arrayOf(worldKey, worldSeed.toString(), dimension),
                null, null, "updated ASC",
            ).use { c ->
                while (c.moveToNext()) {
                    val payload = c.getBlob(0) ?: continue
                    out.add(payload)
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun vacuum() {
        try {
            helper.writableDatabase.execSQL("VACUUM")
        } catch (_: Exception) {
        }
    }

    /** Sauvegarde la base complète dans un fichier (VACUUM INTO = copie compacte cohérente). */
    fun backupTo(dest: File): Boolean {
        return try {
            dest.parentFile?.mkdirs()
            if (dest.exists()) dest.delete()
            val path = dest.absolutePath.replace("'", "''")
            helper.writableDatabase.execSQL("VACUUM INTO '$path'")
            dest.exists() && dest.length() > 0
        } catch (_: Exception) {
            false
        }
    }

    /** Restaure la base depuis un fichier de sauvegarde ; recharge les structures internes. */
    fun restoreFrom(src: File): Boolean {
        if (!src.exists() || src.length() == 0L) return false
        return try {
            helper.close()
            val path = dbFile.absolutePath
            dbFile.parentFile?.mkdirs()
            File(path).delete()
            File("$path-wal").delete()
            File("$path-shm").delete()
            File("$path-journal").delete()
            src.copyTo(File(path), overwrite = true)
            helper = Helper(appContext)
            true
        } catch (_: Exception) {
            helper = Helper(appContext)
            false
        }
    }

    fun addWaypoint(
        worldKey: String, dimension: String, x: Double, y: Double, z: Double,
        name: String, colorArgb: Int, kind: Int = 0,
        icon: String = "", group: String = "", setName: String = "default", temporary: Boolean = false,
    ): Waypoint? {
        return try {
            val cv = ContentValues().apply {
                put("world", worldKey)
                put("dim", dimension)
                put("x", x)
                put("y", y)
                put("z", z)
                put("name", name)
                put("color", colorArgb)
                put("kind", kind)
                put("icon", icon)
                put("grp", group)
                put("set_name", setName)
                put("temporary", if (temporary) 1 else 0)
                put("created", System.currentTimeMillis())
            }
            val id = helper.writableDatabase.insertOrThrow("waypoints", null, cv)
            Waypoint(id, worldKey, dimension, x, y, z, name, colorArgb, kind, icon, group, setName, temporary)
        } catch (_: Exception) {
            null
        }
    }

    /** Réinsère un waypoint avec son id exact (annulation de suppression / import avec id). */
    fun saveWaypoint(wp: Waypoint, keepId: Boolean = true): Boolean {
        return try {
            val cv = ContentValues().apply {
                if (keepId) put("id", wp.id)
                put("world", wp.worldKey)
                put("dim", wp.dimension)
                put("x", wp.x)
                put("y", wp.y)
                put("z", wp.z)
                put("name", wp.name)
                put("color", wp.colorArgb)
                put("kind", wp.kind)
                put("icon", wp.icon)
                put("grp", wp.group)
                put("set_name", wp.setName)
                put("temporary", if (wp.temporary) 1 else 0)
                put("created", System.currentTimeMillis())
            }
            helper.writableDatabase.insertWithOnConflict("waypoints", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun listWaypoints(worldKey: String, dimension: String): List<Waypoint> {
        val out = ArrayList<Waypoint>()
        try {
            helper.readableDatabase.query(
                "waypoints",
                arrayOf("id", "x", "y", "z", "name", "color", "kind", "icon", "grp", "set_name", "temporary"),
                "world = ? AND dim = ?", arrayOf(worldKey, dimension), null, null, "created ASC",
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        Waypoint(
                            c.getLong(0), worldKey, dimension, c.getDouble(1), c.getDouble(2), c.getDouble(3),
                            c.getString(4) ?: "Waypoint", c.getInt(5), c.getInt(6),
                            c.getString(7) ?: "", c.getString(8) ?: "", c.getString(9) ?: "default",
                            c.getInt(10) != 0,
                        ),
                    )
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun deleteWaypoint(id: Long) {
        try {
            helper.writableDatabase.delete("waypoints", "id = ?", arrayOf(id.toString()))
        } catch (_: Exception) {
        }
    }

    fun close() {
        helper.close()
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, "mineside_map.db", null, 6) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS chunks (" +
                    "world TEXT NOT NULL, dim TEXT NOT NULL, cx INTEGER NOT NULL, cz INTEGER NOT NULL, " +
                    "kind INTEGER NOT NULL DEFAULT 0, y INTEGER NOT NULL DEFAULT 0, payload BLOB NOT NULL, " +
                    "updated INTEGER NOT NULL, PRIMARY KEY (world, dim, cx, cz, kind, y))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS waypoints (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, world TEXT NOT NULL, dim TEXT NOT NULL, " +
                    "x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL, name TEXT NOT NULL, " +
                    "color INTEGER NOT NULL, kind INTEGER NOT NULL, icon TEXT NOT NULL DEFAULT '', " +
                    "grp TEXT NOT NULL DEFAULT '', set_name TEXT NOT NULL DEFAULT 'default', " +
                    "temporary INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS waypoints_world_dim ON waypoints (world, dim)")
            createSeedTable(db)
            createSeedExtraTables(db)
            createSeedReliefTable(db)
        }

        private fun createSeedTable(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS seed_tiles (" +
                    "world TEXT NOT NULL, dim TEXT NOT NULL, qx INTEGER NOT NULL, qz INTEGER NOT NULL, " +
                    "qy INTEGER NOT NULL, size INTEGER NOT NULL, span INTEGER NOT NULL DEFAULT 0, " +
                    "seed INTEGER NOT NULL, palette BLOB NOT NULL, " +
                    "ids TEXT NOT NULL, indices BLOB NOT NULL, updated INTEGER NOT NULL, " +
                    "PRIMARY KEY (world, dim, qx, qz, qy, size, span))",
            )
        }

        private fun createSeedExtraTables(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS seed_structures (" +
                    "world TEXT NOT NULL, dim TEXT NOT NULL, cell_x INTEGER NOT NULL, cell_z INTEGER NOT NULL, " +
                    "seed INTEGER NOT NULL, payload BLOB NOT NULL, updated INTEGER NOT NULL, " +
                    "PRIMARY KEY (world, dim, cell_x, cell_z, seed))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS seed_terrain (" +
                    "world TEXT NOT NULL, dim TEXT NOT NULL, cx INTEGER NOT NULL, cz INTEGER NOT NULL, " +
                    "seed INTEGER NOT NULL, payload BLOB NOT NULL, updated INTEGER NOT NULL, " +
                    "PRIMARY KEY (world, dim, cx, cz, seed))",
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                // Migration v1 -> v2 : ajoute kind (surface/grotte) sans perdre les chunks ni les waypoints.
                db.execSQL("ALTER TABLE chunks RENAME TO chunks_v1")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS chunks (" +
                        "world TEXT NOT NULL, dim TEXT NOT NULL, cx INTEGER NOT NULL, cz INTEGER NOT NULL, " +
                        "kind INTEGER NOT NULL DEFAULT 0, y INTEGER NOT NULL DEFAULT 0, payload BLOB NOT NULL, " +
                        "updated INTEGER NOT NULL, PRIMARY KEY (world, dim, cx, cz, kind, y))",
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO chunks (world, dim, cx, cz, kind, y, payload, updated) " +
                        "SELECT world, dim, cx, cz, 0, 0, payload, updated FROM chunks_v1",
                )
                db.execSQL("DROP TABLE IF EXISTS chunks_v1")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS waypoints (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT, world TEXT NOT NULL, dim TEXT NOT NULL, " +
                        "x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL, name TEXT NOT NULL, " +
                        "color INTEGER NOT NULL, kind INTEGER NOT NULL, icon TEXT NOT NULL DEFAULT '', " +
                        "grp TEXT NOT NULL DEFAULT '', set_name TEXT NOT NULL DEFAULT 'default', " +
                        "temporary INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS waypoints_world_dim ON waypoints (world, dim)")
            }
            if (oldVersion < 3) {
                // Migration v2 -> v3 : multi-couches Y pour les grottes + champs avancés des waypoints.
                db.execSQL("ALTER TABLE chunks RENAME TO chunks_v2")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS chunks (" +
                        "world TEXT NOT NULL, dim TEXT NOT NULL, cx INTEGER NOT NULL, cz INTEGER NOT NULL, " +
                        "kind INTEGER NOT NULL DEFAULT 0, y INTEGER NOT NULL DEFAULT 0, payload BLOB NOT NULL, " +
                        "updated INTEGER NOT NULL, PRIMARY KEY (world, dim, cx, cz, kind, y))",
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO chunks (world, dim, cx, cz, kind, y, payload, updated) " +
                        "SELECT world, dim, cx, cz, kind, 0, payload, updated FROM chunks_v2",
                )
                db.execSQL("DROP TABLE IF EXISTS chunks_v2")
                for (col in listOf(
                    "icon TEXT NOT NULL DEFAULT ''",
                    "grp TEXT NOT NULL DEFAULT ''",
                    "set_name TEXT NOT NULL DEFAULT 'default'",
                    "temporary INTEGER NOT NULL DEFAULT 0",
                )) {
                    runCatching { db.execSQL("ALTER TABLE waypoints ADD COLUMN $col") }
                }
            }
            if (oldVersion < 4) {
                // Migration v3 -> v4 : cache des tuiles de la carte seed (biomes réels par graine).
                createSeedTable(db)
            }
            if (oldVersion < 5) {
                // Migration v4 -> v5 : colonne span (LOD) dans seed_tiles + structures/terrain seed.
                runCatching {
                    db.execSQL("ALTER TABLE seed_tiles RENAME TO seed_tiles_v4")
                    createSeedTable(db)
                    db.execSQL(
                        "INSERT OR IGNORE INTO seed_tiles (world, dim, qx, qz, qy, size, span, seed, palette, ids, indices, updated) " +
                            "SELECT world, dim, qx, qz, qy, size, size, seed, palette, ids, indices, updated FROM seed_tiles_v4",
                    )
                    db.execSQL("DROP TABLE IF EXISTS seed_tiles_v4")
                }
                createSeedExtraTables(db)
            }
            if (oldVersion < 6) {
                // Migration v5 -> v6 : cache des tuiles de relief (calque Elevation).
                createSeedReliefTable(db)
            }
        }

        private fun createSeedReliefTable(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS seed_relief (" +
                    "world TEXT NOT NULL, dim TEXT NOT NULL, bx INTEGER NOT NULL, bz INTEGER NOT NULL, " +
                    "span INTEGER NOT NULL, seed INTEGER NOT NULL, payload BLOB NOT NULL, updated INTEGER NOT NULL, " +
                    "PRIMARY KEY (world, dim, bx, bz, span, seed))",
            )
        }
    }
}
