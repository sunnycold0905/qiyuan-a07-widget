package com.example.qiyuanwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        authCode = findViewById(R.id.auth_code)
        rangeValue = findViewById(R.id.range_value)
        updatedAt = findViewById(R.id.updated_at)
        authSection = findViewById(R.id.auth_section)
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
        // 地图定位: 当前位置卡 + 底导航地图, 调 location 接口后打开手机地图
        findViewById<View>(R.id.map_card).setOnClickListener { openCarLocation() }
        findViewById<View>(R.id.nav_map).setOnClickListener { openCarLocation() }
        // 爱车: 更多控制面板(座椅加热/哨兵/天窗/香氛/杀菌/方向盘加热/灯光秀/充电枪/启动熄火)
        findViewById<View>(R.id.nav_car).setOnClickListener { showMoreControls() }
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
        showCachedStatus()
        updateToggleUi() // 小部件那边切换过的话，这里同步显示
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

    /** 点地图: 取云端经纬度, 用 geo: 打开手机地图 App 定位车辆。 */
    private fun openCarLocation() {
        toast("正在获取车辆位置…")
        runBg(null) {
            val loc = ApiClient.carLocation(this)
            main.post {
                val label = Uri.encode(Prefs.displayCarName(this) +
                    if (loc.address.isNotEmpty()) " · ${loc.address}" else "")
                val uri = Uri.parse("geo:${loc.lat},${loc.lng}?q=${loc.lat},${loc.lng}($label)")
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (e: ActivityNotFoundException) {
                    toast("没找到地图 App，车辆坐标 ${loc.lat}, ${loc.lng} ${loc.address}")
                }
            }
        }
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

    /** 更多控制: 官方接口能做的都放这里。A07 实测支持座椅加热/哨兵;
     *  天窗/香氛/杀菌/方向盘加热/灯光秀/充电枪/启动在本车功能开关为 0,
     *  点了车端可能报错, 以实车为准。 */
    private fun showMoreControls() {
        val items = arrayOf(
            "座椅加热·主驾1档" to Triple("SeatHeating", "主驾座椅加热1档", mapOf("lfSeatStatus" to "1")),
            "座椅加热·主驾2档" to Triple("SeatHeating", "主驾座椅加热2档", mapOf("lfSeatStatus" to "2")),
            "座椅加热·主驾3档" to Triple("SeatHeating", "主驾座椅加热3档", mapOf("lfSeatStatus" to "3")),
            "座椅加热·主驾关" to Triple("SeatHeating", "关主驾座椅加热", mapOf("lfSeatStatus" to "0")),
            "座椅加热·副驾1档" to Triple("SeatHeating", "副驾座椅加热1档", mapOf("rfSeatStatus" to "1")),
            "座椅加热·副驾2档" to Triple("SeatHeating", "副驾座椅加热2档", mapOf("rfSeatStatus" to "2")),
            "座椅加热·副驾3档" to Triple("SeatHeating", "副驾座椅加热3档", mapOf("rfSeatStatus" to "3")),
            "座椅加热·副驾关" to Triple("SeatHeating", "关副驾座椅加热", mapOf("rfSeatStatus" to "0")),
            "哨兵模式·开" to Triple("setSentryMode", "开哨兵模式", mapOf("sendSentryModeSwitchSts" to "1")),
            "哨兵模式·关" to Triple("setSentryMode", "关哨兵模式", mapOf("sendSentryModeSwitchSts" to "0")),
            "哨兵灵敏度·低" to Triple("setSentryMode", "哨兵灵敏度低",
                mapOf("sendSentryModeSwitchSts" to "1", "sendSentryModeSensitivity" to "0")),
            "哨兵灵敏度·中" to Triple("setSentryMode", "哨兵灵敏度中",
                mapOf("sendSentryModeSwitchSts" to "1", "sendSentryModeSensitivity" to "1")),
            "哨兵灵敏度·高" to Triple("setSentryMode", "哨兵灵敏度高",
                mapOf("sendSentryModeSwitchSts" to "1", "sendSentryModeSensitivity" to "2")),
            "天窗起翘" to Triple("OpenDormer", "天窗起翘", emptyMap()),
            "关天窗" to Triple("CloseDormer", "关天窗", emptyMap()),
            "开香氛" to Triple("OpenFragrance", "开香氛", emptyMap()),
            "关香氛" to Triple("CloseFragrance", "关香氛", emptyMap()),
            "开智能杀菌" to Triple("openUltraVioletLight", "开智能杀菌", emptyMap()),
            "关智能杀菌" to Triple("closeUltraVioletLight", "关智能杀菌", emptyMap()),
            "方向盘加热·开" to Triple("SteeringWheelHeating", "开方向盘加热",
                mapOf("steeringWheelHeating" to "0")),
            "方向盘加热·关" to Triple("SteeringWheelHeating", "关方向盘加热",
                mapOf("steeringWheelHeating" to "1")),
            "音乐灯光秀" to Triple("musicLightShow", "音乐灯光秀", mapOf("openOrClose" to "1")),
            "慢充枪解锁" to Triple("unlockChargingGun", "慢充枪解锁", emptyMap()),
            "启动车辆" to Triple("OpenEngine", "启动车辆", emptyMap()),
            "熄火" to Triple("CloseEngine", "熄火", emptyMap())
        )
        AlertDialog.Builder(this).setTitle("更多控制")
            .setItems(items.map { it.first }.toTypedArray()) { _, which ->
                val (cmd, label, extra) = items[which].second
                control(cmd, label, extra)
            }
            .setNegativeButton("取消", null).show()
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
