package com.synco.network

import android.net.Network
import android.util.Log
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
    private val maxFrameBytes: Int = TcpFrameCodec.DEFAULT_MAX_FRAME_BYTES,
    private val network: Network? = null,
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
        val s = Socket()
        try {
            network?.let { net ->
                runCatching { net.bindSocket(s) }
                    .onFailure { Log.w(TAG, "Failed to bind TCP socket to network", it) }
            }
            s.setPerformancePreferences(0, 2, 0)
            s.tcpNoDelay = true
            s.keepAlive = true
            s.connect(InetSocketAddress(host, port), connectTimeoutMs)
            val inStream = DataInputStream(BufferedInputStream(s.getInputStream()))
            val outStream = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
            input = inStream
            output = outStream
            socket = s
        } catch (e: Throwable) {
            try {
                s.close()
            } catch (_: IOException) {
            }
            throw e
        }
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
        private const val TAG = "TcpControlClient"
        const val DEFAULT_CONNECT_TIMEOUT_MS = 5_000
    }
}
