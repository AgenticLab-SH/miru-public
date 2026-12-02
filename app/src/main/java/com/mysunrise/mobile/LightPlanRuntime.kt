package com.mysunrise.mobile

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import java.net.InetAddress
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

internal class LightPlanStore(context: Context) {
    private val prefs = context.getSharedPreferences("miru_light_plan_v1", Context.MODE_PRIVATE)
    fun read(): LightPlan = prefs.getString("plan", null)?.let(::decodeLightPlan) ?: LightPlan()
    fun save(plan: LightPlan) { check(prefs.edit().putString("plan", encodeLightPlan(plan)).commit()) }
    fun status(): String? = prefs.getString("status", null)
    fun status(message: String) { prefs.edit().putString("status", message).apply() }
    fun claim(at: Long): Boolean = synchronized(claimLock) {
        at > prefs.getLong("lastStart", 0L) && prefs.edit().putLong("lastStart", at).commit()
    }
    fun pending(): JSONObject? = prefs.getString("preview", null)?.let(::JSONObject)
    fun pending(value: JSONObject?) {
        check(prefs.edit().putString("preview", value?.toString()).commit())
    }

    private companion object { val claimLock = Any() }
}

internal fun syncSleepLightEnd(context: Context, config: SunriseConfig) {
    val store = LightPlanStore(context)
    val plan = store.read()
    val bulb = plan.bulbs.firstOrNull { it.address == config.bulbIp } ?: return
    val id = "sleep-${bulb.mac}-off"
    val off = plan.slots.firstOrNull { it.id == id } ?: return
    val dawn = LocalTime.of(config.hour, config.minute).minusMinutes(config.durationMinutes.toLong())
    if (dawn != off.end) store.save(plan.copy(slots = plan.slots.map { if (it.id == id) it.copy(end = dawn) else it }))
}

internal fun wifiWizClient(context: Context, ip: String): WizClient {
    require(privateBulbAddress(ip))
    val address = InetAddress.getByName(ip)
    val manager = context.getSystemService(ConnectivityManager::class.java)
    @Suppress("DEPRECATION")
    val wifi = manager.allNetworks.filter { network ->
        manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }
    check(wifi.isNotEmpty()) { "휴대폰의 Wi-Fi 연결을 확인해 주세요." }
    val network = wifi.firstOrNull { network ->
        manager.getLinkProperties(network)?.routes?.any {
            !it.isDefaultRoute && it.gateway?.isAnyLocalAddress != false && it.destination.contains(address)
        } == true
    } ?: error("저장된 전구 주소로 직접 연결할 Wi-Fi 경로가 없어요. 전구와 같은 Wi-Fi인지 확인해 주세요.")
    return WizClient(context, network::bindSocket)
}

internal object LightPlanAlarm {
    private const val CODE = 941
    private const val ACTION = "com.mysunrise.mobile.LIGHT_PLAN_START"
    const val AT = "light_plan_at"

    @Synchronized fun schedule(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val event = Intent(context, LightPlanReceiver::class.java).setAction(ACTION)
        val flags = PendingIntent.FLAG_IMMUTABLE
        PendingIntent.getBroadcast(context, CODE, event, flags or PendingIntent.FLAG_NO_CREATE)?.let {
            manager.cancel(it)
        }
        val plan = LightPlanStore(context).read()
        if (!AlarmScheduler.canSchedule(context)) return
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val next = plan.nextLight(now, zone)?.at?.toEpochMilli() ?: return
        val callback = PendingIntent.getBroadcast(context, CODE, event.putExtra(AT, next),
            flags or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, callback)
    }

    fun isStart(intent: Intent) = intent.action == ACTION
}

class LightPlanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            if (LightPlanAlarm.isStart(intent)) {
                val at = intent.getLongExtra(LightPlanAlarm.AT, 0)
                val now = System.currentTimeMillis()
                if (at > 0 && now >= at && now - at < 45_000) {
                    val due = LightPlanStore(context).read().dueLights(Instant.ofEpochMilli(at),
                        Instant.ofEpochMilli(now), ZoneId.systemDefault())
                    if (due.isEmpty()) return
                    ContextCompat.startForegroundService(context,
                        Intent(context, LightPlanService::class.java).putExtra(LightPlanAlarm.AT, at))
                } else LightPlanStore(context).status("놓친 조명 예약은 건너뛰었어요.")
            }
        } catch (_: Exception) {
            LightPlanStore(context).status("조명 예약을 시작하지 못했어요.")
        } finally {
            runCatching { LightPlanAlarm.schedule(context) }
        }
    }
}

internal fun wakeHasPriority(context: Context, bulb: PlanBulb): Boolean {
    val cfg = ConfigStore.load(context)
    if (cfg.bulbIp != bulb.address) return false
    if (SunriseService.isAlarmRunning.value || SunriseService.isLightRamping.value) return true
    if (!cfg.enabled) return false
    val now = System.currentTimeMillis()
    val next = AlarmScheduler.nextWakeMillis(cfg, now - 60_000)
    return now in (next - cfg.durationMinutes * 60_000L)..(next + 60_000)
}

internal suspend fun checkedPilot(client: WizClient, bulb: PlanBulb): JSONObject =
    client.getState(bulb.address).also {
        check(it.bulbIdentity() == bulb.mac && it.opt("state") is Boolean) {
            "등록한 전구를 확인하지 못했어요. 기기를 다시 확인해 주세요."
        }
    }

internal fun pilotMatches(actual: JSONObject, desired: JSONObject): Boolean =
    desired.keys().asSequence().all { key -> actual.opt(key) == desired.opt(key) }

private fun LightPreset.forRoomTime(context: Context, bulb: PlanBulb): LightPreset {
    val sleep = LightPlanStore(context).read().slots.firstOrNull { it.id == "sleep-${bulb.mac}-off" } ?: return this
    return inRoomLightPeriod(LocalTime.now(), sleep.start, sleep.end)
}

internal fun expectedPilot(step: JSONObject, before: JSONObject): JSONObject {
    if (step.length() != 2 || !step.has("dimming")) return step
    return JSONObject(before.toString()).put("dimming", step.getInt("dimming"))
}

internal fun restorablePilot(state: JSONObject): JSONObject {
    val on = state.getBoolean("state")
    if (!on) return JSONObject().put("state", false)
    val level = state.getInt("dimming")
    require(level in 1..100)
    val result = JSONObject().put("state", true).put("dimming", level)
    val scene = state.optInt("sceneId")
    when {
        scene > 0 -> {
            result.put("sceneId", scene)
            state.optInt("speed", -1).takeIf { it in 10..200 }?.let { result.put("speed", it) }
        }
        state.optInt("temp") in 2200..6500 -> result.put("sceneId", 0).put("temp", state.getInt("temp"))
        else -> {
            result.put("sceneId", 0)
            for (key in listOf("r", "g", "b")) result.put(key, state.getInt(key).also { require(it in 0..255) })
            for (key in listOf("c", "w")) if (state.has(key)) result.put(key, state.getInt(key))
        }
    }
    return result
}

internal suspend fun playLight(
    preset: LightPreset, initial: JSONObject, durationMs: Long, minimumBrightness: Int,
    minSteps: Int = 1, startProgress: Double = 0.0,
    send: suspend (JSONObject) -> Unit,
) {
    val steps = if (durationMs <= 25_000) (durationMs / 680).toInt().coerceAtLeast(1)
        else (durationMs / 8_000).toInt().coerceIn(minSteps.coerceAtLeast(40), 180)
    val started = SystemClock.elapsedRealtime()
    var previous: String? = null
    for (index in 0..steps) {
        val progress = index / steps.toDouble()
        delay((started + (durationMs * progress).toLong() - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        val params = lightStep(preset, initial, startProgress + (1 - startProgress) * progress, minimumBrightness)
        val signature = params.toString()
        if (index == 0 && initial.optBoolean("state")) continue
        if (signature != previous) {
            send(params)
            previous = signature
        }
    }
}

internal object LightPreview {
    private val lock = Mutex()
    private val devices = ConcurrentHashMap<String, Mutex>()

    fun deviceLock(bulb: PlanBulb): Mutex = devices.getOrPut(bulb.mac) { Mutex() }

    suspend fun applyNow(context: Context, bulb: PlanBulb, preset: LightPreset) {
        check(preset.mode !in listOf(LightMode.DAWN, LightMode.NIGHT)) { "일출과 취침은 미리보기에서 시험해 주세요." }
        val lock = deviceLock(bulb)
        check(lock.tryLock()) { "선택한 전구의 조명 예약이 진행 중이에요." }
        try {
            check(LightPlanStore(context).pending() == null) { "이전 미리보기의 조명 상태부터 확인해 주세요." }
            check(!wakeHasPriority(context, bulb)) { "기상 조명이 실행 중이에요." }
            val client = wifiWizClient(context, bulb.address)
            val before = checkedPilot(client, bulb)
            val minimum = client.minimumBrightness(bulb.address)
            var final = restorablePilot(before)
            playLight(preset.forRoomTime(context, bulb), before, 8_000, minimum) { step ->
                val live = checkedPilot(client, bulb)
                check(pilotMatches(live, final)) { "현재 조명이 다른 곳에서 바뀌었어요." }
                check(!wakeHasPriority(context, bulb)) { "기상 조명이 실행 중이에요." }
                val expected = expectedPilot(step, final)
                if (!pilotMatches(live, expected)) client.applyPilot(bulb.address, step, live, expected)
                final = expected
            }
            verifyPilot(client, bulb, final)
        } finally { lock.unlock() }
    }

    suspend fun play(context: Context, bulb: PlanBulb, preset: LightPreset) {
        if (!lock.tryLock()) error("다른 조명 미리보기가 진행 중이에요.")
        try {
            val device = deviceLock(bulb)
            check(device.tryLock()) { "선택한 전구의 조명 예약이 진행 중이에요." }
            try { playLocked(context, bulb, preset) } finally { device.unlock() }
        } finally { lock.unlock() }
    }

    suspend fun testSunriseAndBedtime(context: Context, bulb: PlanBulb, onBedtime: () -> Unit) {
        val device = deviceLock(bulb)
        check(device.tryLock()) { "이 전구에서 다른 조명 동작을 실행 중이에요." }
        try {
            val store = LightPlanStore(context)
            check(store.pending() == null) { "먼저 이전 조명 시험의 상태를 확인해 주세요." }
            check(!wakeHasPriority(context, bulb)) { "일출 조명이 끝난 뒤 시험해 주세요." }
            val client = wifiWizClient(context, bulb.address)
            val initial = checkedPilot(client, bulb)
            val minimum = client.minimumBrightness(bulb.address)
            var expected = restorablePilot(initial)
            suspend fun send(step: JSONObject) {
                check(!wakeHasPriority(context, bulb)) { "일출 예약이 시작되어 시험을 멈췄어요." }
                val live = checkedPilot(client, bulb)
                check(pilotMatches(live, expected)) { "다른 곳에서 조명을 바꿔 시험을 멈췄어요." }
                val next = expectedPilot(step, expected)
                if (!pilotMatches(live, next)) client.applyPilot(bulb.address, step, live, next)
                expected = next
            }
            val (sunrise, bedtime) = roomLightPresets()
            if (initial.getBoolean("state")) {
                playLight(bedtime.copy(mode = LightMode.OFF), initial, 3_000, minimum, send = ::send)
            }
            playLight(sunrise, expected, 18_000, minimum, send = ::send)
            verifyPilot(client, bulb, expected)
            delay(1_500)
            onBedtime()
            playLight(bedtime, expected, 18_000, minimum, send = ::send)
            verifyPilot(client, bulb, JSONObject().put("state", false))
        } finally { device.unlock() }
    }

    private suspend fun playLocked(context: Context, bulb: PlanBulb, preset: LightPreset) {
        val store = LightPlanStore(context)
        check(store.pending() == null) { "이전 미리보기의 조명 상태부터 확인해 주세요." }
        check(!wakeHasPriority(context, bulb)) { "기상 조명이 실행 중이에요." }
        val client = wifiWizClient(context, bulb.address)
        val state = checkedPilot(client, bulb)
        val before = restorablePilot(state)
        val minimum = client.minimumBrightness(bulb.address)
        val journal = JSONObject().put("bulb", bulb.mac).put("before", before)
        var unconfirmed = false
        try {
            suspend fun send(params: JSONObject) {
                val prior = journal.optJSONObject("last") ?: before
                val expected = expectedPilot(params, prior)
                val live = checkedPilot(client, bulb)
                check(pilotMatches(live, prior)) { "현재 조명이 다른 곳에서 바뀌었어요." }
                check(!wakeHasPriority(context, bulb)) { "기상 조명이 실행 중이에요." }
                if (pilotMatches(live, expected)) return
                withContext(Dispatchers.IO) { store.pending(journal.put("prior", prior).put("last", expected)) }
                client.applyPilot(bulb.address, params, live, expected)
            }
            val solar = preset.mode in listOf(LightMode.DAWN, LightMode.NIGHT)
            var start = state
            if (preset.mode == LightMode.DAWN && state.getBoolean("state")) {
                val dimToOff = preset.copy(mode = LightMode.OFF)
                playLight(dimToOff, state, 4_000, minimum, send = ::send)
                start = JSONObject().put("state", false)
            }
            playLight(preset.forRoomTime(context, bulb), start, if (solar) 18_000 else 8_000, minimum, send = ::send)
            delay(1_000)
        } catch (failure: WizPilotUnconfirmed) {
            unconfirmed = true
            throw failure
        } finally {
            if (journal.has("last")) withContext(NonCancellable + Dispatchers.IO) {
                restore(context, bulb, store, leavePendingIfUnchanged = unconfirmed)
            }
        }
    }

    suspend fun recover(context: Context, bulb: PlanBulb) {
        check(lock.tryLock()) { "조명 미리보기가 진행 중이에요." }
        try {
            val device = deviceLock(bulb)
            check(device.tryLock()) { "선택한 전구의 조명 예약이 진행 중이에요." }
            try { withContext(Dispatchers.IO) { restore(context, bulb, LightPlanStore(context)) } }
            finally { device.unlock() }
        }
        finally { lock.unlock() }
    }

    private suspend fun restore(
        context: Context, bulb: PlanBulb, store: LightPlanStore, leavePendingIfUnchanged: Boolean = false,
    ) {
        val record = store.pending() ?: return
        check(record.getString("bulb") == bulb.mac) { "미리보기에 사용한 전구를 선택해 주세요." }
        check(!wakeHasPriority(context, bulb)) { "기상 조명이 끝난 뒤 상태를 확인해 주세요." }
        val client = wifiWizClient(context, bulb.address)
        val current = checkedPilot(client, bulb)
        val before = record.getJSONObject("before")
        when {
            pilotMatches(current, before) -> if (leavePendingIfUnchanged) return
            pilotMatches(current, record.getJSONObject("last")) ||
                record.optJSONObject("prior")?.let { pilotMatches(current, it) } == true -> {
                check(!wakeHasPriority(context, bulb)) { "기상 조명이 끝난 뒤 상태를 확인해 주세요." }
                client.applyPilot(bulb.address, before, current)
            }
            else -> error("현재 조명이 미리보기 값과 달라요. 조명을 직접 확인해 주세요.")
        }
        store.pending(null)
    }
}

private suspend fun verifyPilot(client: WizClient, bulb: PlanBulb, expected: JSONObject) {
    repeat(3) { attempt ->
        if (attempt > 0) delay(200)
        if (pilotMatches(checkedPilot(client, bulb), expected)) return
    }
    error("전구에서 요청한 조명 상태를 확인하지 못했어요.")
}

class LightPlanService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<Long, Job>()
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val store = LightPlanStore(this)
        if (intent?.action == STOP) {
            jobs.values.toList().forEach { it.cancel() }
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "조명 시간표", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 942, Intent(this, LightPlanService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("미루 · 조명 시간표 실행 중")
            .addAction(Notification.Action.Builder(null, "중지", stop).build()).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(943, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(943, notification)
        val at = intent?.getLongExtra(LightPlanAlarm.AT, 0) ?: 0
        if (at in jobs) return START_NOT_STICKY
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val plan = withContext(Dispatchers.IO) { store.read() }
                val now = Instant.now()
                val zone = ZoneId.systemDefault()
                val due = plan.dueLights(Instant.ofEpochMilli(at), now, zone)
                if (due.isEmpty() || !withContext(Dispatchers.IO) { store.claim(at) }) return@launch
                val power = getSystemService(PowerManager::class.java)
                val wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Miru:LightPlan")
                wake.acquire(3_660_000)
                try {
                    val results = coroutineScope { due.map { slot -> async { runSlot(store, plan, slot) } }.awaitAll() }
                    store.status("조명 예약 완료 ${results.count { it }}건 · 건너뜀 또는 실패 ${results.count { !it }}건")
                } finally { wake.release() }
            } catch (cancelled: CancellationException) {
                store.status("조명 예약을 중지했어요.")
                throw cancelled
            } catch (_: Exception) {
                store.status("조명 예약을 실행하지 못했어요. 시간표와 Wi-Fi를 확인해 주세요.")
            } finally {
                jobs.remove(at)
                if (jobs.isEmpty()) stopSelf()
            }
        }
        jobs[at] = job
        job.start()
        return START_NOT_STICKY
    }

    private suspend fun runSlot(store: LightPlanStore, plan: LightPlan, slot: LightSlot): Boolean {
        val bulb = plan.bulbs.first { it.mac == slot.bulb }
        val preset = plan.presets.first { it.id == slot.preset }
        val device = LightPreview.deviceLock(bulb)
        if (!device.tryLock()) return false
        return try {
            val client = wifiWizClient(this, bulb.address)
            val initial = checkedPilot(client, bulb)
            val minimum = client.minimumBrightness(bulb.address)
            var final = restorablePilot(initial)
            val duration = when {
                slot.id.startsWith("sleep-") && preset.mode == LightMode.OFF -> 0L
                preset.mode == LightMode.NIGHT || preset.mode == LightMode.DAWN ->
                    preset.minutes * 60_000L - if (slot.id.startsWith("sleep-")) 3_000L else 0L
                else -> minOf(8_000L, slot.duration * 60_000L - 1_000L)
            }
            playLight(preset.forRoomTime(this, bulb), initial, duration, minimum) { step ->
                val current = withContext(Dispatchers.IO) { store.read() }
                check(current.enabled && slot in current.slots && preset in current.presets && bulb in current.bulbs &&
                    store.pending()?.optString("bulb") != bulb.mac)
                val live = checkedPilot(client, bulb)
                check(pilotMatches(live, final))
                check(!wakeHasPriority(this, bulb))
                val expected = expectedPilot(step, final)
                if (!pilotMatches(live, expected)) {
                    client.applyPilot(bulb.address, step, live, expected, verifyAcknowledged = false)
                }
                final = expected
            }
            verifyPilot(client, bulb, final)
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
        finally { device.unlock() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "miru_light_plan"
        const val STOP = "com.mysunrise.mobile.LIGHT_PLAN_STOP"
    }
}
