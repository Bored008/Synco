package com.synco.network

import com.synco.protocol.WireProtocol
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean

class UdpSyncResponder(
    private val port: Int = WireProtocol.SYNC_PORT
) : Closeable {

    private val running = AtomicBoolean(false)
    @Volatile
    private var socket: DatagramSocket? = null

    val localPort: Int
        get() = socket?.localPort ?: port

    fun start() {
        check(running.compareAndSet(false, true)) { "UdpSyncResponder is already running" }
        var sock: DatagramSocket? = null
        try {
            val bindAddress = InetSocketAddress(this@UdpSyncResponder.port)
            sock = DatagramSocket(null).apply {
                reuseAddress = true
                bind(bindAddress)
            }
            socket = sock
            val buffer = ByteArray(WireProtocol.SYNC_PACKET_BYTES)
            val packet = DatagramPacket(buffer, buffer.size)

            while (running.get()) {
                packet.length = buffer.size
                try {
                    sock.receive(packet)
                } catch (e: SocketException) {
                    if (!running.get()) break
                    throw e
                }
                val t2HostRecvUs = nowUs()
                val request = WireProtocol.SyncPacket.decode(buffer, packet.length) ?: continue
                val t3HostSendUs = nowUs()
                val response = request.copy(
                    t2HostRecvUs = t2HostRecvUs,
                    t3HostSendUs = t3HostSendUs
                ).encode()
                val reply = DatagramPacket(response, response.size, packet.socketAddress)
                sock.send(reply)
            }
        } finally {
            sock?.close()
            close()
        }
    }

    fun stop() = close()

    override fun close() {
        running.set(false)
        socket?.close()
        socket = null
    }

    private fun nowUs(): Long = System.nanoTime() / 1_000L
}
