package com.example.qiyuanwidget

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** v5: 首页/我的/登录为 WebView 液态玻璃页面(assets/index.html, liquid-glass-ui 组件
 *  + Muse 单个归一按钮素材), JS 桥接现有 ApiClient 控车; 小部件仍原生 RemoteViews。 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        setContentView(web)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.loadWithOverviewMode = true
        web.settings.useWideViewPort = true
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) = pushState()
        }
        web.addJavascriptInterface(Bridge(), "Android")
        web.loadUrl("file:///android_asset/index.html")
    }

    override fun onResume() { super.onResume(); if (::web.isInitialized) pushState() }

    private fun js(code: String) { main.post { web.evaluateJavascript(code, null) } }
    private fun toastJs(title: String, desc: String = "") =
        js("window.onNativeToast&&onNativeToast(${JSONObject.quote(title)},${JSONObject.quote(desc)})")

    private fun stateJson(): String {
        val phone = Prefs.getPhone(this)
        val masked = if (phone.length == 11)
            phone.substring(0, 3) + "****" + phone.substring(7) else ""
        return JSONObject()
            .put("loggedIn", Prefs.getToken(this) != null)
            .put("carName", Prefs.displayCarName(this))
            .put("customCarName", Prefs.getCustomCarName(this))
            .put("lockText", Prefs.getLockText(this))
            .put("rangeKm", Prefs.getRangeKm(this))
            .put("soc", Prefs.getSoc(this))
            .put("updatedAt", Prefs.getUpdatedAt(this))
            .put("phone", phone)
            .put("phoneMasked", masked)
            .put("pinSaved", Prefs.getPin(this).length == 6)
            .put("acTemp", Prefs.getAcTemp(this))
            .put("acOn", Prefs.getAcOn(this))
            .toString()
    }

    private fun pushState() =
        js("window.onNativeState&&onNativeState(${JSONObject.quote(stateJson())})")

    private fun refreshStatus() {
        val st = ApiClient.fetchStatus(this)
        val time = SimpleDateFormat("MM.dd HH:mm", Locale.CHINA).format(Date())
        Prefs.setCarStatus(this, st.rangeKm, st.soc, st.lockText, st.summary, "更新于 $time")
        main.post { pushState(); CarWidgetProvider.refreshAll(this) }
    }

    private fun runBg(success: String?, block: () -> Unit) {
        Thread {
            try {
                block()
                if (success != null) toastJs(success)
                pushState()
            } catch (e: ApiClient.BlockedException) {
                js("window.onNeedAuth&&onNeedAuth()")
            } catch (e: Exception) {
                toastJs("操作失败", e.message ?: "")
                main.post {
                    Toast.makeText(this, e.message ?: "操作失败", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun control(cmd: String, label: String,
                        extra: Map<String, String> = emptyMap(),
                        onSuccess: (() -> Unit)? = null) {
        runBg("$label 指令已下发") {
            ApiClient.control(this, cmd, extra)
            onSuccess?.invoke()
            Thread.sleep(4_000)
            refreshStatus()
        }
    }

    inner class Bridge {
        @JavascriptInterface fun getState(): String = stateJson()

        @JavascriptInterface fun refresh() =
            runBg("已刷新") { refreshStatus() }

        @JavascriptInterface fun action(name: String) {
            when (name) {
                "unlock" -> control("UnLockDoor", "解锁")
                "lock" -> control("LockDoor", "闭锁")
                "find" -> control("SearchCar", "寻车")
                "ac" -> if (Prefs.getAcOn(this@MainActivity)) {
                    control("CloseAir", "关空调", mapOf("airStatus" to "0")) {
                        Prefs.setAcOn(this@MainActivity, false)
                    }
                } else {
                    val t = Prefs.getAcTemp(this@MainActivity)
                    control("OpenAir", "开空调",
                        mapOf("airStatus" to "1", "temperature" to t.toString(),
                            "windLevel" to "3")) { Prefs.setAcOn(this@MainActivity, true) }
                }
                "trunk" -> if (Prefs.getTrunkOpen(this@MainActivity)) {
                    control("CloseTrunk", "关后备箱") {
                        Prefs.setTrunkOpen(this@MainActivity, false)
                    }
                } else {
                    control("OpenTrunk", "开后备箱") {
                        Prefs.setTrunkOpen(this@MainActivity, true)
                    }
                }
                "window" -> if (Prefs.getWindowOpen(this@MainActivity)) {
                    control("CloseWindow", "关车窗") {
                        Prefs.setWindowOpen(this@MainActivity, false)
                    }
                } else {
                    control("OpenWindow", "车窗留缝") {
                        Prefs.setWindowOpen(this@MainActivity, true)
                    }
                }
                "cool" -> control("OpenAir", "极速制冷",
                    mapOf("airStatus" to "1", "temperature" to "18", "windLevel" to "5")) {
                    Prefs.setAcOn(this@MainActivity, true)
                }
                "heat" -> control("OpenAir", "极速加热",
                    mapOf("airStatus" to "1", "temperature" to "32", "windLevel" to "5")) {
                    Prefs.setAcOn(this@MainActivity, true)
                }
            }
        }

        @JavascriptInterface fun setTemp(v: String) {
            val t = v.toIntOrNull()?.coerceIn(18, 32) ?: return
            Prefs.setAcTemp(this@MainActivity, t)
            control("OpenAir", "空调${t}℃",
                mapOf("airStatus" to "1", "temperature" to t.toString(),
                    "windLevel" to "3")) { Prefs.setAcOn(this@MainActivity, true) }
        }

        @JavascriptInterface fun sendSms(phone: String) {
            if (phone.length != 11) return toastJs("手机号填 11 位")
            runBg("验证码已发送") { ApiClient.sendSms(phone) }
        }

        @JavascriptInterface fun login(phone: String, code: String, pin: String) {
            if (pin.isNotEmpty()) {
                if (pin.length != 6 || !pin.all { it.isDigit() }) {
                    return toastJs("控车码是 6 位数字")
                }
                Prefs.setPin(this@MainActivity, pin)
            }
            if (phone.length != 11 || code.isEmpty()) return toastJs("填手机号和验证码")
            runBg("登录成功") {
                ApiClient.login(this@MainActivity, phone, code)
                refreshStatus()
                js("window.onLoginDone&&onLoginDone()")
            }
        }

        @JavascriptInterface fun sendAuthSms() =
            runBg("控车校验短信已发送") { ApiClient.sendControlSms(this@MainActivity) }

        @JavascriptInterface fun auth(code: String) {
            if (code.isEmpty()) return toastJs("填短信校验码")
            runBg("短信授权成功，现在可以控车了") {
                ApiClient.controlAuth(this@MainActivity, code)
            }
        }

        @JavascriptInterface fun saveCarName(name: String) {
            Prefs.setCustomCarName(this@MainActivity, name.take(16))
            main.post { pushState(); CarWidgetProvider.refreshAll(this@MainActivity) }
            toastJs("车名已保存", Prefs.displayCarName(this@MainActivity))
        }

        @JavascriptInterface fun logout() {
            Prefs.clearLogin(this@MainActivity)
            main.post { pushState(); CarWidgetProvider.refreshAll(this@MainActivity) }
            toastJs("已退出登录", "控车码保留")
        }
    }
}
