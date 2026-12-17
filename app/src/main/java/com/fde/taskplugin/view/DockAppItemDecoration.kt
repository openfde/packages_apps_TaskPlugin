package com.fde.taskplugin.view

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.ItemDecoration
import com.fde.taskplugin.R


class DockAppItemDecoration(private val classify: AppClassify) : ItemDecoration() {

    companion object {
        /** 按当前 display 密度换算后的分隔线宽度（px），与 dock_app_divider.xml 的 10dp 对齐。 */
        fun getDividerWidthPx(resources: Resources): Int {
            return resources.getDimensionPixelSize(R.dimen.dock_divider_width)
        }
    }

    private val TAG: String = "DockAppItemDecoration"

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val validChildCount = parent.childCount

        for (i in 0 until validChildCount) {
            val child = parent.getChildAt(i)
            val childPosition = parent.getChildAdapterPosition(child)

            if (!hasDivider(childPosition, parent)) {
                continue
            }

            val bounds = getDividerBound(childPosition, parent, child)
            if (bounds.isEmpty) {
                continue
            }
            val drawable = parent.resources.getDrawable(
                R.drawable.dock_app_divider,
                parent.context.theme
            )
            drawable.bounds = bounds
            drawable.draw(c)
        }
    }

    private fun hasDivider(childPosition: Int, parent: RecyclerView): Boolean {
        if (childPosition < 0) {
            return false
        }
        // 固定应用（persist）与非固定运行中应用（active）之间
        val persistCount = classify.classifyPersit()
        val activeCount = classify.classifyActive()
        if (persistCount > 0 && activeCount > 0 && childPosition == persistCount - 1) {
            return true
        }
        // 固定在最右的一组（最近任务、回收站）与前面的图标之间。副屏没有这组按钮时
        // 不能再按 itemCount - 3 画分隔，否则会在普通图标之间凭空多出一段间距。
        val itemCount = parent.adapter?.itemCount ?: 0
        return classify.hasFixedDockTasks() &&
            itemCount >= 3 &&
            childPosition == itemCount - 3
    }

    fun getDividerBound(position: Int, parent: RecyclerView?, child: View): Rect {
        val dividerSize: Int = getDividerSize(position, parent)
        val bounds = Rect(0, 0, 0, 0)
        if (dividerSize <= 0 || parent == null) {
            return bounds
        }
        val res = parent.resources
        val scale = classify.dockScaleFactor()
        val topMargin =
            (res.getDimensionPixelSize(R.dimen.dock_divider_margin_top) * scale + 0.5f).toInt()
        val bottomMargin =
            (res.getDimensionPixelSize(R.dimen.dock_divider_margin_bottom) * scale + 0.5f).toInt()
        bounds.left = child.right
        bounds.right = child.right + dividerSize
        val top = child.top + topMargin
        val bottom = child.bottom - bottomMargin
        if (bottom > top) {
            bounds.top = top
            bounds.bottom = bottom
        } else {
            val fallbackHeight = (child.height * 0.5f).toInt().coerceAtLeast(1)
            val centerY = (child.top + child.bottom) / 2
            bounds.top = centerY - fallbackHeight / 2
            bounds.bottom = bounds.top + fallbackHeight
        }
        return bounds
    }

    private fun getDividerSize(position: Int, parent: RecyclerView?): Int {
        if (parent != null && hasDivider(position, parent)) {
            return getDividerWidthPx(parent.resources)
        } else {
            return 0
        }
    }

    fun setItemOffsets(outRect: Rect, position: Int, parent: RecyclerView?) {
        outRect.right = getDividerSize(position, parent)
    }

    override fun getItemOffsets(
        outRect: Rect,
        view: View,
        parent: RecyclerView,
        state: RecyclerView.State
    ) {
        val position = parent.getChildAdapterPosition(view)
        if (!hasDivider(position, parent)) {
            return
        }
        setItemOffsets(outRect, position, parent)
    }

    interface AppClassify {

        fun classifyPersit(): Int
        fun classifyActive(): Int
        /** Whether this dock actually contains the pinned recents/trash group. */
        fun hasFixedDockTasks(): Boolean = true
        /** Effective dock scale factor used to scale vertical divider margins. */
        fun dockScaleFactor(): Float = 1.0f

    }
}


