package com.mysunrise.mobile

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.os.BundleCompat
import java.time.LocalTime
import java.util.Locale

internal fun contactNumbersMatch(context: Context, left: String, right: String): Boolean {
    val phone = Regex("""[+0-9() .\-]{3,32}""")
    if (!phone.matches(left) || !phone.matches(right)) return false
    val country = context.getSystemService(TelephonyManager::class.java)?.networkCountryIso
        ?.takeIf(String::isNotBlank)?.uppercase(Locale.ROOT) ?: Locale.getDefault().country
    val first = PhoneNumberUtils.formatNumberToE164(left, country)
    val second = PhoneNumberUtils.formatNumberToE164(right, country)
    if (first != null && second != null) return first == second
    val digits = PhoneNumberUtils.normalizeNumber(left)
    return digits.isNotEmpty() && digits == PhoneNumberUtils.normalizeNumber(right)
}

internal object PriorityWake {
    private const val REQUEST_CODE = 701
    private const val SOURCE = "source"
    private const val UNTIL = "expires_at"
    private const val ALLOW_NAME = "allow_name"
    private var lastQueued = 0L

    fun accept(context: Context, source: String, token: String, allowName: Boolean = true): Boolean {
        val rule = WakeRuleStore.read(context)
        if (!rule.activeAt(LocalTime.now()) || !AlarmScheduler.canSchedule(context)) return false
        if (!matches(context, rule, source, token, allowName)) return false
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(this) {
            if (lastQueued != 0L && now - lastQueued < 60_000L) return true
            val intent = Intent(context, PriorityWakeReceiver::class.java)
                .putExtra(SOURCE, source).putExtra(UNTIL, now + 20_000L)
                .putExtra("token", token).putExtra(ALLOW_NAME, allowName)
            val pending = PendingIntent.getBroadcast(context, REQUEST_CODE, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            try {
                context.getSystemService(AlarmManager::class.java)
                    .setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, now + 1500L, pending)
                lastQueued = now
                return true
            } catch (_: SecurityException) {
                pending.cancel()
                return false
            }
        }
    }

    fun deliver(context: Context, intent: Intent) {
        if (android.os.SystemClock.elapsedRealtime() > intent.getLongExtra(UNTIL, 0L)) return
        val rule = WakeRuleStore.read(context)
        val source = intent.getStringExtra(SOURCE) ?: return
        if (!rule.activeAt(LocalTime.now()) || !matches(context, rule, source, intent.getStringExtra("token").orEmpty(),
                intent.getBooleanExtra(ALLOW_NAME, false))) return
        if (!NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)) return
        try {
            ContextCompat.startForegroundService(context,
                Intent(context, SunriseService::class.java).setAction(SunriseService.PRIORITY_WAKE))
        } catch (_: IllegalStateException) {
            // A late or OS-blocked alert must not activate hours later.
        } catch (_: SecurityException) {
        }
    }

    private fun matches(context: Context, rule: WakeRules, source: String, token: String, allowName: Boolean): Boolean =
        rule.matches(source, token, allowName) { left, right -> contactNumbersMatch(context, left, right) }
}

class PriorityWakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = PriorityWake.deliver(context, intent)
}

class WakeNotificationService : NotificationListenerService() {
    private val handledCalls = mutableSetOf<String>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.user != Process.myUserHandle()) return
        val rule = WakeRuleStore.read(this)
        if (!rule.activeAt(LocalTime.now())) return
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (System.currentTimeMillis() - sbn.postTime !in 0L..20_000L) return
        if (rule.calls && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            notification.category == Notification.CATEGORY_CALL
        ) {
            val dialer = getSystemService(TelecomManager::class.java)?.defaultDialerPackage
            val systemCall = sbn.packageName == "com.android.server.telecom" &&
                notification.channelId == "TelecomIncomingCalls"
            if (systemCall || sbn.packageName == dialer ||
                dialer == "com.samsung.android.dialer" && sbn.packageName == "com.samsung.android.incallui"
            ) {
                if (sbn.key !in handledCalls && acceptIncomingCall(notification)) handledCalls.add(sbn.key)
                return
            }
        }
        if (notification.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        val source = when (sbn.packageName) {
            "com.kakao.talk" -> if (rule.kakaoTitle.isNotBlank()) "kakao" else return
            Telephony.Sms.getDefaultSmsPackage(this) -> if (rule.sms) "sms" else return
            else -> return
        }
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        if (title.isNotEmpty()) PriorityWake.accept(this, source, title)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun acceptIncomingCall(notification: Notification): Boolean {
        val extras = notification.extras
        if (extras.getInt(Notification.EXTRA_CALL_TYPE) != Notification.CallStyle.CALL_TYPE_INCOMING) return false
        val person = BundleCompat.getParcelable(extras, Notification.EXTRA_CALL_PERSON, Person::class.java)
        val uri = person?.uri?.let(android.net.Uri::parse)
        if (uri?.scheme == "tel") {
            return PriorityWake.accept(this, "call", uri.schemeSpecificPart.orEmpty(), allowName = false)
        }
        val name = person?.name ?: extras.getCharSequence(Notification.EXTRA_TITLE)
        val token = name?.toString()?.trim().orEmpty()
        return token.isNotEmpty() && PriorityWake.accept(this, "call", token)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        handledCalls.remove(sbn.key)
    }

    override fun onListenerDisconnected() {
        handledCalls.clear()
    }
}
