package com.fde.taskplugin.provider

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.TextUtils
import android.util.Log
import com.fde.taskplugin.AppLoaderTask
import com.fde.taskplugin.constant.HandlerConstant
import com.fde.taskplugin.data.AppData
import com.fde.taskplugin.data.sameAppList
import com.fde.taskplugin.utils.Utils

class AllAppsProvider (context: Context, val updater: OverviewAppsUpdater?) : AppProvider{

    lateinit var systemUIContext: Context
    private val appLoaderTask: AppLoaderTask
    val apps: MutableList<AppData> = ArrayList()
    private val handler = H(updater, apps)
    private var filter:String ?= null

    companion object {
        const val TAG = "AllAppsProvider"
    }

    init {
        appLoaderTask = AppLoaderTask(context, handler)
        appLoaderTask.postSart()
    }

    override fun provideAppsWithFilterSync(type: Int, name: String?): MutableList<AppData> {
        Log.d(TAG, "provideAppsWithFilterSync() returned: $apps")
        if(apps.size != 0){
            updater?.onAppListUpdated(apps)
        }
        return apps
    }

    override fun provideAppsWithFilterAsync(type: Int, name: String?) {
        Log.d(TAG, "provideAppsWithFilterAsync() called with: type = $type, name = $name")
        // Filtering the already loaded snapshot is cheap; a full app/icon reload is
        // only scheduled by reload() on install/uninstall or the initial scan.
        val keyword = name ?: ""
        if (Looper.myLooper() == Looper.getMainLooper()) {
            handler.filter = keyword
            handler.applyFilter()
        } else {
            handler.post {
                handler.filter = keyword
                handler.applyFilter()
            }
        }
    }

    /** Reload without changing the search keyword currently applied on the handler. */
    fun reload() {
        Log.d(TAG, "reload()")
        appLoaderTask.postSart()
    }


    class H(private val updater: OverviewAppsUpdater?, private val providerResult: MutableList<AppData>) : Handler(){
        var filter:String = ""
        val apps: MutableList<AppData> = ArrayList()
        private val allApps: MutableList<AppData> = ArrayList()
        private var appliedToken = 0

        override fun handleMessage(msg: Message) {
            when (msg.what){
                HandlerConstant.H_LOAD_SUCCEED -> {
                    if (msg.arg1 < appliedToken) {
                        Log.d(TAG, "ignore stale app list token=${msg.arg1} applied=$appliedToken")
                        return
                    }
                    appliedToken = msg.arg1
                    val appData = msg.obj as List<AppData>
                    allApps.clear()
                    allApps.addAll(appData)
                    applyFilter()
                }
            }
        }

        /** Re-applies the current keyword to the last loaded snapshot without reloading. */
        fun applyFilter() {
            if (allApps.isEmpty()) {
                return
            }
            val filtered = filterApps(allApps, filter)
            if (sameAppList(apps, filtered)) {
                return
            }
            apps.clear()
            apps.addAll(filtered)
            providerResult.clear()
            providerResult.addAll(filtered)
            updater?.onAppListUpdated(apps)
        }

        private fun filterApps(source: List<AppData>, filter: String): List<AppData> {
            if (TextUtils.isEmpty(filter)) {
                return ArrayList(source)
            }
            val keyword: String = filter
            return source.filter { app ->
                app.name?.contains(keyword, ignoreCase = true) == true
                        || app.linuxInfo?.zhName?.contains(keyword, ignoreCase = true) == true
                        || app.name?.let { Utils.getPinyin(it).contains(keyword, ignoreCase = true) } == true
                        || app.linuxInfo?.zhName?.let { Utils.getPinyin(it).contains(keyword, ignoreCase = true) } == true
            }
        }

    }


    interface OverviewAppsUpdater{
        fun onAppListUpdated(list: List<AppData>)
    }
}

interface AppProvider {
    fun provideAppsWithFilterSync(type: Int, name: String?): MutableList<AppData>
    fun provideAppsWithFilterAsync(type: Int, name: String?)
}
