package com.fde.taskplugin.data

import android.content.ComponentName
import android.graphics.drawable.Drawable

class AppData {
    var fileName: String? = null
    var linuxInfo: AppListResult.DataBeanX.DataBean ?= null
    var name: String? = null
    var packageName: String? = null
    var componentName: ComponentName? = null
    var icon: Drawable? = null
    var iconPath: String? = null

    override fun toString(): String {
        return "AppData(name=$name, packageName=$packageName, componentName=$componentName, icon=$icon)"
    }


}

/** Structural comparison used to skip needless overview/dock rebinds. */
fun sameAppList(first: List<AppData>?, second: List<AppData>?): Boolean {
    if (first === second) return true
    if (first == null || second == null || first.size != second.size) return false
    for (index in first.indices) {
        val left = first[index]
        val right = second[index]
        if (left === right) continue
        if (left.packageName != right.packageName ||
            left.fileName != right.fileName ||
            left.name != right.name ||
            left.componentName != right.componentName ||
            left.iconPath != right.iconPath ||
            left.icon !== right.icon
        ) {
            return false
        }
        val leftInfo = left.linuxInfo
        val rightInfo = right.linuxInfo
        if ((leftInfo == null) != (rightInfo == null)) return false
        if (leftInfo != null && rightInfo != null) {
            if (leftInfo.iconPath != rightInfo.iconPath ||
                leftInfo.iconType != rightInfo.iconType ||
                leftInfo.name != rightInfo.name ||
                leftInfo.zhName != rightInfo.zhName
            ) {
                return false
            }
        }
    }
    return true
}
