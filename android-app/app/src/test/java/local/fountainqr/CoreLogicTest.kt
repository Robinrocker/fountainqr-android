package local.fountainqr

import local.fountainqr.engine.DemoBackend
import local.fountainqr.engine.EngineJson
import local.fountainqr.util.Format
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CoreLogicTest {
    @Test
    fun parsesSessionJson() {
        val s = EngineJson.session(
            """{"ok":true,"sessionId":"A3F1","totalBytes":512,"blockSize":96,"blockCount":6,"crc32Hex":"1A2B3C4D"}""",
        )
        assertTrue(s.ok)
        assertEquals("A3F1", s.sessionId)
        assertEquals(512, s.totalBytes)
        assertEquals(96, s.blockSize)
        assertEquals(6, s.blockCount)
        assertEquals("1A2B3C4D", s.crc32Hex)
    }

    @Test
    fun parsesProgressAndDropJson() {
        val p = EngineJson.progress(
            """{"ok":true,"accepted":true,"sessionId":"A3F1","blockCount":6,"solvedCount":4,
               "dropletsReceived":5,"complete":false,"crcValid":false,"solvedBlocks":[0,1,3,5],"error":""}""",
        )
        assertEquals(setOf(0, 1, 3, 5), p.solvedBlocks)
        assertEquals(4, p.solvedCount)
        assertEquals(5, p.dropletsReceived)

        val d = EngineJson.drop(
            """{"ok":true,"blockCount":12,"sentDroplets":25,"droppedDroplets":10,
               "receivedDroplets":15,"overheadPct":25.0,"crcMatched":true,"elapsedMs":1.8}""",
        )
        assertEquals(15, d.receivedDroplets)
        assertEquals(25.0, d.overheadPct, 1e-9)
        assertTrue(d.crcMatched)
    }

    @Test
    fun malformedJsonIsNotOk() {
        assertFalse(EngineJson.session("oops").ok)
        assertFalse(EngineJson.progress("").ok)
        assertFalse(EngineJson.drop("[]").ok)
    }

    @Test
    fun formatHelpers() {
        assertEquals("帧 #014 · 6 FPS · K=8 块 · CRC 1A2B3C4D", Format.frameLine(14, 6, 8, "1A2B3C4D"))
        assertEquals("512 B", Format.bytes(512))
        assertEquals("喷泉\n", Format.utf8OrNull("喷泉\n".toByteArray()))
        assertNull(Format.utf8OrNull(byteArrayOf(0xFF.toByte(), 0xFE.toByte())))
        assertNull(Format.utf8OrNull(byteArrayOf(0, 1, 2)))
    }

    @Test
    fun sessionKeyValidatesDroplet() {
        val droplet = "FQ1:A3F1:512:96:6:00000007:1A2B3C4D:AAAA"
        assertNotNull(Format.sessionKey(droplet, "FQ1"))
        assertNull(Format.sessionKey(droplet, "FQD1"))
        assertNull(Format.sessionKey("FQ1:hello", "FQ1"))
    }

    @Test
    fun demoRoundTripSurvivesLoss() {
        val backend = DemoBackend()
        val data = Random(1).nextBytes(1500)
        val info = backend.startEncode(data, 96)
        assertEquals(16, info.blockCount)

        val loss = Random(2)
        var seq = 0
        var complete = false
        while (!complete && seq < 2000) {
            val droplet = backend.nextDroplet(seq++)
            if (loss.nextFloat() < 0.4f) continue
            complete = backend.feed(droplet).complete
        }
        assertTrue(complete)
        assertArrayEquals(data, backend.takeDecoded())
    }

    @Test
    fun demoRendersSquareQr() {
        val matrix = DemoBackend().renderQr("FQD1:A3F1:1:96:1:00000000:00000000:AAAA")
        val n = matrix[0]
        assertTrue(n >= 21)
        assertEquals(n * n + 1, matrix.size)
    }
}
