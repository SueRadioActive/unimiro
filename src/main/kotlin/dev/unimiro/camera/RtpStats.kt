package dev.unimiro.camera

import java.net.DatagramPacket
import java.net.SocketTimeoutException
import java.util.logging.Logger

private val log = Logger.getLogger("unimiro.camera")

/**
 * Diagnostics for the camera stream (`--camera-stats`): receives the H.264 RTP stream itself for a few
 * seconds and counts packet loss, frames, keyframes and SPS/PPS, so stream errors can be traced to the
 * network or to the printer.
 */
object RtpStats {
    /** Connects to [url], analyzes the stream for [seconds] and logs a report. Registers its TEARDOWN via [onCleanup]. */
    fun run(
        url: String,
        seconds: Int,
        onCleanup: (() -> Unit) -> Unit,
    ): Int {
        val rtsp = RtspSession(url)
        onCleanup(rtsp::teardown)
        try {
            val sdp = rtsp.describe()
            log.info("SDP: ${sdp.lines().filter { it.isNotBlank() }.joinToString(" | ")}")
            val (rtp, rtcp) = RtspSession.openPortPair()
            rtp.use {
                rtcp.use {
                    val transport = rtsp.setup(rtp.localPort)
                    log.info("Transport: $transport")
                    rtsp.play()
                    rtsp.punch(rtp, rtcp, transport)
                    log.info("Receiving for $seconds s ...")
                    val analyzer = RtpAnalyzer()
                    val buf = ByteArray(65536)
                    val packet = DatagramPacket(buf, buf.size)
                    val end = System.nanoTime() + seconds * 1_000_000_000L
                    while (System.nanoTime() < end) {
                        try {
                            rtp.receive(packet)
                            analyzer.add(buf, packet.length)
                        } catch (_: SocketTimeoutException) {
                            // no packet within the timeout; keep waiting until the end
                        }
                    }
                    rtsp.teardown()
                    log.info(analyzer.report(seconds, sdp))
                }
            }
            return 0
        } finally {
            rtsp.teardown()
        }
    }
}

/** Counts RTP sequence gaps and H.264 structure (RFC 6184) of a received stream. */
internal class RtpAnalyzer {
    var packets = 0L
    var bytes = 0L
    var maxPacket = 0
    var lost = 0L
    var gaps = 0L
    var late = 0L
    var frames = 0L
    var framesWithLoss = 0L
    var framesWithoutMarker = 0L
    var brokenFragments = 0L
    var sps = 0L
    var pps = 0L
    var idrFrames = 0L
    var idrWithoutParams = 0L
    val idrIntervals = mutableListOf<Double>()
    val nalTypes = sortedMapOf<Int, Long>()
    val payloadTypes = sortedMapOf<Int, Long>()

    /** NAL types found via Annex-B start codes (00 00 01) inside RTP payloads; RFC 6184 streams have none. */
    val annexBTypes = sortedMapOf<Int, Long>()
    var fuEnds = 0L
    val samples = mutableListOf<String>()

    private var expectedSeq = -1
    private var timestamp = -1L
    private var lastMarker = true
    private var frameLoss = false
    private var frameHasIdr = false
    private var frameHasParams = false
    private var fuOpen = false
    private var lastIdrTs = -1L
    private var zeros = 0
    private var expectHeader = false

    fun add(
        buf: ByteArray,
        len: Int,
    ) {
        if (len < 12 || (buf[0].toInt() and 0xC0) != 0x80) return
        packets++
        payloadTypes.merge(buf[1].toInt() and 0x7F, 1L, Long::plus)
        if (samples.size < 6) samples += (0 until minOf(len, 28)).joinToString(" ") { "%02x".format(buf[it]) }
        bytes += len
        maxPacket = maxOf(maxPacket, len)
        val csrc = buf[0].toInt() and 0x0F
        val extension = buf[0].toInt() and 0x10 != 0
        val padding = if (buf[0].toInt() and 0x20 != 0) buf[len - 1].toInt() and 0xFF else 0
        val marker = buf[1].toInt() and 0x80 != 0
        val seq = u16(buf, 2)
        val ts = u32(buf, 4)

        if (expectedSeq >= 0) {
            val diff = (seq - expectedSeq) and 0xFFFF
            when {
                diff == 0 -> {}
                diff < 0x8000 -> {
                    lost += diff
                    gaps++
                    frameLoss = true
                    fuOpen = false
                    zeros = 0
                    expectHeader = false
                }
                else -> {
                    late++
                    return
                }
            }
        }
        expectedSeq = (seq + 1) and 0xFFFF

        if (ts != timestamp) {
            if (timestamp >= 0) finishFrame()
            timestamp = ts
        }

        var offset = 12 + csrc * 4
        if (extension && offset + 4 <= len) offset += 4 + u16(buf, offset + 2) * 4
        val end = len - padding
        if (offset < end) payload(buf, offset, end)
        lastMarker = marker
        if (marker) fuOpen = false
    }

    private fun finishFrame() {
        frames++
        if (frameLoss) framesWithLoss++
        if (!lastMarker) framesWithoutMarker++
        if (frameHasIdr) {
            idrFrames++
            if (!frameHasParams) idrWithoutParams++
            if (lastIdrTs >= 0) idrIntervals += ((timestamp - lastIdrTs) and 0xFFFFFFFFL) / 90000.0
            lastIdrTs = timestamp
        }
        frameLoss = false
        frameHasIdr = false
        frameHasParams = false
    }

    private fun payload(
        buf: ByteArray,
        start: Int,
        end: Int,
    ) {
        when (val type = buf[start].toInt() and 0x1F) {
            0 -> { // GK3 Pro: plain Annex-B packet (SPS, PPS or a slice), not an RFC 6184 packet
                nalTypes.merge(0, 1L, Long::plus)
                zeros = 0
                expectHeader = false
                scanAnnexB(buf, start, end)
            }
            in 1..23 -> {
                nal(type)
                scanAnnexB(buf, start + 1, end)
            }
            24 -> { // STAP-A
                var o = start + 1
                while (o + 2 < end) {
                    val size = u16(buf, o)
                    nal(buf[o + 2].toInt() and 0x1F)
                    o += 2 + size
                }
            }
            28 -> { // FU-A
                if (start + 1 >= end) return
                val fu = buf[start + 1].toInt()
                val startBit = fu and 0x80 != 0
                val endBit = fu and 0x40 != 0
                if (startBit) {
                    if (fuOpen) brokenFragments++
                    fuOpen = true
                    nal(fu and 0x1F)
                } else if (!fuOpen) {
                    brokenFragments++
                }
                if (endBit) {
                    fuOpen = false
                    fuEnds++
                }
                scanAnnexB(buf, start + 2, end)
            }
            else -> nalTypes.merge(type, 1L, Long::plus)
        }
    }

    /** Finds start codes in payload bytes; the state carries over to the next packet. */
    private fun scanAnnexB(
        buf: ByteArray,
        from: Int,
        end: Int,
    ) {
        for (i in from until end) {
            val b = buf[i].toInt() and 0xFF
            if (expectHeader) {
                expectHeader = false
                val type = b and 0x1F
                annexBTypes.merge(type, 1L, Long::plus)
                params(type)
            }
            when {
                b == 0 -> zeros++
                b == 1 && zeros >= 2 -> {
                    expectHeader = true
                    zeros = 0
                }
                else -> zeros = 0
            }
        }
    }

    private fun nal(type: Int) {
        nalTypes.merge(type, 1L, Long::plus)
        params(type)
    }

    private fun params(type: Int) {
        when (type) {
            5 -> frameHasIdr = true
            7 -> {
                sps++
                frameHasParams = true
            }
            8 -> pps++
        }
    }

    fun report(
        seconds: Int,
        sdp: String,
    ): String {
        val fmtp = sdp.lineSequence().firstOrNull { it.startsWith("a=fmtp:") }?.trim() ?: "(none)"
        val sprop = "sprop-parameter-sets" in sdp
        val names = mapOf(0 to "plain Annex-B packet", 1 to "slice", 5 to "IDR", 6 to "SEI", 7 to "SPS", 8 to "PPS", 9 to "AUD")
        val pct = if (packets + lost > 0) 100.0 * lost / (packets + lost) else 0.0
        val intervals =
            if (idrIntervals.isEmpty()) {
                "n/a"
            } else {
                "%.2f s avg (min %.2f, max %.2f)".format(idrIntervals.average(), idrIntervals.min(), idrIntervals.max())
            }
        val mbit = "%.2f".format(bytes * 8.0 / seconds / 1_000_000)
        val fps = "%.1f".format(frames.toDouble() / seconds)
        return listOf(
            "Camera stream statistics ($seconds s)",
            "Packets:          $packets received, max size $maxPacket bytes, $mbit Mbit/s",
            "Lost (seq gaps):  $lost packets in $gaps gaps (${"%.2f".format(pct)} %), late/duplicate: $late",
            "Frames:           $frames ($fps fps), with loss: $framesWithLoss, without marker: $framesWithoutMarker",
            "Broken FU-A:      $brokenFragments (fragment without start or start without end)",
            "Keyframes (IDR):  $idrFrames, interval $intervals, without SPS in frame: $idrWithoutParams",
            "SPS / PPS:        $sps / $pps NAL units",
            "RTP payload type: ${payloadTypes.entries.joinToString { "${it.key}=${it.value}" }}",
            "First packets:    " + samples.joinToString("\n                  "),
            "Annex-B in RTP:   ${annexBTypes.entries.joinToString { "${names[it.key] ?: it.key}=${it.value}" }.ifEmpty { "none" }}",
            "FU-A ends:        $fuEnds",
            "NAL types:        ${nalTypes.entries.joinToString { "${names[it.key] ?: it.key}=${it.value}" }}",
            "SDP fmtp:         $fmtp",
            "SDP sprop-parameter-sets: ${if (sprop) "yes" else "no"}",
        ).joinToString("\n")
    }

    private fun u16(
        b: ByteArray,
        o: Int,
    ) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun u32(
        b: ByteArray,
        o: Int,
    ) = (u16(b, o).toLong() shl 16) or u16(b, o + 2).toLong()
}
