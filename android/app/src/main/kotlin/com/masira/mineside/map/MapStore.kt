package com.masira.mineside.map

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Stockage persistant de la carte (SQLite brut, sans Room) :
 * - `chunks` : payload MAP_CHUNK brut indexé par (worldKey, dimension, chunkX, chunkZ) ;
 * - `waypoints` : waypoints et marqueurs de mort par monde + dimension.
 */
class MapStore(context: Context) {
    private val helper = Helper(context.applicationContext)

    fun saveChunk(worldKey: String, dimension: String, chunkX: Int, chunkZ: Int, payload: ByteArray) {
        try {
            val cv = ContentValues().apply {
                put("world", worldKey)
                put("dim", dimension)
                put("cx", chunkX)
                put("cz", chunkZ)
                put("payload", payload)
                put("updated", System.currentTimeMillis())
            }
            helper.writableDatabase.insertWithOnConflict("chunks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } catch (_: Exception) {
            // stockage best-effort : la carte reste utilisable en mémoire
        }
    }

    fun loadChunks(worldKey: String, dimension: String): List<Pair<Long, ByteArray>> {
        val out = ArrayList<Pair<Long, ByteArray>>()
        try {
            helper.readableDatabase.query(
                "chunks", arrayOf("cx", "cz", "payload"), "world = ? AND dim = ?", arrayOf(worldKey, dimension),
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

    fun addWaypoint(
        worldKey: String, dimension: String, x: Double, y: Double, z: Double,
        name: String, colorArgb: Int, kind: Int = 0,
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
                put("created", System.currentTimeMillis())
            }
            val id = helper.writableDatabase.insertOrThrow("waypoints", null, cv)
            Waypoint(id, worldKey, dimension, x, y, z, name, colorArgb, kind)
        } catch (_: Exception) {
            null
        }
    }

    fun listWaypoints(worldKey: String, dimension: String): List<Waypoint> {
        val out = ArrayList<Waypoint>()
        try {
            helper.readableDatabase.query(
                "waypoints", arrayOf("id", "x", "y", "z", "name", "color", "kind"),
                "world = ? AND dim = ?", arrayOf(worldKey, dimension), null, null, "created ASC",
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        Waypoint(
                            c.getLong(0), worldKey, dimension, c.getDouble(1), c.getDouble(2), c.getDouble(3),
                            c.getString(4) ?: "Waypoint", c.getInt(5), c.getInt(6),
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

    private class Helper(context: Context) : SQLiteOpenHelper(context, "mineside_map.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS chunks (" +
                    "world TEXT NOT NULL, dim TEXT NOT NULL, cx INTEGER NOT NULL, cz INTEGER NOT NULL, " +
                    "payload BLOB NOT NULL, updated INTEGER NOT NULL, PRIMARY KEY (world, dim, cx, cz))",
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS waypoints (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, world TEXT NOT NULL, dim TEXT NOT NULL, " +
                    "x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL, name TEXT NOT NULL, " +
                    "color INTEGER NOT NULL, kind INTEGER NOT NULL, created INTEGER NOT NULL)",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS waypoints_world_dim ON waypoints (world, dim)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            db.execSQL("DROP TABLE IF EXISTS chunks")
            db.execSQL("DROP TABLE IF EXISTS waypoints")
            onCreate(db)
        }
    }
}
