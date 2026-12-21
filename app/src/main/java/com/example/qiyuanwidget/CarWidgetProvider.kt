package com.example.qiyuanwidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 桌面小部件（4x1）：解锁 / 闭锁 / 刷新三个按钮 + 状态文字。
 * 点击后 goAsync() 后台执行云端指令，Toast 反馈并更新小部件状态。
 */
class CarWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { updateOne(ctx, mgr, it) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        val cmd = when (intent.action) {
            ACTION_UNLOCK -> "UnLockDoor" to "解锁"
            ACTION_LOCK -> "LockDoor" to "闭锁"
            ACTION_REFRESH -> null to "刷新"
            else -> return
        }
        val pending = goAsync()
        Thread {
            val result = try {
                if (cmd.first != null) {
                    ApiClient.control(ctx, cmd.first!!)
                    // 指令入队后等几秒回读车况，状态更准
                    Thread.sleep(4_000)
                }
                ApiClient.statusSummary(ctx)
            } catch (e: ApiClient.BlockedException) {
                "需要短信授权：打开 App 完成校验"
            } catch (e: Exception) {
                "${cmd.second}失败：${e.message}"
            }
            val time = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())
            Prefs.setStatusText(ctx, "$result（$time）")
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(ctx, result, Toast.LENGTH_LONG).show()
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, CarWidgetProvider::class.java))
                ids.forEach { updateOne(ctx, mgr, it) }
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_UNLOCK = "com.example.qiyuanwidget.ACTION_UNLOCK"
        const val ACTION_LOCK = "com.example.qiyuanwidget.ACTION_LOCK"
        const val ACTION_REFRESH = "com.example.qiyuanwidget.ACTION_REFRESH"

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, CarWidgetProvider::class.java))
            ids.forEach { updateOne(ctx, mgr, it) }
        }

        private fun updateOne(ctx: Context, mgr: AppWidgetManager, id: Int) {
            val views = RemoteViews(ctx.packageName, R.layout.widget_layout)
            views.setTextViewText(R.id.widget_status, Prefs.getStatusText(ctx))
            views.setOnClickPendingIntent(R.id.widget_unlock, pending(ctx, ACTION_UNLOCK, 1))
            views.setOnClickPendingIntent(R.id.widget_lock, pending(ctx, ACTION_LOCK, 2))
            views.setOnClickPendingIntent(R.id.widget_refresh, pending(ctx, ACTION_REFRESH, 3))
            // 点状态文字打开主界面（登录/填控车码/短信授权都在主界面）
            val open = Intent(ctx, MainActivity::class.java)
            views.setOnClickPendingIntent(
                R.id.widget_status,
                PendingIntent.getActivity(
                    ctx, 0, open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            mgr.updateAppWidget(id, views)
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
