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
