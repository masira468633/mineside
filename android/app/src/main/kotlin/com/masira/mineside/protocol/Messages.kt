package com.masira.mineside.protocol

/** Messages applicatifs MineSide v1 (encodage/décodage du payload). Miroir de Messages.java. */
object Messages {
    private const val MAX_EFFECTS = 64
    private const val MAX_TOKEN = 64
    // Memes bornes que le mod PC : coordonnees en blocs, quarts, chunks et cellules.
    private const val MAX_BLOCK_COORD = 30_000_000
    private const val MAX_QUART_COORD = MAX_BLOCK_COORD / 4
    private const val MAX_CHUNK_COORD = MAX_BLOCK_COORD / 16
    private const val MAX_CELL_COORD = 65_536

    private fun checkBound(value: Int, limit: Int, label: String) {
        if (value < -limit || value > limit) throw ProtocolException("$label hors bornes: $value")
    }

    // ---------------------------------------------------------------- session

    data class Hello(val protoMax: Int, val appVersion: String, val deviceId: String, val deviceName: String, val authMode: Int) {
        fun encode(w: PayloadWriter) {
            w.writeU8(protoMax).writeString(appVersion).writeString(deviceId).writeString(deviceName).writeU8(authMode)
        }

        companion object {
            fun decode(r: PayloadReader) = Hello(r.readU8(), r.readString(), r.readString(), r.readString(), r.readU8())
        }
    }

    data class HelloAck(val proto: Int, val modVersion: String, val serverName: String, val pairingOpen: Boolean, val capabilities: Int) {
        fun encode(w: PayloadWriter) {
            // u16 depuis P4 (CAP_SEED_MAP = bit 8) ; un ancien mod n'envoyait qu'un u8 (repli au d�codage).
            w.writeU8(proto).writeString(modVersion).writeString(serverName).writeBool(pairingOpen)
            // u16 little-endian : octet bas d'abord (compat ancien client/mod qui ne lit qu'un u8).
            .writeU8(capabilities and 0xFF).writeU8((capabilities ushr 8) and 0xFF)
        }

        companion object {
            fun decode(r: PayloadReader): HelloAck {
                val proto = r.readU8()
                val modVersion = r.readString()
                val serverName = r.readString()
                val pairingOpen = r.readBool()
                val capabilities = if (r.remaining() >= 1) {
                    val low = r.readU8()
                    val high = if (r.remaining() >= 1) r.readU8() else 0
                    low or (high shl 8)
                } else 0
                return HelloAck(proto, modVersion, serverName, pairingOpen, capabilities)
            }
        }
    }

    data class Pair(val code: String, val deviceName: String) {
        fun encode(w: PayloadWriter) {
            w.writeString(code).writeString(deviceName)
        }

        companion object {
            fun decode(r: PayloadReader) = Pair(r.readString(), r.readString())
        }
    }

    data class PairOk(val token: ByteArray, val deviceId: String) {
        fun encode(w: PayloadWriter) {
            w.writeBytes(token).writeString(deviceId)
        }

        override fun equals(other: Any?): Boolean =
            other is PairOk && token.contentEquals(other.token) && deviceId == other.deviceId

        override fun hashCode(): Int = 31 * token.contentHashCode() + deviceId.hashCode()

        companion object {
            fun decode(r: PayloadReader): PairOk {
                val token = r.readBytes()
                if (token.isEmpty() || token.size > MAX_TOKEN) throw ProtocolException("Taille de jeton invalide: ${token.size}")
                return PairOk(token, r.readString())
            }
        }
    }

    data class Auth(val deviceId: String, val token: ByteArray) {
        fun encode(w: PayloadWriter) {
            w.writeString(deviceId).writeBytes(token)
        }

        override fun equals(other: Any?): Boolean =
            other is Auth && deviceId == other.deviceId && token.contentEquals(other.token)

        override fun hashCode(): Int = 31 * deviceId.hashCode() + token.contentHashCode()

        companion object {
            fun decode(r: PayloadReader): Auth {
                val id = r.readString()
                val token = r.readBytes()
                if (token.isEmpty() || token.size > MAX_TOKEN) throw ProtocolException("Taille de jeton invalide: ${token.size}")
                return Auth(id, token)
            }
        }
    }

    data class AuthOk(val proto: Int, val modVersion: String) {
        fun encode(w: PayloadWriter) {
            w.writeU8(proto).writeString(modVersion)
        }

        companion object {
            fun decode(r: PayloadReader) = AuthOk(r.readU8(), r.readString())
        }
    }

    data class Error(val code: Int, val message: String) {
        fun encode(w: PayloadWriter) {
            w.writeU16(code).writeString(message)
        }

        companion object {
            fun decode(r: PayloadReader) = Error(r.readU16(), r.readString())
        }
    }

    data class PingPong(val timestampMs: Long) {
        fun encode(w: PayloadWriter) {
            w.writeI64(timestampMs)
        }

        companion object {
            fun decode(r: PayloadReader) = PingPong(r.readI64())
        }
    }

    data class Bye(val reason: String) {
        fun encode(w: PayloadWriter) {
            w.writeString(reason)
        }

        companion object {
            fun decode(r: PayloadReader) = Bye(r.readString())
        }
    }

    // ---------------------------------------------------------------- monde / joueur

    data class WorldState(
        val worldKey: String,
        val worldName: String,
        val serverAddress: String,
        val dimension: String,
        val dayTime: Long,
        val gameTime: Long,
        val biome: String,
        val flags: Int,
        val difficulty: Int,
        val seaLevel: Int,
        val seed: Long = 0L,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeString(worldKey).writeString(worldName).writeString(serverAddress).writeString(dimension)
                .writeI64(dayTime).writeI64(gameTime).writeString(biome).writeU8(flags).writeU8(difficulty).writeI32(seaLevel)
                .writeI64(seed)
        }

        companion object {
            fun decode(r: PayloadReader): WorldState {
                val worldKey = r.readString()
                val worldName = r.readString()
                val serverAddress = r.readString()
                val dimension = r.readString()
                val dayTime = r.readI64()
                val gameTime = r.readI64()
                val biome = r.readString()
                val flags = r.readU8()
                val difficulty = r.readU8()
                val seaLevel = r.readI32()
                // Champ ajouté en fin de payload (v1) : tolère les anciens mods sans graine.
                val seed = if (r.remaining() >= 8) r.readI64() else 0L
                return WorldState(worldKey, worldName, serverAddress, dimension, dayTime, gameTime, biome, flags, difficulty, seaLevel, seed)
            }
        }
    }

    // ---------------------------------------------------------------- carte

    data class PaletteEntry(val blockId: String, val r: Int, val g: Int, val b: Int, val kindFlags: Int) {
        val color: Int get() = (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

        fun encode(w: PayloadWriter) {
            w.writeString(blockId).writeU8(r).writeU8(g).writeU8(b).writeU8(kindFlags)
        }

        companion object {
            fun decode(r: PayloadReader) = PaletteEntry(r.readString(), r.readU8(), r.readU8(), r.readU8(), r.readU8())
        }
    }

    data class BiomeEntry(val id: String, val r: Int, val g: Int, val b: Int) {
        fun encode(w: PayloadWriter) {
            w.writeString(id).writeU8(r).writeU8(g).writeU8(b)
        }

        companion object {
            fun decode(r: PayloadReader) = BiomeEntry(r.readString(), r.readU8(), r.readU8(), r.readU8())
        }
    }

    /** Chunk de carte : palette de blocs, palette de biomes et 256 colonnes fixes de 6 octets (ordre z*16+x). */
    data class MapChunk(
        val dimension: String,
        val chunkX: Int,
        val chunkZ: Int,
        val kind: Int,
        val palette: List<PaletteEntry>,
        val biomes: List<BiomeEntry>,
        val columns: ByteArray,
        val y: Int = 0,
    ) {
        val key: Long get() = chunkKey(chunkX, chunkZ)

        init {
            require(columns.size == Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES) {
                "Colonnes de chunk invalides: ${columns.size}"
            }
        }

        fun topY(i: Int): Int {
            val o = i * Protocol.MAP_COLUMN_BYTES
            return ((columns[o].toInt() shl 8) or (columns[o + 1].toInt() and 0xFF)).toShort().toInt()
        }

        fun paletteIndex(i: Int): Int {
            val o = i * Protocol.MAP_COLUMN_BYTES + 2
            return ((columns[o].toInt() and 0xFF) shl 8) or (columns[o + 1].toInt() and 0xFF)
        }

        fun biomeIndex(i: Int): Int = columns[i * Protocol.MAP_COLUMN_BYTES + 4].toInt() and 0xFF

        fun colFlags(i: Int): Int = columns[i * Protocol.MAP_COLUMN_BYTES + 5].toInt() and 0xFF

        fun encode(w: PayloadWriter) {
            w.writeString(dimension).writeI32(chunkX).writeI32(chunkZ).writeU8(kind)
            w.writeVarInt(palette.size)
            for (e in palette) e.encode(w)
            w.writeVarInt(biomes.size)
            for (b in biomes) b.encode(w)
            w.writeRaw(columns)
            w.writeI32(y) // champ ajouté en fin de payload (v1) : tranche Y (grottes)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is MapChunk) return false
            return dimension == other.dimension && chunkX == other.chunkX && chunkZ == other.chunkZ &&
                kind == other.kind && y == other.y && palette == other.palette && biomes == other.biomes &&
                columns.contentEquals(other.columns)
        }

        override fun hashCode(): Int {
            var result = dimension.hashCode()
            result = 31 * result + chunkX
            result = 31 * result + chunkZ
            result = 31 * result + kind
            result = 31 * result + y
            result = 31 * result + palette.hashCode()
            result = 31 * result + biomes.hashCode()
            result = 31 * result + columns.contentHashCode()
            return result
        }

        companion object {
            fun chunkKey(chunkX: Int, chunkZ: Int): Long = (chunkX.toLong() shl 32) or (chunkZ.toLong() and 0xFFFFFFFFL)

            fun decode(r: PayloadReader): MapChunk {
                val dimension = r.readString()
                val chunkX = r.readI32()
                val chunkZ = r.readI32()
                val kind = r.readU8()
                val paletteLen = r.readVarInt()
                if (paletteLen < 0 || paletteLen > Protocol.MAP_MAX_PALETTE) throw ProtocolException("Palette de chunk invalide: $paletteLen")
                val palette = ArrayList<PaletteEntry>(paletteLen)
                for (i in 0 until paletteLen) palette.add(PaletteEntry.decode(r))
                val biomeLen = r.readVarInt()
                if (biomeLen < 0 || biomeLen > Protocol.MAP_MAX_BIOMES) throw ProtocolException("Palette de biomes invalide: $biomeLen")
                val biomes = ArrayList<BiomeEntry>(biomeLen)
                for (i in 0 until biomeLen) biomes.add(BiomeEntry.decode(r))
                val columns = r.readRaw(Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES)
                val y = if (r.remaining() >= 4) r.readI32() else 0
                return MapChunk(dimension, chunkX, chunkZ, kind, palette, biomes, columns, y)
            }
        }
    }

    data class ChunkUnload(
        val dimension: String,
        val chunkX: Int,
        val chunkZ: Int,
        val kind: Int = Protocol.MAP_KIND_SURFACE,
        val y: Int = 0,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeString(dimension).writeI32(chunkX).writeI32(chunkZ).writeU8(kind)
            w.writeI32(y)
        }

        companion object {
            fun decode(r: PayloadReader): ChunkUnload {
                val dimension = r.readString()
                val chunkX = r.readI32()
                val chunkZ = r.readI32()
                val kind = if (r.remaining() >= 1) r.readU8() else Protocol.MAP_KIND_SURFACE
                val y = if (r.remaining() >= 4) r.readI32() else 0
                return ChunkUnload(dimension, chunkX, chunkZ, kind, y)
            }
        }
    }

    /** Entité proche du joueur (radar de la carte). flags = ENTITY_* de Protocol. */
    data class EntityEntry(
        val id: Int,
        val x: Double,
        val y: Double,
        val z: Double,
        val typeId: String,
        val flags: Int,
        val name: String,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(id).writeF64(x).writeF64(y).writeF64(z).writeString(typeId).writeU8(flags).writeString(name)
        }

        companion object {
            fun decode(r: PayloadReader) =
                EntityEntry(r.readI32(), r.readF64(), r.readF64(), r.readF64(), r.readString(), r.readU8(), r.readString())
        }
    }

    /** Métadonnées ajoutées en fin de ENTITIES : couleur d'équipe (RGB 0xFFFFFF = aucune) et détail (id d'objet pour un item). */
    data class EntityExtra(val teamColor: Int = 0xFFFFFF, val detail: String = "") {
        fun encode(w: PayloadWriter) {
            w.writeI32(teamColor).writeString(detail)
        }

        companion object {
            fun decode(r: PayloadReader) = EntityExtra(r.readI32(), r.readString())
        }
    }

    /** Instantané périodique des entités autour du joueur (message ENTITIES). */
    data class Entities(
        val dimension: String,
        val entities: List<EntityEntry>,
        val extras: List<EntityExtra> = emptyList(),
    ) {
        fun encode(w: PayloadWriter) {
            w.writeString(dimension).writeVarInt(entities.size)
            for (e in entities) e.encode(w)
            w.writeVarInt(extras.size)
            for (e in extras) e.encode(w)
        }

        companion object {
            const val MAX_ENTITIES = 128

            fun decode(r: PayloadReader): Entities {
                val dimension = r.readString()
                val n = r.readVarInt()
                if (n < 0 || n > MAX_ENTITIES) throw ProtocolException("Trop d'entités: $n")
                val list = ArrayList<EntityEntry>(n)
                for (i in 0 until n) list.add(EntityEntry.decode(r))
                val extras = ArrayList<EntityExtra>()
                if (r.remaining() >= 1) {
                    val m = r.readVarInt()
                    if (m < 0 || m > MAX_ENTITIES) throw ProtocolException("Trop d'extras d'entités: $m")
                    for (i in 0 until m) extras.add(EntityExtra.decode(r))
                }
                return Entities(dimension, list, extras)
            }
        }
    }

    /** Point automatique découvert côté mod (mort, lit/ancre, portail, bannière, magnétite). */
    data class MarkEntry(val kind: Int, val x: Double, val y: Double, val z: Double, val name: String) {
        fun encode(w: PayloadWriter) {
            w.writeU8(kind).writeF64(x).writeF64(y).writeF64(z).writeString(name)
        }

        companion object {
            fun decode(r: PayloadReader) = MarkEntry(r.readU8(), r.readF64(), r.readF64(), r.readF64(), r.readString())
        }
    }

    /** Liste de points automatiques d'une dimension (message AUTO_MARKS). */
    data class AutoMarks(val dimension: String, val marks: List<MarkEntry>) {
        fun encode(w: PayloadWriter) {
            w.writeString(dimension).writeVarInt(marks.size)
            for (m in marks) m.encode(w)
        }

        companion object {
            const val MAX_MARKS = 256

            fun decode(r: PayloadReader): AutoMarks {
                val dimension = r.readString()
                val n = r.readVarInt()
                if (n < 0 || n > MAX_MARKS) throw ProtocolException("Trop de points automatiques: $n")
                val list = ArrayList<MarkEntry>(n)
                for (i in 0 until n) list.add(MarkEntry.decode(r))
                return AutoMarks(dimension, list)
            }
        }
    }

    data class Effect(val id: String, val amplifier: Int, val durationTicks: Int) {
        fun encode(w: PayloadWriter) {
            w.writeString(id).writeU8(amplifier).writeI32(durationTicks)
        }

        companion object {
            fun decode(r: PayloadReader) = Effect(r.readString(), r.readU8(), r.readI32())
        }
    }

    data class PlayerState(
        val flags: Int,
        val x: Double,
        val y: Double,
        val z: Double,
        val yaw: Float,
        val pitch: Float,
        val health: Float,
        val maxHealth: Float,
        val absorption: Float,
        val food: Int,
        val saturation: Float,
        val armor: Int,
        val xpLevel: Int,
        val xpProgress: Float,
        val air: Int,
        val effects: List<Effect>,
        val skyAccess: Int = 0,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(flags).writeF64(x).writeF64(y).writeF64(z).writeF32(yaw).writeF32(pitch)
                .writeF32(health).writeF32(maxHealth).writeF32(absorption)
                .writeU8(food).writeF32(saturation).writeU8(armor)
                .writeVarInt(xpLevel).writeF32(xpProgress).writeU16(air)
            w.writeVarInt(effects.size)
            for (e in effects) e.encode(w)
            w.writeU8(skyAccess) // champ ajouté en fin de payload (v1)
        }

        companion object {
            fun decode(r: PayloadReader): PlayerState {
                val flags = r.readI32()
                val x = r.readF64()
                val y = r.readF64()
                val z = r.readF64()
                val yaw = r.readF32()
                val pitch = r.readF32()
                val health = r.readF32()
                val maxHealth = r.readF32()
                val absorption = r.readF32()
                val food = r.readU8()
                val saturation = r.readF32()
                val armor = r.readU8()
                val xpLevel = r.readVarInt()
                val xpProgress = r.readF32()
                val air = r.readU16()
                val n = r.readVarInt()
                if (n < 0 || n > MAX_EFFECTS) throw ProtocolException("Nombre d'effets invalide: $n")
                val effects = ArrayList<Effect>(n)
                for (i in 0 until n) effects.add(Effect.decode(r))
                val skyAccess = if (r.remaining() >= 1) r.readU8() else 0
                return PlayerState(flags, x, y, z, yaw, pitch, health, maxHealth, absorption, food, saturation, armor, xpLevel, xpProgress, air, effects, skyAccess)
            }
        }
    }

    // ---------------------------------------------------------------- inventaire

    data class Slot(
        val index: Int,
        val itemId: String,
        val count: Int,
        val damage: Int,
        val maxDamage: Int,
        val flags: Int,
        val customName: String,
    ) {
        val empty: Boolean get() = itemId.isEmpty() || count <= 0
        val enchanted: Boolean get() = (flags and Protocol.SLOT_ENCHANTED) != 0
        val hasCustomName: Boolean get() = (flags and Protocol.SLOT_CUSTOM_NAME) != 0

        fun encode(w: PayloadWriter) {
            w.writeU8(index).writeString(itemId).writeU8(count).writeI16(damage).writeI16(maxDamage)
                .writeU16(flags).writeString(customName)
        }

        companion object {
            fun decode(r: PayloadReader) = Slot(r.readU8(), r.readString(), r.readU8(), r.readI16(), r.readI16(), r.readU16(), r.readString())
        }
    }

    data class InventoryFull(val syncId: Int, val slots: List<Slot>) {
        fun encode(w: PayloadWriter) {
            w.writeVarInt(syncId).writeVarInt(slots.size)
            for (s in slots) s.encode(w)
        }

        companion object {
            fun decode(r: PayloadReader): InventoryFull {
                val syncId = r.readVarInt()
                val n = r.readVarInt()
                if (n != Protocol.INVENTORY_SLOTS) throw ProtocolException("Inventaire complet invalide: $n slots")
                val slots = ArrayList<Slot>(n)
                for (i in 0 until n) {
                    val s = Slot.decode(r)
                    if (s.index != i) throw ProtocolException("Slot hors séquence: ${s.index} au lieu de $i")
                    slots.add(s)
                }
                return InventoryFull(syncId, slots)
            }
        }
    }

    data class InventorySlot(val syncId: Int, val slot: Slot) {
        fun encode(w: PayloadWriter) {
            w.writeVarInt(syncId)
            slot.encode(w)
        }

        companion object {
            fun decode(r: PayloadReader) = InventorySlot(r.readVarInt(), Slot.decode(r))
        }
    }

    // ---------------------------------------------------------------- commandes téléphone

    data class Subscriptions(
        val mapEnabled: Boolean,
        val mapRadiusChunks: Int,
        val stateRateHz: Int,
        val eventsEnabled: Boolean,
        val inventoryEnabled: Boolean,
        val mapMode: Int = Protocol.MAP_KIND_SURFACE,
        val entitiesEnabled: Boolean = false,
        val mapY: Int = Protocol.MAP_Y_AUTO,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeBool(mapEnabled).writeU8(mapRadiusChunks).writeU16(stateRateHz).writeBool(eventsEnabled)
                .writeBool(inventoryEnabled).writeU8(mapMode).writeBool(entitiesEnabled)
            w.writeI32(mapY) // champ ajouté en fin de payload (v1) : tranche Y demandée (grottes)
        }

        companion object {
            fun decode(r: PayloadReader): Subscriptions {
                val mapEnabled = r.readBool()
                val radius = r.readU8()
                val rate = r.readU16()
                val events = r.readBool()
                val inventory = r.readBool()
                // Champs ajoutés en fin de payload (v1) : tolère les anciennes apps/mod.
                val mapMode = if (r.remaining() >= 1) r.readU8() else Protocol.MAP_KIND_SURFACE
                val entities = if (r.remaining() >= 1) r.readBool() else false
                val mapY = if (r.remaining() >= 4) r.readI32() else Protocol.MAP_Y_AUTO
                val s = Subscriptions(mapEnabled, radius, rate, events, inventory, mapMode, entities, mapY)
                if (s.stateRateHz !in 1..10) throw ProtocolException("stateRateHz hors bornes: ${s.stateRateHz}")
                if (s.mapRadiusChunks > 32) throw ProtocolException("mapRadiusChunks hors bornes: ${s.mapRadiusChunks}")
                if (s.mapMode != Protocol.MAP_KIND_SURFACE && s.mapMode != Protocol.MAP_KIND_CAVE && s.mapMode != Protocol.MAP_KIND_AUTO) {
                    throw ProtocolException("mapMode inconnu: ${s.mapMode}")
                }
                if (s.mapMode != Protocol.MAP_KIND_CAVE && s.mapY != Protocol.MAP_Y_AUTO && s.mapY != 0) {
                    throw ProtocolException("mapY inattendu: ${s.mapY}")
                }
                return s
            }

            fun defaults() = Subscriptions(false, 0, 10, false, true)
        }
    }

    data class SeedMapRequest(
        val requestId: Int,
        val dimension: String,
        val quartX: Int,
        val quartZ: Int,
        val quartY: Int,
        val size: Int,
        val extFlags: Int = 0,
        val spanQuarts: Int = size,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(requestId).writeString(dimension).writeI32(quartX).writeI32(quartZ).writeI32(quartY).writeU16(size)
            // Champs ajoutés en fin de payload (v2) : ignorés par un ancien mod.
            w.writeU8(extFlags).writeU16(spanQuarts)
        }

        companion object {
            fun decode(r: PayloadReader): SeedMapRequest {
                val requestId = r.readI32()
                val dimension = r.readString()
                val qx = r.readI32()
                val qz = r.readI32()
                val qy = r.readI32()
                val size = r.readU16()
                if (size < 1 || size > Protocol.SEED_MAP_MAX_SIZE) throw ProtocolException("Taille de tuile seed invalide: $size")
                if (dimension.isEmpty() || dimension.length > 128) throw ProtocolException("Dimension seed invalide")
                var extFlags = 0
                var span = size
                if (r.remaining() >= 3) {
                    extFlags = r.readU8()
                    span = r.readU16()
                }
                if (span < size || span > Protocol.SEED_MAP_MAX_SPAN_QUARTS || span % size != 0) {
                    throw ProtocolException("Étendue de tuile seed invalide: $span (size $size)")
                }
                checkBound(qx, MAX_QUART_COORD, "quartX")
                checkBound(qz, MAX_QUART_COORD, "quartZ")
                checkBound(qy, 2_000_000, "quartY")
                return SeedMapRequest(requestId, dimension, qx, qz, qy, size, extFlags, span)
            }
        }
    }

    data class SeedMapTile(
        val requestId: Int,
        val dimension: String,
        val quartX: Int,
        val quartZ: Int,
        val quartY: Int,
        val size: Int,
        val flags: Int,
        val palette: List<BiomeEntry>,
        val indices: ByteArray,
        val extFlags: Int = 0,
        val spanQuarts: Int = size,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(requestId).writeString(dimension).writeI32(quartX).writeI32(quartZ).writeI32(quartY)
                .writeU16(size).writeU8(flags)
            w.writeVarInt(palette.size)
            for (b in palette) b.encode(w)
            w.writeRaw(indices)
            // Champs ajoutés en fin de payload (v2) : ignorés par un ancien client.
            w.writeU8(extFlags).writeU16(spanQuarts)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SeedMapTile) return false
            return requestId == other.requestId && dimension == other.dimension && quartX == other.quartX &&
                quartZ == other.quartZ && quartY == other.quartY && size == other.size && flags == other.flags &&
                extFlags == other.extFlags && spanQuarts == other.spanQuarts &&
                palette == other.palette && indices.contentEquals(other.indices)
        }

        override fun hashCode(): Int {
            var result = requestId
            result = 31 * result + dimension.hashCode()
            result = 31 * result + quartX
            result = 31 * result + quartZ
            result = 31 * result + quartY
            result = 31 * result + size
            result = 31 * result + flags
            result = 31 * result + extFlags
            result = 31 * result + spanQuarts
            result = 31 * result + palette.hashCode()
            result = 31 * result + indices.contentHashCode()
            return result
        }

        companion object {
            fun decode(r: PayloadReader): SeedMapTile {
                val requestId = r.readI32()
                val dimension = r.readString()
                val qx = r.readI32()
                val qz = r.readI32()
                val qy = r.readI32()
                if (dimension.isEmpty() || dimension.length > 128) throw ProtocolException("Dimension seed invalide")
                checkBound(qx, MAX_QUART_COORD, "quartX")
                checkBound(qz, MAX_QUART_COORD, "quartZ")
                checkBound(qy, 2_000_000, "quartY")
                val size = r.readU16()
                if (size < 1 || size > Protocol.SEED_MAP_MAX_SIZE) throw ProtocolException("Taille de tuile seed invalide: $size")
                val flags = r.readU8()
                val paletteLen = r.readVarInt()
                if (paletteLen < 0 || paletteLen > Protocol.SEED_MAP_MAX_PALETTE) {
                    throw ProtocolException("Palette de tuile seed invalide: $paletteLen")
                }
                val palette = ArrayList<BiomeEntry>(paletteLen)
                for (i in 0 until paletteLen) palette.add(BiomeEntry.decode(r))
                val indexCount = if (flags and Protocol.SEED_MAP_UNAVAILABLE != 0) 0 else size * size
                val indices = if (indexCount == 0) ByteArray(0) else r.readRaw(indexCount)
                var extFlags = 0
                var span = size
                if (r.remaining() >= 3) {
                    extFlags = r.readU8()
                    span = r.readU16()
                }
                if (span < size || span > Protocol.SEED_MAP_MAX_SPAN_QUARTS || span % size != 0) span = size
                return SeedMapTile(requestId, dimension, qx, qz, qy, size, flags, palette, indices, extFlags, span)
            }
        }
    }

    data class SeedStructuresRequest(val requestId: Int, val dimension: String, val cellX: Int, val cellZ: Int) {
        fun encode(w: PayloadWriter) {
            w.writeI32(requestId).writeString(dimension).writeI32(cellX).writeI32(cellZ)
        }

        companion object {
            fun decode(r: PayloadReader): SeedStructuresRequest {
                val requestId = r.readI32()
                val dimension = r.readString()
                val cellX = r.readI32()
                val cellZ = r.readI32()
                if (dimension.isEmpty() || dimension.length > 128) throw ProtocolException("Dimension seed invalide")
                checkBound(cellX, MAX_CELL_COORD, "cellX")
                checkBound(cellZ, MAX_CELL_COORD, "cellZ")
                return SeedStructuresRequest(requestId, dimension, cellX, cellZ)
            }
        }
    }

    data class StructureEntry(
        val id: String,
        val chunkX: Int,
        val chunkZ: Int,
        val locateX: Int,
        val locateZ: Int,
        val minX: Int,
        val minY: Int,
        val minZ: Int,
        val maxX: Int,
        val maxY: Int,
        val maxZ: Int,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeString(id).writeI32(chunkX).writeI32(chunkZ).writeI32(locateX).writeI32(locateZ)
                .writeI32(minX).writeI32(minY).writeI32(minZ).writeI32(maxX).writeI32(maxY).writeI32(maxZ)
        }

        companion object {
            fun decode(r: PayloadReader) = StructureEntry(
                r.readString(), r.readI32(), r.readI32(), r.readI32(), r.readI32(),
                r.readI32(), r.readI32(), r.readI32(), r.readI32(), r.readI32(), r.readI32(),
            )
        }
    }

    data class SeedStructures(
        val requestId: Int,
        val dimension: String,
        val cellX: Int,
        val cellZ: Int,
        val flags: Int,
        val structures: List<StructureEntry>,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(requestId).writeString(dimension).writeI32(cellX).writeI32(cellZ).writeU8(flags)
            w.writeVarInt(structures.size)
            for (e in structures) e.encode(w)
        }

        companion object {
            fun decode(r: PayloadReader): SeedStructures {
                val requestId = r.readI32()
                val dimension = r.readString()
                val cellX = r.readI32()
                val cellZ = r.readI32()
                if (dimension.isEmpty() || dimension.length > 128) throw ProtocolException("Dimension seed invalide")
                val flags = r.readU8()
                val count = r.readVarInt()
                if (count < 0 || count > 8192) throw ProtocolException("Nombre de structures invalide: $count")
                val out = ArrayList<StructureEntry>(count)
                for (i in 0 until count) out.add(StructureEntry.decode(r))
                return SeedStructures(requestId, dimension, cellX, cellZ, flags, out)
            }
        }
    }

    data class SeedTerrainRequest(val requestId: Int, val dimension: String, val chunkX: Int, val chunkZ: Int) {
        fun encode(w: PayloadWriter) {
            w.writeI32(requestId).writeString(dimension).writeI32(chunkX).writeI32(chunkZ)
        }

        companion object {
            fun decode(r: PayloadReader): SeedTerrainRequest {
                val requestId = r.readI32()
                val dimension = r.readString()
                val cx = r.readI32()
                val cz = r.readI32()
                if (dimension.isEmpty() || dimension.length > 128) throw ProtocolException("Dimension seed invalide")
                checkBound(cx, MAX_CHUNK_COORD, "chunkX")
                checkBound(cz, MAX_CHUNK_COORD, "chunkZ")
                return SeedTerrainRequest(requestId, dimension, cx, cz)
            }
        }
    }

    data class SeedTerrainChunk(
        val requestId: Int,
        val dimension: String,
        val chunkX: Int,
        val chunkZ: Int,
        val flags: Int,
        val palette: List<PaletteEntry>,
        val biomes: List<BiomeEntry>,
        val columns: ByteArray,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(requestId).writeString(dimension).writeI32(chunkX).writeI32(chunkZ).writeU8(flags)
            w.writeVarInt(palette.size)
            for (p in palette) p.encode(w)
            w.writeVarInt(biomes.size)
            for (b in biomes) b.encode(w)
            w.writeRaw(columns)
        }

        companion object {
            fun decode(r: PayloadReader): SeedTerrainChunk {
                val requestId = r.readI32()
                val dimension = r.readString()
                val cx = r.readI32()
                val cz = r.readI32()
                if (dimension.isEmpty() || dimension.length > 128) throw ProtocolException("Dimension seed invalide")
                val flags = r.readU8()
                val paletteLen = r.readVarInt()
                if (paletteLen < 0 || paletteLen > Protocol.SEED_TERRAIN_MAX_PALETTE) {
                    throw ProtocolException("Palette de terrain invalide: $paletteLen")
                }
                val palette = ArrayList<PaletteEntry>(paletteLen)
                for (i in 0 until paletteLen) palette.add(PaletteEntry.decode(r))
                val biomesLen = r.readVarInt()
                if (biomesLen < 0 || biomesLen > Protocol.MAP_MAX_BIOMES) {
                    throw ProtocolException("Biomes de terrain invalides: $biomesLen")
                }
                val biomes = ArrayList<BiomeEntry>(biomesLen)
                for (i in 0 until biomesLen) biomes.add(BiomeEntry.decode(r))
                val colsLen = if (flags and Protocol.SEED_TERRAIN_UNAVAILABLE != 0) 0 else Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES
                val columns = if (colsLen == 0) ByteArray(0) else r.readRaw(colsLen)
                return SeedTerrainChunk(requestId, dimension, cx, cz, flags, palette, biomes, columns)
            }
        }
    }

    data class SeedReliefRequest(
        val requestId: Int,
        val dimension: String,
        val blockX: Int,
        val blockZ: Int,
        val spanBlocks: Int,
        val size: Int,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(requestId).writeString(dimension).writeI32(blockX).writeI32(blockZ).writeU16(spanBlocks).writeU16(size)
        }

        companion object {
            fun decode(r: PayloadReader): SeedReliefRequest {
                val requestId = r.readI32()
                val dimension = r.readString()
                val bx = r.readI32()
                val bz = r.readI32()
                val span = r.readU16()
                val size = r.readU16()
                if (dimension.isEmpty() || dimension.length > 128) throw ProtocolException("Dimension relief invalide")
                if (size < 1 || size > Protocol.SEED_RELIEF_MAX_SIZE) throw ProtocolException("Taille de relief invalide: $size")
                if (span < size || span > Protocol.SEED_RELIEF_MAX_SPAN_BLOCKS || span % size != 0) {
                    throw ProtocolException("Étendue de relief invalide: $span (size $size)")
                }
                checkBound(bx, MAX_BLOCK_COORD, "blockX")
                checkBound(bz, MAX_BLOCK_COORD, "blockZ")
                return SeedReliefRequest(requestId, dimension, bx, bz, span, size)
            }
        }
    }

    data class SeedRelief(
        val requestId: Int,
        val dimension: String,
        val blockX: Int,
        val blockZ: Int,
        val spanBlocks: Int,
        val size: Int,
        val flags: Int,
        val minY: Int,
        val maxY: Int,
        val heights: ShortArray,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(requestId).writeString(dimension).writeI32(blockX).writeI32(blockZ).writeU16(spanBlocks)
                .writeU16(size).writeU8(flags).writeI16(minY).writeI16(maxY)
            if (flags and Protocol.SEED_RELIEF_UNAVAILABLE == 0) {
                for (h in heights) w.writeI16(h.toInt())
            }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SeedRelief) return false
            return requestId == other.requestId && dimension == other.dimension && blockX == other.blockX &&
                blockZ == other.blockZ && spanBlocks == other.spanBlocks && size == other.size &&
                flags == other.flags && minY == other.minY && maxY == other.maxY &&
                heights.contentEquals(other.heights)
        }

        override fun hashCode(): Int {
            var r = requestId
            r = 31 * r + dimension.hashCode()
            r = 31 * r + blockX
            r = 31 * r + blockZ
            r = 31 * r + spanBlocks
            r = 31 * r + size
            r = 31 * r + flags
            r = 31 * r + minY
            r = 31 * r + maxY
            r = 31 * r + heights.contentHashCode()
            return r
        }

        companion object {
            fun decode(r: PayloadReader): SeedRelief {
                val requestId = r.readI32()
                val dimension = r.readString()
                val bx = r.readI32()
                val bz = r.readI32()
                val span = r.readU16()
                val size = r.readU16()
                if (dimension.isEmpty() || dimension.length > 128) throw ProtocolException("Dimension relief invalide")
                if (size < 1 || size > Protocol.SEED_RELIEF_MAX_SIZE) throw ProtocolException("Taille de relief invalide: $size")
                if (span < size || span > Protocol.SEED_RELIEF_MAX_SPAN_BLOCKS || span % size != 0) {
                    throw ProtocolException("�tendue de relief invalide: $span (size $size)")
                }
                val flags = r.readU8()
                val minY = r.readI16()
                val maxY = r.readI16()
                val n = if (flags and Protocol.SEED_RELIEF_UNAVAILABLE != 0) 0 else size * size
                val heights = ShortArray(n)
                for (i in 0 until n) heights[i] = r.readI16().toShort()
                return SeedRelief(requestId, dimension, bx, bz, span, size, flags, minY, maxY, heights)
            }
        }
    }

    data class SeedSearchRequest(
        val requestId: Int,
        val kind: Int,
        val dimension: String,
        val originX: Int,
        val originZ: Int,
        val maxRadius: Int,
        val primary: String,
        val secondary: String,
        val maxDistance: Int,
        val minRadius: Int,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(requestId).writeU8(kind).writeString(dimension).writeI32(originX).writeI32(originZ)
                .writeI32(maxRadius).writeString(primary).writeString(secondary).writeI32(maxDistance).writeI32(minRadius)
        }

        companion object {
            fun decode(r: PayloadReader): SeedSearchRequest {
                val requestId = r.readI32()
                val kind = r.readU8()
                val dimension = r.readString()
                val originX = r.readI32()
                val originZ = r.readI32()
                val maxRadius = r.readI32()
                val primary = r.readString()
                val secondary = r.readString()
                val maxDistance = r.readI32()
                val minRadius = r.readI32()
                if (dimension.isEmpty() || dimension.length > 128) throw ProtocolException("Dimension recherche invalide")
                if (kind < Protocol.SEED_SEARCH_NEAREST_STRUCTURE || kind > Protocol.SEED_SEARCH_TERRAIN) {
                    throw ProtocolException("Type de recherche invalide: $kind")
                }
                if (maxRadius < 1 || maxRadius > Protocol.SEED_SEARCH_MAX_RADIUS) throw ProtocolException("Rayon de recherche invalide: $maxRadius")
                if (primary.length > 128 || secondary.length > 128) throw ProtocolException("Filtre de recherche trop long")
                if (maxDistance < 0 || maxDistance > Protocol.SEED_SEARCH_MAX_RADIUS) throw ProtocolException("Distance de recherche invalide: $maxDistance")
                if (minRadius < 0 || minRadius > 1024) throw ProtocolException("Rayon de plat invalide: $minRadius")
                checkBound(originX, MAX_BLOCK_COORD, "originX")
                checkBound(originZ, MAX_BLOCK_COORD, "originZ")
                return SeedSearchRequest(requestId, kind, dimension, originX, originZ, maxRadius, primary, secondary, maxDistance, minRadius)
            }
        }
    }

    data class SearchResult(
        val x: Int,
        val z: Int,
        val x2: Int,
        val z2: Int,
        val distance: Int,
        val id: String,
        val id2: String,
        val extra: Int,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(x).writeI32(z).writeI32(x2).writeI32(z2).writeI32(distance).writeString(id).writeString(id2).writeI32(extra)
        }

        companion object {
            fun decode(r: PayloadReader) = SearchResult(
                r.readI32(), r.readI32(), r.readI32(), r.readI32(), r.readI32(),
                r.readString(), r.readString(), r.readI32(),
            )
        }
    }

    data class SeedSearch(
        val requestId: Int,
        val kind: Int,
        val flags: Int,
        val message: String,
        val results: List<SearchResult>,
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(requestId).writeU8(kind).writeU8(flags).writeString(message)
            w.writeVarInt(results.size)
            for (e in results) e.encode(w)
        }

        companion object {
            fun decode(r: PayloadReader): SeedSearch {
                val requestId = r.readI32()
                val kind = r.readU8()
                val flags = r.readU8()
                val message = r.readString()
                if (message.length > 512) throw ProtocolException("Message de recherche trop long")
                val count = r.readVarInt()
                if (count < 0 || count > Protocol.SEED_SEARCH_MAX_RESULTS) throw ProtocolException("Nombre de r�sultats invalide: $count")
                val out = ArrayList<SearchResult>(count)
                for (i in 0 until count) out.add(SearchResult.decode(r))
                return SeedSearch(requestId, kind, flags, message, out)
            }
        }
    }

    data class RequestSync(val flags: Int) {
        fun encode(w: PayloadWriter) {
            w.writeU8(flags)
        }

        companion object {
            fun decode(r: PayloadReader) = RequestSync(r.readU8())
        }
    }

    data class SetOptions(val flags: Int) {
        fun encode(w: PayloadWriter) {
            w.writeU8(flags)
        }

        companion object {
            fun decode(r: PayloadReader) = SetOptions(r.readU8())
        }
    }

    data class SendChat(val text: String) {
        fun encode(w: PayloadWriter) {
            w.writeString(text)
        }

        companion object {
            fun decode(r: PayloadReader) = SendChat(r.readString())
        }
    }
}
