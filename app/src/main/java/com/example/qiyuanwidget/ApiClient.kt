package com.example.qiyuanwidget

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * 长安启源云端接口（与官方 App 同一条云端链路，非蓝牙直连）。
 * 参考开源 Home Assistant 集成 bilibiligta/changan-qiyuan 的 api.py / const.py 实测结论：
 *  1. token 走 query ?token=，不是 header；
 *  2. 请求体必须是 application/x-www-form-urlencoded，传 JSON 会报缺参；
 *  3. carId 登录响应里恒为 null，必须 GET /app2/api/v3/car/detail 单独取；
 *  4. 控车码必须用 /app2/api/security/key 的 RSA 公钥做 PKCS#1 v1.5 加密；
 *  5. execute 必带 pin=RSA(控车码) + 一次性 pinVerifyCode，且会话需先过短信授权，
 *     否则 code=1004（风控），走 control sms + control/auth 后可连发。
 * 所有方法都是阻塞调用，必须在子线程执行。
 */
object ApiClient {
    private const val BASE_URL = "https://m.iov.changan.com.cn"
    private const val VCS_APP_ID = "qiyuan"
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; PJD110 Build/UKQ1.231003.002; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.0.0 " +
            "Mobile Safari/537.36"
    private const val OAUTH_CLIENT_ID = "bce34639784c4b159e7ebeda9a5d13bb"

    class ApiException(val code: Int, message: String) : Exception("[$code] $message")
    /** code=1004 风控：需要先短信授权。 */
    class BlockedException(message: String) : Exception(message)

    // ---------------- 底层请求 ----------------
    private fun request(
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        form: Map<String, String>? = null
    ): JSONObject {
        val qs = query.entries.joinToString("&") {
            "${enc(it.key)}=${enc(it.value)}"
        }
        val url = URL(BASE_URL + path + if (qs.isEmpty()) "" else "?$qs")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15_000
        conn.readTimeout = 25_000
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("vcs-app-id", VCS_APP_ID)
        if (form != null) {
            val body = form.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use(BufferedReader::readText) ?: ""
        conn.disconnect()
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            throw ApiException(-1, "响应不是 JSON：${text.take(120)}")
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun codeOf(resp: JSONObject): Int {
        val raw = if (resp.has("code")) resp.opt("code") else resp.opt("status_code")
        return raw?.toString()?.toIntOrNull() ?: -999
    }

    private fun msgOf(resp: JSONObject) =
        resp.optString("msg").ifEmpty { resp.optString("message") }

    private fun tokenQuery(ctx: Context): Map<String, String> {
        val t = Prefs.getToken(ctx) ?: throw ApiException(2, "未登录，请先在 App 里登录")
        return mapOf("token" to t)
    }

    // ---------------- 登录 ----------------
    fun sendSms(phone: String) {
        val resp = request("POST", "/api/sms/sendAuthcode",
            form = mapOf("phone" to phone, "type" to "1"))
        val code = codeOf(resp)
        if (code != 0 && resp.optBoolean("success", true).not()) {
            throw ApiException(code, "发送验证码失败：${msgOf(resp)}")
        }
        if (code != 0 && code != -999) throw ApiException(code, "发送验证码失败：${msgOf(resp)}")
    }

    fun login(ctx: Context, phone: String, verifyCode: String) {
        val resp = request("POST", "/api/user/mobileLogin",
            form = mapOf("phone" to phone, "verifyCode" to verifyCode))
        val data = resp.optJSONObject("data") ?: JSONObject()
        val token = data.optString("token").ifEmpty { data.optString("accessToken") }
            .ifEmpty { resp.optString("token") }
        if (token.isEmpty()) {
            throw ApiException(codeOf(resp), "登录失败：${msgOf(resp)}")
        }
        Prefs.setToken(ctx, token)
        Prefs.setPhone(ctx, phone)
        val rtoken = data.optString("refreshToken").ifEmpty { data.optString("refresh_token") }
            .ifEmpty { data.optString("refreshTicket") }
        if (rtoken.isNotEmpty()) Prefs.setRefreshToken(ctx, rtoken)
        val exp = data.optLong("expires_in", resp.optLong("expires_in", 3600L))
        Prefs.setExpiresAt(ctx, System.currentTimeMillis() + (exp - 60) * 1000)
        Prefs.setCarId(ctx, "")
        carId(ctx, refresh = true) // 登录后立刻取 carId，取不到会抛错提示
    }

    /** access token 约 1 小时过期，过期前用 refresh token 续期；续不了就提示重新登录。 */
    fun ensureToken(ctx: Context) {
        if (Prefs.getToken(ctx) == null) throw ApiException(2, "未登录，请先在 App 里登录")
        if (System.currentTimeMillis() < Prefs.getExpiresAt(ctx)) return
        val rt = Prefs.getRefreshToken(ctx)
            ?: throw ApiException(2, "登录已过期，请重新登录")
        val resp = request("GET", "/cac/api/v1/oauth2/refresh_token", query = mapOf(
            "client_id" to OAUTH_CLIENT_ID,
            "refresh_token" to rt,
            "grant_type" to "refresh_token"
        ))
        val data = resp.optJSONObject("data") ?: JSONObject()
        val token = data.optString("access_token").ifEmpty { data.optString("accessToken") }
            .ifEmpty { resp.optString("access_token") }.ifEmpty { resp.optString("token") }
        if (token.isEmpty()) throw ApiException(2, "登录已过期，请重新登录")
        Prefs.setToken(ctx, token)
        val newRt = data.optString("refresh_token").ifEmpty { resp.optString("refresh_token") }
        if (newRt.isNotEmpty()) Prefs.setRefreshToken(ctx, newRt)
        val exp = data.optLong("expires_in", resp.optLong("expires_in", 3600L))
        Prefs.setExpiresAt(ctx, System.currentTimeMillis() + (exp - 60) * 1000)
    }

    // ---------------- 车辆 ----------------
    fun carId(ctx: Context, refresh: Boolean = false): String {
        val cached = Prefs.getCarId(ctx)
        if (cached.isNotEmpty() && !refresh) return cached
        val resp = request("GET", "/app2/api/v3/car/detail",
            query = tokenQuery(ctx) + ("type" to "0"))
        if (codeOf(resp) != 0 && codeOf(resp) != -999) {
            throw ApiException(codeOf(resp), "获取车辆失败：${msgOf(resp)}")
        }
        val id = extractCarId(resp.opt("data"))
            ?: throw ApiException(-2, "登录成功但没查到车辆（carId 为空）")
        Prefs.setCarId(ctx, id)
        extractCarName(resp.opt("data"))?.let { Prefs.setApiCarName(ctx, it) }
        return id
    }

    private fun extractCarId(data: Any?): String? {
        when (data) {
            is JSONArray -> for (i in 0 until data.length()) {
                extractCarId(data.opt(i))?.let { return it }
            }
            is JSONObject -> {
                data.optString("carId").takeIf { it.isNotEmpty() }?.let { return it }
                for (key in listOf("carList", "cars", "list", "records", "carInfoList", "carInfo")) {
                    extractCarId(data.opt(key))?.let { return it }
                }
            }
        }
        return null
    }

    /** car/detail 里与 carId 同对象的车名字段，取不到返回 null（显示层回退启源A07）。 */
    private fun extractCarName(data: Any?): String? {
        when (data) {
            is JSONArray -> for (i in 0 until data.length()) {
                extractCarName(data.opt(i))?.let { return it }
            }
            is JSONObject -> {
                if (data.optString("carId").isNotEmpty()) {
                    for (key in listOf("carName", "vehicleName", "nickName", "carNickName",
                        "modelName", "seriesName", "name")) {
                        data.optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
                            ?.let { return it }
                    }
                }
                for (key in listOf("carList", "cars", "list", "records", "carInfoList", "carInfo")) {
                    extractCarName(data.opt(key))?.let { return it }
                }
            }
        }
        return null
    }

    /** 车况：电量 soc/remainPower、续航 remainedPowerMile、锁 leftFrontDoorLock(0=已锁,1=未锁)。 */
    fun carData(ctx: Context): JSONObject {
        ensureToken(ctx)
        val resp = request("POST", "/app2/api/car/data",
            query = tokenQuery(ctx),
            form = mapOf("carId" to carId(ctx), "keys" to "*"))
        val code = codeOf(resp)
        if (code != 0 && code != -999) throw ApiException(code, "获取车况失败：${msgOf(resp)}")
        return resp.optJSONObject("data") ?: JSONObject()
    }

    /** 解析数值并校验范围；255 等无效哨兵值、空值、非数字一律返回 null。 */
    private fun validNumber(raw: String, min: Double, max: Double): String? {
        val v = raw.trim().toDoubleOrNull() ?: return null
        if (v < min || v > max) return null
        return if (v % 1.0 == 0.0) v.toInt().toString()
        else v.toString().trimEnd('0').trimEnd('.')
    }

    /** 结构化车况，供官方中组件式 UI 大字续航 / 电量小字 / 锁状态分别填充。 */
    data class CarStatus(
        val rangeKm: String?,   // remainedPowerMile，校验 0-2000，无效为 null
        val soc: String?,       // soc/remainPower，校验 0-100（如 255 哨兵值无效）
        val lockText: String,   // 已闭锁 / 已解锁 / 锁状态未知
        val summary: String
    )

    fun fetchStatus(ctx: Context): CarStatus {
        if (Prefs.getApiCarName(ctx).isEmpty()) {
            runCatching { carId(ctx, refresh = true) } // 补取车名，失败不影响车况
        }
        val d = carData(ctx)
        // soc 优先，须在 0-100；无效（如 255 哨兵值）再试 remainPower，都无效显示 --
        val soc = validNumber(d.optString("soc"), 0.0, 100.0)
            ?: validNumber(d.optString("remainPower"), 0.0, 100.0)
        val mile = validNumber(d.optString("remainedPowerMile"), 0.0, 2000.0)
        val lock = when (d.optString("leftFrontDoorLock")) {
            "0" -> "已闭锁"; "1" -> "已解锁"; else -> "锁状态未知"
        }
        val parts = mutableListOf(lock)
        parts += if (soc != null) "电量 $soc%" else "电量 --"
        parts += if (mile != null) "续航 ${mile}km" else "续航 --"
        return CarStatus(mile, soc, lock, parts.joinToString(" · "))
    }

    fun statusSummary(ctx: Context): String = fetchStatus(ctx).summary

    /** 车辆位置：GET /app2/api/car/location?token=&carId=，data.lat/lng + address/city。 */
    data class CarLocation(val lat: Double, val lng: Double, val address: String)

    fun carLocation(ctx: Context): CarLocation {
        ensureToken(ctx)
        val resp = request("GET", "/app2/api/car/location",
            query = tokenQuery(ctx) + ("carId" to carId(ctx)))
        val code = codeOf(resp)
        if (code != 0 && code != -999) throw ApiException(code, "获取车辆位置失败：${msgOf(resp)}")
        val d = resp.optJSONObject("data") ?: JSONObject()
        val lat = d.optString("lat").ifEmpty { d.optString("latitude") }.toDoubleOrNull()
        val lng = d.optString("lng").ifEmpty { d.optString("longitude") }.toDoubleOrNull()
        if (lat == null || lng == null || lat == 0.0 || lng == 0.0 ||
            lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            throw ApiException(-4, "云端没返回有效经纬度（车可能深度休眠，稍后再试）")
        }
        val city = d.optString("city"); val addr = d.optString("address")
        val full = if (city.isNotEmpty() && !addr.startsWith(city)) city + addr else addr
        return CarLocation(lat, lng, full)
    }

    // ---------------- 控车 ----------------
    private fun encryptPin(ctx: Context, pin: String): String {
        val resp = request("GET", "/app2/api/security/key", query = tokenQuery(ctx))
        val b64 = resp.optString("data")
        if (b64.isEmpty()) throw ApiException(codeOf(resp), "取 RSA 公钥失败：${msgOf(resp)}")
        val key = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(Base64.decode(b64, Base64.DEFAULT)))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding") // PKCS#1 v1.5
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return Base64.encodeToString(
            cipher.doFinal(pin.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun pinVerifyCode(ctx: Context): String {
        val resp = request("POST", "/app2/api/control/createPinVerifyCode",
            query = tokenQuery(ctx), form = mapOf("carId" to carId(ctx)))
        val vc = resp.optString("data")
        if (vc.isEmpty()) throw ApiException(codeOf(resp), "取 pinVerifyCode 失败：${msgOf(resp)}")
        return vc
    }

    /**
     * 下发指令：cmd 如 UnLockDoor / LockDoor / SearchCar / OpenTrunk / OpenWindow。
     * extra 为指令附带参数合并进 form（如 OpenAir 必须带
     * airStatus=1 + temperature + windLevel，CloseAir 带 airStatus=0，
     * 参考 bilibiligta/changan-qiyuan 实测）。
     * 999=上一条未执行完，等 10 秒重试；10=vc 被消费，换新 vc 重试；1004 抛 BlockedException。
     */
    fun control(ctx: Context, cmd: String, extra: Map<String, String> = emptyMap()): String {
        ensureToken(ctx)
        val pin = Prefs.getPin(ctx)
        if (pin.length != 6) throw ApiException(3, "还没保存 6 位控车码，请先在 App 里填写")
        val encPin = encryptPin(ctx, pin)
        var lastCode = -1
        var lastMsg = ""
        repeat(8) {
            val resp = request("POST", "/app2/api/control/execute",
                query = tokenQuery(ctx),
                form = mapOf(
                    "carId" to carId(ctx),
                    "cmd" to cmd,
                    "pin" to encPin,
                    "pinVerifyCode" to pinVerifyCode(ctx) // 一次一用，每轮新取
                ) + extra)
            lastCode = codeOf(resp)
            lastMsg = msgOf(resp)
            when (lastCode) {
                0 -> return "指令已下发"
                999 -> Thread.sleep(10_000) // 车端串行执行，约占用 60 秒
                10 -> Unit // vc 失效，下一轮换新 vc
                1004 -> throw BlockedException(
                    "存在账户安全校验（1004），请打开 App 走短信授权后再试")
                else -> throw ApiException(lastCode, lastMsg.ifEmpty { hint(lastCode) })
            }
        }
        throw ApiException(lastCode, lastMsg.ifEmpty { hint(lastCode) })
    }

    // ---------------- 1004 短信授权 ----------------
    fun sendControlSms(ctx: Context) {
        ensureToken(ctx)
        val phone = Prefs.getPhone(ctx)
        if (phone.isEmpty()) throw ApiException(-3, "没有保存手机号，请先登录")
        val resp = request("POST", "/app2/api/code/cac/sms",
            query = tokenQuery(ctx),
            form = mapOf("mobile" to phone, "usage" to "carControl"))
        val code = codeOf(resp)
        if (code != 0 && code != -999) {
            throw ApiException(code, "发送控车校验短信失败：${msgOf(resp)}" +
                if (code == 40003) "（1 分钟内别重复取码）" else "")
        }
    }

    fun controlAuth(ctx: Context, authCode: String) {
        ensureToken(ctx)
        val resp = request("POST", "/app2/api/control/auth",
            query = tokenQuery(ctx),
            form = mapOf("carId" to carId(ctx), "authCode" to authCode))
        val code = codeOf(resp)
        if (code != 0) {
            throw ApiException(code, "授权失败：${msgOf(resp)}" +
                if (code == 100511) "（短信码一次性，用过或超时）" else "")
        }
    }

    private fun hint(code: Int) = when (code) {
        1 -> "解密失败（pin 加密异常）"
        2 -> "token 已过期，需要重新登录"
        3 -> "输入控车码（缺 pin 或指令不被该车支持）"
        20, 21 -> "控车码错误"
        40005 -> "缺少必填参数"
        40003 -> "调用过快，等 1 分钟再试"
        else -> "未知错误"
    }
}
