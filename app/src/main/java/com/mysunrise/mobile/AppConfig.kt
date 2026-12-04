package com.mysunrise.mobile

import android.content.Context
import java.io.Serializable
import java.time.LocalDate
import org.json.JSONObject

data class SunriseConfig(
    val bulbIp: String = "",
    val hour: Int = 7,
    val minute: Int = 0,
    val durationMinutes: Int = 30,
    val maxBrightness: Int = 80,
    val weekdaysOnly: Boolean = false,
    val enabled: Boolean = false,
    val fadeShape: FadeShape = FadeShape.SOFT,
    val fadeSteps: Int = 60,
    val darkBulbMode: DarkBulbMode = DarkBulbMode.FADE,
    val litBulbMode: LitBulbMode = LitBulbMode.CONTINUE,
    val persistentWake: Boolean = false,
    val pulseLight: Boolean = false,
    val wakeLimitMinutes: Int = 5,
    val wakeName: String = "기본 기상",
    val wakeDays: Int? = null,
    val skipWake: LocalDate? = null,
    val wakeBehavior: WakeBehavior = WakeBehavior(),
) : Serializable

internal fun SunriseConfig.withWakeSettings(draft: SunriseConfig): SunriseConfig = copy(
    hour = draft.hour, minute = draft.minute, weekdaysOnly = draft.weekdaysOnly,
    enabled = draft.enabled, durationMinutes = draft.durationMinutes, wakeName = draft.wakeName,
    wakeDays = draft.wakeDays, skipWake = draft.skipWake, wakeBehavior = draft.wakeBehavior,
    persistentWake = draft.persistentWake, pulseLight = draft.pulseLight, wakeLimitMinutes = draft.wakeLimitMinutes,
)

internal fun SunriseConfig.withFadeSettings(draft: SunriseConfig): SunriseConfig = copy(
    maxBrightness = draft.maxBrightness, fadeShape = draft.fadeShape, fadeSteps = draft.fadeSteps,
    darkBulbMode = draft.darkBulbMode, litBulbMode = draft.litBulbMode,
)

object ConfigStore {
    private const val STORE = "sunrise_settings"
    fun load(context: Context): SunriseConfig {
        val p = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        return SunriseConfig(
            bulbIp = p.getString("bulbIp", "") ?: "",
            hour = p.getInt("hour", 7).coerceIn(0, 23),
            minute = p.getInt("minute", 0).coerceIn(0, 59),
            durationMinutes = p.getInt("duration", 30).coerceIn(5, 60),
            maxBrightness = p.getInt("brightness", 80).coerceIn(10, 100),
            weekdaysOnly = p.getBoolean("weekdaysOnly", false),
            enabled = p.getBoolean("enabled", false),
            fadeShape = FadeShape.entries.firstOrNull { it.name == p.getString("fadeShape", null) } ?: FadeShape.SOFT,
            fadeSteps = p.getInt("fadeSteps", 60).coerceIn(20, 90),
            darkBulbMode = DarkBulbMode.entries.firstOrNull { it.name == p.getString("darkBulbMode", null) } ?: DarkBulbMode.FADE,
            litBulbMode = LitBulbMode.entries.firstOrNull { it.name == p.getString("litBulbMode", null) } ?: LitBulbMode.CONTINUE,
            persistentWake = p.getBoolean("persistentWake", false),
            pulseLight = p.getBoolean("pulseLight", false),
            wakeLimitMinutes = p.getInt("wakeLimitMinutes", 5).coerceIn(2, 10),
            wakeName = p.getString("wakeName", null)?.takeIf(String::isNotBlank) ?: "기본 기상",
            wakeDays = p.getInt("wakeDays", 0).takeIf { it in 1..127 },
            skipWake = runCatching { p.getString("skipWake", null)?.let(LocalDate::parse) }.getOrNull(),
            wakeBehavior = decodeWakeBehavior(runCatching { p.getString("wakeBehavior", null)?.let(::JSONObject) }.getOrNull()),
        )
    }
    fun save(context: Context, value: SunriseConfig) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit()
            .putString("bulbIp", value.bulbIp.trim())
            .putInt("hour", value.hour)
            .putInt("minute", value.minute)
            .putInt("duration", value.durationMinutes)
            .putInt("brightness", value.maxBrightness)
            .putBoolean("weekdaysOnly", value.weekdaysOnly)
            .putString("fadeShape", value.fadeShape.name)
            .putInt("fadeSteps", value.fadeSteps)
            .putString("darkBulbMode", value.darkBulbMode.name)
            .putString("litBulbMode", value.litBulbMode.name)
            .putBoolean("persistentWake", value.persistentWake)
            .putBoolean("pulseLight", value.pulseLight)
            .putInt("wakeLimitMinutes", value.wakeLimitMinutes)
            .putString("wakeName", value.wakeName)
            .putInt("wakeDays", value.wakeDays ?: 0)
            .putString("skipWake", value.skipWake?.toString())
            .putString("wakeBehavior", value.wakeBehavior.encode().toString())
            .putBoolean("enabled", value.enabled).apply()
    }
}
