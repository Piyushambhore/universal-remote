package io.github.piyushambhore.universalremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ProtocolTest {
    @Test
    fun enforcesStrictStateTransitionsAndSequence() {
        val sm = ProtocolStateMachine()
        // Cannot send commands while offline.
        assertThrows(IllegalArgumentException::class.java) {
            sm.nextCommand { WireProtocol.encodeClick(it) }
        }
        sm.beginPairing()
        // Cannot send commands before approval.
        assertThrows(IllegalArgumentException::class.java) {
            sm.nextCommand { WireProtocol.encodeClick(it) }
        }
        // Cannot jump directly to approved without verify.
        assertThrows(IllegalArgumentException::class.java) {
            sm.onServerMessage(ServerMessage.Approved("0123456789ABCDEF0123456789ABCDEF"))
        }
        assertNull(sm.onServerMessage(WireProtocol.parseServerMessage("[1,\"verify\",\"012345\"]")))
        val ready = sm.onServerMessage(
            WireProtocol.parseServerMessage("[1,\"approved\",\"0123456789ABCDEF0123456789ABCDEF\"]")
        )
        assertEquals("[1,\"ready\",\"0123456789ABCDEF0123456789ABCDEF\"]", ready)
        // Still cannot dispatch commands until host confirms online.
        assertThrows(IllegalArgumentException::class.java) {
            sm.nextCommand { WireProtocol.encodeClick(it) }
        }
        assertNull(
            sm.onServerMessage(
                WireProtocol.parseServerMessage("[1,\"online\",\"Windows\",[\"pointer\",\"text\",\"media\",\"calculator\"],900]")
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            sm.nextCommand { WireProtocol.encodeText(it, "bad\ninput") }
        }
        assertEquals("[1,1,\"move\",12,-30]", sm.nextCommand { WireProtocol.encodeMove(it, 12, -30) })
        assertEquals("[1,2,\"click\"]", sm.nextCommand { WireProtocol.encodeClick(it) })
        assertEquals("[1,3,\"scroll\",1]", sm.nextCommand { WireProtocol.encodeScroll(it, 1) })
        assertEquals("[1,4,\"text\",\"hello\"]", sm.nextCommand { WireProtocol.encodeText(it, "hello") })
        assertEquals("[1,5,\"media\",\"toggle\"]", sm.nextCommand { WireProtocol.encodeMedia(it, "toggle") })
        assertEquals("[1,6,\"launch\",\"calculator\"]", sm.nextCommand { WireProtocol.encodeLaunchCalculator(it) })
        assertEquals("[1,7,\"status\"]", sm.nextCommand { WireProtocol.encodeStatus(it) })
        assertEquals("[1,8,\"bye\"]", sm.nextCommand { WireProtocol.encodeBye(it) })
        // Reset blocks further commands until fresh reauthorization.
        sm.reset()
        assertThrows(IllegalArgumentException::class.java) {
            sm.nextCommand { WireProtocol.encodeClick(it) }
        }
    }

    @Test
    fun rejectsMalformedServerFrames() {
        val badFrames = listOf(
            "",
            "{}",
            "[2,\"verify\",\"123456\"]",
            "[1,\"verify\",\"12345\"]",
            "[1,\"verify\",\"abcdef\"]",
            "[1,\"verify\",\"123456\",1]",
            "[1,\"approved\",\"short\"]",
            "[1,\"online\",\"Windows\",[\"shell\"],900]",
            "[1,\"online\",\"Windows\",[\"pointer\"],901]",
            "[1,\"online\",\"Windows\",[\"pointer\"],0]",
            "[1,\"status\",-1]",
            "[1,\"status\",901]",
            "[1,\"unknown\"]",
            "[1,\"slow\",1]",
            "[1,\"slow\"]" + " ".repeat(1024)
        )
        for (raw in badFrames) {
            assertThrows("Expected rejection for: $raw", Exception::class.java) {
                WireProtocol.parseServerMessage(raw)
            }
        }
    }

    @Test
    fun clampsPointerAndScrollBounds() {
        assertEquals("[1,1,\"move\",100,-100]", WireProtocol.encodeMove(1, 500, -500))
        assertEquals("[1,2,\"scroll\",5]", WireProtocol.encodeScroll(2, 99))
        assertEquals("[1,3,\"scroll\",-5]", WireProtocol.encodeScroll(3, -99))
        assertThrows(IllegalArgumentException::class.java) {
            WireProtocol.encodeMedia(4, "shell")
        }
    }
}
