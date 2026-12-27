package com.example.cardtally

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/** Keeps the inclusion label measured first while the asset name uses only its remaining width. */
class AssetDetailTitleRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ViewGroup(context, attrs, defStyleAttr) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (childCount < 2) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        val name = getChildAt(NAME_INDEX)
        val inclusion = getChildAt(INCLUSION_INDEX)
        val inclusionParams = inclusion.layoutParams as MarginLayoutParams

        val inclusionVisible = inclusion.visibility != View.GONE
        if (inclusionVisible) {
            measureChildWithMargins(inclusion, widthMeasureSpec, 0, heightMeasureSpec, 0)
        }
        val reservedWidth = if (inclusionVisible) {
            inclusion.measuredWidth + inclusionParams.leftMargin + inclusionParams.rightMargin
        } else {
            0
        }
        measureChildWithMargins(name, widthMeasureSpec, reservedWidth, heightMeasureSpec, 0)

        val nameParams = name.layoutParams as MarginLayoutParams
        val desiredWidth = paddingLeft + paddingRight +
            name.measuredWidth + nameParams.leftMargin + nameParams.rightMargin +
            reservedWidth
        val nameHeight = name.measuredHeight + nameParams.topMargin + nameParams.bottomMargin
        val inclusionHeight = if (inclusionVisible) {
            inclusion.measuredHeight + inclusionParams.topMargin + inclusionParams.bottomMargin
        } else 0
        val desiredHeight = paddingTop + paddingBottom + maxOf(nameHeight, inclusionHeight)
        val childState = combineMeasuredStates(
            name.measuredState,
            if (inclusionVisible) inclusion.measuredState else 0
        )
        setMeasuredDimension(
            resolveSizeAndState(desiredWidth, widthMeasureSpec, childState),
            resolveSizeAndState(
                desiredHeight,
                heightMeasureSpec,
                childState shl MEASURED_HEIGHT_STATE_SHIFT
            )
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (childCount < 2) return

        val name = getChildAt(NAME_INDEX)
        val inclusion = getChildAt(INCLUSION_INDEX)
        val nameParams = name.layoutParams as MarginLayoutParams
        val inclusionParams = inclusion.layoutParams as MarginLayoutParams
        val contentTop = paddingTop
        val contentBottom = bottom - top - paddingBottom

        val nameLeft = paddingLeft + nameParams.leftMargin
        val nameTop = contentTop + nameParams.topMargin +
            (contentBottom - contentTop - nameParams.topMargin - nameParams.bottomMargin -
                name.measuredHeight) / 2
        name.layout(nameLeft, nameTop, nameLeft + name.measuredWidth, nameTop + name.measuredHeight)

        val inclusionLeft = name.right + nameParams.rightMargin + inclusionParams.leftMargin
        if (inclusion.visibility == View.GONE) return
        val inclusionTop = contentTop + inclusionParams.topMargin +
            (contentBottom - contentTop - inclusionParams.topMargin - inclusionParams.bottomMargin -
                inclusion.measuredHeight) / 2
        inclusion.layout(
            inclusionLeft,
            inclusionTop,
            inclusionLeft + inclusion.measuredWidth,
            inclusionTop + inclusion.measuredHeight
        )
    }

    override fun generateDefaultLayoutParams(): ViewGroup.LayoutParams =
        MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun generateLayoutParams(attrs: AttributeSet?): ViewGroup.LayoutParams =
        MarginLayoutParams(context, attrs)

    override fun generateLayoutParams(params: ViewGroup.LayoutParams?): ViewGroup.LayoutParams =
        MarginLayoutParams(params)

    override fun checkLayoutParams(params: ViewGroup.LayoutParams?): Boolean =
        params is MarginLayoutParams

    private companion object {
        const val NAME_INDEX = 0
        const val INCLUSION_INDEX = 1
    }
}
