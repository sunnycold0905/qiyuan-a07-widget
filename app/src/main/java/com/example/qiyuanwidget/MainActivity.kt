package com.example.qiyuanwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var authCode: EditText
    private lateinit var rangeValue: TextView
    private lateinit var updatedAt: TextView
    private lateinit var authSection: View
    private lateinit var chibiAnim: ImageView
    private var animFrame = 0
    private val animFrames = intArrayOf(
        R.drawable.ic_chibi_car_0, R.drawable.ic_chibi_car_1,
        R.drawable.ic_chibi_car_2, R.drawable.ic_chibi_car_3)
    private val animTick = object : Runnable {
        override fun run() {
            animFrame = (animFrame + 1) % animFrames.size
            chibiAnim.setImageResource(animFrames[animFrame])
            main.postDelayed(this, 400)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        StageFit.apply(this, 1008, 2240) // v4设计图比例锁定

        authCode = findViewById(R.id.auth_code)
        rangeValue = findViewById(R.id.range_value)
        updatedAt = findViewById(R.id.updated_at)
        authSection = findViewById(R.id.auth_section)
        chibiAnim = findViewById(R.id.chibi_anim)
        animFrame = Prefs.getCarFrame(this)
        chibiAnim.setImageResource(animFrames[animFrame])
        showCachedStatus()
        findViewById<View>(R.id.account).setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }

        // 快捷操作图标网格
        findViewById<View>(R.id.refresh).setOnClickListener {
            runBg(null) { refreshStatus() }
        }
        findViewById<View>(R.id.nav_home).setOnClickListener {
            runBg(null) { refreshStatus() }
        }
        findViewById<View>(R.id.nav_mine).setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }
        // 车辆状态卡: 车况详情; 气候控制: 点温度开空调, +/- 调温下发
        findViewById<View>(R.id.status_card).setOnClickListener { showStatusDetail() }
        findViewById<View>(R.id.climate_card).setOnClickListener {
            control("OpenAir", "开空调${Prefs.getAcTemp(this)}℃",
                mapOf("airStatus" to "1", "temperature" to Prefs.getAcTemp(this).toString(),
                    "windLevel" to "3")) { Prefs.setAcOn(this, true) }
        }
        findViewById<View>(R.id.temp_down).setOnClickListener { adjustTemp(-1) }
        findViewById<View>(R.id.temp_up).setOnClickListener { adjustTemp(1) }
        findViewById<View>(R.id.unlock).setOnClickListener { control("UnLockDoor", "解锁") }
        findViewById<View>(R.id.lock).setOnClickListener { control("LockDoor", "闭锁") }
        findViewById<View>(R.id.search_car).setOnClickListener { control("SearchCar", "寻车") }
        // 空调/后备箱/车窗：合并成一个开关键，状态记本地 Prefs，指令成功后才翻转，
        // 图标颜色/底色/文字随状态变；与小部件共用同一份状态。
        // OpenAir 必须带 airStatus/temperature/windLevel；速冷 18℃/速热 32℃ + 最大风量（官方语义）
        findViewById<View>(R.id.ac_toggle).setOnClickListener {
            if (Prefs.getAcOn(this)) {
                control("CloseAir", "关空调", mapOf("airStatus" to "0")) {
                    Prefs.setAcOn(this, false)
                }
            } else {
                control("OpenAir", "开空调",
                    mapOf("airStatus" to "1", "temperature" to "24", "windLevel" to "3")) {
                    Prefs.setAcOn(this, true)
                }
            }
        }
        findViewById<View>(R.id.trunk_toggle).setOnClickListener {
            if (Prefs.getTrunkOpen(this)) {
                control("CloseTrunk", "关后备箱") { Prefs.setTrunkOpen(this, false) }
            } else {
                control("OpenTrunk", "开后备箱") { Prefs.setTrunkOpen(this, true) }
            }
        }
        findViewById<View>(R.id.window_toggle).setOnClickListener {
            if (Prefs.getWindowOpen(this)) {
                control("CloseWindow", "关车窗") { Prefs.setWindowOpen(this, false) }
            } else {
                control("OpenWindow", "车窗留缝") { Prefs.setWindowOpen(this, true) }
            }
        }
        findViewById<View>(R.id.fast_cool).setOnClickListener {
            control("OpenAir", "速冷",
                mapOf("airStatus" to "1", "temperature" to "18", "windLevel" to "5")) {
                Prefs.setAcOn(this, true)
            }
        }
        findViewById<View>(R.id.fast_heat).setOnClickListener {
            control("OpenAir", "速热",
                mapOf("airStatus" to "1", "temperature" to "32", "windLevel" to "5")) {
                Prefs.setAcOn(this, true)
            }
        }
        updateToggleUi()

        findViewById<Button>(R.id.send_auth_sms).setOnClickListener {
            runBg("控车校验短信已发送") { ApiClient.sendControlSms(this) }
        }
        findViewById<Button>(R.id.do_auth).setOnClickListener {
            val c = authCode.text.toString().trim()
            if (c.isEmpty()) return@setOnClickListener toast("填短信校验码")
            runBg("短信授权成功，现在可以控车了") {
                ApiClient.controlAuth(this, c)
                main.post { authSection.visibility = View.GONE }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        main.removeCallbacks(animTick)
        main.postDelayed(animTick, 400) // 晚晚小车4帧自动循环
        showCachedStatus()
        updateToggleUi() // 小部件那边切换过的话，这里同步显示
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(animTick)
        Prefs.setCarFrame(this, animFrame)
    }

    private fun showCachedStatus() {
        findViewById<TextView>(R.id.car_name).text = Prefs.displayCarName(this)
        rangeValue.text = Prefs.getRangeKm(this)
        val soc = Prefs.getSoc(this)
        findViewById<TextView>(R.id.soc_value).text = "$soc%"
        findViewById<ImageView>(R.id.battery).setImageResource(batteryRes(soc))
        findViewById<TextView>(R.id.lock_state).text = Prefs.getLockText(this)
        updatedAt.text = Prefs.getUpdatedAt(this)
    }

    private fun adjustTemp(delta: Int) {
        val t = (Prefs.getAcTemp(this) + delta).coerceIn(18, 32)
        Prefs.setAcTemp(this, t)
        control("OpenAir", "空调${t}℃",
            mapOf("airStatus" to "1", "temperature" to t.toString(), "windLevel" to "3")) {
            Prefs.setAcOn(this, true)
        }
    }

    /** 车辆状态卡: 拉 car/data 详情弹窗(胎压/车内温度/哨兵/座椅加热等回读)。 */
    private fun showStatusDetail() {
        toast("正在获取车况…")
        runBg(null) {
            val d = ApiClient.carData(this)
            fun v(k: String) = d.optString(k).ifEmpty { "--" }
            val text = listOf(
                "锁: " + when (v("leftFrontDoorLock")) { "0" -> "已闭锁"; "1" -> "已解锁"; else -> v("leftFrontDoorLock") },
                "后备箱: " + if (v("trunk") == "3") "已关闭" else v("trunk"),
                "车窗: " + if (v("window") == "0") "已关闭" else "留缝/开启",
                "电量: ${v("soc")}%  续航: ${v("remainedPowerMile")}km",
                "车内温度: ${v("vehicleTemperature")}℃  空调设定: ${v("airConditioningSetTemperature")}℃",
                "哨兵: " + when (v("sentryModeSwitchSts")) {
                    "3" -> "站岗中"; "1", "4" -> "已布防"; "0" -> "关闭"; else -> v("sentryModeSwitchSts") },
                "座椅加热 主驾/副驾: ${v("driverSeatHeatStatus")}/${v("passengerSeatHeatStatus")} (6=关,1-3档)"
            ).joinToString("\n")
            main.post {
                AlertDialog.Builder(this).setTitle("车辆状态").setMessage(text)
                    .setPositiveButton("知道了", null).show()
            }
            refreshStatus()
        }
    }

    private fun control(cmd: String, label: String,
                        extra: Map<String, String> = emptyMap(),
                        onSuccess: (() -> Unit)? = null) {
        runBg("$label 指令已下发") {
            ApiClient.control(this, cmd, extra)
            onSuccess?.invoke() // 指令成功才翻转开关状态，失败保持原样
            main.post { updateToggleUi() }
            Thread.sleep(4_000)
            refreshStatus()
        }
    }

    /** 开关键外观: 设计图按钮不变, 开启时右上角显示奶油黄「开」徽标。 */
    private fun updateToggleUi() {
        findViewById<View>(R.id.ac_badge).visibility =
            if (Prefs.getAcOn(this)) View.VISIBLE else View.GONE
        findViewById<View>(R.id.trunk_badge).visibility =
            if (Prefs.getTrunkOpen(this)) View.VISIBLE else View.GONE
        findViewById<View>(R.id.window_badge).visibility =
            if (Prefs.getWindowOpen(this)) View.VISIBLE else View.GONE
    }

    private fun batteryRes(soc: String): Int {
        val v = soc.toIntOrNull() ?: return R.drawable.ic_battery_0
        return when {
            v >= 90 -> R.drawable.ic_battery_100
            v >= 70 -> R.drawable.ic_battery_80
            v >= 50 -> R.drawable.ic_battery_60
            v >= 30 -> R.drawable.ic_battery_40
            v > 0 -> R.drawable.ic_battery_20
            else -> R.drawable.ic_battery_0
        }
    }

    private fun refreshStatus() {
        val st = ApiClient.fetchStatus(this)
        val time = SimpleDateFormat("MM.dd HH:mm", Locale.CHINA).format(Date())
        Prefs.setCarStatus(this, st.rangeKm, st.soc, st.lockText,
            st.summary, "更新于 $time")
        Prefs.nextCarFrame(this)
        main.post {
            showCachedStatus()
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
