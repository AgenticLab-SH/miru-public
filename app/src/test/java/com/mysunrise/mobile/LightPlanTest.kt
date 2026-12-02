package com.mysunrise.mobile

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LightPlanTest {
    private val bulb = PlanBulb("102030405060", "시험 전구", "192.168.1.40")
    private val off = defaultLightPresets().last()

    @Test fun roomPresetsAndSleepTimesKeepExistingCustomizations() {
        val custom = LightPreset(WORK_LIGHT, "내 작업 조명", LightMode.WHITE, brightness = 52)
        val plan = LightPlan(bulbs = listOf(bulb), presets = defaultLightPresets() + custom)
        assertEquals(30, roomLightPresets().distinctBy { it.id }.size)
        val scheduled = plan.withSleepTimes(bulb, defaultBedTime, defaultWakeTime, 30)
        assertTrue(scheduled.enabled)
        assertEquals(custom, scheduled.presets.first { it.id == WORK_LIGHT })
        assertEquals(listOf("22:40", "23:00"), scheduled.slots.map { it.start.toString() })
        assertEquals(listOf("23:00", "06:00"), scheduled.slots.map { it.end.toString() })
        assertEquals(scheduled, decodeLightPlan(encodeLightPlan(scheduled)))
        assertEquals(2, scheduled.withSleepTimes(bulb, LocalTime.of(23, 30), defaultWakeTime, 30).slots.size)
    }

    private fun slot(id: String, start: String, end: String) =
        LightSlot(id, bulb.mac, off.id, LocalTime.parse(start), LocalTime.parse(end))

    @Test fun wifiBindingFailureIsReportedBeforeAnyPacketIsSent() {
        val bindFailure = assertThrows(IllegalStateException::class.java) {
            wizExchange(InetAddress.getLoopbackAddress(), "getPilot", byteArrayOf()) { socket ->
                assertFalse(socket.isConnected)
                throw java.io.IOException("synthetic binding failure")
            }
        }
        assertTrue(wizReadFailure(bindFailure).contains("경로는 찾았지만"))
        assertTrue(wizReadFailure(java.net.SocketTimeoutException()).contains("응답을 받지 못했어요"))
        assertTrue(wizReadFailure(org.json.JSONException("synthetic reply")).contains("상태로 읽지 못했어요"))
    }

    @Test fun wrappedPermissionDenialHasItsOwnDiagnostic() {
        val failure = assertThrows(IllegalStateException::class.java) {
            wizExchange(InetAddress.getLoopbackAddress(), "getPilot", byteArrayOf()) {
                throw SecurityException("synthetic policy denial")
            }
        }
        assertTrue(wizReadFailure(failure).contains("로컬 통신을 거부했어요"))
    }

    @Test fun midnightOverlapAndRecurringStart() {
        val overnight = slot("night", "23:50", "00:20")
        val next = slot("next", "00:20", "01:00")
        val plan = LightPlan(true, listOf(bulb), slots = listOf(overnight, next))
        assertEquals(plan, decodeLightPlan(encodeLightPlan(plan)))
        assertEquals(30, overnight.duration)
        assertThrows(IllegalArgumentException::class.java) {
            plan.copy(slots = plan.slots + slot("overlap", "00:10", "00:30"))
        }
        val zone = ZoneId.of("Asia/Seoul")
        val at = Instant.parse("2026-11-29T14:50:00Z")
        assertEquals(at, lightSlotStart(overnight, at.minusSeconds(1), zone))
        assertTrue(lightSlotDue(overnight, at, at.plusSeconds(44), zone))
        assertFalse(lightSlotDue(overnight, at, at.plusSeconds(45), zone))
        assertEquals(at.plusSeconds(86_400), lightSlotStart(overnight, at, zone))
    }

    @Test fun onlyObservedScenesAndPrivateBulbsAreEligible() {
        val scene = LightPreset("scene", "독서", LightMode.SCENE, scene = 20)
        val sceneSlot = slot("scene-time", "20:00", "21:00").copy(preset = scene.id)
        assertThrows(IllegalArgumentException::class.java) {
            LightPlan(bulbs = listOf(bulb), presets = listOf(scene), slots = listOf(sceneSlot))
        }
        assertEquals(sceneSlot, LightPlan(bulbs = listOf(bulb.copy(scene = 20)), presets = listOf(scene),
            slots = listOf(sceneSlot)).slots.single())
        assertFalse(privateBulbAddress("127.0.0.1"))
        assertFalse(privateBulbAddress("192.168.01.10"))
        assertFalse(privateBulbAddress("8.8.8.8"))
        assertTrue(privateBulbAddress("172.16.20.2"))
    }

    @Test fun dailyDraftReusesPresetsAndRejectsConflictsWithoutChangingOtherBulbs() {
        val other = PlanBulb("102030405061", "다른 전구", "192.168.1.41")
        val own = slot("existing", "23:50", "00:20")
        val plan = LightPlan(bulbs = listOf(bulb, other), slots = listOf(own))
        val waking = LocalTime.of(7, 0)
        val leaving = LocalTime.of(8, 30)
        val sleeping = LocalTime.of(23, 0)
        val draft = draftDailyLights(plan, bulb, waking, leaving, sleeping, "batch")
        assertEquals(listOf(own), draft.conflicts(plan))
        assertThrows(IllegalArgumentException::class.java) { draft.addTo(plan) }
        val separate = plan.copy(slots = listOf(own.copy(bulb = other.mac)))
        val saved = draft.addTo(separate)
        assertEquals(separate.slots, saved.slots.take(1))
        assertEquals(plan.presets, saved.presets)
        assertEquals(listOf("06:50", "08:30", "22:50", "23:00"), draft.slots.map { it.start.toString() })
        assertEquals(LocalTime.of(6, 50), draft.slots.last().end)
        assertEquals(saved, decodeLightPlan(encodeLightPlan(saved)))
        assertThrows(IllegalArgumentException::class.java) {
            draftDailyLights(plan, bulb, waking, LocalTime.of(22, 55), sleeping, "invalid")
        }
    }

    @Test fun dailyDraftHandlesAfterMidnightBedAndPreservesCustomizedPreset() {
        val customs = defaultLightPresets().map { if (it.mode == LightMode.DAWN) it.copy(minutes = 20) else it }
        val plan = LightPlan(bulbs = listOf(bulb), presets = customs)
        val draft = draftDailyLights(plan, bulb, LocalTime.of(7, 0), LocalTime.of(9, 0), LocalTime.of(0, 5), "late")
        val saved = draft.addTo(plan)
        assertEquals(customs, saved.presets.take(customs.size))
        assertEquals(10, draft.presets.single().minutes)
        assertEquals(LocalTime.of(23, 55), draft.slots[2].start)
        assertEquals(10, draft.slots[2].duration)
    }

    @Test fun skipDateSurvivesReopenAndOnlyBlocksStartsOnThatLocalDay() {
        val zone = ZoneId.of("Asia/Seoul")
        val late = slot("late", "23:50", "00:20")
        val early = slot("early", "00:20", "01:00")
        val plan = LightPlan(true, listOf(bulb), slots = listOf(late, early))
        val lateAt = Instant.parse("2026-11-29T14:50:00Z")
        val earlyAt = Instant.parse("2026-11-29T15:20:00Z")
        assertEquals(lateAt, plan.nextLight(lateAt.minusSeconds(1), zone)?.at)
        val skipped = plan.copy(skipDate = LocalDate.of(2026, 11, 29))
        val reopened = decodeLightPlan(encodeLightPlan(skipped))
        assertEquals(skipped, reopened)
        assertEquals(NextLight(earlyAt, listOf(early)), reopened.nextLight(lateAt.minusSeconds(1), zone))
        assertTrue(reopened.dueLights(lateAt, lateAt, zone).isEmpty())
        assertEquals(listOf(early), reopened.dueLights(earlyAt, earlyAt, zone))
        assertEquals(lateAt, reopened.copy(skipDate = null).nextLight(lateAt.minusSeconds(1), zone)?.at)
        assertNull(decodeLightPlan(encodeLightPlan(plan)).skipDate)
        assertNull(reopened.copy(enabled = false).nextLight(lateAt.minusSeconds(1), zone))
    }

    @Test fun dawnAndNightUseBoundedSteps() {
        val initial = JSONObject().put("state", true).put("dimming", 70)
        val dark = JSONObject().put("state", false).put("temp", 6500).put("dimming", 100)
        val dawn = defaultLightPresets().first()
        val night = defaultLightPresets()[1]
        assertEquals(10, dawn.minutes)
        val start = lightStep(dawn, dark, 0.0, 10)
        val end = lightStep(dawn, dark, 1.0, 10)
        assertEquals(255, start.getInt("r"))
        assertEquals(24, start.getInt("g"))
        assertEquals(10, start.getInt("dimming"))
        assertTrue(lightStep(dawn, dark, .40, 10).getInt("dimming") >= 20)
        assertTrue(lightStep(dawn, dark, .40, 10).has("r"))
        assertEquals(2200, lightStep(dawn, dark, .44, 10).getInt("temp"))
        assertEquals(70, end.getInt("dimming"))
        assertEquals(4300, end.getInt("temp"))
        assertTrue(lightStep(night, initial, .5).getInt("dimming") < 70)
        assertTrue(lightStep(night, initial, .75).has("r"))
        assertFalse(lightStep(night, initial, 1.0).getBoolean("state"))
        assertFalse(lightStep(night, JSONObject().put("state", false), 0.0).getBoolean("state"))
    }

    @Test fun litDawnKeepsBrightnessAndRespectsItsCurrentColorMode() {
        val dawn = roomLightPresets().first()
        val namedScene = JSONObject().put("state", true).put("sceneId", 12).put("temp", 4200).put("dimming", 70)
        assertFalse(lightStep(dawn, namedScene, .45, 10).has("temp"))
        val white = JSONObject(namedScene.toString()).put("sceneId", 0)
        assertEquals(4200, lightStep(dawn, white, 0.0, 10).getInt("temp"))
        assertEquals(4600, lightStep(dawn, white, 1.0, 10).getInt("temp"))
        val rgb = JSONObject().put("state", true).put("sceneId", 0).put("dimming", 65)
            .put("r", 230).put("g", 81).put("b", 15)
        assertEquals(230, lightStep(dawn, rgb, 0.0, 10).getInt("r"))
        assertEquals(2200, lightStep(dawn, rgb, .35, 10).getInt("temp"))
        val night = defaultLightPresets()[1]
        assertEquals(10, lightStep(night, rgb, .99, 10).getInt("dimming"))
        assertFalse(lightStep(night, rgb, 1.0, 10).getBoolean("state"))
    }

    @Test fun eveningRoomPresetsWarmAndDimAcrossMidnight() {
        val library = roomLightPresets()
        val work = library.first { it.id == WORK_LIGHT }
        val dawn = LocalTime.of(6, 0)
        assertEquals(work, work.inRoomLightPeriod(LocalTime.of(14, 0), defaultBedTime, dawn))
        assertEquals(work, work.inRoomLightPeriod(LocalTime.of(20, 0), defaultBedTime, dawn))
        assertTrue(work.inRoomLightPeriod(LocalTime.of(20, 30), defaultBedTime, dawn).kelvin in 3001..4299)
        assertEquals(3000, work.inRoomLightPeriod(LocalTime.of(21, 0), defaultBedTime, dawn).kelvin)
        val overnight = work.inRoomLightPeriod(LocalTime.of(2, 0), defaultBedTime, dawn)
        assertEquals(12, overnight.brightness)
        assertEquals(2200, overnight.kelvin)
        assertEquals(overnight, work.inRoomLightPeriod(dawn, defaultBedTime, dawn))
        assertEquals(work, work.inRoomLightPeriod(dawn.plusMinutes(30), defaultBedTime, dawn))
        val sunset = library.first { it.mode == LightMode.NIGHT }
        assertEquals(sunset, sunset.inRoomLightPeriod(LocalTime.of(23, 0), defaultBedTime, dawn))
    }

    @Test fun loopbackWiZSnapshotTransitionRestoreAndTimeout() = runBlocking<Unit> {
        val host = InetAddress.getByName("127.0.0.1")
        val executor = Executors.newSingleThreadExecutor()
        DatagramSocket(38899, host).use { device ->
            device.soTimeout = 5_000
            val server = executor.submit {
                val state = JSONObject("""{"state":true,"dimming":40,"temp":2850,"sceneId":0,"mac":"102030405060"}""")
                repeat(5) {
                    val request = DatagramPacket(ByteArray(2048), 2048)
                    device.receive(request)
                    val message = JSONObject(String(request.data, 0, request.length, Charsets.UTF_8))
                    val method = message.getString("method")
                    val result = if (method == "getPilot") state else {
                        val params = message.getJSONObject("params")
                        for (key in params.keys()) state.put(key, params.get(key))
                        JSONObject().put("success", true)
                    }
                    val reply = JSONObject().put("method", method).put("result", result).toString().toByteArray()
                    device.send(DatagramPacket(reply, reply.size, request.socketAddress))
                }
                val dropped = DatagramPacket(ByteArray(2048), 2048)
                device.receive(dropped)
            }
            fun exchange(method: String, params: JSONObject = JSONObject()) =
                wizExchange(host, method, JSONObject().put("method", method).put("params", params).toString().toByteArray())
            try {
                val initial = exchange("getPilot")
                val snapshot = restorablePilot(initial)
                assertEquals(bulb.mac, initial.bulbIdentity())
                val preview = lightStep(LightPreset("work", "시험 조명", LightMode.WHITE, 23, kelvin = 3100), initial, 1.0)
                assertTrue(exchange("setPilot", preview).getBoolean("success"))
                assertTrue(pilotMatches(exchange("getPilot"), preview))
                assertTrue(exchange("setPilot", snapshot).getBoolean("success"))
                assertTrue(pilotMatches(exchange("getPilot"), snapshot))
                val timeout = assertThrows(WizSocketException::class.java) { exchange("getPilot") }
                assertEquals(WizSocketStage.RECEIVE, timeout.stage)
                assertTrue(timeout.cause is java.net.SocketTimeoutException)
                assertTrue(wizReadFailure(timeout).contains("응답을 받지 못했어요"))
                server.get(5, TimeUnit.SECONDS)
            } finally { executor.shutdownNow() }
        }
    }
}
