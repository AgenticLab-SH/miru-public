package com.mysunrise.mobile

import android.content.Context
import android.system.ErrnoException
import android.system.OsConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import kotlin.math.roundToInt

internal enum class WizSocketStage(val label: String) {
    BIND("Wi-Fi 선택"), CONNECT("소켓 연결"), SEND("UDP 전송"), RECEIVE("UDP 수신"),
}

internal class WizSocketException(val stage: WizSocketStage, cause: Exception) : IllegalStateException(cause)

private inline fun <T> wizSocketStage(stage: WizSocketStage, operation: () -> T): T {
    try {
        return operation()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        throw WizSocketException(stage, failure)
    }
}

internal fun wizReadFailure(failure: Exception): String {
    val causes = generateSequence<Throwable>(failure) { it.cause }.take(8).toList()
    val stage = (failure as? WizSocketException)?.stage
    val step = stage?.let { " (${it.label})" }.orEmpty()
    val errno = causes.filterIsInstance<ErrnoException>().firstOrNull()?.errno
    val code = when (errno) {
        OsConstants.EPERM -> " [EPERM]"
        OsConstants.EACCES -> " [EACCES]"
        OsConstants.ENETUNREACH -> " [ENETUNREACH]"
        OsConstants.EHOSTUNREACH -> " [EHOSTUNREACH]"
        else -> ""
    }
    return when {
        causes.any { it is SecurityException } || errno == OsConstants.EPERM || errno == OsConstants.EACCES ->
            "Android에서 로컬 통신을 거부했어요$step$code. 미루의 앱 권한과 네트워크 제한 설정을 확인해 주세요."
        stage == WizSocketStage.BIND ->
            "전구에 닿는 Wi-Fi 경로는 찾았지만 연결에 사용하지 못했어요$step$code. Wi-Fi 연결을 확인한 뒤 다시 시도해 주세요."
        causes.any { it is SocketTimeoutException } ->
            "WiZ 전구에서 응답을 받지 못했어요. 전구 전원, 저장된 주소, 같은 Wi-Fi 연결을 확인해 주세요."
        stage != null -> "WiZ 통신에 실패했어요$step$code. Wi-Fi 연결을 확인한 뒤 다시 시도해 주세요."
        failure is org.json.JSONException || failure is IllegalStateException ->
            "응답을 받았지만 WiZ 상태로 읽지 못했어요. 저장된 주소가 전구 주소인지 확인해 주세요."
        else -> "WiZ 상태를 요청하지 못했어요. Wi-Fi에 연결된 상태에서 다시 시도해 주세요."
    }
}

internal fun wizExchange(host: InetAddress, method: String, data: ByteArray,
    bindSocket: ((DatagramSocket) -> Unit)? = null): JSONObject {
    DatagramSocket().use { socket ->
        socket.soTimeout = 1300
        if (bindSocket != null) wizSocketStage(WizSocketStage.BIND) { bindSocket(socket) }
        wizSocketStage(WizSocketStage.CONNECT) { socket.connect(java.net.InetSocketAddress(host, 38899)) }
        wizSocketStage(WizSocketStage.SEND) { socket.send(DatagramPacket(data, data.size)) }
        val packet = DatagramPacket(ByteArray(2048), 2048)
        wizSocketStage(WizSocketStage.RECEIVE) { socket.receive(packet) }
        val response = JSONObject(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
        check(response.optString("method") == method) { "응답 명령 불일치" }
        val error = response.optJSONObject("error")
        if (error != null) throw WizCommandRejected(error.optInt("code"))
        return response.getJSONObject("result")
    }
}

internal class WizCommandRejected(val code: Int = 0) : IllegalStateException()

internal class WizPilotUnconfirmed(
    cause: Throwable?,
    message: String = "조명 변경을 확인하지 못했어요. 현재 전구 상태를 확인해 주세요.",
) : IllegalStateException(
    message, cause,
)

internal suspend fun writeWizPilot(
    identity: String,
    expected: JSONObject,
    verifyAcknowledged: Boolean,
    send: suspend () -> Unit,
    read: suspend () -> JSONObject,
    waitForUpdate: suspend () -> Unit = { delay(250) },
) {
    val timeout = try {
        send()
        if (!verifyAcknowledged) return
        null
    } catch (failure: WizSocketException) {
        if (failure.stage != WizSocketStage.RECEIVE || failure.cause !is SocketTimeoutException) throw failure
        failure
    }
    var lastReadFailure: Exception? = null
    repeat(3) { attempt ->
        if (attempt > 0) waitForUpdate()
        val actual = try { read() } catch (failure: WizSocketException) {
            if (failure.stage != WizSocketStage.RECEIVE || failure.cause !is SocketTimeoutException) throw failure
            lastReadFailure = failure
            return@repeat
        }
        check(actual.bulbIdentity() == identity && actual.opt("state") is Boolean) {
            "제어한 전구와 같은 기기의 상태를 확인하지 못했어요."
        }
        if (pilotMatches(actual, expected)) return
    }
    throw WizPilotUnconfirmed(timeout ?: lastReadFailure)
}

/**
 * WiZ LAN protocol is community-documented, not a guaranteed vendor API.
 * Optional signing runs locally with a key protected by AndroidKeyStore.
 */
internal class WizClient(context: Context, private val bindSocket: ((DatagramSocket) -> Unit)? = null) {
    private val security = WizKeyStore(context.applicationContext)

    private fun address(ip: String): InetAddress {
        val tokens = ip.split(".")
        require(tokens.size == 4 && tokens.all {
            it.length in 1..3 && it.all(Char::isDigit) && (it.toIntOrNull() ?: -1) in 0..255
        }) { "전구의 IPv4 주소를 입력하세요." }
        return InetAddress.getByName(ip)
    }

    suspend fun getState(ip: String): JSONObject = try {
        readPilot(ip, attempts = 2)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        throw IllegalStateException(wizReadFailure(failure), failure)
    }

    private suspend fun readPilot(ip: String, attempts: Int): JSONObject =
        request(ip, "getPilot", JSONObject(), attempts)

    suspend fun minimumBrightness(ip: String): Int = try {
        request(ip, "getModelConfig", JSONObject(), attempts = 1)
            .optInt("minDimLevel", 1).takeIf { it in 1..100 } ?: 1
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        1
    }

    suspend fun applyPilot(
        ip: String,
        params: JSONObject,
        before: JSONObject,
        expected: JSONObject = params,
        verifyAcknowledged: Boolean = true,
    ) {
        val identity = before.bulbIdentity()
        check(identity.isNotEmpty() && before.opt("state") is Boolean) { "조명을 바꾸기 전에 전구를 확인해 주세요." }
        try {
            writeWizPilot(identity, expected, verifyAcknowledged,
                send = { sendPilot(ip, params) },
                read = { readPilot(ip, attempts = 1) })
        } catch (failure: WizSocketException) {
            throw IllegalStateException(wizReadFailure(failure), failure)
        } catch (failure: WizPilotUnconfirmed) {
            if (!security.hasKey() && failure.cause is WizSocketException) {
                throw WizPilotUnconfirmed(failure.cause,
                    "조명 변경을 확인하지 못했어요. WiZ에서 연결을 제한한 경우에는 WiZ 연결 파일을 불러와 주세요.")
            }
            throw failure
        }
    }

    private fun lightParams(on: Boolean, dimming: Int?, temp: Int?): JSONObject {
        val params = JSONObject().put("state", on)
        if (on && dimming != null) params.put("dimming", dimming.coerceIn(1, 100))
        if (on && temp != null) params.put("temp", temp.coerceIn(2200, 6500))
        return params
    }

    private suspend fun sendPilot(ip: String, params: JSONObject) {
        // RGB and white parameters select the mode themselves. A positive scene ID
        // is sent only when an actual scene is requested.
        val body = JSONObject(params.toString())
        if (body.opt("sceneId") == 0 && (body.has("temp") || body.has("r"))) body.remove("sceneId")
        try {
            if (request(ip, "setPilot", body, attempts = 1).opt("success") != true) throw WizCommandRejected()
        } catch (failure: WizCommandRejected) {
            val message = when {
                failure.code == -32602 && !security.hasKey() ->
                    "전구가 제어 요청을 거절했어요. WiZ에서 연결을 제한한 경우에는 WiZ 연결 파일을 불러와 주세요."
                else -> "전구가 제어 요청을 거절했어요. 전구 모델이 선택한 조명 모드를 지원하는지 WiZ 앱에서 확인해 주세요."
            }
            throw IllegalStateException(message, failure)
        }
    }

    suspend fun setLight(ip: String, on: Boolean, dimming: Int? = null, temp: Int? = null) =
        sendPilot(ip, lightParams(on, dimming, temp))

    suspend fun switchOff(ip: String) {
        val before = getState(ip)
        if (before.opt("state") == false && before.bulbIdentity().isNotEmpty()) return
        applyPilot(ip, lightParams(false, null, null), before)
    }

    suspend fun adjustWhiteLight(ip: String, brightness: Int, kelvin: Int) =
        applyPilot(ip, lightParams(true, brightness, kelvin), getState(ip))

    suspend fun fadeWhiteLight(ip: String, brightness: Int, kelvin: Int, shape: FadeShape): Int {
        val state = getState(ip)
        val on = state.opt("state") as? Boolean ?: error("전구의 켜짐 상태를 읽지 못했어요.")
        val minimum = minimumBrightness(ip)
        val target = brightness.coerceAtLeast(minimum)
        val initial = if (on) state.optInt("dimming", -1) else minimum
        check(initial in 1..100) { "전구의 현재 밝기를 읽지 못했어요." }
        val white = if (on) state.optInt("temp", -1).takeIf { it in 2200..6500 && state.optInt("sceneId") == 0 } else 2200
        if (!on) applyPilot(ip, lightParams(true, initial, white), state, verifyAcknowledged = false)
        for (index in 1..7) {
            delay(500L)
            val progress = shape.value(index / 8.0)
            val level = (initial + (target - initial) * progress).roundToInt().coerceAtLeast(minimum)
            val temperature = white?.let { (it + (kelvin - it) * progress).roundToInt() }
            applyPilot(ip, lightParams(true, level, temperature), state, verifyAcknowledged = false)
        }
        delay(500L)
        applyPilot(ip, lightParams(true, target, kelvin), state)
        return target
    }

    suspend fun restoreLight(ip: String, state: JSONObject) {
        if (state.opt("state") == false) {
            setLight(ip, false)
            return
        }
        val params = JSONObject().put("state", true)
        val scene = state.optInt("sceneId")
        when {
            scene > 0 -> {
                params.put("sceneId", scene)
                state.optInt("speed", -1).takeIf { it in 10..200 }?.let { params.put("speed", it) }
            }
            state.optInt("temp") in 2200..6500 -> {
                params.put("sceneId", 0)
                params.put("temp", state.optInt("temp"))
            }
            else -> for (key in listOf("r", "g", "b", "c", "w")) {
                params.put("sceneId", 0)
                if (state.has(key)) params.put(key, state.getInt(key))
            }
        }
        state.optInt("dimming", -1).takeIf { it in 1..100 }?.let { params.put("dimming", it) }
        sendPilot(ip, params)
    }

    suspend fun setRgb(ip: String, r: Int, g: Int, b: Int, brightness: Int) {
        val p = JSONObject().put("state", true)
            .put("r", r.coerceIn(0, 255)).put("g", g.coerceIn(0, 255))
            .put("b", b.coerceIn(0, 255)).put("dimming", brightness.coerceIn(1, 100))
        sendPilot(ip, p)
    }

    private suspend fun request(ip: String, method: String, params: JSONObject, attempts: Int): JSONObject =
        withContext(Dispatchers.IO) {
            val host = address(ip)
            val request = JSONObject().put("method", method).put("params", params)
            val signed = method == "setPilot" && security.hasKey()
            if (signed) {
                require(host.isSiteLocalAddress) { "서명 제어에는 로컬 네트워크의 WiZ 주소를 입력해 주세요." }
                params.put("sigTs", System.currentTimeMillis() / 1000)
                val signature = try { security.sign(params.toString()) }
                catch (_: Exception) { error("WiZ 연결 파일을 사용할 수 없어요. WiZ에서 내보낸 파일을 다시 불러오세요.") }
                request.put("env", "pro").put("hmac", signature)
            }
            val packetData = request.toString().toByteArray(Charsets.UTF_8)
            var failure: Exception? = null
            repeat(attempts) {
                try {
                    return@withContext wizExchange(host, method, packetData, bindSocket)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: WizCommandRejected) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                }
            }
            throw checkNotNull(failure)
        }
}
