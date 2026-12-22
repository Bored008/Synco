package com.synco.protocol

/**
 * Single typed representation of the active Synco session shown in the UI.
 */
sealed interface SessionState {
    val label: String
    val isActive: Boolean

    data object Idle : SessionState {
        override val label: String = "Idle"
        override val isActive: Boolean = false
    }

    data class Hosting(
        val roomName: String? = null,
        val clientCount: Int = 0,
        val capturing: Boolean = false,
    ) : SessionState {
        override val label: String
            get() = when {
                clientCount > 0 -> "Hosting ($clientCount)"
                !roomName.isNullOrBlank() -> "Hosting $roomName"
                else -> "Hosting"
            }
        override val isActive: Boolean = true
    }

    data class Connecting(val hostIp: String) : SessionState {
        override val label: String = "Connecting to $hostIp"
        override val isActive: Boolean = true
    }

    data class Syncing(val hostName: String) : SessionState {
        override val label: String = "Syncing with $hostName"
        override val isActive: Boolean = true
    }

    data class Listening(val hostName: String? = null) : SessionState {
        override val label: String = "Listening (synced)"
        override val isActive: Boolean = true
    }

    data class Reconnecting(val hostIp: String) : SessionState {
        override val label: String = "Reconnecting to $hostIp"
        override val isActive: Boolean = false
    }

    data class Error(val message: String) : SessionState {
        override val label: String = message
        override val isActive: Boolean = false
    }

    val isHosting: Boolean
        get() = this is Hosting

    val isListenerActive: Boolean
        get() = this is Connecting || this is Syncing || this is Listening || this is Reconnecting
}
