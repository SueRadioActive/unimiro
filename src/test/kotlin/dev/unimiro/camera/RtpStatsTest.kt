package dev.unimiro.camera

import kotlin.test.Test
import kotlin.test.assertEquals

class RtpStatsTest {
    private fun rtp(
        seq: Int,
        ts: Long,
        marker: Boolean,
        vararg payload: Int,
    ): ByteArray {
        val h =
            byteArrayOf(
                0x80.toByte(),
                ((if (marker) 0x80 else 0) or 96).toByte(),
                (seq shr 8).toByte(),
                seq.toByte(),
                (ts shr 24).toByte(),
                (ts shr 16).toByte(),
                (ts shr 8).toByte(),
                ts.toByte(),
                0,
                0,
                0,
                1,
            )
        return h + payload.map { it.toByte() }.toByteArray()
    }

    private fun RtpAnalyzer.feed(p: ByteArray) = add(p, p.size)

    @Test
    fun countsLossFramesAndKeyframes() {
        val a = RtpAnalyzer()
        // Frame 1: STAP-A with SPS + PPS, then IDR as FU-A (start, end)
        a.feed(rtp(1, 0, false, 24, 0, 1, 0x67, 0, 1, 0x68))
        a.feed(rtp(2, 0, false, 0x7C, 0x85, 0))
        a.feed(rtp(3, 0, true, 0x7C, 0x45, 0))
        // Frame 2: single slice; seq 4 lost
        a.feed(rtp(5, 3000, true, 0x41, 0))
        // Frame 3: IDR without SPS, FU-A end without start
        a.feed(rtp(6, 180000, false, 0x65, 0))
        a.feed(rtp(7, 180000, true, 0x7C, 0x41, 0))
        a.feed(rtp(8, 183000, true, 0x41, 0)) // closes frame 3
        assertEquals(1, a.lost)
        assertEquals(3, a.frames)
        assertEquals(1, a.framesWithLoss)
        assertEquals(2, a.idrFrames)
        assertEquals(1, a.idrWithoutParams)
        assertEquals(listOf(2.0), a.idrIntervals)
        assertEquals(1, a.brokenFragments)
        assertEquals(1, a.sps)
        assertEquals(1, a.pps)
    }

    @Test
    fun countsPlainAnnexBPacketsAndTheirParameterSets() {
        val a = RtpAnalyzer()
        // GK3 Pro: SPS, PPS as plain Annex-B packets (payload type 0), then an IDR as FU-A
        a.feed(rtp(1, 0, false, 0, 0, 0, 1, 0x67, 0xAA))
        a.feed(rtp(2, 0, false, 0, 0, 0, 1, 0x68, 0xBB))
        a.feed(rtp(3, 0, true, 0x1c, 0x80, 0))
        a.feed(rtp(4, 3000, true, 0, 0, 0, 1, 0x41, 0xCC)) // closes frame 1
        assertEquals(1, a.sps)
        assertEquals(1, a.pps)
    }
}
