package com.example.cardtally

import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.adapter.AssetAdapter
import com.example.cardtally.adapter.AssetAdapter.OnAssetActionListener
import com.example.cardtally.model.Asset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssetExclusionBadgeTest {

    @Test
    fun activeAssetRowsShowOnlyExcludedStatusAndRestoreNameWidthWhenRebound() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val context = ContextThemeWrapper(
                InstrumentationRegistry.getInstrumentation().targetContext,
                R.style.Theme_CardTally_Light
            )
            val excludedAssetName =
                "An exceptionally long account name which must keep scrolling on one line"
            val parent = FrameLayout(context)
            val adapter = AssetAdapter(
                listOf(
                    Asset(name = excludedAssetName, categoryLabel = "借出", includeInTotal = false),
                    Asset(name = "正常账户", categoryLabel = "现金", includeInTotal = true)
                ),
                NoOpAssetActionListener
            )
            val holder = adapter.onCreateViewHolder(parent, 0)

            adapter.onBindViewHolder(holder, 0)
            val name = holder.itemView.findViewById<TextView>(R.id.text_asset_name)
            val inclusion = holder.itemView.findViewById<TextView>(R.id.text_asset_inclusion)
            assertEquals(
                excludedAssetName,
                name.text.toString()
            )
            assertEquals(excludedAssetName, name.contentDescription.toString())
            assertEquals(TextUtils.TruncateAt.MARQUEE, name.ellipsize)
            assertEquals(1, name.maxLines)
            assertTrue(name.isSelected)
            assertFalse(name.isFocusable)
            assertEquals(View.VISIBLE, inclusion.visibility)
            assertEquals(context.getString(R.string.asset_excluded_badge), inclusion.text.toString())
            assertEquals("借出", holder.itemView.findViewById<TextView>(R.id.text_asset_type).text)

            val rowWidth = (320 * context.resources.displayMetrics.density).toInt()
            holder.itemView.measure(
                View.MeasureSpec.makeMeasureSpec(rowWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            holder.itemView.layout(0, 0, rowWidth, holder.itemView.measuredHeight)
            assertTrue(name.right < inclusion.left)
            assertTrue(name.paint.measureText(name.text.toString()) > name.width)

            adapter.onBindViewHolder(holder, 1)
            assertEquals("正常账户", name.text.toString())
            assertEquals("正常账户", name.contentDescription.toString())
            assertEquals(View.GONE, inclusion.visibility)
            assertEquals(TextUtils.TruncateAt.MARQUEE, name.ellipsize)
            assertTrue(name.isSelected)
            assertEquals("现金", holder.itemView.findViewById<TextView>(R.id.text_asset_type).text)
            holder.itemView.measure(
                View.MeasureSpec.makeMeasureSpec(rowWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            holder.itemView.layout(0, 0, rowWidth, holder.itemView.measuredHeight)
            assertTrue(name.width > 0)

            adapter.onBindViewHolder(holder, 0)
            assertEquals(View.VISIBLE, inclusion.visibility)
            assertEquals(context.getString(R.string.asset_excluded_badge), inclusion.text.toString())
            assertEquals(TextUtils.TruncateAt.MARQUEE, name.ellipsize)
            assertTrue(name.isSelected)

            val archivedAdapter = AssetAdapter(
                listOf(Asset(name = excludedAssetName, categoryLabel = "借出", includeInTotal = false)),
                NoOpAssetActionListener,
                archivedMode = true
            )
            val archivedHolder = archivedAdapter.onCreateViewHolder(parent, 0)
            archivedAdapter.onBindViewHolder(archivedHolder, 0)
            val archivedName = archivedHolder.itemView.findViewById<TextView>(R.id.text_asset_name)
            assertEquals(
                "$excludedAssetName ${context.getString(R.string.asset_excluded_badge)}",
                archivedName.text.toString()
            )
            assertFalse(archivedName.isSelected)
            assertEquals(View.GONE,
                archivedHolder.itemView.findViewById<View>(R.id.text_asset_inclusion).visibility)
        }
    }

    private object NoOpAssetActionListener : OnAssetActionListener {
        override fun onClick(asset: Asset) = Unit
        override fun onEdit(asset: Asset) = Unit
        override fun onDelete(asset: Asset) = Unit
        override fun onArchive(asset: Asset) = Unit
    }
}
