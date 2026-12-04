package com.mysunrise.mobile

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun rememberPhoneCalendarRevision(enabled: Boolean): Int {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(context, owner, enabled) {
        val main = Handler(Looper.getMainLooper())
        val changed = Runnable { revision++ }
        val observer = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                main.removeCallbacks(changed)
                main.postDelayed(changed, 200)
            }
        }
        val lifecycle = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) revision++
        }
        val observing = enabled && canReadPhoneCalendar(context) && try {
            context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
            true
        } catch (_: SecurityException) {
            false
        }
        if (enabled) {
            revision++
            owner.lifecycle.addObserver(lifecycle)
        }
        onDispose {
            owner.lifecycle.removeObserver(lifecycle)
            if (observing) context.contentResolver.unregisterContentObserver(observer)
            main.removeCallbacks(changed)
        }
    }
    return revision
}

internal fun canReadPhoneCalendar(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

internal class LinkedCalendarCheckException(message: String) : IllegalStateException(message)

internal fun checkLinkedCalendar(context: Context, linked: Boolean, schedules: List<DatedSchedule>) {
    if (!linked || schedules.isEmpty()) return
    if (!canReadPhoneCalendar(context)) {
        throw LinkedCalendarCheckException("휴대폰 캘린더 읽기 권한을 다시 허용해 주세요.")
    }
    val events = try {
        phoneCalendarEvents(context.contentResolver, schedules.minOf { it.start.toLocalDate() },
            schedules.maxOf { it.end.toLocalDate() }, ZoneId.systemDefault())
    } catch (_: Exception) {
        throw LinkedCalendarCheckException("휴대폰 캘린더를 확인하지 못했어요. 잠시 뒤 다시 시도해 주세요.")
    }
    if (schedules.any { events.conflictsWith(it.start, it.end) }) {
        throw LinkedCalendarCheckException("휴대폰 캘린더의 바쁜 일정과 겹쳐요. 다른 시간을 선택해 주세요.")
    }
}

internal data class LinkedCalendarWindow(
    val events: List<PhoneCalendarEvent> = emptyList(), val issue: String? = null, val loading: Boolean = false,
)

@Composable
internal fun linkedCalendarWindow(first: LocalDate, last: LocalDate, enabled: Boolean, revision: Int): LinkedCalendarWindow {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    var window by remember(first, last, enabled, zone) { mutableStateOf(LinkedCalendarWindow(loading = enabled)) }
    LaunchedEffect(context, first, last, enabled, revision, zone) {
        if (!enabled) return@LaunchedEffect
        window = window.copy(issue = null, loading = true)
        window = try {
            LinkedCalendarWindow(withContext(Dispatchers.IO) { phoneCalendarEvents(context.contentResolver, first, last, zone) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            LinkedCalendarWindow(issue = "캘린더 읽기 권한이 꺼져 있어요. 오늘 → 휴대폰 캘린더에서 다시 연결해 주세요.")
        } catch (_: Exception) {
            LinkedCalendarWindow(window.events, "휴대폰 캘린더를 갱신하지 못했어요. 앱을 다시 열면 재시도해요.")
        }
    }
    return window
}

internal fun openPhoneCalendarEvent(context: Context, event: PhoneCalendarEvent) {
    try {
        context.startActivity(phoneCalendarDetails(event))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "이 일정을 열 수 있는 캘린더 앱이 없어요.", Toast.LENGTH_LONG).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, "휴대폰 캘린더 앱에서 이 일정을 열어 주세요.", Toast.LENGTH_LONG).show()
    }
}
