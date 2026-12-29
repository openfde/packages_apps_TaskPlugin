package com.fde.taskplugin

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.os.UserManager
import android.util.Log
import com.fde.taskplugin.constant.HandlerConstant
import com.fde.taskplugin.data.AppData
import com.fde.taskplugin.data.AppListResult
import com.fde.taskplugin.provider.DockAppsProvider.Companion.PACKAGE_X11
import com.fde.taskplugin.utils.DeviceUtils.BASEURL
import com.fde.taskplugin.utils.DeviceUtils.URL_FDEMODE
import com.fde.taskplugin.utils.DeviceUtils.URL_GETALLAPP
import com.fde.taskplugin.utils.IconNormalizer
import com.fde.taskplugin.utils.ImageUtils
import com.fde.taskplugin.utils.Utils
import com.xwdz.http.QuietOkHttp
import com.xwdz.http.callback.JsonCallBack
import okhttp3.Call
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList


class AppLoaderTask(context: Context?, target: Handler?) : Runnable {
    companion object {
        private val WORK_THREAD = HandlerThread("app-loader-thread")
        private const val TAG = "AppLoaderTask"

        init {
            WORK_THREAD.start()
        }
    }

    private val handler = Handler(WORK_THREAD.looper)
    private val loaderContext: WeakReference<Context?>?
    private val loaderTarget: WeakReference<Handler?>?
    private val loaderAndroidApps: MutableList<AppData> = ArrayList()
    private val loaderLinuxApps: MutableList<AppData> = ArrayList()
    private var androidIconCache: HashMap<String, Drawable> = HashMap()
    private val lock = Any()
    @Volatile private var loadToken = 0
    private var stopped = false
    private val pageSize = 100
    val allApps: MutableList<AppData> = CopyOnWriteArrayList()

    override fun run() {
        if (stopped) {
            return
        }
        val token = ++loadToken
        // Scan Android apps before the Linux request starts. The HTTP callback used to
        // publish whatever loaderAndroidApps held at that moment, which was still the
        // previous generation, and that stale snapshot then overwrote the new list.
        getAndroidAppsSync()
        if (stopped || token != loadToken) {
            return
        }
        // getLinuxApps() completes asynchronously and calls sendAllApps(); publishing
        // an intermediate snapshot here caused a second callback + full adapter rebuild.
        getLinuxApps(false, 1, token)
    }

    private fun sendAllApps(token: Int) {
        val merged: MutableList<AppData>
        synchronized(lock) {
            if (token != loadToken) {
                Log.d(TAG, "sendAllApps() ignored stale token = $token, loadToken = $loadToken")
                return
            }
            merged = ArrayList(loaderAndroidApps.size + loaderLinuxApps.size)
            merged.addAll(loaderAndroidApps)
            merged.addAll(loaderLinuxApps)
        }
        merged.sortWith { appDataOne: AppData, appDataTwo: AppData ->
            (appDataOne.name ?: "").compareTo(appDataTwo.name ?: "")
        }
        // Copy before posting. allApps is reused by the next load, so a message that
        // still points at it observes that later clear()/addAll() instead of this result.
        val snapshot = ArrayList(merged)
        synchronized(lock) {
            if (token != loadToken) {
                Log.d(TAG, "sendAllApps() dropped after sort: token = $token, loadToken = $loadToken")
                return
            }
            allApps.clear()
            allApps.addAll(snapshot)
        }
        val msg = Message.obtain()
        msg.what = HandlerConstant.H_LOAD_SUCCEED
        msg.arg1 = token
        msg.obj = snapshot
        val target = target
        target?.sendMessage(msg)
    }

    private fun getAndroidAppsSync() {
        val context = context ?: return
        val userManager = context.getSystemService(Context.USER_SERVICE) as UserManager
        val userHandles = userManager.userProfiles
        val activityInfoList: MutableList<LauncherActivityInfo> = ArrayList()
        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        for (userHandle in userHandles) {
            activityInfoList.addAll(launcherApps.getActivityList(null, userHandle))
        }
        val androidApps: MutableList<AppData> = ArrayList()
        val newIconCache = HashMap<String, Drawable>(activityInfoList.size)
        for (info in activityInfoList) {
            val appData = convertAppData(info, newIconCache)
            androidApps.add(appData)
        }
        androidIconCache = newIconCache
        androidApps.sortWith { appDataOne: AppData, appDataTwo: AppData ->
            (appDataOne.name ?: "").compareTo(appDataTwo.name ?: "")
        }
        synchronized(lock) {
            loaderAndroidApps.clear()
            loaderAndroidApps.addAll(androidApps)
        }
    }

    private fun convertAppData(info: LauncherActivityInfo, newIconCache: MutableMap<String, Drawable>): AppData{
        val appData = AppData()
        appData.name = info.label as String
        appData.componentName = info.componentName
        appData.packageName = info.applicationInfo.packageName
        var updateTime = 0L
        try {
            val ctx = context
            if (ctx != null) {
                updateTime = ctx.packageManager.getPackageInfo(info.applicationInfo.packageName, 0).lastUpdateTime
            }
        } catch (t: Throwable) {
            // package may be transiently unavailable while updating; fall back to component-only key
        }
        val iconKey = "${info.componentName.flattenToString()}@$updateTime"
        val cachedIcon = androidIconCache[iconKey]
        val icon = cachedIcon ?: info.getIcon(480)
        if (icon != null) {
            newIconCache[iconKey] = icon
        }
        appData.icon = icon
        // Normalize newly loaded icons on this worker thread so the UI thread only
        // receives a cached bitmap when the overview/dock binds it.
        val ctx = context
        if (cachedIcon == null && icon != null && ctx != null) {
            try {
                val source = icon.constantState?.newDrawable(ctx.resources)?.mutate() ?: icon
                val overviewKey = "overview:android:${appData.packageName}:${appData.componentName}"
                IconNormalizer.normalize(ctx, source, overviewKey)
            } catch (t: Throwable) {
                Log.d(TAG, "prewarm android icon failed: ${t.message}")
            }
        }
        return appData
    }

    private fun convertAppData(info: AppListResult.DataBeanX.DataBean): AppData{
//        Log.d(TAG, "convertAppData info = ${info.iconPath}")
        val appData = AppData()
        appData.name = info.name as String
        val component = ComponentName("com.fde.x11", "com.fde.x11.XWindowService")
        appData.componentName = component
        appData.packageName = "$PACKAGE_X11#${info.getWmName()}"
        appData.linuxInfo = info
        appData.iconPath = info.iconPath
        appData.fileName = info.fileName
        prewarmSvgIcon(info)
        return appData
    }

    private fun prewarmSvgIcon(info: AppListResult.DataBeanX.DataBean) {
        if (info.iconType != ImageUtils.SURFFIX_SVG && info.iconType != ImageUtils.SURFFIX_SVGZ) {
            return
        }
        val ctx = context ?: return
        val rootPath = Utils.linuxRootPath ?: return
        val iconPath = "$rootPath${info.iconPath}"
        val cacheKey = "overview:linux-svg:$iconPath"
        try {
            if (IconNormalizer.getCachedDrawable(ctx, cacheKey) == null) {
                val svgDrawable = ImageUtils.getSVGDrawable(iconPath, ctx)
                IconNormalizer.normalize(ctx, svgDrawable, cacheKey)
            }
        } catch (t: Throwable) {
            Log.d(TAG, "prewarm svg icon failed: ${t.message}")
        }
    }

    fun getLinuxApps(forceRefresh: Boolean, page: Int, token: Int){
        QuietOkHttp.get(BASEURL + URL_GETALLAPP)
            .addParams("page", page.toString())
            .addParams("page_size", pageSize.toString())
            .addParams("refresh", forceRefresh.toString())
            .addParams("page_enable", "true")
            .setCallbackToMainUIThread(false)
            .execute(object : JsonCallBack<AppListResult>() {
                override fun onFailure(call: Call?, e: Exception?) {
                    Log.d(TAG, "onFailure() called with: call = $call, e = $e")
                    if (stopped || token != loadToken) {
                        return
                    }
                    // Still publish Android apps (and the previous Linux snapshot) on failure.
                    sendAllApps(token)
                }

                override fun onSuccess(call: Call?, response: AppListResult?) {
                    Log.d(TAG, "onSuccess() called with: call = $call, response = $response")
                    if (stopped || token != loadToken) {
                        Log.d(TAG, "onSuccess() ignored stale result: token = $token, loadToken = $loadToken")
                        return
                    }
                    val data = response?.getData()?.getData()
                    if (data == null) {
                        sendAllApps(token)
                        return
                    }
                    val linuxApps: MutableList<AppData> = ArrayList()
                    for (info in data) {
                        val appData = convertAppData(info)
                        linuxApps.add(appData)
                    }
                    synchronized(lock) {
                        if (token != loadToken) {
                            return
                        }
                        loaderLinuxApps.clear()
                        loaderLinuxApps.addAll(linuxApps)
                    }
                    sendAllApps(token)
                }
            })
    }

    @Synchronized
    fun postSart() {
        stopped = false
        handler.post(this)
    }

    @Synchronized
    fun stop() {
        stopped = true
        // Could we remove notify() from kotlin
        // notify()
    }


    private val target: Handler?
        get() = if (loaderTarget?.get() != null) loaderTarget.get() else null

    private val context: Context?
        get() = if (loaderContext?.get() != null) loaderContext.get() else null

    init {
        loaderContext = WeakReference(context)
        loaderTarget = WeakReference(target)
    }
}
