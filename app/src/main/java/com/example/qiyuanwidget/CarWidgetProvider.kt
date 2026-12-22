package com.example.qiyuanwidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 桌面小部件（4x2，学官方中组件）：大字续航 + 电量/锁状态小字 + 晚晚 Q 版敞篷车
 * + 底图标排（解锁/闭锁/空调开关/后备箱开关/车窗开关/寻车）+ 右上刷新。
 * 空调/后备箱/车窗为开关键：状态记本地 Prefs（与 App 共用），指令成功后翻转，
 * 底色/图标颜色/文字随状态变。
 * 点击 goAsync() 后台执行云端指令，Toast 反馈并回读更新。
 * 动画：RemoteViews 的 AnimationDrawable 在多数桌面不自动播放，
 * 这里每次更新/点击切一帧 Q 版敞篷车图（起伏/眨眼/轮辐/速度线），
 * App 内同一组帧用 AnimationDrawable 真动画。
 */
class CarWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        Prefs.nextCarFrame(ctx)
        ids.forEach { updateOne(ctx, mgr, it) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_ANIM ||
            intent.action == AppWidgetManager.ACTION_APPWIDGET_UPDATE) {
            // 点小车/系统更新: 连播4帧x4轮(400ms一帧), partiallyUpdate只换动画图
            val pending = goAsync()
            Thread {
                try { burstAnim(ctx, 16) } finally { pending.finish() }
            }.start()
            return
        }
        // action -> 指令规格；cmd=null 表示只刷新。
        // 开关键按本地 Prefs 当前状态决定开还是关，toggle 记成功后要写入的新状态。
        val spec: Spec = when (intent.action) {
            ACTION_UNLOCK -> Spec("UnLockDoor", "解锁")
            ACTION_LOCK -> Spec("LockDoor", "闭锁")
            // OpenAir 必须带 airStatus/temperature/windLevel（实测），默认 24℃ 3 档
            ACTION_AC -> if (Prefs.getAcOn(ctx)) {
                Spec("CloseAir", "关空调", mapOf("airStatus" to "0"), "ac", false)
            } else {
                Spec("OpenAir", "开空调",
                    mapOf("airStatus" to "1", "temperature" to "24", "windLevel" to "3"),
                    "ac", true)
            }
            ACTION_TRUNK -> if (Prefs.getTrunkOpen(ctx)) {
                Spec("CloseTrunk", "关后备箱", toggle = "trunk", toggleValue = false)
            } else {
                Spec("OpenTrunk", "开后备箱", toggle = "trunk", toggleValue = true)
            }
            ACTION_WINDOW -> if (Prefs.getWindowOpen(ctx)) {
                Spec("CloseWindow", "关车窗", toggle = "window", toggleValue = false)
            } else {
                Spec("OpenWindow", "车窗留缝", toggle = "window", toggleValue = true)
            }
            ACTION_SEARCH -> Spec("SearchCar", "寻车")
            ACTION_REFRESH -> Spec(null, "刷新")
            else -> return
        }
        val pending = goAsync()
        Thread { burstAnim(ctx, 8) }.start() // 指令执行期间小车先动起来
        Thread {
            var toast: String
            try {
                if (spec.cmd != null) {
                    ApiClient.control(ctx, spec.cmd, spec.extra)
                    // 指令成功才翻转开关状态，失败保持原样
                    when (spec.toggle) {
                        "ac" -> Prefs.setAcOn(ctx, spec.toggleValue)
                        "trunk" -> Prefs.setTrunkOpen(ctx, spec.toggleValue)
                        "window" -> Prefs.setWindowOpen(ctx, spec.toggleValue)
                    }
                    Thread.sleep(4_000) // 指令入队后等几秒回读，状态更准
                }
                val st = ApiClient.fetchStatus(ctx)
                val time = SimpleDateFormat("MM.dd HH:mm", Locale.CHINA).format(Date())
                Prefs.setCarStatus(ctx, st.rangeKm, st.soc, st.lockText,
                    st.summary, "更新于 $time")
                toast = if (spec.cmd == null) st.summary else "${spec.label}已下发 · ${st.summary}"
            } catch (e: ApiClient.BlockedException) {
                toast = "需要短信授权：打开 App 完成校验"
            } catch (e: Exception) {
                toast = "${spec.label}失败：${e.message}"
            }
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(ctx, toast, Toast.LENGTH_LONG).show()
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, CarWidgetProvider::class.java))
                ids.forEach { updateOne(ctx, mgr, it) }
                pending.finish()
            }
        }.start()
    }

    private data class Spec(
        val cmd: String?,
        val label: String,
        val extra: Map<String, String> = emptyMap(),
        val toggle: String? = null,
        val toggleValue: Boolean = false
    )

    companion object {
        const val ACTION_UNLOCK = "com.example.qiyuanwidget.ACTION_UNLOCK"
        const val ACTION_LOCK = "com.example.qiyuanwidget.ACTION_LOCK"
        const val ACTION_AC = "com.example.qiyuanwidget.ACTION_AC"
        const val ACTION_TRUNK = "com.example.qiyuanwidget.ACTION_TRUNK"
        const val ACTION_WINDOW = "com.example.qiyuanwidget.ACTION_WINDOW"
        const val ACTION_SEARCH = "com.example.qiyuanwidget.ACTION_SEARCH"
        const val ACTION_REFRESH = "com.example.qiyuanwidget.ACTION_REFRESH"
        const val ACTION_ANIM = "com.example.qiyuanwidget.ACTION_ANIM"

        private val ANIM_FRAMES = intArrayOf(
            R.drawable.ic_chibi_widget_0, R.drawable.ic_chibi_widget_1,
            R.drawable.ic_chibi_widget_2, R.drawable.ic_chibi_widget_3)

        /** 连播动画: 每400ms切一帧并partiallyUpdate小部件(只换动画图, 不动文字/热区)。 */
        fun burstAnim(ctx: Context, count: Int) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, CarWidgetProvider::class.java))
            if (ids.isEmpty()) return
            var frame = Prefs.getCarFrame(ctx)
            repeat(count) {
                frame = (frame + 1) % ANIM_FRAMES.size
                Prefs.setCarFrame(ctx, frame)
                val views = RemoteViews(ctx.packageName, R.layout.widget_layout)
                views.setImageViewResource(R.id.widget_anim, ANIM_FRAMES[frame])
                ids.forEach { mgr.partiallyUpdateAppWidget(it, views) }
                Thread.sleep(400)
            }
        }


        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, CarWidgetProvider::class.java))
            ids.forEach { updateOne(ctx, mgr, it) }
        }

        private fun updateOne(ctx: Context, mgr: AppWidgetManager, id: Int) {
            val views = RemoteViews(ctx.packageName, R.layout.widget_layout)
            views.setTextViewText(R.id.widget_range, Prefs.getRangeKm(ctx))
            val soc = Prefs.getSoc(ctx)
            views.setTextViewText(R.id.widget_soc, soc)
            views.setImageViewResource(R.id.widget_battery, batteryRes(soc))
            views.setTextViewText(R.id.widget_lock_state, Prefs.getLockText(ctx))
            views.setTextViewText(R.id.widget_car_name, Prefs.displayCarName(ctx))
            views.setTextViewText(
                R.id.widget_updated,
                Prefs.getUpdatedAt(ctx).ifEmpty { "未更新" }
            )
            views.setViewVisibility(R.id.widget_ac_badge,
                if (Prefs.getAcOn(ctx)) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_trunk_badge,
                if (Prefs.getTrunkOpen(ctx)) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_window_badge,
                if (Prefs.getWindowOpen(ctx)) View.VISIBLE else View.GONE)
            views.setOnClickPendingIntent(R.id.widget_unlock, pending(ctx, ACTION_UNLOCK, 1))
            views.setOnClickPendingIntent(R.id.widget_lock, pending(ctx, ACTION_LOCK, 2))
            views.setOnClickPendingIntent(R.id.widget_ac, pending(ctx, ACTION_AC, 3))
            views.setOnClickPendingIntent(R.id.widget_trunk, pending(ctx, ACTION_TRUNK, 4))
            views.setOnClickPendingIntent(R.id.widget_window, pending(ctx, ACTION_WINDOW, 5))
            views.setOnClickPendingIntent(R.id.widget_search, pending(ctx, ACTION_SEARCH, 6))
            views.setOnClickPendingIntent(R.id.widget_refresh, pending(ctx, ACTION_REFRESH, 7))
            views.setImageViewResource(R.id.widget_anim, ANIM_FRAMES[Prefs.getCarFrame(ctx)])
            views.setOnClickPendingIntent(R.id.widget_anim, pending(ctx, ACTION_ANIM, 8))
            // 点晚晚小车打开主界面（登录/填控车码/短信授权都在主界面）
            val open = Intent(ctx, MainActivity::class.java)
            views.setOnClickPendingIntent(
                R.id.widget_bg,
                PendingIntent.getActivity(
                    ctx, 0, open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            mgr.updateAppWidget(id, views)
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

        private fun pending(ctx: Context, action: String, req: Int): PendingIntent {
            val intent = Intent(ctx, CarWidgetProvider::class.java).setAction(action)
            return PendingIntent.getBroadcast(
                ctx, req, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
