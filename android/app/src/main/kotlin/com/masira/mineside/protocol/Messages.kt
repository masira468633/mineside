package com.masira.mineside.protocol

/** Messages applicatifs MineSide v1 (encodage/décodage du payload). Miroir de Messages.java. */
object Messages {
    private const val MAX_EFFECTS = 64
    private const val MAX_TOKEN = 64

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
            w.writeU8(proto).writeString(modVersion).writeString(serverName).writeBool(pairingOpen).writeU8(capabilities)
        }

        companion object {
            fun decode(r: PayloadReader) = HelloAck(r.readU8(), r.readString(), r.readString(), r.readBool(), r.readU8())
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
    ) {
        fun encode(w: PayloadWriter) {
            w.writeString(worldKey).writeString(worldName).writeString(serverAddress).writeString(dimension)
                .writeI64(dayTime).writeI64(gameTime).writeString(biome).writeU8(flags).writeU8(difficulty).writeI32(seaLevel)
        }

        companion object {
            fun decode(r: PayloadReader) = WorldState(
                r.readString(), r.readString(), r.readString(), r.readString(),
                r.readI64(), r.readI64(), r.readString(), r.readU8(), r.readU8(), r.readI32(),
            )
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
    ) {
        fun encode(w: PayloadWriter) {
            w.writeI32(flags).writeF64(x).writeF64(y).writeF64(z).writeF32(yaw).writeF32(pitch)
                .writeF32(health).writeF32(maxHealth).writeF32(absorption)
                .writeU8(food).writeF32(saturation).writeU8(armor)
                .writeVarInt(xpLevel).writeF32(xpProgress).writeU16(air)
            w.writeVarInt(effects.size)
            for (e in effects) e.encode(w)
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
                if (n > MAX_EFFECTS) throw ProtocolException("Trop d'effets: $n")
                val effects = ArrayList<Effect>(n)
                for (i in 0 until n) effects.add(Effect.decode(r))
                return PlayerState(flags, x, y, z, yaw, pitch, health, maxHealth, absorption, food, saturation, armor, xpLevel, xpProgress, air, effects)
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
    ) {
        fun encode(w: PayloadWriter) {
            w.writeBool(mapEnabled).writeU8(mapRadiusChunks).writeU16(stateRateHz).writeBool(eventsEnabled).writeBool(inventoryEnabled)
        }

        companion object {
            fun decode(r: PayloadReader): Subscriptions {
                val s = Subscriptions(r.readBool(), r.readU8(), r.readU16(), r.readBool(), r.readBool())
                if (s.stateRateHz !in 1..10) throw ProtocolException("stateRateHz hors bornes: ${s.stateRateHz}")
                if (s.mapRadiusChunks > 32) throw ProtocolException("mapRadiusChunks hors bornes: ${s.mapRadiusChunks}")
                return s
            }

            fun defaults() = Subscriptions(mapEnabled = false, mapRadiusChunks = 0, stateRateHz = 10, eventsEnabled = false, inventoryEnabled = true)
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
