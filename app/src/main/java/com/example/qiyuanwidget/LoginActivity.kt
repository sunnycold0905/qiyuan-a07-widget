package com.example.qiyuanwidget

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.Toast

/** 账号登录第二页面: Muse设计图整张背景, 输入框叠原图, 按钮透明热区。
 *  登录时顺带保存6位控车码; 点标题区可改车名。 */
class LoginActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)
        StageFit.apply(this, 976, 2192)

        val phone = findViewById<EditText>(R.id.phone)
        val smsCode = findViewById<EditText>(R.id.sms_code)
        val pin = findViewById<EditText>(R.id.pin)
        phone.setText(Prefs.getPhone(this))
        if (Prefs.getPin(this).isNotEmpty()) pin.hint = "控车码已保存，可覆盖"

        findViewById<View>(R.id.back).setOnClickListener { finish() }
        findViewById<View>(R.id.send_sms).setOnClickListener {
            val p = phone.text.toString().trim()
            if (p.length != 11) return@setOnClickListener toast("手机号填 11 位")
            runBg("验证码已发送") { ApiClient.sendSms(p) }
        }
        findViewById<View>(R.id.login).setOnClickListener {
            val p = phone.text.toString().trim()
            val c = smsCode.text.toString().trim()
            val v = pin.text.toString().trim()
            if (v.isNotEmpty()) {
                if (v.length != 6 || !v.all { it.isDigit() }) {
                    return@setOnClickListener toast("控车码是 6 位数字")
                }
                Prefs.setPin(this, v)
            }
            if (p.length != 11 || c.isEmpty()) return@setOnClickListener toast("填手机号和验证码")
            runBg("登录成功") {
                ApiClient.login(this, p, c)
                main.post { finish() }
            }
        }
        findViewById<View>(R.id.edit_car_name).setOnClickListener {
            val input = EditText(this).apply {
                setText(Prefs.getCustomCarName(this@LoginActivity))
                hint = "车名（当前：${Prefs.displayCarName(this@LoginActivity)}，留空恢复接口车名）"
                maxLengthHint()
            }
            AlertDialog.Builder(this)
                .setTitle("车名")
                .setView(input)
                .setPositiveButton("保存") { _, _ ->
                    Prefs.setCustomCarName(this, input.text.toString().trim())
                    CarWidgetProvider.refreshAll(this)
                    toast("车名已保存：${Prefs.displayCarName(this)}")
                }
                .setNegativeButton("取消", null)
                .show()
        }
        findViewById<View>(R.id.logout).setOnClickListener {
            Prefs.clearLogin(this)
            toast("已退出登录（控车码保留）")
        }
    }

    private fun EditText.maxLengthHint() {
        filters = arrayOf(android.text.InputFilter.LengthFilter(16))
    }

    private fun runBg(successMsg: String?, block: () -> Unit) {
        Thread {
            try {
                block()
                if (successMsg != null) main.post { toast(successMsg) }
            } catch (e: Exception) {
                main.post { toast(e.message ?: "操作失败") }
            }
        }.start()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
