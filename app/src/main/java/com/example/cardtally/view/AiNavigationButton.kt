package com.example.cardtally.view

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextPaint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.provider.Settings
import android.util.AttributeSet
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.cardtally.R
import com.example.cardtally.util.ThemeColorHelper

/** An independent AI destination, sharing the dock palette rather than page-card opacity. */
class AiNavigationButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    private val density = resources.displayMetrics.density
    private var dockedAppearance = false
    private var labelView: TextView? = null
    private var lastPressed = false

    init {
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        orientation = VERTICAL
        gravity = Gravity.CENTER
        minimumWidth = dp(BottomNavigationShellRenderer.DOCK_MIN_HEIGHT_DP)
        minimumHeight = dp(BottomNavigationShellRenderer.DOCK_MIN_HEIGHT_DP)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        isClickable = true
        isFocusable = true
        isSaveEnabled = false
        contentDescription = context.getString(R.string.nav_agent)
        elevation = BottomNavigationShellRenderer.DOCK_ELEVATION_DP * density
        background = buildSurfaces(false)

        val foregrounds = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(ContextCompat.getColor(context, R.color.onSurface_light),
                ContextCompat.getColor(context, R.color.onSurfaceVariant_light))
        )
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_nav_agent)
            imageTintList = foregrounds
            isDuplicateParentStateEnabled = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(dp(22), dp(22)))
        val label = TextView(context).apply {
            setText(R.string.nav_agent)
            textSize = 12f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            setTextColor(foregrounds)
            gravity = Gravity.CENTER
            includeFontPadding = false
            isDuplicateParentStateEnabled = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        labelView = label
        addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
    }

    private fun buildSurfaces(docked: Boolean): StateListDrawable {
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        val selectedColor = ContextCompat.getColor(context, R.color.navigation_dock_selected)
        val outline = ContextCompat.getColor(context, R.color.navigation_dock_outline)
        val baseColor = if (docked) Color.TRANSPARENT else
            ThemeColorHelper.resolveCardSurface(context) or 0xFF000000.toInt()
        val strokeWidth = if (docked) 0 else dp(1)
        fun circle(color: Int) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            if (strokeWidth > 0) setStroke(strokeWidth, outline)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected), circle(selectedColor))
            addState(intArrayOf(), circle(baseColor))
        }
    }

    fun setDockedAppearance(docked: Boolean) {
        if (dockedAppearance == docked && background != null) return
        dockedAppearance = docked
        elevation = if (docked) 0f else BottomNavigationShellRenderer.DOCK_ELEVATION_DP * density
        background = buildSurfaces(docked)
        refreshDrawableState()
    }

    /** Intrinsic square side, including room for the medium selected label even while inactive. */
    internal fun resolveIntrinsicSide(): Int {
        val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        measure(unspecified, unspecified)
        var side = maxOf(measuredWidth, measuredHeight)
        labelView?.let { label ->
            val paint = TextPaint(label.paint).apply {
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            val textWidth = paint.measureText(label.text.toString())
            val requiredWidth = (textWidth + 0.999f).toInt() + paddingLeft + paddingRight
            side = maxOf(side, requiredWidth)
        }
        return side
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        labelView?.typeface = Typeface.create(
            if (isSelected) "sans-serif-medium" else "sans-serif",
            Typeface.NORMAL
        )
        val pressedNow = isPressed
        if (pressedNow != lastPressed) {
            lastPressed = pressedNow
            animatePress(pressedNow)
        }
    }

    private fun animationScale(): Float = Settings.Global.getFloat(
        context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
    ).coerceAtLeast(0f)

    private fun animatePress(pressed: Boolean) {
        val target = if (pressed) 1.04f else 1f
        animate().cancel()
        if (animationScale() == 0f || !isAttachedToWindow) {
            scaleX = target
            scaleY = target
            return
        }
        animate()
            .scaleX(target)
            .scaleY(target)
            .setDuration(if (pressed) 90L else 160L)
            .start()
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        scaleX = 1f
        scaleY = 1f
        lastPressed = false
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // Grow with the label/font scale, keeping an actual circle instead of an oval.
        val side = maxOf(measuredWidth, measuredHeight)
        super.onMeasure(MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY))
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = RadioButton::class.java.name
        info.isCheckable = true
        info.isChecked = isSelected
    }
}
