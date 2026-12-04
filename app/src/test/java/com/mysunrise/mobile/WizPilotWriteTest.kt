package com.mysunrise.mobile

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class WizPilotWriteTest {
    private val mac = "102030405060"
    private val on = JSONObject("""{"state":true,"dimming":30,"temp":2700}""")
    private val off = JSONObject().put("state", false)

    private fun reading(params: JSONObject, identity: String = mac) =
        JSONObject(params.toString()).put("mac", identity)

    private fun droppedAck() = WizSocketException(WizSocketStage.RECEIVE, SocketTimeoutException())

    @Test fun connectionReadbackReportsOnlyObservedPowerState() {
        assertEquals("마지막 응답 · 전구 켜짐", wizConnectionReadback(true))
        assertEquals("마지막 응답 · 전구 꺼짐", wizConnectionReadback(false))
        assertEquals("전구가 응답했지만 전원 상태를 확인하지 못했어요.", wizConnectionReadback(null))
        assertEquals(wizConnectionReadback(null), wizConnectionReadback("true"))
    }

    @Test fun acknowledgesLostReplyByReadingLateOffAndRestoringOnce() = runBlocking<Unit> {
        var live = reading(on)
        var writes = 0
        var reads = 0
        writeWizPilot(mac, off, true,
            send = { writes++; throw droppedAck() },
            read = { reads++; live },
            waitForUpdate = { live = reading(off) })
        assertEquals(1, writes)
        assertEquals(2, reads)
        writeWizPilot(mac, on, true,
            send = { writes++; live = reading(on); throw droppedAck() },
            read = { live })
        assertEquals(2, writes)
        assertTrue(pilotMatches(live, on))
    }

    @Test fun rejectsPartialAndDifferentDeviceReadbacks() = runBlocking<Unit> {
        var writes = 0
        val rgb = JSONObject("""{"state":true,"dimming":30,"r":200,"g":10,"b":10}""")
        val partial = runCatching {
            writeWizPilot(mac, rgb, true,
                send = { writes++; throw droppedAck() },
                read = { reading(JSONObject(rgb.toString()).put("b", 30)) },
                waitForUpdate = {})
        }.exceptionOrNull()
        assertTrue(partial is WizPilotUnconfirmed)
        assertEquals(1, writes)
        val different = runCatching {
            writeWizPilot(mac, rgb, true,
                send = { writes++; throw droppedAck() },
                read = { reading(rgb, "112233445566") })
        }.exceptionOrNull()
        assertTrue(different?.message.orEmpty().contains("같은 기기"))
        assertEquals(2, writes)
    }

    @Test fun neverReadsBackAnExplicitRejectionOrPreSendFailure() = runBlocking<Unit> {
        for (failure in listOf(WizCommandRejected(-32602),
            WizSocketException(WizSocketStage.BIND, SecurityException()))) {
            val received = runCatching {
                writeWizPilot(mac, off, true,
                    send = { throw failure },
                    read = { throw AssertionError("Unexpected read") })
            }.exceptionOrNull()
            assertSame(failure, received)
        }
    }

    @Test fun missingReadAndAckNeverTriggerASecondWrite() = runBlocking<Unit> {
        var writes = 0
        var reads = 0
        val failure = runCatching {
            writeWizPilot(mac, off, false,
                send = { writes++; throw droppedAck() },
                read = { reads++; throw droppedAck() },
                waitForUpdate = {})
        }.exceptionOrNull()
        assertTrue(failure is WizPilotUnconfirmed)
        assertEquals(1, writes)
        assertEquals(3, reads)
    }
}
