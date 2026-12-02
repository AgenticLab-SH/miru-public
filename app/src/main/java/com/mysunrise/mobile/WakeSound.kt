package com.mysunrise.mobile

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager

internal fun wakePlayer(
    context: Context, tone: WakeTone, loop: Boolean,
    onPrepared: (MediaPlayer) -> Unit,
): MediaPlayer = MediaPlayer().apply {
    try {
        setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        val bundled = when (tone) {
            WakeTone.DEFAULT, WakeTone.CHIME -> R.raw.wake_chime
            WakeTone.SOFT -> R.raw.wake_soft
            WakeTone.WIND_BELLS -> R.raw.wake_wind_bells
            WakeTone.MORNING_BIRDS -> R.raw.wake_morning_birds
        }
        val system = if (tone == WakeTone.DEFAULT) RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM) else null
        if (system != null) setDataSource(context, system)
        else context.resources.openRawResourceFd(bundled).use { asset -> setDataSource(asset) }
        isLooping = loop
        setOnPreparedListener(onPrepared)
        setOnErrorListener { _, _, _ -> true }
        prepareAsync()
    } catch (failure: Exception) {
        release()
        throw failure
    }
}
