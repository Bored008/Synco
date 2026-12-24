package com.synco.protocol

data class RoomMember(
    val id: String,
    val name: String,
    val avatarId: Int = 0,
    val isHost: Boolean = false,
    val earbudOffsetMs: Int = 0,
    val isDj: Boolean = false
)
