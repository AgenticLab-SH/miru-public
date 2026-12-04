package com.mysunrise.mobile

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class SunriseService : Service() {
    private val wizClient by lazy { WizClient(this) }

    companion object {
        const val START = "com.mysunrise.mobile.SERVICE_START"
        const val PREVIEW = "com.mysunrise.mobile.SERVICE_PREVIEW"
        const val RING = "com.mysunrise.mobile.SERVICE_RING"
        const val STOP = "com.mysunrise.mobile.SERVICE_STOP"
        const val STOP_LIGHT = "com.mysunrise.mobile.SERVICE_STOP_LIGHT"
        const val EXTRA_PREVIEW = "preview_config"
        const val PRIORITY_WAKE = "com.mysunrise.mobile.PRIORITY_WAKE"
        const val PRIORITY_PREVIEW = "com.mysunrise.mobile.PRIORITY_PREVIEW"
        const val ACKNOWLEDGE = "com.mysunrise.mobile.AWAKE"
        const val SNOOZE = "com.mysunrise.mobile.SNOOZE"
        const val EXTRA_CHECK = "confirm_awake"
        private const val CHANNEL_RAMP = "sunrise_progress"
        internal const val CHANNEL_ALARM = "sunrise_alarm"
        private val alarmRunning = MutableStateFlow(false)
        internal val isAlarmRunning = alarmRunning.asStateFlow()
        private val activeWake = MutableStateFlow<RingWake?>(null)
        internal val currentWake = activeWake.asStateFlow()
        internal val snoozeFailed = MutableStateFlow(false)
        private val lightRamping = MutableStateFlow(false)
        internal val isLightRamping = lightRamping.asStateFlow()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var rampJob: Job? = null
    private var wakeJob: Job? = null
    private var player: MediaPlayer? = null
    private var ringing = false
    private var confirmAwake = false
    private var lastStartId = 0
    private val queuedRings = ArrayDeque<Intent>()
    private var stoppingWake = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val mgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        mgr.createNotificationChannel(NotificationChannel(
            CHANNEL_RAMP, "일출 진행", NotificationManager.IMPORTANCE_LOW
        ))
        mgr.createNotificationChannel(NotificationChannel(
            CHANNEL_ALARM, "기상 알람", NotificationManager.IMPORTANCE_HIGH
        ).apply { setSound(null, null) })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            START, PREVIEW -> {
                val test = intent.action == PREVIEW
                if (ringing && test) return START_NOT_STICKY
                @Suppress("DEPRECATION")
                val previewConfig = if (test) intent.getSerializableExtra(EXTRA_PREVIEW) as? SunriseConfig else null
                val config = previewConfig ?: ConfigStore.load(this)
                val wakeAt = intent.getLongExtra(EXTRA_WAKE_AT, 0L)
                val outcomeStore = if (test) null else SunriseOutcomeStore(this)
                val report: (SunriseResult) -> Unit = { result ->
                    runCatching { outcomeStore?.save(wakeAt, result) }
                }
                val startProgress = if (test) 0.0 else {
                    val remaining = wakeAt - System.currentTimeMillis()
                    if (remaining <= 0) {
                        report(SunriseResult.STOPPED)
                        if (!ringing) stopSelf()
                        return START_NOT_STICKY
                    }
                    (1.0 - remaining / (config.durationMinutes * 60_000.0)).coerceIn(0.0, 1.0)
                }
                val seconds = if (test) 45 else ((1 - startProgress) * config.durationMinutes * 60).toInt().coerceAtLeast(1)
                if (!ringing) showForeground(false)
                val prior = rampJob
                rampJob = scope.launch {
                    prior?.cancelAndJoin()
                    lightRamping.value = true
                    try { ramp(config, seconds, test, startProgress, report) }
                    catch (cancelled: CancellationException) {
                        report(SunriseResult.STOPPED)
                        throw cancelled
                    }
                    finally { lightRamping.value = false }
                    if (!ringing && startId == lastStartId) stopSelf()
                }
            }
            RING, PRIORITY_WAKE, PRIORITY_PREVIEW -> {
                if (ringing) {
                    if (intent.action == RING && queuedRings.size < 66) queuedRings.addLast(Intent(intent))
                    return START_NOT_STICKY
                }
                ringing = true
                val test = intent.action == PRIORITY_PREVIEW
                val config = if (test) SunriseConfig(persistentWake = true) else ConfigStore.load(this)
                val id = intent.getStringExtra(EXTRA_WAKE_ID) ?: PRIMARY_WAKE
                val alarm = if (id == PRIMARY_WAKE) config.asWakeAlarm()
                    else runCatching { WakeAlarmStore(this).alarms().firstOrNull { it.id == id } }.getOrNull()
                if (intent.action == RING && alarm == null) {
                    ringing = false
                    if (startId == lastStartId) stopSelf()
                    return START_NOT_STICKY
                }
                val session = if (intent.action == RING && alarm != null) RingWake(alarm,
                    intent.getLongExtra(EXTRA_WAKE_AT, System.currentTimeMillis()),
                    intent.getIntExtra(EXTRA_WAKE_DELAY, 0)) else null
                val behavior = session?.alarm?.behavior ?: WakeBehavior()
                confirmAwake = intent.action != RING || id == PRIMARY_WAKE && config.persistentWake
                snoozeFailed.value = false
                activeWake.value = session
                showForeground(true)
                alarmRunning.value = true
                wakeJob = scope.launch {
                    ring(config, behavior, if (test) 25_000L else config.wakeLimitMinutes * 60_000L)
                    finishRing(keepRamp = activeWake.value?.alarm?.id?.let { it != PRIMARY_WAKE } == true)
                }
            }
            STOP_LIGHT -> scope.launch {
                rampJob?.cancelAndJoin()
                if (!ringing && lastStartId == startId) stopSelf()
            }
            ACKNOWLEDGE, STOP, SNOOZE -> {
                val current = activeWake.value
                val token = intent.getStringExtra(EXTRA_WAKE_TOKEN)
                if ((token != null && token != current?.token) || stoppingWake) return START_NOT_STICKY
                if (intent.action == SNOOZE) {
                    if (current == null || runCatching { ExtraWakeScheduler.snooze(this, current) }.isFailure) {
                        snoozeFailed.value = true
                        return START_NOT_STICKY
                    }
                }
                if (intent.action == ACKNOWLEDGE && current != null) {
                    runCatching { WakeAlarmStore(this).record(current.alarm.id, current.at, System.currentTimeMillis()) }
                }
                stoppingWake = true
                stopAudio()
                val alarm = wakeJob
                scope.launch {
                    alarm?.cancelAndJoin()
                    finishRing(keepRamp = current?.alarm?.id?.let { it != PRIMARY_WAKE } == true)
                }
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun finishRing(keepRamp: Boolean) {
        if (!keepRamp) rampJob?.cancelAndJoin()
        ringing = false
        stoppingWake = false
        val next = queuedRings.removeFirstOrNull()
        if (next != null) {
            onStartCommand(next, 0, lastStartId)
        } else {
            alarmRunning.value = false
            activeWake.value = null
            if (rampJob?.isActive == true) {
                showForeground(false)
                getSystemService(NotificationManager::class.java).cancel(312)
            } else stopSelf()
        }
    }

    private fun showForeground(isAlarm: Boolean) {
        val open = PendingIntent.getActivity(
            this, if (isAlarm) 302 else 301,
            Intent(this, if (isAlarm) RingActivity::class.java else MainActivity::class.java)
                .putExtra(EXTRA_CHECK, isAlarm && confirmAwake),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 303, Intent(this, SunriseService::class.java).setAction(STOP)
                .setData(android.net.Uri.fromParts("miru-wake-action", activeWake.value?.token ?: "current", null))
                .putExtra(EXTRA_WAKE_TOKEN, activeWake.value?.token),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val awake = PendingIntent.getService(
            this, 304, Intent(this, SunriseService::class.java).setAction(ACKNOWLEDGE)
                .setData(android.net.Uri.fromParts("miru-wake-action", activeWake.value?.token ?: "current", null))
                .putExtra(EXTRA_WAKE_TOKEN, activeWake.value?.token),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val session = activeWake.value
        val notification = Notification.Builder(
            this, if (isAlarm) CHANNEL_ALARM else CHANNEL_RAMP
        )
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (isAlarm) session?.alarm?.name ?: "일어날 시간입니다" else "인공 일출 진행 중")
            .setContentText(when {
                confirmAwake && isAlarm -> "일어나면 ‘일어났어요’를 누르세요."
                isAlarm -> "눌러서 알람을 끄세요."
                else -> "WiZ 조명이 밝아지고 있습니다."
            })
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(
                android.R.drawable.ic_delete, "중지", stop
            ).build())
            .setCategory(if (isAlarm) Notification.CATEGORY_ALARM else Notification.CATEGORY_SERVICE)
            .apply {
                if (isAlarm) setFullScreenIntent(open, true)
                if (isAlarm && confirmAwake && session?.alarm?.behavior?.math?.let { it == 0 } != false)
                    addAction(Notification.Action.Builder(
                    android.R.drawable.checkbox_on_background, "일어났어요", awake
                ).build())
            }
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                if (isAlarm) 312 else 311,
                notification,
                if (isAlarm) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                else ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } else {
            startForeground(if (isAlarm) 312 else 311, notification)
        }
        if (isAlarm) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(311)
        }
    }

    private suspend fun ramp(config: SunriseConfig, seconds: Int, preview: Boolean, startProgress: Double,
        report: (SunriseResult) -> Unit) {
        if (config.bulbIp.isBlank()) { report(SunriseResult.NO_BULB); return }
        report(SunriseResult.CHECKING)
        val state = try { wizClient.getState(config.bulbIp) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            report(SunriseResult.UNREACHABLE)
            if (preview) notifyPreview("전구 상태를 읽지 못했어요. Wi-Fi와 전구 연결을 확인해 주세요.")
            return
        }
        val from = when (state.opt("state")) {
            false -> if (config.darkBulbMode == DarkBulbMode.FADE) SunriseCurve.Step(1, 2200) else null
            true -> if (config.litBulbMode == LitBulbMode.KEEP) null else {
                val brightness = state.optInt("dimming", -1)
                val white = state.optInt("temp", -1).takeIf { it in 2200..6500 && state.optInt("sceneId", 0) == 0 }
                if (brightness in 1..100) SunriseCurve.Step(brightness, white) else null
            }
            else -> null
        }
        if (from == null) {
            val keep = state.opt("state") == true && config.litBulbMode == LitBulbMode.KEEP ||
                state.opt("state") == false && config.darkBulbMode == DarkBulbMode.KEEP
            report(if (keep) SunriseResult.KEEP else SunriseResult.UNCONFIRMED)
            if (preview) notifyPreview("현재 조명 상태를 유지했어요. 켜짐·꺼짐 동작 설정을 확인해 주세요.")
            return
        }
        val power = getSystemService(POWER_SERVICE) as PowerManager
        val wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MySunrise:LightRamp").also {
            it.acquire((seconds + 30).toLong() * 1000L)
        }
        val duration = seconds * 1000L
        val solar = LightPreset("wake-solar", "기상", LightMode.DAWN, brightness = config.maxBrightness, kelvin = 4600)
        var attempted = false
        try {
            val minimum = wizClient.minimumBrightness(config.bulbIp)
            val identity = state.bulbIdentity()
            var confirmedChange = false
            fun confirmChange() {
                if (!confirmedChange) {
                    report(SunriseResult.RUNNING)
                    confirmedChange = true
                }
            }
            val finalMatches: (org.json.JSONObject) -> Boolean
            if (config.fadeShape == FadeShape.NATURAL) {
                var expected = restorablePilot(state)
                playLight(solar, state, duration, minimum, minSteps = config.fadeSteps, startProgress = startProgress) { step ->
                    val next = expectedPilot(step, expected)
                    if (pilotMatches(expected, next)) return@playLight
                    // If someone adjusts the bulb during the sunrise, leave their setting in place.
                    val live = wizClient.getState(config.bulbIp)
                    check(live.bulbIdentity() == state.bulbIdentity() && pilotMatches(live, expected))
                    if (attempted) confirmChange()
                    attempted = true
                    wizClient.applyPilot(config.bulbIp, step, live, next, verifyAcknowledged = preview)
                    expected = next
                }
                finalMatches = { pilotMatches(it, expected) }
            } else {
                val steps = SunriseCurve.steps(config, duration, from.copy(brightness = from.brightness.coerceAtLeast(minimum)))
                val started = SystemClock.elapsedRealtime()
                var last = if (state.optBoolean("state")) from else null
                for ((index, step) in steps.withIndex()) {
                    delay((started + duration * index / steps.lastIndex - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                    if (step == last) continue
                    attempted = true
                    wizClient.setLight(config.bulbIp, true, step.brightness, step.kelvin)
                    last = step
                }
                val final = steps.last()
                finalMatches = {
                    it.optBoolean("state") && it.optInt("dimming") == final.brightness &&
                        (final.kelvin == null || it.optInt("temp") == final.kelvin)
                }
            }
            if (preview) delay(2000)
            else {
                val live = wizClient.getState(config.bulbIp)
                report(if (identity.isNotEmpty() && live.bulbIdentity() == identity && finalMatches(live))
                    SunriseResult.CONFIRMED else SunriseResult.UNCONFIRMED)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            report(SunriseResult.UNCONFIRMED)
            if (preview) notifyPreview("조명 상태가 바뀌었거나 연결이 끊겨 미리보기를 멈췄어요.")
        } finally {
            if (preview && attempted) withContext(NonCancellable) {
                try { wizClient.restoreLight(config.bulbIp, state) }
                catch (_: Exception) { notifyPreview("미리보기 전 조명 상태로 복구하지 못했어요.") }
            }
            if (wakeLock.isHeld) wakeLock.release()
        }
    }

    private fun notifyPreview(text: String) =
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()

    private suspend fun ring(config: SunriseConfig, behavior: WakeBehavior, limit: Long) {
        if (!confirmAwake) {
            try {
                startSound(behavior)
                vibrateAlarm(behavior.vibration)
                delay(10 * 60_000L)
            } finally { stopAudio() }
            return
        }
        val deadline = SystemClock.elapsedRealtime() + limit
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MySunrise:Alarm").apply { acquire(limit + 5000L) }
        try {
            var cycle = 0
            while (SystemClock.elapsedRealtime() < deadline) {
                if (cycle > 0 && cycle % 2 == 1 && deadline - SystemClock.elapsedRealtime() > 8000 &&
                    config.pulseLight && rampJob?.isActive != true && config.bulbIp.isNotBlank()) {
                    pulseLight(config)
                }
                startSound(behavior)
                vibrateAlarm(if (behavior == WakeBehavior()) WakeVibration.STRONG else behavior.vibration)
                delay((deadline - SystemClock.elapsedRealtime()).coerceIn(0, 12_000L))
                stopAudio()
                delay((deadline - SystemClock.elapsedRealtime()).coerceIn(0, 8000L))
                cycle++
            }
        } finally {
            stopAudio()
            if (lock.isHeld) lock.release()
        }
    }

    private suspend fun pulseLight(config: SunriseConfig) {
        val state = try { wizClient.getState(config.bulbIp) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { return }
        val on = state.opt("state")
        val start = if (on == true) {
            if (config.litBulbMode == LitBulbMode.KEEP) return
            state.optInt("dimming", -1).takeIf { it in 1..100 } ?: return
        } else {
            if (on != false || config.darkBulbMode == DarkBulbMode.KEEP) return
            1
        }
        val peak = if (start > 88) start - 8 else (start + 10).coerceAtMost(config.maxBrightness).coerceAtLeast(start)
        if (peak == start) return
        try {
            for (step in 0..4) {
                if (step == 0 && on == true) continue
                wizClient.setLight(config.bulbIp, true, start + (peak - start) * step / 4, if (on == false) 2200 else null)
                delay(650)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* sound and vibration still run */ }
        finally {
            withContext(NonCancellable) {
                runCatching { if (on == true) wizClient.setLight(config.bulbIp, true, start) else wizClient.setLight(config.bulbIp, false) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrator(): Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        getSystemService(VibratorManager::class.java).defaultVibrator
    } else getSystemService(VIBRATOR_SERVICE) as Vibrator

    @Suppress("DEPRECATION")
    private fun vibrateAlarm(pattern: WakeVibration) {
        val effect = when (pattern) {
            WakeVibration.OFF -> return
            WakeVibration.GENTLE -> VibrationEffect.createWaveform(longArrayOf(0, 180, 1700), 0)
            WakeVibration.STRONG -> VibrationEffect.createWaveform(longArrayOf(0, 300, 650, 300, 950), 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator().vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            vibrator().vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
    }

    private fun startSound(behavior: WakeBehavior) {
        try {
            player?.release()
            player = wakePlayer(this, behavior.tone, loop = true) { next ->
                if (player !== next) return@wakePlayer
                val initial = if (behavior.fade > 0) .1f else 1f
                next.setVolume(initial, initial)
                next.start()
                if (behavior.fade > 0) scope.launch {
                    for (second in 1..behavior.fade) {
                        delay(1000)
                        if (player !== next) break
                        val level = .1f + .9f * second / behavior.fade
                        next.setVolume(level, level)
                    }
                }
            }
        } catch (_: Exception) {
            // Don't silently claim the phone alarm is reliable until physical tests pass.
        }
    }

    private fun stopAudio() {
        vibrator().cancel()
        val previous = player
        player = null
        previous?.release()
    }

    override fun onDestroy() {
        if (ringing) alarmRunning.value = false
        activeWake.value = null
        scope.cancel()
        stopAudio()
        super.onDestroy()
    }
}
