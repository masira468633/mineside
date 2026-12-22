package com.masira.mineside.data

import android.content.Context
import android.os.Build
import com.masira.mineside.protocol.FrameCodec
import java.util.UUID

/** Préférences locales : identité de l'appareil et jeton d'appairage (jamais envoyé ailleurs qu'au PC appairé). */
class AppPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("mineside", Context.MODE_PRIVATE)

    val deviceId: String
        get() = sp.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            sp.edit().putString(KEY_DEVICE_ID, it).apply()
        }

    val deviceName: String
        get() = sp.getString(KEY_DEVICE_NAME, null) ?: buildDeviceName().also {
            sp.edit().putString(KEY_DEVICE_NAME, it).apply()
        }

    var token: ByteArray?
        get() = sp.getString(KEY_TOKEN, null)?.let { runCatching { FrameCodec.unhex(it) }.getOrNull() }
        set(value) {
            sp.edit().apply {
                if (value == null) remove(KEY_TOKEN) else putString(KEY_TOKEN, FrameCodec.hex(value))
            }.apply()
        }

    var pairedDeviceId: String?
        get() = sp.getString(KEY_PAIRED_DEVICE_ID, null)
        set(value) {
            sp.edit().apply {
                if (value == null) remove(KEY_PAIRED_DEVICE_ID) else putString(KEY_PAIRED_DEVICE_ID, value)
            }.apply()
        }

    var pinSpkiHex: String?
        get() = sp.getString(KEY_PIN_SPKI, null)
        set(value) {
            sp.edit().apply {
                if (value == null) remove(KEY_PIN_SPKI) else putString(KEY_PIN_SPKI, value)
            }.apply()
        }

    var lastHost: String
        get() = sp.getString(KEY_LAST_HOST, "") ?: ""
        set(value) = sp.edit().putString(KEY_LAST_HOST, value).apply()

    var lastTransport: String
        get() = sp.getString(KEY_LAST_TRANSPORT, "usb") ?: "usb"
        set(value) = sp.edit().putString(KEY_LAST_TRANSPORT, value).apply()

    val isPaired: Boolean
        get() = token != null && pairedDeviceId != null && pinSpkiHex != null

    // Apparence de la carte et réglages radar (persistés localement).
    var mapStyle: Int get() = sp.getInt("map_style", 0); set(v) = sp.edit().putInt("map_style", v).apply()
    var minimapRound: Boolean get() = sp.getBoolean("map_round", true); set(v) = sp.edit().putBoolean("map_round", v).apply()
    var minimapSize: Float get() = sp.getFloat("map_size", 1f); set(v) = sp.edit().putFloat("map_size", v).apply()
    var mapOpacity: Float get() = sp.getFloat("map_opacity", 1f); set(v) = sp.edit().putFloat("map_opacity", v).apply()
    var mapTextScale: Float get() = sp.getFloat("map_text_scale", 1f); set(v) = sp.edit().putFloat("map_text_scale", v).apply()
    var mapAntialias: Boolean get() = sp.getBoolean("map_antialias", true); set(v) = sp.edit().putBoolean("map_antialias", v).apply()
    var mapFrameColor: Int get() = sp.getInt("map_frame_color", 0xFFFFFFFF.toInt()); set(v) = sp.edit().putInt("map_frame_color", v).apply()
    var mapHideInMenus: Boolean get() = sp.getBoolean("map_hide_menus", false); set(v) = sp.edit().putBoolean("map_hide_menus", v).apply()
    var mapPreviewTerrain: Boolean get() = sp.getBoolean("map_preview", true); set(v) = sp.edit().putBoolean("map_preview", v).apply()
    var minimapBlocks: Int get() = sp.getInt("minimap_blocks", 128); set(v) = sp.edit().putInt("minimap_blocks", v).apply()
    var radarPlayers: Boolean get() = sp.getBoolean("radar_players", true); set(v) = sp.edit().putBoolean("radar_players", v).apply()
    var radarHostiles: Boolean get() = sp.getBoolean("radar_hostiles", true); set(v) = sp.edit().putBoolean("radar_hostiles", v).apply()
    var radarPassives: Boolean get() = sp.getBoolean("radar_passives", true); set(v) = sp.edit().putBoolean("radar_passives", v).apply()
    var radarItems: Boolean get() = sp.getBoolean("radar_items", true); set(v) = sp.edit().putBoolean("radar_items", v).apply()
    var radarMax: Int get() = sp.getInt("radar_max", 64); set(v) = sp.edit().putInt("radar_max", v).apply()
    var radarHeightFade: Boolean get() = sp.getBoolean("radar_height_fade", true); set(v) = sp.edit().putBoolean("radar_height_fade", v).apply()
    var disabledSets: Set<String>
        get() = sp.getStringSet("wp_disabled_sets", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("wp_disabled_sets", v).apply()
    /** Sets connus même vides (créés dans la gestion des waypoints), en plus de ceux déduits des waypoints. */
    var knownSets: Set<String>
        get() = sp.getStringSet("wp_known_sets", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("wp_known_sets", v).apply()

    fun savePairing(newToken: ByteArray, newDeviceId: String, spkiHex: String) {
        pairedDeviceId = newDeviceId
        token = newToken
        pinSpkiHex = spkiHex
    }

    fun clearPairing() {
        token = null
        pairedDeviceId = null
        pinSpkiHex = null
    }

    private fun buildDeviceName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val name = when {
            model.isEmpty() -> "Android"
            manufacturer.isEmpty() || model.lowercase().startsWith(manufacturer.lowercase()) -> model
            else -> "$manufacturer $model"
        }
        return name.take(48)
    }

    private companion object {
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_DEVICE_NAME = "device_name"
        const val KEY_TOKEN = "token_hex"
        const val KEY_PAIRED_DEVICE_ID = "paired_device_id"
        const val KEY_PIN_SPKI = "pin_spki_hex"
        const val KEY_LAST_HOST = "last_host"
        const val KEY_LAST_TRANSPORT = "last_transport"
    }
}
