package com.synco.network

import android.net.Network
import android.util.Log
import com.synco.protocol.WireProtocol
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress

class UdpAudioTransport(
    port: Int = 0,
    private val network: Network? = null,
) : Closeable {

    data class AudioPacket(
        val header: WireProtocol.AudioHeader,
        val payload: ByteArray,
        val sender: InetSocketAddress?
    )

    private val sendLock = Any()
    private val sendBuffer = ByteArray(WireProtocol.MAX_UDP_PAYLOAD_BYTES)
    private val recvBuffer = ByteArray(WireProtocol.MAX_UDP_PAYLOAD_BYTES)
    private val socket = DatagramSocket(null).also { s ->
        try {
            s.reuseAddress = true
            network?.let { net ->
                runCatching { net.bindSocket(s) }
                    .onFailure { Log.w(TAG, "Failed to bind UDP audio socket to network", it) }
            }
            s.bind(InetSocketAddress(port))
        } catch (e: Throwable) {
            s.close()
            throw e
        }
    }

    val localPort: Int
        get() = socket.localPort

    fun send(
        header: WireProtocol.AudioHeader,
        payload: ByteArray,
        target: InetSocketAddress,
        payloadLength: Int = payload.size
    ) {
        send(header, payload, listOf(target), payloadLength)
    }

    fun send(
        header: WireProtocol.AudioHeader,
        payload: ByteArray,
        targets: List<InetSocketAddress>,
        payloadLength: Int = payload.size
    ) {
        require(payloadLength in 0..payload.size) {
            "Invalid payloadLength $payloadLength for buffer size ${payload.size}"
        }
        val totalLen = WireProtocol.AUDIO_HEADER_BYTES + payloadLength
        require(totalLen <= WireProtocol.MAX_UDP_PAYLOAD_BYTES) {
            "UDP audio packet size $totalLen exceeds max ${WireProtocol.MAX_UDP_PAYLOAD_BYTES} bytes"
        }
        if (targets.isEmpty()) return

        synchronized(sendLock) {
            val packetHeader = if (header.payloadLen == payloadLength) {
                header
            } else {
                header.copy(payloadLen = payloadLength)
            }
            packetHeader.writeInto(sendBuffer, 0)
            if (payloadLength > 0) {
                System.arraycopy(payload, 0, sendBuffer, WireProtocol.AUDIO_HEADER_BYTES, payloadLength)
            }
            val packet = DatagramPacket(sendBuffer, totalLen)
            for (target in targets) {
                packet.socketAddress = target
                socket.send(packet)
            }
        }
    }

    fun receive(): AudioPacket? {
        val packet = DatagramPacket(recvBuffer, recvBuffer.size)
        socket.receive(packet)
        val header = WireProtocol.AudioHeader.decode(recvBuffer, packet.length) ?: return null
        val payloadEnd = WireProtocol.AUDIO_HEADER_BYTES + header.payloadLen
        if (payloadEnd > packet.length) return null
        val payload = recvBuffer.copyOfRange(WireProtocol.AUDIO_HEADER_BYTES, payloadEnd)
        return AudioPacket(
            header = header,
            payload = payload,
            sender = packet.socketAddress as? InetSocketAddress
        )
    }

    override fun close() {
        socket.close()
    }

    companion object {
        private const val TAG = "UdpAudioTransport"
    }
}
