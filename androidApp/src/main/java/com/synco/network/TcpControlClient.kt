package com.synco.network

import com.synco.protocol.WireProtocol
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

class TcpControlClient(
    private val host: String,
    private val port: Int = WireProtocol.CONTROL_PORT,
    private val maxFrameBytes: Int = TcpFrameCodec.DEFAULT_MAX_FRAME_BYTES
) : Closeable {

    private val writeLock = Any()
    @Volatile
    private var socket: Socket? = null
    @Volatile
    private var input: DataInputStream? = null
    @Volatile
    private var output: DataOutputStream? = null

    val isConnected: Boolean
        get() = socket?.let { it.isConnected && !it.isClosed } == true

    fun connect(connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS) {
        close()
        val s = Socket().apply {
            setPerformancePreferences(0, 2, 0)
            tcpNoDelay = true
            connect(InetSocketAddress(host, port), connectTimeoutMs)
        }
        socket = s
        input = DataInputStream(BufferedInputStream(s.getInputStream()))
        output = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
    }

    fun readFrame(): String? {
        val stream = input ?: throw IOException("TcpControlClient is not connected")
        return TcpFrameCodec.readFrame(stream, maxFrameBytes)
    }

    fun writeFrame(json: String) {
        synchronized(writeLock) {
            val stream = output ?: throw IOException("TcpControlClient is not connected")
            TcpFrameCodec.writeFrame(stream, json, maxFrameBytes)
        }
    }

    override fun close() {
        input = null
        output = null
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        socket = null
    }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 5_000
    }
}
