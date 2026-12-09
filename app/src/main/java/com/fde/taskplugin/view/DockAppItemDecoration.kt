package com.fde.taskplugin.view

import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.Log
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.ItemDecoration
import com.fde.taskplugin.R


class DockAppItemDecoration(private val classify: AppClassify) : ItemDecoration() {

    companion object {
        /** 固定任务组前面的分隔线宽度（px）。dock 宽度计算必须把它算进去。 */
        const val DIVIDER_WIDTH = 10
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
            val drawable = parent.resources.getDrawable(R.drawable.dock_app_divider)
            drawable.bounds = bounds
            drawable.draw(c)
        }
    }

    private fun hasDivider(childPosition: Int, parent: RecyclerView): Boolean {
        if (childPosition < 0) {
            return false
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
        bounds.left = child.right
        bounds.right = child.right + dividerSize
        bounds.top = child.top + 8
        bounds.bottom = child.bottom - 14
        return bounds
    }

    private fun getDividerSize(position: Int, parent: RecyclerView?): Int {
        if(parent != null && hasDivider(position, parent)){
            return DIVIDER_WIDTH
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

        fun classifyPersit():Int
        fun classifyActive():Int
        /** Whether this dock actually contains the pinned recents/trash group. */
        fun hasFixedDockTasks(): Boolean = true

    }
}


