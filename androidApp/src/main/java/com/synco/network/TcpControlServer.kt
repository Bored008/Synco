package com.synco.network

import com.synco.protocol.WireProtocol
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean

internal object TcpFrameCodec {
    const val DEFAULT_MAX_FRAME_BYTES = 64 * 1024

    fun writeFrame(out: DataOutputStream, json: String, maxFrameBytes: Int = DEFAULT_MAX_FRAME_BYTES) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        require(bytes.size <= maxFrameBytes) {
            "Control frame size ${bytes.size} exceeds max $maxFrameBytes bytes"
        }
        out.writeInt(bytes.size)
        out.write(bytes)
        out.flush()
    }

    fun readFrame(input: DataInputStream, maxFrameBytes: Int = DEFAULT_MAX_FRAME_BYTES): String? {
        val length = try {
            input.readInt()
        } catch (_: EOFException) {
            return null
        }
        if (length <= 0 || length > maxFrameBytes) {
            throw IOException("Invalid control frame length: $length (max $maxFrameBytes)")
        }
        val payload = ByteArray(length)
        input.readFully(payload)
        return payload.toString(Charsets.UTF_8)
    }
}

class TcpControlServer(
    private val port: Int = WireProtocol.CONTROL_PORT,
    private val maxFrameBytes: Int = TcpFrameCodec.DEFAULT_MAX_FRAME_BYTES
) : Closeable {

    private val running = AtomicBoolean(false)
    @Volatile
    private var serverSocket: ServerSocket? = null

    val localPort: Int
        get() = serverSocket?.localPort ?: port

    fun start(onClient: (ClientConnection) -> Unit) {
        check(running.compareAndSet(false, true)) { "TcpControlServer is already running" }
        var server: ServerSocket? = null
        try {
            server = ServerSocket().apply {
                reuseAddress = true
                setPerformancePreferences(0, 2, 0)
                bind(InetSocketAddress(port))
            }
            serverSocket = server
            while (running.get()) {
                val socket = try {
                    server.accept()
                } catch (e: SocketException) {
                    if (!running.get()) break
                    throw e
                }
                socket.tcpNoDelay = true
                socket.setPerformancePreferences(0, 2, 0)
                onClient(ClientConnection(socket, maxFrameBytes))
            }
        } finally {
            try {
                server?.close()
            } catch (_: IOException) {
            }
            close()
        }
    }

    fun stop() = close()

    override fun close() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: IOException) {
        }
        serverSocket = null
    }

    class ClientConnection(
        private val socket: Socket,
        private val maxFrameBytes: Int = TcpFrameCodec.DEFAULT_MAX_FRAME_BYTES
    ) : Closeable {
        private val writeLock = Any()
        private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        private val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))

        val remoteAddress: InetSocketAddress?
            get() = socket.remoteSocketAddress as? InetSocketAddress

        fun readFrame(): String? = TcpFrameCodec.readFrame(input, maxFrameBytes)

        fun writeFrame(json: String) {
            synchronized(writeLock) {
                TcpFrameCodec.writeFrame(output, json, maxFrameBytes)
            }
        }

        override fun close() {
            try {
                socket.close()
            } catch (_: IOException) {
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_FRAME_BYTES = TcpFrameCodec.DEFAULT_MAX_FRAME_BYTES
    }
}
