package com.synco.network

import android.net.Network
import android.util.Log
import com.synco.protocol.KalmanClockSync
import com.synco.protocol.WireProtocol
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger

class UdpSyncClient(
    private val host: String,
    private val port: Int = WireProtocol.SYNC_PORT,
    private val probeCount: Int = DEFAULT_PROBE_COUNT,
    private val soTimeoutMs: Int = DEFAULT_SO_TIMEOUT_MS,
    private val network: Network? = null,
) {
    private val seqCounter = AtomicInteger(0)

    /**
     * Sends a back-to-back burst of [probeCount] sync probes to [host]:[port],
     * collects matching replies within [soTimeoutMs], selects the lowest-RTT sample,
     * and updates [kalman] under its monitor without holding any lock during I/O.
     */
    fun runBurst(kalman: KalmanClockSync): KalmanClockSync.ProbeSample? {
        require(probeCount > 0) { "probeCount must be positive: $probeCount" }
        require(soTimeoutMs > 0) { "soTimeoutMs must be positive: $soTimeoutMs" }

        val target = InetSocketAddress(host, port)
        val replies = ArrayList<Pair<WireProtocol.SyncPacket, Long>>(probeCount)
        val expectedSeqs = HashSet<Int>(probeCount)
        val recvBuffer = ByteArray(WireProtocol.SYNC_PACKET_BYTES)
        val recvPacket = DatagramPacket(recvBuffer, recvBuffer.size)

        val socket = DatagramSocket()
        try {
            network?.let { net ->
                runCatching { net.bindSocket(socket) }
                    .onFailure { Log.w(TAG, "Failed to bind UDP sync socket to network", it) }
            }
            socket.soTimeout = soTimeoutMs

            repeat(probeCount) {
                val seq = seqCounter.incrementAndGet()
                val probe = WireProtocol.SyncPacket(
                    seq = seq,
                    t1ClientSendUs = nowUs()
                ).encode()
                expectedSeqs.add(seq)
                socket.send(DatagramPacket(probe, probe.size, target))
            }

            while (expectedSeqs.isNotEmpty()) {
                recvPacket.length = recvBuffer.size
                try {
                    socket.receive(recvPacket)
                } catch (_: SocketTimeoutException) {
                    break
                }
                val t4ClientRecvUs = nowUs()
                val reply = WireProtocol.SyncPacket.decode(recvBuffer, recvPacket.length) ?: continue
                if (!expectedSeqs.remove(reply.seq)) continue
                replies.add(reply to t4ClientRecvUs)
            }
        } finally {
            socket.close()
        }

        val best = kalman.selectBestSample(replies) ?: return null
        synchronized(kalman) {
            kalman.update(best)
        }
        return best
    }

    private fun nowUs(): Long = System.nanoTime() / 1_000L

    companion object {
        private const val TAG = "UdpSyncClient"
        const val DEFAULT_PROBE_COUNT = 8
        const val DEFAULT_SO_TIMEOUT_MS = 200
    }
}
