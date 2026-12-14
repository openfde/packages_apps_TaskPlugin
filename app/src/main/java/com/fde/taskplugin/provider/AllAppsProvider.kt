package com.fde.taskplugin.provider

import android.content.Context
import android.os.Handler
import android.os.Message
import android.text.TextUtils
import android.util.Log
import com.fde.taskplugin.AppLoaderTask
import com.fde.taskplugin.constant.HandlerConstant
import com.fde.taskplugin.data.AppData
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
        // null/empty is the reset request from AppOverviewWindow.destroy(); it must
        // overwrite the previous keyword or the reload stays filtered (issue #491).
        handler.filter = name ?: ""
        appLoaderTask.postSart()
    }

    /** Reload without changing the search keyword currently applied on the handler. */
    fun reload() {
        Log.d(TAG, "reload()")
        appLoaderTask.postSart()
    }


    class H(private val updater: OverviewAppsUpdater?, private val providerResult: MutableList<AppData>) : Handler(){
        var filter:String = ""
        val apps: MutableList<AppData> = ArrayList()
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
                    providerResult.clear()
                    providerResult.addAll(appData)
                    apps.clear()
                    if (!TextUtils.isEmpty(filter)) {
                        val filteredAppData: List<AppData> = appData.filter { app ->
                            val keyword: String = filter
                            app.name?.contains(keyword, ignoreCase = true) == true
                                    || app.linuxInfo?.zhName?.contains(keyword, ignoreCase = true) == true
                                    || app.name?.let { Utils.getPinyin(it).contains(keyword, ignoreCase = true) } == true
                                    || app.linuxInfo?.zhName?.let { Utils.getPinyin(it).contains(keyword, ignoreCase = true) } == true
                        }
                        apps.addAll(filteredAppData)
                    } else {
                        apps.addAll(appData)
                    }
                    updater?.onAppListUpdated(apps)
                }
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
