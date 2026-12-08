package com.gunyah.andnuxvm.core

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.ScaleAnimation
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import com.gunyah.andnuxvm.R

/**
 * v3.0.83：iOS27 风格居中弹性缩放提示。
 * 与 Toast.makeText 同签名，调用点只需把类名换成 NiceToast 即可全局生效。
 * - 位置：屏幕正中；白卡黑字 + 彩色圆标（■停止 / ✓成功 / !失败 / i信息）
 * - 入场：scale 0.55 → 过冲 1.07 → 1 的弹性缩放 + 淡入；出场：缩小淡出
 * - 类型按文案自动判断配色，无需调用方传类型
 */
object NiceToast {

    fun makeText(context: Context, text: CharSequence?, duration: Int): Toast {
        val ctx = context.applicationContext
        val night = (ctx.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        fun theme(light: String, dark: String) = Color.parseColor(if (night) dark else light)

        val cardFill = theme("#FFFFFF", "#2C2C2E")
        val cardEdge = theme("#E8E8ED", "#3A3A3C")
        val shadow = if (night) Color.parseColor("#90000000") else Color.parseColor("#18303A50")
        val txtColor = theme("#1C1C1E", "#F2F2F7")

        val msg = (text ?: "").toString()
        val (icon, accent) = classify(msg, night)

        fun dip(v: Float): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

        // —— 白卡背景：淡描边 + 柔和落影（LayerDrawable：下层阴影 + 上层实白）——
        val fill = GradientDrawable().apply {
            setColor(cardFill)
            cornerRadius = dip(20f).toFloat()
            setStroke(dip(1f), cardEdge)
        }
        val shadowLayer = GradientDrawable().apply {
            setColor(shadow)
            cornerRadius = dip(20f).toFloat()
        }
        val bg = LayerDrawable(arrayOf(shadowLayer, fill)).apply {
            setLayerInset(0, dip(2f), dip(4f), dip(2f), 0)
            setLayerInset(1, 0, 0, 0, dip(2f))
        }

        val badge = TextView(ctx).apply {
            this.text = icon
            textSize = 17f
            typeface = bold(ctx)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent)
            }
            layoutParams = LinearLayout.LayoutParams(dip(38f), dip(38f))
        }
        val label = TextView(ctx).apply {
            this.text = msg
            textSize = 15f
            typeface = bold(ctx)
            setTextColor(txtColor)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dip(2f), 0, dip(2f), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val totalMs = if (duration == Toast.LENGTH_LONG) 3500L else 2200L
        val view = object : LinearLayout(ctx) {
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                // 弹性入场 + 淡入（durationMs 避开外层 duration 参数名遮蔽）
                val scaleIn = ScaleAnimation(0.55f, 1f, 0.55f, 1f,
                    Animation.RELATIVE_TO_SELF, 0.5f, Animation.RELATIVE_TO_SELF, 0.5f).apply {
                    this.duration = 460L
                    interpolator = OvershootInterpolator(1.5f)
                    fillAfter = true
                }
                val fadeIn = AlphaAnimation(0f, 1f).apply {
                    this.duration = 280L
                    fillAfter = true
                }
                val enter = AnimationSet(true).apply {
                    addAnimation(scaleIn)
                    addAnimation(fadeIn)
                }
                startAnimation(enter)
                // 出场：缩小淡出（略早于系统移除，衔接自然）
                postDelayed({
                    val scaleOut = ScaleAnimation(1f, 0.86f, 1f, 0.86f,
                        Animation.RELATIVE_TO_SELF, 0.5f, Animation.RELATIVE_TO_SELF, 0.5f).apply {
                        this.duration = 240L
                        interpolator = DecelerateInterpolator(1.2f)
                        fillAfter = true
                    }
                    val fadeOut = AlphaAnimation(1f, 0f).apply {
                        this.duration = 240L
                        fillAfter = true
                    }
                    val exit = AnimationSet(true).apply {
                        addAnimation(scaleOut)
                        addAnimation(fadeOut)
                    }
                    startAnimation(exit)
                }, (totalMs - 300).coerceAtLeast(400))
            }
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            setPadding(dip(20f), dip(16f), dip(22f), dip(16f))
            minimumWidth = dip(188f)
            addView(badge)
            addView(label, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dip(13f) })
        }

        return Toast(ctx).apply {
            this.view = view
            this.duration = duration
            setGravity(Gravity.CENTER, 0, 0)
        }
    }

    private fun bold(ctx: Context): Typeface =
        runCatching { ResourcesCompat.getFont(ctx, R.font.inter_bold) }.getOrNull()
            ?: Typeface.DEFAULT_BOLD

    /** 按文案判断提示类型：返回 (图标, 强调色)。 */
    private fun classify(msg: String, night: Boolean): Pair<String, Int> {
        val red = Color.parseColor(if (night) "#FF6B8A" else "#E11D48")
        val green = Color.parseColor(if (night) "#34E5A0" else "#059669")
        val dark = Color.parseColor(if (night) "#6F7E93" else "#3A3A3C")
        val rose = Color.parseColor(if (night) "#FF6B9D" else "#EA2A6B")
        val failKeys = listOf("失败", "错误", "不支持", "不存在", "丢失", "未成功", "无效",
            "超时", "无法", "不齐", "不对", "没有可用", "已移动", "没找到")
        val okKeys = listOf("完成", "成功", "已就绪", "已创建", "已选择", "已设为", "已安装",
            "已移除", "已切换", "已解包", "已生成", "已保存", "已补齐", "已跳过")
        val stopKeys = listOf("停止", "已取消", "取消")
        return when {
            failKeys.any { msg.contains(it) } -> "!" to red
            okKeys.any { msg.contains(it) } -> "✓" to green
            stopKeys.any { msg.contains(it) } -> "■" to dark
            else -> "i" to rose
        }
    }
}
