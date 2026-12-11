package com.fde.taskplugin.utils

import android.app.ActivityManager
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.os.UserHandle
import android.provider.Settings
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.fde.taskplugin.AppTask
import com.fde.taskplugin.GlobalSystemUIContext
import com.fde.taskplugin.Log
import com.fde.taskplugin.R
import com.fde.taskplugin.data.App
import com.fde.taskplugin.data.AppData
import java.io.*
import java.util.*

object AppUtils {
    private const val TAG = "AppUtils"
    const val PINNED_LIST = "pinned.lst"
    const val DOCK_PINNED_LIST = "dock_pinned.lst"
    const val DESKTOP_LIST = "desktop.lst"
    var currentApp = ""

    fun getInstalledApps(pm: PackageManager): ArrayList<App>? {
        val apps = ArrayList<App>()
        val intent = Intent(Intent.ACTION_MAIN)
        intent.addCategory(Intent.CATEGORY_LAUNCHER)
        val appsInfo = pm.queryIntentActivities(intent, 0)

        //TODO: Filter Google App
        for (appInfo in appsInfo) {
            val label = appInfo.activityInfo.loadLabel(pm).toString()
            val icon = appInfo.activityInfo.loadIcon(pm)
            val packageName = appInfo.activityInfo.packageName
            apps.add(App(label, packageName, icon))
        }
        Collections.sort(
            apps
        ) { p1: App, p2: App ->
            p1.getName()!!
                .compareTo(p2.getName()!!, ignoreCase = true)
        }
        return apps
    }

    fun getPinnedApps(context: Context?, pm: PackageManager?, type: String?): ArrayList<App> {
        val apps = ArrayList<App>()
        try {
            val br = BufferedReader(
                FileReader(
                    File(
                        context!!.filesDir, type
                    )
                )
            )
            var applist: String
            try {
                if (br.readLine().also { applist = it } != null) {
                    val applist2 =
                        applist.split(" ".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
                    for (app in applist2) {
                        try {
                            val appInfo = pm!!.getApplicationInfo(app, 0)
                            apps.add(
                                App(
                                    pm.getApplicationLabel(appInfo).toString(), app,
                                    pm.getApplicationIcon(app)
                                )
                            )
                        } catch (e: PackageManager.NameNotFoundException) {
                            //app is no longer available, lets unpin it
                            unpinApp(context, app, type)
                        }
                    }
                }
            } catch (e: IOException) {
            }
        } catch (e: FileNotFoundException) {
        }
        return apps
    }

    fun pinApp(context: Context?, app: String?, type: String?) {
        try {
            val file = File(context!!.filesDir, type)
            val fw = FileWriter(file, true)
            fw.write("$app ")
            fw.close()
        } catch (e: IOException) {
        }
    }

    fun unpinApp(context: Context?, app: String?, type: String?) {
        try {
            val file = File(context!!.filesDir, type)
            val br = BufferedReader(FileReader(file))
            var applist: String
            if (br.readLine().also { applist = it } != null) {
                applist = applist.replace("$app ", "")
                val fw = FileWriter(file, false)
                fw.write(applist)
                fw.close()
            }
        } catch (e: IOException) {
        }
    }

    fun moveApp(context: Context, app: String?, type: String?, direction: Int) {
        try {
            val file = File(context.filesDir, type)
            val br = BufferedReader(FileReader(file))
            var applist: String
            var what = ""
            var with = ""
            if (br.readLine().also { applist = it } != null) {
                val apps =
                    applist.split(" ".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
                val pos = findInArray(app, apps)
                if (direction == 0 && pos > 0) {
                    what = apps[pos - 1] + " " + app
                    with = app + " " + apps[pos - 1]
                } else if (direction == 1 && pos < apps.size - 1) {
                    what = app + " " + apps[pos + 1]
                    with = apps[pos + 1] + " " + app
                }
                applist = applist.replace(what, with)
                val fw = FileWriter(file, false)
                fw.write(applist)
                fw.close()
            }
        } catch (e: IOException) {
        }
    }

    fun findInArray(key: String?, array: Array<String>): Int {
        for (i in array.indices) {
            if (array[i].contains(key!!)) return i
        }
        return -1
    }

    fun isPinned(context: Context?, app: String?, type: String?): Boolean {
        try {
            val br = BufferedReader(
                FileReader(
                    File(
                        context!!.filesDir, type
                    )
                )
            )
            var applist: String
            if (br.readLine().also { applist = it } != null) {
                return applist.contains(app!!)
            }
        } catch (e: IOException) {
        }
        return false
    }

    fun isGame(pm: PackageManager?, packageName: String?): Boolean {
        return try {
            val info = pm!!.getApplicationInfo(packageName!!, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                info.category == ApplicationInfo.CATEGORY_GAME
            } else {
                info.flags and ApplicationInfo.FLAG_IS_GAME == ApplicationInfo.FLAG_IS_GAME
            }
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun getCurrentLauncher(pm: PackageManager?): String {
        val intent = Intent(Intent.ACTION_MAIN)
        intent.addCategory(Intent.CATEGORY_HOME)
        val resolveInfo = pm!!.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return resolveInfo!!.activityInfo.packageName
    }

    fun setWindowMode(am: ActivityManager, taskId: Int, mode: Int) {
        try {
            val setWindowMode = am.javaClass.getMethod(
                "setTaskWindowingMode",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType
            )
            setWindowMode.invoke(am, taskId, mode, false)
        } catch (e: Exception) {
        }
    }

    fun getRunningTasks(am: ActivityManager?, pm: PackageManager?, max: Int): ArrayList<AppTask?> {
        val tasksInfo = am!!.getRunningTasks(max)
        currentApp = tasksInfo[0].baseActivity!!.packageName
        val appTasks = ArrayList<AppTask?>()
        for (taskInfo in tasksInfo) {
            try {
                //Exclude systemui, launcher and other system apps from the tasklist
                if (taskInfo.baseActivity!!.packageName.contains("com.android.systemui")
                    || taskInfo.baseActivity!!.packageName.contains("com.google.android.packageinstaller")
                ) continue

                //Hack to save Dock settings activity ftom being excluded
                if ((taskInfo.topActivity!!.className == "cu.axel.smartdock.activities.MainActivity" || taskInfo.topActivity!!.className != "cu.axel.smartdock.activities.DebugActivity" && taskInfo.topActivity!!.packageName == getCurrentLauncher(
                        pm
                    )
                            )
                ) continue
                if (Build.VERSION.SDK_INT > 29) {
                    try {
                        val isRunning = taskInfo.javaClass.getField("isRunning")
                        val running = isRunning.getBoolean(taskInfo)
                        if (!running) continue
                    } catch (e: Exception) {
                    }
                }
                appTasks.add(
                    AppTask(
                        taskInfo.id,
                        pm!!.getActivityInfo(taskInfo.topActivity!!, 0).loadLabel(
                            pm
                        ).toString(),
                        taskInfo.topActivity!!.packageName,
                        pm.getActivityIcon(taskInfo.topActivity!!)
                    )
                )
            } catch (e: PackageManager.NameNotFoundException) {
            }
        }
        return appTasks
    }

    fun getRecentTasks(context: Context?, max: Int): ArrayList<AppTask> {
        val usm = context!!.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val start = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val usageStats = usm.queryUsageStats(
            UsageStatsManager.INTERVAL_BEST, start,
            System.currentTimeMillis()
        )
        val appTasks = ArrayList<AppTask>()
        Collections.sort(usageStats) { p1: UsageStats, p2: UsageStats ->
            java.lang.Long.compare(
                p2.lastTimeUsed,
                p1.lastTimeUsed
            )
        }
        for (stat in usageStats) {
            val app = stat.packageName
            try {
                if (isLaunchable(context, app) && app != getCurrentLauncher(
                        context.packageManager
                    )
                ) appTasks.add(
                    AppTask(
                        -1, getPackageLabel(context, app), app,
                        context.packageManager.getApplicationIcon(app)
                    )
                )
            } catch (e: PackageManager.NameNotFoundException) {
            }
            if (appTasks.size >= max) break
        }
        return appTasks
    }

    fun isSystemApp(context: Context?, app: String?): Boolean {
        return try {
            val appInfo = context!!.packageManager.getApplicationInfo(app!!, 0)
            appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun isLaunchable(context: Context?, app: String): Boolean {
        val resolveInfo = context!!.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app), 0
        )
        return resolveInfo.size > 0
    }

    fun removeTask(am: ActivityManager?, id: Int) {
        try {
            val removeTask = am!!.javaClass.getMethod("removeTask", Int::class.javaPrimitiveType)
            removeTask.invoke(am, id)
        } catch (e: Exception) {
            Log.e("Dock", e.toString() + e.cause.toString())
        }
    }

    fun getPackageLabel(context: Context?, packageName: String?): String {
        try {
            val pm = context!!.packageManager
            val appInfo = pm.getApplicationInfo(packageName!!, 0)
            return pm.getApplicationLabel(appInfo).toString()
        } catch (e: PackageManager.NameNotFoundException) {
        }
        return ""
    }

    fun getAppIcon(context: Context?, app: String?): Drawable? {
        try {
            return context!!.packageManager.getApplicationIcon(app!!)
        } catch (e: PackageManager.NameNotFoundException) {
        }
        return context!!.getDrawable(android.R.drawable.sym_def_app_icon)
    }

    public fun uninstallApp(mContext: Context, appData: AppData) {
        LogTools.i("uninstallApp2  "+appData.packageName)
        val packageUri = Uri.parse("package:${appData.packageName}")
        val uninstallIntent = Intent(Intent.ACTION_UNINSTALL_PACKAGE, packageUri)
        mContext?.startActivity(uninstallIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    public fun createShortcut(context: Context, app: AppData) {
        Log.d(TAG, "createShortcut() called with: app = [${app.name}]  packageName = [${app.packageName}]")
        val inte = Intent("com.android.launcher3.action.ADD_SHORT_CUT")
        inte.putExtra("packageName", app.packageName!!)
        inte.putExtra("appName", app.name!!)
        inte.setPackage("com.android.launcher3")
        context.sendBroadcast(inte)
//        val packageName = app.packageName ?: return
//        val hostContext = runCatching { GlobalSystemUIContext.getContext() }.getOrNull()
//        if (hostContext == null) {
//            Log.e(TAG, "createShortcut: host context not initialized")
//            return
//        }
//        if (hostContext.packageManager.getLaunchIntentForPackage(packageName) == null) {
//            Log.e(TAG, "createShortcut: no launch intent for $packageName")
//            return
//        }
//        Log.d(
//            TAG,
//            "createShortcut: host=${hostContext.packageName}" +
//                    ", app=${hostContext.applicationContext?.javaClass?.name}"
//        )
//
//        // 与 Launcher 在应用安装完成后自动添加桌面图标使用的是同一套流程：
//        // SessionCommitReceiver -> ItemInstallQueue.queueItem(
//        //     new SerializedItemItem(packageName, user))
//        // 由 Launcher 自己寻找空位并添加图标，不会弹出固定快捷方式的确认界面。
//        try {
//            val hostLoader = loadHostClassLoader(hostContext)
//            if (hostLoader == null) {
//                Log.e(TAG, "createShortcut: host class loader not found")
//                return
//            }
//            val queueClass =
//                hostLoader.loadClass("com.android.launcher3.model.ItemInstallQueue")
//            val itemClass =
//                hostLoader.loadClass("com.android.launcher3.model.SerializedItemItem")
//
//            val singleton = queueClass.getField("INSTANCE").get(null)
//            val queue = singleton.javaClass.getMethod("get", Context::class.java)
//                .invoke(singleton, hostContext)
//            val user = android.os.Process.myUserHandle()
//            val item = itemClass.getConstructor(String::class.java, UserHandle::class.java)
//                .newInstance(packageName, user)
//            queueClass.getMethod("queueItem", itemClass).invoke(queue, item)
//            Log.d(TAG, "createShortcut: queued $packageName for user $user")
//        } catch (t: Throwable) {
//            Log.e(TAG, "createShortcut: queue install failed: ${t.message}")
//        }
    }

    /**
     * 通过插件 ClassLoader 的父链拿到宿主 Launcher 的 ClassLoader。
     * 插件运行在 launcher 进程里，因此可以直接访问 launcher 的内部类。
     */
    private fun loadHostClassLoader(context: Context): ClassLoader? {
        try {
            val filter = AppUtils::class.java.classLoader?.parent
            val hostLoader = filter?.javaClass?.classLoader
            if (hostLoader != null) {
                return hostLoader
            }
        } catch (t: Throwable) {
            Log.w(TAG, "loadHostClassLoader via plugin parent failed: ${t.message}")
        }
        return try {
            context.createPackageContext("com.android.launcher3", 0).classLoader
        } catch (t: Throwable) {
            Log.w(TAG, "loadHostClassLoader via package context failed: ${t.message}")
            null
        }
    }

    public fun toConpatiblePage(mContext: Context, packageName: String, appName: String) {
        // 「应用兼容设置」页：用 Settings 声明的 action，不再直接指定
        // com.android.settings/.Settings$PrivacyDashboardActivity 组件。
        // 注意 action 的命名空间是 android.settings.*：Settings 的清单里注册的是
        // android.settings.COMPATIBLE_SETTINGS（Settings$PrivacyDashboardActivity, exported=true,
        // FRAGMENT_CLASS = com.android.settings.compatible.SetCompatibleFragment），
        // 写成 com.android.settings.COMPATIBLE_SETTINGS 是解析不到任何 Activity 的。
        // 页面里的 Fragment 只读 packageName / keyCode / activityName 三个 extra。
        val intent = Intent("android.settings.COMPATIBLE_SETTINGS")
        intent.putExtra("appName", appName)
        intent.putExtra("packageName",packageName)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        mContext.startActivity(intent)
    }


    public fun toWifiPage(mContext: Context) {
        val intent = Intent()
        val cn: ComponentName? = ComponentName.unflattenFromString("com.android.settings/.Settings\$NetworkDashboardActivity")
        intent.component = cn;
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        mContext.startActivity(intent)
    }

    fun toBlePage(mContext: Context) {
        val intent = Intent("android.settings.BLUETOOTH_PAIRING_SETTINGS")
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        mContext.startActivity(intent)
    }

}