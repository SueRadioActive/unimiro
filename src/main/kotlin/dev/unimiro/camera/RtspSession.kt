package dev.unimiro.camera

import java.io.BufferedInputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger

private val log = Logger.getLogger("unimiro.camera")

/**
 * Minimal RTSP client (DESCRIBE, SETUP over UDP, PLAY, OPTIONS keep-alive, TEARDOWN) on one TCP connection.
 * The printer needs `RTP/AVP/UDP` in the SETUP Transport header; with `RTP/AVP` it answers client_port=32
 * and sends nothing.
 */
internal class RtspSession(
    private val url: String,
) {
    private val uri = URI(url)
    private val socket = Socket().apply { connect(InetSocketAddress(uri.host, if (uri.port > 0) uri.port else 554), 5000) }
    private val input = BufferedInputStream(socket.getInputStream())
    private var cseq = 0
    private var session: String? = null
    private var setupDone = false
    private var controlUrl = url
    private val closed = AtomicBoolean(false)

    init {
        socket.soTimeout = 5000
    }

    data class Response(
        val status: Int,
        val headers: Map<String, String>,
        val body: String,
    )

    /** Fetches the SDP; fails if it has no video track (the printer's video source is not running). */
    fun describe(): String {
        val r = request("DESCRIBE", url, mapOf("Accept" to "application/sdp"))
        check(r.status == 200) { "DESCRIBE failed: ${r.status}" }
        check(hasVideo(r.body)) { "The printer's RTSP server has no video track (empty SDP); its camera source is not running." }
        val base = r.headers["content-base"] ?: url
        controlUrl = controlUrl(r.body, base)
        return r.body
    }

    /** Returns the printer's Transport header. */
    fun setup(rtpPort: Int): String? {
        val r = request("SETUP", controlUrl, mapOf("Transport" to "RTP/AVP/UDP;unicast;client_port=$rtpPort-${rtpPort + 1}"))
        check(r.status == 200) { "SETUP failed: ${r.status}" }
        session = r.headers["session"]?.substringBefore(';')?.trim()
        setupDone = true
        return r.headers["transport"]
    }

    /**
     * Sends one small RTP and one RTCP receiver report from the local ports to the printer's
     * server ports (from [transport]), as ffmpeg does, so the printer and any firewall see the
     * client's ports before the stream starts. Called again periodically as RTCP keep-alive.
     */
    fun punch(
        rtp: DatagramSocket,
        rtcp: DatagramSocket,
        transport: String?,
    ) {
        val ports = transport?.let { Regex("server_port=(\\d+)-(\\d+)").find(it) } ?: return
        val host = InetAddress.getByName(uri.host)
        val rtpPacket = byteArrayOf(0x80.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        val receiverReport = byteArrayOf(0x80.toByte(), 201.toByte(), 0, 1, 0, 0, 0, 1)
        runCatching { rtp.send(DatagramPacket(rtpPacket, rtpPacket.size, host, ports.groupValues[1].toInt())) }
        runCatching { rtcp.send(DatagramPacket(receiverReport, receiverReport.size, host, ports.groupValues[2].toInt())) }
    }

    /** Keeps the session alive (the printer announces timeout=60). */
    fun keepAlive() {
        if (!closed.get()) request("OPTIONS", url, emptyMap())
    }

    fun play() {
        val r = request("PLAY", url, mapOf("Range" to "npt=0.000-"))
        check(r.status == 200) { "PLAY failed: ${r.status}" }
    }

    /**
     * Sends TEARDOWN once (frees the printer's stream slot) and closes the connection. Sent after every successful
     * SETUP, also if the reply carried no Session header: a slot that is not released stays taken until a restart.
     */
    fun teardown() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { if (setupDone) request("TEARDOWN", url, emptyMap()) }
            .onFailure { log.warning("TEARDOWN failed: ${it.message}") }
        runCatching { socket.close() }
    }

    @Synchronized
    private fun request(
        method: String,
        target: String,
        headers: Map<String, String>,
    ): Response {
        val text =
            buildString {
                append("$method $target RTSP/1.0\r\nCSeq: ${++cseq}\r\nUser-Agent: unimiro\r\n")
                session?.let { append("Session: $it\r\n") }
                headers.forEach { (k, v) -> append("$k: $v\r\n") }
                append("\r\n")
            }
        socket.getOutputStream().apply {
            write(text.toByteArray())
            flush()
        }
        return read(input)
    }

    companion object {
        /** True if the SDP describes a video track. */
        fun hasVideo(sdp: String) = sdp.lineSequence().any { it.trim().startsWith("m=video") }

        /** Opens an even/odd UDP port pair for RTP/RTCP; the RTP socket gets a 4 MiB buffer and a 500 ms timeout. */
        fun openPortPair(): Pair<DatagramSocket, DatagramSocket> {
            for (port in 51000..51998 step 2) {
                val rtp = runCatching { DatagramSocket(port) }.getOrNull() ?: continue
                val rtcp = runCatching { DatagramSocket(port + 1) }.getOrNull()
                if (rtcp == null) {
                    rtp.close()
                    continue
                }
                rtp.receiveBufferSize = 4 * 1024 * 1024
                rtp.soTimeout = 500
                return rtp to rtcp
            }
            error("No free UDP port pair for RTP")
        }

        internal fun read(input: InputStream): Response {
            val status = readLine(input).split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine(input)
                if (line.isEmpty()) break
                val i = line.indexOf(':')
                if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
            }
            val length = headers["content-length"]?.toIntOrNull() ?: 0
            val body = String(input.readNBytes(length))
            return Response(status, headers, body)
        }

        private fun readLine(input: InputStream): String {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) sb.append(c.toChar())
            }
            return sb.toString()
        }

        /** Control URL of the first video track in [sdp], resolved against [base]. */
        internal fun controlUrl(
            sdp: String,
            base: String,
        ): String {
            val video = sdp.substringAfter("m=video", "")
            val control =
                video
                    .lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("a=control:") }
                    ?.removePrefix("a=control:")
                    ?: return base
            return when {
                control == "*" -> base
                control.startsWith("rtsp://") -> control
                else -> base.trimEnd('/') + "/" + control
            }
        }
    }
}
