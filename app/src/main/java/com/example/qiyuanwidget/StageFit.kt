package com.example.qiyuanwidget

import android.app.Activity
import android.view.View
import android.widget.FrameLayout

/** 设计图是 9:16。长屏(19.5:9等)上把 stage 锁成 9:16 居中,
 *  上下露出 bg_main 渐变, 背景图与透明热区比例/位置都不变形。 */
object StageFit {
    fun apply(activity: Activity, ratioW: Int = 9, ratioH: Int = 16) {
        val root = activity.findViewById<View>(R.id.root) ?: return
        val stage = activity.findViewById<View>(R.id.stage) ?: return
        root.post {
            val w = root.width; val h = root.height
            if (w <= 0 || h <= 0) return@post
            val targetH = w * ratioH / ratioW
            val lp = stage.layoutParams as FrameLayout.LayoutParams
            if (targetH < h) { lp.width = w; lp.height = targetH }
            else { lp.height = h; lp.width = h * ratioW / ratioH }
            stage.layoutParams = lp
        }
    }
}
