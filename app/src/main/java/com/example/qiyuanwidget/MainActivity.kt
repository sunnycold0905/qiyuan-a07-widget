package com.example.qiyuanwidget

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var authSection: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val phone = findViewById<EditText>(R.id.phone)
        val smsCode = findViewById<EditText>(R.id.sms_code)
        val pin = findViewById<EditText>(R.id.pin)
        val authCode = findViewById<EditText>(R.id.auth_code)
        status = findViewById(R.id.status)
        authSection = findViewById(R.id.auth_section)

        phone.setText(Prefs.getPhone(this))
        if (Prefs.getPin(this).isNotEmpty()) pin.hint = "控车码已保存（重新输入可覆盖）"
        status.text = Prefs.getStatusText(this)

        findViewById<Button>(R.id.send_sms).setOnClickListener {
            val p = phone.text.toString().trim()
            if (p.length != 11) return@setOnClickListener toast("手机号填 11 位")
            runBg("验证码已发送") { ApiClient.sendSms(p) }
        }
        findViewById<Button>(R.id.login).setOnClickListener {
            val p = phone.text.toString().trim()
            val c = smsCode.text.toString().trim()
            if (p.length != 11 || c.isEmpty()) return@setOnClickListener toast("填手机号和验证码")
            runBg("登录成功") {
                ApiClient.login(this, p, c)
                refreshStatus()
            }
        }
        findViewById<Button>(R.id.save_pin).setOnClickListener {
            val v = pin.text.toString().trim()
            if (v.length != 6 || !v.all { it.isDigit() }) {
                return@setOnClickListener toast("控车码是 6 位数字")
            }
            Prefs.setPin(this, v)
            pin.text.clear()
            pin.hint = "控车码已保存（重新输入可覆盖）"
            toast("控车码已加密保存")
        }
        findViewById<Button>(R.id.refresh).setOnClickListener {
            runBg(null) { refreshStatus() }
        }
        findViewById<Button>(R.id.unlock).setOnClickListener { control("UnLockDoor", "解锁") }
        findViewById<Button>(R.id.lock).setOnClickListener { control("LockDoor", "闭锁") }
        findViewById<Button>(R.id.search_car).setOnClickListener { control("SearchCar", "寻车") }

        findViewById<Button>(R.id.send_auth_sms).setOnClickListener {
            runBg("控车校验短信已发送") { ApiClient.sendControlSms(this) }
        }
        findViewById<Button>(R.id.do_auth).setOnClickListener {
            val c = authCode.text.toString().trim()
            if (c.isEmpty()) return@setOnClickListener toast("填短信校验码")
            runBg("短信授权成功，现在可以解锁/闭锁了") {
                ApiClient.controlAuth(this, c)
                main.post { authSection.visibility = View.GONE }
            }
        }
        findViewById<Button>(R.id.logout).setOnClickListener {
            Prefs.clearLogin(this)
            toast("已退出登录（控车码保留）")
        }
    }

    private fun control(cmd: String, label: String) {
        runBg("$label 指令已下发") {
            ApiClient.control(this, cmd)
            Thread.sleep(4_000)
            refreshStatus()
        }
    }

    private fun refreshStatus() {
        val s = ApiClient.statusSummary(this)
        Prefs.setStatusText(this, s)
        main.post {
            status.text = s
            CarWidgetProvider.refreshAll(this)
        }
    }

    /** 后台执行，成功 Toast，1004 时展开短信授权区。 */
    private fun runBg(successMsg: String?, block: () -> Unit) {
        Thread {
            try {
                block()
                if (successMsg != null) main.post { toast(successMsg) }
            } catch (e: ApiClient.BlockedException) {
                main.post {
                    authSection.visibility = View.VISIBLE
                    toast(e.message ?: "需要短信授权")
                }
            } catch (e: Exception) {
                main.post { toast(e.message ?: "操作失败") }
            }
        }.start()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
