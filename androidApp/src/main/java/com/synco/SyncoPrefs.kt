package com.synco

import android.content.Context
import com.synco.protocol.RoomLink
import com.synco.protocol.WireProtocol

internal data class UserProfile(
    val name: String,
    val avatarId: Int,
)

internal data class AudioSettings(
    val exclusiveAudio: Boolean,
    val pauseOnDisconnect: Boolean,
)

internal class SyncoPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    fun saveLastRoom(room: RoomLink) {
        prefs.edit()
            .putString(KEY_LAST_HOST, room.host)
            .putString(KEY_LAST_NAME, room.name)
            .putString(KEY_LAST_SSID, room.ssid)
            .putString(KEY_LAST_PASSPHRASE, room.passphrase)
            .putString(KEY_LAST_SECURITY, room.security)
            .apply()
    }

    fun loadLastRoom(): RoomLink? {
        val host = prefs.getString(KEY_LAST_HOST, null)?.takeIf { it.isNotBlank() } ?: return null
        return RoomLink(
            host = host,
            port = WireProtocol.CONTROL_PORT,
            name = prefs.getString(KEY_LAST_NAME, "").orEmpty(),
            ssid = prefs.getString(KEY_LAST_SSID, "").orEmpty(),
            passphrase = prefs.getString(KEY_LAST_PASSPHRASE, "").orEmpty(),
            security = prefs.getString(KEY_LAST_SECURITY, "").orEmpty(),
        )
    }

    fun loadProfile(): UserProfile {
        val name = prefs.getString(KEY_PROFILE_NAME, DEFAULT_PROFILE_NAME)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_PROFILE_NAME
        val avatarId = prefs.getInt(KEY_PROFILE_AVATAR_ID, 0)
        return UserProfile(name = name, avatarId = avatarId)
    }

    fun saveProfile(name: String, avatarId: Int): UserProfile {
        val cleaned = name.trim().ifBlank { DEFAULT_PROFILE_NAME }
        prefs.edit()
            .putString(KEY_PROFILE_NAME, cleaned)
            .putInt(KEY_PROFILE_AVATAR_ID, avatarId)
            .apply()
        return UserProfile(name = cleaned, avatarId = avatarId)
    }

    fun loadAudioSettings(): AudioSettings = AudioSettings(
        exclusiveAudio = prefs.getBoolean(KEY_EXCLUSIVE_AUDIO, true),
        pauseOnDisconnect = prefs.getBoolean(KEY_PAUSE_ON_DISCONNECT, true),
    )

    fun saveAudioSettings(exclusiveAudio: Boolean, pauseOnDisconnect: Boolean) {
        prefs.edit()
            .putBoolean(KEY_EXCLUSIVE_AUDIO, exclusiveAudio)
            .putBoolean(KEY_PAUSE_ON_DISCONNECT, pauseOnDisconnect)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "synco_prefs"
        const val KEY_LAST_HOST = "last_room_host"
        const val KEY_LAST_NAME = "last_room_name"
        const val KEY_LAST_SSID = "last_room_ssid"
        const val KEY_LAST_PASSPHRASE = "last_room_passphrase"
        const val KEY_LAST_SECURITY = "last_room_security"
        const val KEY_PROFILE_NAME = "profile_name"
        const val KEY_PROFILE_AVATAR_ID = "profile_avatar_id"
        const val KEY_EXCLUSIVE_AUDIO = "exclusive_audio"
        const val KEY_PAUSE_ON_DISCONNECT = "pause_on_disconnect"
        const val DEFAULT_PROFILE_NAME = "Synco User"
    }
}
