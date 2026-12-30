package com.fde.taskplugin.view

import android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS
import android.app.ActivityManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Insets
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.text.TextUtils
import android.util.AttributeSet
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.TYPE_SEARCH_BAR
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fde.taskplugin.R
import com.fde.taskplugin.TaskInfo
import com.fde.taskplugin.TaskInfo.Companion.DOCK_TYPE_RECENTS
import com.fde.taskplugin.TaskInfo.Companion.DOCK_TYPE_TRASH
import com.fde.taskplugin.adapter.DockAppAdapter
import com.fde.taskplugin.data.AppData
import com.fde.taskplugin.data.DockContext
import com.fde.taskplugin.data.sameAppList
import com.fde.taskplugin.provider.AllAppsProvider
import com.fde.taskplugin.provider.DockAppsProvider
import com.fde.taskplugin.provider.DockAppsProvider.Companion.ACTION_DOCK_OVERVIEW
import com.fde.taskplugin.provider.DockAppsProvider.Companion.ACTION_OPEN_TRASH
import com.fde.taskplugin.provider.DockAppsProvider.Companion.ACTION_SHOW_RECENTS
import com.fde.taskplugin.provider.DockAppsProvider.Companion.MAX_RUNNING_TASKS
import com.fde.taskplugin.receiver.UninstallReceiver
import com.fde.taskplugin.utils.AppUtils
import com.fde.taskplugin.utils.DocumentsUiHelper
import com.fde.taskplugin.utils.HostActivityManager
import com.fde.taskplugin.utils.HostDesktopMode
import com.fde.taskplugin.utils.LaunchUtils
import com.fde.taskplugin.utils.ScreenSizeUtils
import com.fde.taskplugin.utils.SettingsLauncher
import com.fde.taskplugin.utils.Utils
import com.fde.taskplugin.view.AppOverviewWindow.Companion.TYPE_ALL
import com.fde.taskplugin.view.AppOverviewWindow.Companion.WINDOW_PADDING
import com.fde.taskplugin.view.LoadedDockContextRecycleView.Companion.TYPE_APP
import kotlin.math.abs
import android.provider.Settings


class DockAppsLayout
@JvmOverloads
constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : RecyclerView(context, attrs, defStyleAttr),
    DockAppsProvider.DockTaskViewUpdater,
    DockAppItemDecoration.AppClassify,
    DockAppAdapter.DockItemClickListener,
    AllAppsProvider.OverviewAppsUpdater,
    UninstallReceiver.AppUninstallListener
{

    /** 设置里选择的 dock 缩放（dock_scale，0.5 ~ 2.0） */
    var requestedDockScaleFactor: Float = 1.0f
    /** 实际生效的 dock 缩放：图标过多放不下时会在 requestedDockScaleFactor 基础上自动缩小 */
    var dockScaleFactor: Float = 1.0f
    private var launcherResumeFlag: Boolean ?= false
    private val activityManager: ActivityManager
    private val launchApps: LauncherApps
    private val userManager: UserManager
    private val windowManager:WindowManager
    private val tasks: MutableList<TaskInfo> = ArrayList()
    private var trashTask: TaskInfo? = null
    private var recentsTask: TaskInfo? = null
    val overviewApps: MutableList<AppData> = java.util.concurrent.CopyOnWriteArrayList()
    private val dockAppAdapter: DockAppAdapter?
    private val dockProvider: DockAppsProvider
    var overviewProvider: AllAppsProvider ?= null
    private var systemUIContext: Context ?= null

    var status: View?= null
    var navi: View?= null
    val SYSTEM_ALL_APP_ACTION = "system_all_app_action"
    var accessibilityManager: AccessibilityManager? = null

    private var itemDecoration: DockAppItemDecoration? = null
    var appOverviewWindow: AppOverviewWindow ?= null
    private var lastDockBoundsSignature: String? = null
    private var lastReportedDisplayId = Display.DEFAULT_DISPLAY
    private var dockBoundsReportRetries = 0
    private val reportBoundsRunnable = Runnable { reportDockIconBounds() }
    private val startupReportRunnable =
        Runnable {
            lastDockBoundsSignature = null
            reportDockIconBounds()
        }

    var globalSearchRecevier:GlobalSearchRecevier ?= null
    var filter: IntentFilter ?= null
    var broadcast :PendingIntent ?= null

    private var itemTouchHelper: ItemTouchHelper? = null
    private var pressX = 0f
    private var pressY = 0f
    private val longPressHandler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Runnable {
        val child = findChildViewUnder(pressX, pressY)
        val holder = child?.let { getChildViewHolder(it) }
        holder?.let { itemTouchHelper?.startDrag(it) }
    }

    private var taskPreviewWindow: TaskPreviewWindow? = null
    private var previewTaskInfo: TaskInfo? = null
    private var pendingPreviewTaskInfo: TaskInfo? = null
    private var pendingPreviewAnchor: View? = null
    private val previewHandler = Handler(Looper.getMainLooper())
    private val hidePreviewRunnable = Runnable {
        val preview = taskPreviewWindow
        val over = preview?.isPointerOverPreview()
        Log.d(
            TAG,
            "hidePreviewRunnable run: preview=$preview showing=${preview?.isShowing()}" +
                    " overPreview=$over previewTask=${previewTaskInfo?.program}"
        )
        if (preview == null || over != true) {
            dismissPreviewWindow("hideRunnable")
        } else {
            Log.d(TAG, "hidePreviewRunnable keep: pointer still over preview")
        }
    }
    private val showPreviewRunnable = Runnable {
        Log.d(TAG, "showPreviewRunnable run pending=${pendingPreviewTaskInfo?.program}")
        val info = pendingPreviewTaskInfo ?: return@Runnable
        val anchor = pendingPreviewAnchor ?: return@Runnable
        showTaskPreview(info, anchor)
    }

    companion object {
        private const val TAG = "DockAppsLayout"
        private const val ACTION_SHORT_CUT = "com.android.launcher3.action.ADD_SHORT_CUT"
        private const val TEXT_READING_ACTION = "android.settings.TEXT_READING_SETTINGS"
        private const val DRAG_LONG_PRESS_TIMEOUT = 100L
        private const val PREVIEW_SHOW_DELAY = 350L
        private const val PREVIEW_HIDE_DELAY = 220L
        private const val PREVIEW_EDGE_MARGIN = 8
        private const val PREVIEW_BOTTOM_GAP = 6
        /** dock 图标左右各一份 dock_icon_margin */
        private const val DOCK_ICON_MARGIN_COUNT = 2
        /** 用来给“窗口布局完成后校正预览位置”兜底的最大重试次数 */
        private const val PREVIEW_ALIGN_MAX_RETRY = 5
        /** dock 自动缩小的下限（与 FDE 设置里 dock 缩放的最小值 0.5 一致） */
        private const val MIN_DOCK_SCALE = 0.5f
        private const val DOCK_BOUNDS_REPORT_DELAY_MS = 80L
        private const val DOCK_BOUNDS_RETRY_DELAY_MS = 500L
        private const val DOCK_BOUNDS_STARTUP_REPORT_DELAY_MS = 2_000L
        private const val MAX_DOCK_BOUNDS_REPORT_RETRIES = 30
    }

    init {
        activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        launchApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        userManager = context.getSystemService(Context.USER_SERVICE) as UserManager
        layoutManager = LinearLayoutManager(context, HORIZONTAL, false)
        // dock 宽度随图标数量变化，wrap_content 的背景需要跟着重新测量，
        // 否则增量刷新时圆角背景宽度会停在旧值。
        setHasFixedSize(false)
        itemAnimator = DockItemAnimator()
        dockAppAdapter = DockAppAdapter(context)
        adapter = dockAppAdapter
        windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        dockProvider = DockAppsProvider(context, this)
//        overviewProvider = AllAppsProvider(context, this)
        setupDragHelper()
        addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) {
                    dismissTaskPreview()
                } else {
                    scheduleDockIconBoundsReport()
                }
            }
        })
        addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
                scheduleDockIconBoundsReport()
            }
        }
    }

    /**
     * 把 dock 上运行中应用的图标位置同步给 Shell，供标题栏最小化时确定“吸进图标”的终点。
     * 每次布局/滚动结束后上报一次，内容没变化时跳过 binder 调用。
     */
    fun reportDockIconBounds() {
        val displayId = display?.displayId ?: Display.DEFAULT_DISPLAY
        lastReportedDisplayId = displayId
        val packageBounds = Bundle()
        val taskBounds = Bundle()
        val signature = StringBuilder().append(displayId).append('|')
        // 一次拿到所有运行任务，供 X11（同一包名、多个窗口）和多窗口应用按 taskId 匹配。
        val runningTasks = activityManager.getRunningTasks(MAX_RUNNING_TASKS) ?: emptyList()
        for (i in 0 until childCount) {
            val child = getChildAt(i) ?: continue
            if (!child.isShown) continue
            val position = getChildAdapterPosition(child)
            if (position == RecyclerView.NO_POSITION) continue
            val app = dockAppAdapter?.getItem(position) ?: continue
            // 最近任务/回收站是固定入口，不是普通应用图标，不能作为最小化目标。
            if (isFixedTask(app)) continue
            val icon = child.findViewById<View>(R.id.app_icon_iv) ?: continue
            if (!icon.isShown) continue
            val iconBounds = Utils.getScaledBoundsOnScreen(icon)
            if (iconBounds.isEmpty) continue

            val matchedTaskIds = ArrayList<Int>()
            for (task in runningTasks) {
                if (!isTaskForDockIcon(task, app)) continue
                matchedTaskIds.add(task.taskId)
                taskBounds.putParcelable(task.taskId.toString(), iconBounds)
                task.baseActivity?.packageName?.let {
                    packageBounds.putParcelable(it, iconBounds)
                }
            }
            // getRunningTasks 偶尔拿不到目标窗口（例如刚启动/正在重排），至少上报当前 taskId。
            if (matchedTaskIds.isEmpty() && app.id != TaskInfo.ID_UNDEFINED) {
                matchedTaskIds.add(app.id)
                taskBounds.putParcelable(app.id.toString(), iconBounds)
                app.runningTaskInfo?.baseActivity?.packageName?.let {
                    packageBounds.putParcelable(it, iconBounds)
                }
            }
            signature
                .append(app.packageName)
                .append(':')
                .append(matchedTaskIds.sorted().joinToString(","))
                .append('@')
                .append(iconBounds.toShortString())
                .append(';')
        }
        val newSignature = signature.toString()
        if (newSignature == lastDockBoundsSignature) return
        if (HostDesktopMode.updateDockIconBounds(displayId, packageBounds, taskBounds)) {
            lastDockBoundsSignature = newSignature
            dockBoundsReportRetries = 0
        } else if (dockBoundsReportRetries < MAX_DOCK_BOUNDS_REPORT_RETRIES) {
            // SystemUI/Shell 可能还没连接上，稍后重试；成功一次后不再重试。
            dockBoundsReportRetries++
            postDelayed(reportBoundsRunnable, DOCK_BOUNDS_RETRY_DELAY_MS)
        }
    }

    private fun scheduleDockIconBoundsReport() {
        removeCallbacks(reportBoundsRunnable)
        postDelayed(reportBoundsRunnable, DOCK_BOUNDS_REPORT_DELAY_MS)
    }

    private fun isTaskForDockIcon(
        task: ActivityManager.RunningTaskInfo,
        app: TaskInfo,
    ): Boolean {
        if (task.taskId == app.id) return true
        val taskPackage = dockProvider.getRunningTaskInfoPackageName(task) ?: return false
        val key =
            if (Utils.isX11App(taskPackage, task.topActivity)) {
                val label = task.taskDescription?.label ?: return false
                "$taskPackage#$label"
            } else {
                taskPackage
            }
        return key == app.packageName
    }

    private fun setupDragHelper() {
        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
            0,
        ) {
            override fun getMovementFlags(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
            ): Int {
                val pos = viewHolder.adapterPosition
                if (pos == RecyclerView.NO_POSITION || pos <= 0 || pos >= dockProvider.getPersistSize()) {
                    return makeMovementFlags(0, 0)
                }
                return makeMovementFlags(ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0)
            }

            override fun isLongPressDragEnabled(): Boolean = false

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder,
            ): Boolean {
                val from = viewHolder.adapterPosition
                val to = target.adapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) {
                    return false
                }
                val persistSize = dockProvider.getPersistSize()
                if (from <= 0 || to <= 0 || from >= persistSize || to >= persistSize) {
                    return false
                }
                dockProvider.movePersistItem(from, to)
                tasks.add(to, tasks.removeAt(from))
                dockAppAdapter?.moveItem(from, to)
                return true
            }

            override fun onSwiped(
                viewHolder: RecyclerView.ViewHolder,
                direction: Int,
            ) {
            }

            override fun clearView(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
            ) {
                super.clearView(recyclerView, viewHolder)
                dockProvider.savePersistOrder()
            }
        }
        itemTouchHelper = ItemTouchHelper(callback)
        itemTouchHelper?.attachToRecyclerView(this)
        setupCustomLongPress()
    }

    private fun setupCustomLongPress() {
        addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        pressX = e.x
                        pressY = e.y
                        longPressHandler.removeCallbacks(longPressRunnable)
                        longPressHandler.postDelayed(longPressRunnable, DRAG_LONG_PRESS_TIMEOUT)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val slop = ViewConfiguration.get(context).scaledTouchSlop
                        if (abs(e.x - pressX) > slop || abs(e.y - pressY) > slop) {
                            longPressHandler.removeCallbacks(longPressRunnable)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        longPressHandler.removeCallbacks(longPressRunnable)
                    }
                }
                return false
            }
        })
    }

    fun updateNaviWindowFlags() {
        val windowRoot = navi ?: return
        val params = windowRoot.layoutParams as? WindowManager.LayoutParams ?: return
        params.flags = params.flags and (
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                or WindowManager.LayoutParams.FLAG_SLIPPERY
            ).inv()
        if (windowRoot.isAttachedToWindow) {
            windowManager.updateViewLayout(windowRoot, params)
        }
    }

    override fun onTouchEvent(e: MotionEvent?): Boolean {
        Log.d(TAG, "onTouchEvent() called with: e = $e")
        if(e?.buttonState == MotionEvent.BUTTON_SECONDARY && e.action == MotionEvent.ACTION_DOWN){
            dismissTaskPreview()
            dockAppAdapter?.makeListContextWindowAt(e.rawX.toInt(), null)
            return true
        }
        return super.onTouchEvent(e)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        disableClipForUnboundedDrag()
        scheduleDockIconBoundsReport()
        // Shell 可能比 Launcher 晚完成初始化。启动后再补报一次，避免第一次广播丢失后
        // 在任务切换前一直没有标题栏最小化目标。
        removeCallbacks(startupReportRunnable)
        postDelayed(startupReportRunnable, DOCK_BOUNDS_STARTUP_REPORT_DELAY_MS)
    }

    private fun disableClipForUnboundedDrag() {
        var p: android.view.ViewParent? = parent
        while (p != null) {
            if (p is ViewGroup) {
                p.clipChildren = false
                p.clipToPadding = false
                p.clipToOutline = false
            }
            p = p.parent
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(reportBoundsRunnable)
        removeCallbacks(startupReportRunnable)
        dismissTaskPreview()
        dockProvider.unregisterTaskStackListener()
        // dock 不可用时清空缓存，避免最小化动画飞向已经不存在的位置。
        val displayId = display?.displayId ?: lastReportedDisplayId
        lastDockBoundsSignature = null
        dockBoundsReportRetries = 0
        HostDesktopMode.updateDockIconBounds(displayId, Bundle(), Bundle())
    }
    fun initApps(dockScaleFactor: Float) {
        dismissTaskPreview()
        requestedDockScaleFactor = dockScaleFactor
        overviewProvider?.provideAppsWithFilterAsync(TYPE_ALL, null)
//        val provideApps = overviewProvider?.provideAppsWithFilterAsync(TYPE_ALL, null)
//        if (provideApps != null) {
//            overviewApps.clear()
//            overviewApps.addAll(provideApps)
//        }
        dockProvider.providePersistApps();
        dockProvider.mayFillPersistTaskInfo()
        tasks.clear()
        tasks.addAll(dockProvider.persistDockApps)
        appendFixedTasks()
        // 先按最终图标数量算出实际生效的缩放，保证第一次 bind 的图标尺寸就是最终尺寸。
        // 之前只在 updateNaviWidth() 里改 dockScaleFactor：RecyclerView 初始化时已经按
        // requested 尺寸 bind 过，第二次增量通知在布局/数据刷新过程中可能被吞掉，宽 dock
        // 上就会看到图标比底板大一圈，直到取消固定触发整表重绑才恢复。
        this.dockScaleFactor = computeDockScale(tasks.size)
        // initApps 会在切换壁纸/显示配置变化/宿主重建任务栏时重复调用。ItemDecoration
        // 一旦重复 add 会叠加 getItemOffsets 的右侧间距，分隔线后就会空出 n*10px
        // 的空白，所以整个 dock 生命周期内只挂一次。
        if (itemDecoration == null) {
            itemDecoration = DockAppItemDecoration(this)
            addItemDecoration(itemDecoration!!)
        }
        dockAppAdapter?.dockScaleFactor = this.dockScaleFactor
        dockAppAdapter?.setData(tasks)
        dockAppAdapter?.listener = this
        dockAppAdapter?.notifyDataSetChangedWapper()
        dockAppAdapter?.dockAppLayout = this
        invalidateItemDecorations()
        updateNaviWidth(tasks.size)
        dockProvider.registerTaskStackListener()
        scheduleDockIconBoundsReport()
//        globalSearchRecevier = GlobalSearchRecevier()
//        filter = IntentFilter()
//        filter?.addAction(SYSTEM_ALL_APP_ACTION)
//        context.registerReceiver(globalSearchRecevier, filter, RECEIVER_EXPORTED)
//        broadcast = PendingIntent.getBroadcast(
//            context,
//            0,
//            Intent(SYSTEM_ALL_APP_ACTION),
//            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
//        )
//        accessibilityManager =  GlobalSystemUIContext.getGlobalSystemuiContext()?.getSystemService(AccessibilityManager::class.java)
//        accessibilityManager!!.registerSystemAction(
//            RemoteAction(
//                Icon.createWithResource(context, R.drawable.icon_menu),
//                context.getString(R.string.search),
//                context.getString(R.string.search),
//                broadcast!!
//            ),
//            GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS)
        Log.d(TAG, "$this initApps: $globalSearchRecevier")
    }

    override fun removeTask(taskId: Int) {
        Log.d(TAG, "removeTask() called with: taskId = $taskId")
        var taskInfo :TaskInfo ?= null
        tasks.forEach{info ->
            if(info.id == taskId){
                taskInfo = info
            }
        }
        val removedTask: TaskInfo? = taskInfo
        if (removedTask != null) {
            if (removedTask.isPersist()) {
                removedTask.finshTask()
            } else {
                tasks.removeIf { info -> info.id == taskId }
            }
        }
        // 无论是否命中都要刷新：TaskInfo.id 可能早已被复位/换成新实例（issue #507），
        // 此时上面的匹配不成立，但图标上的打开态下划线仍然必须被清除。
        dockAppAdapter!!.setData(tasks)
        if (removedTask != null) {
            dockAppAdapter?.forceRefreshItem(removedTask.packageName)
        } else {
            Log.d(TAG, "removeTask: taskId=$taskId not found in dock, ids=${tasks.map { it.id }}")
            dockAppAdapter?.forceRefreshAll()
        }
        invalidateItemDecorations()
        updateNaviWidth(tasks.size)
        updateTaskPreviewAfterDataChange()
        scheduleDockIconBoundsReport()
    }

    override fun setTop(taskInfo: TaskInfo?, needAdd: Boolean, isTop: Boolean) {
        if (taskInfo == null){
            dockAppAdapter?.setTopTaskId(null)
        } else {
            if(isTop){
                dockAppAdapter?.setTopTaskId(taskInfo)
            }
            if(needAdd){
                // 回收站/最近任务固定在最后，新运行的任务插到它们前面
                val fixedIndex = tasks.indexOfFirst { isFixedTask(it) }
                if (fixedIndex >= 0) {
                    tasks.add(fixedIndex, taskInfo)
                } else {
                    tasks.add(taskInfo)
                }
            }
            dockAppAdapter!!.setData(tasks)
        }
//        Log.d(TAG, "setTop() called with: taskInfo = $taskInfo, needAdd = $needAdd, isTop = $isTop")
        dockAppAdapter?.notifyDataSetChangedWapper()
        if (needAdd) {
            invalidateItemDecorations()
        }
        updateNaviWidth(tasks.size)
        updateTaskPreviewAfterDataChange()
        scheduleDockIconBoundsReport()
    }

    override fun notifyDockAapp(list: MutableList<TaskInfo>) {
        tasks.clear()
        tasks.addAll(list)
        appendFixedTasks()
        Log.d(TAG, "notifyDockAapp: ")
//        tasks.forEach { taskInfo -> Log.d(TAG, "notifyDockAapp each: $taskInfo") }
        dockAppAdapter?.setData(tasks)
        dockAppAdapter?.notifyDataSetChangedWapper()
        invalidateItemDecorations()
        updateNaviWidth(tasks.size)
        updateTaskPreviewAfterDataChange()
        scheduleDockIconBoundsReport()
    }

    override fun refreshDockRunningStates(list: MutableList<TaskInfo>) {
        tasks.clear()
        tasks.addAll(list)
        appendFixedTasks()
        // 状态已被反向对账复位，这里强制重绑，避免签名 diff 判定不出变化导致指示残留（issue #507）。
        dockAppAdapter?.setData(tasks)
        dockAppAdapter?.forceRefreshAll()
        invalidateItemDecorations()
        updateNaviWidth(tasks.size)
        updateTaskPreviewAfterDataChange()
        scheduleDockIconBoundsReport()
    }

    private fun isTrashTask(taskInfo: TaskInfo): Boolean {
        return ACTION_OPEN_TRASH == taskInfo.action
    }

    private fun isRecentsTask(taskInfo: TaskInfo): Boolean {
        return ACTION_SHOW_RECENTS == taskInfo.action
    }

    private fun isFixedTask(taskInfo: TaskInfo): Boolean {
        return isTrashTask(taskInfo) || isRecentsTask(taskInfo)
    }

    private fun createTrashTask(): TaskInfo {
        val task = TaskInfo("com.android.documentsui", DocumentsUiHelper.getTrashLabel(context))
        task.action = ACTION_OPEN_TRASH
        task.dockType = DOCK_TYPE_TRASH
        task.icon = createTrashIcon(context)
        return task
    }

    /** 按当前 trash_storage 决定回收站图标的空/非空状态。 */
    private fun createTrashIcon(context: Context): Drawable? {
        val trashLen = Settings.System.getInt(context.contentResolver, "trash_storage", 0)
        Log.d(TAG, "trash_storage $trashLen")
        return if (trashLen > 0) {
            context.getDrawable(R.drawable.icon_trash)
        } else {
            context.getDrawable(R.drawable.icon_trash)
        }
    }

    private fun createRecentsTask(): TaskInfo {
        val task = TaskInfo("com.fde.recents", context.resources.getString(R.string.recents))
        task.action = ACTION_SHOW_RECENTS
        task.dockType = DOCK_TYPE_RECENTS
        task.icon = context.getDrawable(R.drawable.icon_recents)
        return task
    }

    /** 固定的两个图标：最近任务、回收站，始终排在最后。 */
    private fun appendFixedTasks() {
        tasks.removeAll { isFixedTask(it) }
        // FDE: the secondary taskbar has no stable interaction design for these global
        // buttons yet; keep them only on the primary display for now.
        val displayId = display?.displayId
            ?: context.display?.displayId
            ?: Display.DEFAULT_DISPLAY
        if (displayId != Display.DEFAULT_DISPLAY) {
            return
        }
        val recents = recentsTask ?: createRecentsTask().also { recentsTask = it }
        val trash = trashTask ?: createTrashTask().also { trashTask = it }
        tasks.add(recents)
        tasks.add(trash)
    }

    private fun showRecents() {
        // 和最近任务键同一条路径：通知 launcher 走 OverviewCommandHelper 切换 overview
        Utils.notifyShowRecents(context)
        Log.d(TAG, "showRecents broadcast sent")
    }

    private fun openTrash() {
        if (DocumentsUiHelper.openTrash(context)) {
            return
        }
        // 兜底：回收站入口打不开时至少把 DocumentsUI 拉起来
        launchDocumentsUi()
    }

    private fun emptyTrash() {
        if (DocumentsUiHelper.emptyTrash(context)) {
            return
        }
        openTrash()
    }

    /**
     * 回收站图标单独刷新：清空/恢复回收站后只重新绑定回收站这一个 item，
     * 不做整个 dock 列表的全量重建。先按最新 trash_storage 原地更新图标
     * （保持实例引用稳定，不影响 DiffUtil 快照），再只通知该位置重绑。
     */
    fun refreshTrashItem() {
        val trashIndex = tasks.indexOfFirst { isTrashTask(it) }
        val trash = trashTask
        if (trashIndex < 0 || trash == null) {
            // 理论上回收站一定在列表里（appendFixedTasks 保证），这里兜底
            Log.w(TAG, "refreshTrashItem: trash task not in list, fallback to full refresh")
            dockAppAdapter?.notifyDataSetChangedWapper()
            return
        }
        trash.icon = createTrashIcon(context)
        dockAppAdapter?.notifyItemChanged(trashIndex)
        updateTaskPreviewAfterDataChange()
        scheduleDockIconBoundsReport()
        Log.d(TAG, "refreshTrashItem: refresh trash item at $trashIndex")
    }

    private fun launchDocumentsUi() {
        try {
            val intent = context.packageManager.getLaunchIntentForPackage("com.android.documentsui")
            intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent != null) {
                LaunchUtils.launch(context, intent)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "launchDocumentsUi failed", t)
        }
    }

    /**
     * dock 图标 hover 回调。运行中的任务在短暂延迟后弹出缩略图预览，
     * 移出图标后延迟消失，方便鼠标移动到预览窗口上。
     */
    fun onDockItemHover(taskInfo: TaskInfo, anchor: View, hovered: Boolean) {
        Log.d(
            TAG,
            "onDockItemHover hovered=$hovered app=${taskInfo.program} id=${taskInfo.id}" +
                    " state=${taskInfo.getState()} canShow=${canShowTaskPreview(taskInfo)}" +
                    " previewTask=${previewTaskInfo?.program}@${previewTaskInfo?.id}" +
                    " pendingTask=${pendingPreviewTaskInfo?.program}@${pendingPreviewTaskInfo?.id}" +
                    " windowShowing=${taskPreviewWindow?.isShowing()}" +
                    " overPreview=${taskPreviewWindow?.isPointerOverPreview()}"
        )
        if (!hovered) {
            // 注意：ViewGroup 会先派发新目标的 ENTER，再派发旧目标的 EXIT。
            // 这里只能收起/取消"属于这个任务"的预览，否则会把刚排上的新任务弹出取消掉。
            if (pendingPreviewTaskInfo === taskInfo) {
                Log.d(TAG, "onDockItemHover exit: cancel pending show for ${taskInfo.program}")
                previewHandler.removeCallbacks(showPreviewRunnable)
                pendingPreviewTaskInfo = null
            }
            if (previewTaskInfo === taskInfo) {
                previewHandler.removeCallbacks(hidePreviewRunnable)
                // 指针可能已经移进预览窗口，此时不要再排隐藏
                if (taskPreviewWindow?.isPointerOverPreview() != true) {
                    Log.d(TAG, "onDockItemHover exit: post hide for ${taskInfo.program} in ${PREVIEW_HIDE_DELAY}ms")
                    previewHandler.postDelayed(hidePreviewRunnable, PREVIEW_HIDE_DELAY)
                } else {
                    Log.d(TAG, "onDockItemHover exit: pointer over preview, skip hide")
                }
            }
            return
        }
        if (hovered && HostDesktopMode.isRecentsOverviewActive()) {
            return
        }
        if (!canShowTaskPreview(taskInfo)) {
            Log.d(TAG, "onDockItemHover enter: cannot show preview for ${taskInfo.program}")
            return
        }
        if (dockAppAdapter?.isContextWindowShowing() == true) {
            Log.d(TAG, "onDockItemHover enter: context menu showing, skip preview for ${taskInfo.program}")
            return
        }
        if (previewTaskInfo === taskInfo) {
            previewHandler.removeCallbacks(hidePreviewRunnable)
            if (taskPreviewWindow?.isShowing() == true) {
                Log.d(TAG, "onDockItemHover enter: preview already showing for ${taskInfo.program}")
                return
            }
        }
        Log.d(TAG, "onDockItemHover enter: post show for ${taskInfo.program} in ${PREVIEW_SHOW_DELAY}ms")
        pendingPreviewTaskInfo = taskInfo
        pendingPreviewAnchor = anchor
        previewHandler.removeCallbacks(showPreviewRunnable)
        previewHandler.postDelayed(showPreviewRunnable, PREVIEW_SHOW_DELAY)
    }

    private fun canShowTaskPreview(taskInfo: TaskInfo): Boolean {
        return taskInfo.id != TaskInfo.ID_UNDEFINED &&
                taskInfo.getState() >= TaskInfo.STATE_RUNNING &&
                !ACTION_DOCK_OVERVIEW.equals(taskInfo.action)
    }

    private fun showTaskPreview(taskInfo: TaskInfo, anchor: View) {
        if (dockAppAdapter?.isContextWindowShowing() == true) {
            Log.d(TAG, "showTaskPreview skip: context menu showing")
            return
        }
        if (!anchor.isAttachedToWindow) {
            Log.w(TAG, "showTaskPreview anchor detached, skip")
            return
        }
        dismissTaskPreviewImmediately()

        // 同一个包的多个窗口并排展示
        val windows = dockProvider.getRunningTaskInfosFor(taskInfo.packageName)
        val previewTasks = buildPreviewTasks(taskInfo, windows)

        val location = IntArray(2)
        anchor.getLocationOnScreen(location)
        val anchorTop = location[1]
        val previewWidth = TaskPreviewWindow.previewWidthPx(context, previewTasks.size)
        val screenWidth = ScreenSizeUtils.getInstance(context).screenWidth
        val screenHeight = ScreenSizeUtils.getInstance(context).screenHeight
        var x = location[0] + anchor.width / 2 - previewWidth / 2
        val maxX = screenWidth - previewWidth - PREVIEW_EDGE_MARGIN
        x = x.coerceIn(PREVIEW_EDGE_MARGIN, maxX.coerceAtLeast(PREVIEW_EDGE_MARGIN))
        // Gravity.BOTTOM 的 y 是相对“窗口可用区域底边”的偏移。taskbar 作为导航栏时，
        // 这个底边到底是 taskbar 顶部还是屏幕底部，取决于窗口 type/insets 配置，单靠这里
        // 推算会整整差出一个 taskbar 高度（缩略图离 dock 过远）。这里先给一个估算值，
        // 等窗口真正布局出来后由 alignPreviewAboveDock() 按屏幕坐标校正。
        val rootLocation = IntArray(2)
        anchor.rootView.getLocationOnScreen(rootLocation)
        val rootBottom = rootLocation[1] + anchor.rootView.height
        val frameBottom = if (rootBottom >= screenHeight - 2) rootLocation[1] else screenHeight
        val gap = Utils.dpToPx(context, PREVIEW_BOTTOM_GAP)
        val bottomOffset = (frameBottom - (anchorTop - gap)).coerceAtLeast(0)
        Log.d(
            TAG,
            "showTaskPreview app=${taskInfo.program} id=${taskInfo.id} windows=${previewTasks.size}" +
                    " anchor=${location[0]},$anchorTop ${anchor.width}x${anchor.height}" +
                    " screen=${screenWidth}x$screenHeight rootTop=${rootLocation[1]}" +
                    " frameBottom=$frameBottom x=$x bottom=$bottomOffset gap=$gap"
        )

        val window = TaskPreviewWindow(
            context,
            previewWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.LEFT,
            R.layout.layout_task_preview,
            WindowManager.LayoutParams.TYPE_SYSTEM_DIALOG
        )
        window.setTasks(previewTasks)
        window.offsetX = x
        window.offsetY = bottomOffset
        window.elevation = Utils.dpToPx(context, 8)
        window.onPreviewClickListener = { info ->
            dismissTaskPreview()
            onItemClick(resources.getString(R.string.show), info)
        }
        window.onCloseClickListener = { info ->
            dismissTaskPreview()
            closeRunningTask(info)
        }
        window.onHoverChangeListener = { hovered ->
            Log.d(
                TAG,
                "preview hover=$hovered windowShowing=${taskPreviewWindow?.isShowing()}" +
                        " previewTask=${previewTaskInfo?.program}"
            )
            previewHandler.removeCallbacks(hidePreviewRunnable)
            if (!hovered && taskPreviewWindow?.isShowing() == true) {
                previewHandler.postDelayed(hidePreviewRunnable, PREVIEW_HIDE_DELAY)
            }
        }
        window.dismissListener = object : AbsTopPopWindow.WindowDismissListener {
            override fun onWindowDismiss() {
                if (taskPreviewWindow === window) {
                    taskPreviewWindow = null
                    previewTaskInfo = null
                }
            }
        }
        try {
            window.showPopupWindow()
            taskPreviewWindow = window
            previewTaskInfo = taskInfo
            alignPreviewAboveDock(window, anchorTop, gap)
            Log.d(
                TAG,
                "showTaskPreview shown=${window.isShowing()}" +
                        " contentAttached=${window.getContentView()?.isAttachedToWindow}"
            )
        } catch (t: Throwable) {
            Log.e(TAG, "showTaskPreview failed", t)
        }
    }

    /**
     * 预览窗口显示后，按真实屏幕坐标校正它的垂直位置：底边固定在 dock item 顶部上方 gap 处。
     *
     * 不依赖 Gravity.BOTTOM 的 y 到底是相对屏幕底边还是 taskbar 顶部（不同 window type /
     * inset 配置结果不同），也不用猜测可见区域底边。窗口在第一次布局完成前保持透明，
     * 校正后再淡入，避免看到跳动。
     */
    private fun alignPreviewAboveDock(window: TaskPreviewWindow, anchorTop: Int, gap: Int, retry: Int = 0) {
        val content = window.getContentView() ?: return
        content.post {
            if (taskPreviewWindow !== window || !window.isShowing()) {
                return@post
            }
            if (content.height <= 0) {
                if (retry < PREVIEW_ALIGN_MAX_RETRY) {
                    alignPreviewAboveDock(window, anchorTop, gap, retry + 1)
                } else {
                    window.reveal()
                }
                return@post
            }
            val loc = IntArray(2)
            content.getLocationOnScreen(loc)
            val currentBottom = loc[1] + content.height
            val desiredBottom = anchorTop - gap
            val delta = currentBottom - desiredBottom
            if (delta != 0) {
                Log.d(
                    TAG,
                    "alignPreviewAboveDock anchorTop=$anchorTop contentBottom=$currentBottom" +
                            " desiredBottom=$desiredBottom shift=$delta"
                )
                window.shiftVertically(delta)
            }
            window.reveal()
        }
    }

    /**
     * 把 dock 图标对应的运行中窗口转成预览用的 TaskInfo（每个窗口一个，带独立 taskId）。
     * 拿不到运行窗口时退回 dock 图标自身的 TaskInfo。
     */
    private fun buildPreviewTasks(dockTask: TaskInfo, windows: MutableList<ActivityManager.RunningTaskInfo>): MutableList<TaskInfo> {
        if (windows.isEmpty()) {
            return mutableListOf(dockTask)
        }
        return windows.map { running ->
            TaskInfo(dockTask.packageName, dockTask.program).apply {
                id = running.taskId
                label = running.taskDescription?.label
                action = dockTask.action
                platformType = dockTask.platformType
                icon = dockTask.icon
                setState(if (running.isFocused) TaskInfo.STATE_TOP else TaskInfo.STATE_RUNNING)
            }
        }.toMutableList()
    }

    fun dismissTaskPreview() {
        Log.d(TAG, "dismissTaskPreview preview=${previewTaskInfo?.program} pending=${pendingPreviewTaskInfo?.program}")
        previewHandler.removeCallbacks(showPreviewRunnable)
        previewHandler.removeCallbacks(hidePreviewRunnable)
        dismissPreviewWindow("dismissTaskPreview")
        pendingPreviewTaskInfo = null
        pendingPreviewAnchor = null
    }

    /** 只收掉当前预览窗口，不影响已经排队的下一个预览。 */
    private fun dismissPreviewWindow(reason: String) {
        Log.d(TAG, "dismissPreviewWindow reason=$reason preview=${previewTaskInfo?.program}@${previewTaskInfo?.id}")
        taskPreviewWindow?.hide(true)
        taskPreviewWindow = null
        previewTaskInfo = null
    }

    private fun dismissTaskPreviewImmediately() {
        Log.d(TAG, "dismissTaskPreviewImmediately preview=${previewTaskInfo?.program}@${previewTaskInfo?.id}")
        taskPreviewWindow?.dismissImmediately()
        taskPreviewWindow = null
        previewTaskInfo = null
    }

    private fun closeRunningTask(taskInfo: TaskInfo) {
        if (!HostActivityManager.removeTask(taskInfo.id)) {
            activityManager.moveTaskToBack(false, taskInfo.id)
        }
    }

    private fun updateTaskPreviewAfterDataChange() {
        val previewed = previewTaskInfo ?: return
        val dockTask = tasks.firstOrNull { TextUtils.equals(it.packageName, previewed.packageName) }
        if (dockTask == null || !dockTask.isRunning() ||
            dockProvider.getRunningTaskInfosFor(previewed.packageName).isEmpty()) {
            dismissTaskPreview()
        }
    }


    /**
     * 计算 dock 实际生效的缩放：用户设置的 dock_scale 放不下时按可用宽度等比缩小。
     *
     * 宽度只统计真实占用的部分：每个图标左右各一份 dock_icon_margin，加上固定任务组
     * 前的分隔线、dock 两侧留白。之前按 4 份 margin 预留，34 个图标明明 1804px 就能放下
     * （可用 1881px），却会被缩到 81.6%，整条 dock 和图标都被压小。
     */
    private fun computeDockScale(count: Int): Float {
        val res = context.resources
        val screen = ScreenSizeUtils.getInstance(context)
        screen.refresh(context)
        val maxWidth = (screen.screenWidth * 0.98f).toInt()
        val baseIcon = res.getDimension(R.dimen.dock_icon_width)
        if (count <= 0 || baseIcon <= 0f) {
            return requestedDockScaleFactor
        }
        val iconMargin =
            res.getDimensionPixelSize(R.dimen.dock_icon_margin) * DOCK_ICON_MARGIN_COUNT
        val groupMargin = res.getDimensionPixelSize(R.dimen.dock_group_margin) * 2
        val dockWidthMargin = res.getDimensionPixelSize(R.dimen.dock_width_margin)
        val divider = getDividerTotalWidth(res)
        val fitScale = (maxWidth - groupMargin - dockWidthMargin - divider - count * iconMargin)
            .toFloat() / count / baseIcon
        return minOf(requestedDockScaleFactor, fitScale).coerceAtLeast(MIN_DOCK_SCALE)
    }

    fun updateNaviWidth(count :Int){
        val windowRoot = navi ?: return
        val res = context?.resources ?: return
        val windowManager = windowRoot.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val params = windowRoot.layoutParams as? WindowManager.LayoutParams ?: return

        // 每次按当前系统 size/density/字体缩放刷新，设置里改过之后这里能拿到最新值。
        val screen = ScreenSizeUtils.getInstance(context)
        screen.refresh(context)
        val maxWidth = (screen.screenWidth * 0.98f).toInt()
        val maxHeight = screen.screenHeight

        val baseItemWidth = res.getDimension(R.dimen.dock_icon_width)
        val itemMargin =
            res.getDimensionPixelSize(R.dimen.dock_icon_margin) * DOCK_ICON_MARGIN_COUNT
        val groupMargin = res.getDimensionPixelSize(R.dimen.dock_group_margin) * 2
        val dockWidthMargin = res.getDimensionPixelSize(R.dimen.dock_width_margin)
        val divider = getDividerTotalWidth(res)

        // 图标太多时自动缩小，保证整条 dock 都处于屏幕范围内。
        val scale = computeDockScale(count)
        if (scale != dockScaleFactor) {
            dockScaleFactor = scale
            dockAppAdapter?.dockScaleFactor = scale
            // 尺寸变化必须整表重绑：DiffUtil 只对签名变化的 item 通知，通知如果发生在
            // RecyclerView 布局/数据刷新过程中可能被吞掉，图标就会保留旧尺寸。
            if (isComputingLayout) {
                post { dockAppAdapter?.forceRefreshAll() }
            } else {
                dockAppAdapter?.forceRefreshAll()
            }
        }

        val itemWidth = (baseItemWidth * scale + 0.5f).toInt()
        val width = (count * (itemWidth + itemMargin) + groupMargin + dockWidthMargin + divider)
            .coerceIn(0, maxWidth)
        val height = (res.getDimension(R.dimen.dock_app_layout_height) * scale + 0.5f)
            .toInt().coerceIn(0, maxHeight)

        val displayId = windowRoot.display?.displayId
            ?: context.display?.displayId
            ?: Display.DEFAULT_DISPLAY
        val isPanelWindow = params.type == WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL
        if (!isPanelWindow) {
            params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            params.x = 0
            params.width = width
            // Rotation-specific params keep the default taskbar height. The visible frame uses
            // those, so a taller dock was clipped at the screen bottom and lost its gap.
            syncDockWindowFrame(params, height)
            Log.d(TAG, "$this updateNaviWidth: display=$displayId count=$count " +
                "width=$width height=$height scale=$scale icon=$itemWidth")
            if (windowRoot.isAttachedToWindow) {
                windowManager.updateViewLayout(windowRoot, params)
            }
        } else {
            // Connected display uses TYPE_NAVIGATION_BAR_PANEL. Resizing that panel window to
            // the dock width and relying on CENTER_HORIZONTAL leaves it anchored at the left.
            // Keep the panel full-width and center the dock child inside it instead.
            params.gravity = Gravity.BOTTOM
            params.x = 0
            params.width = ViewGroup.LayoutParams.MATCH_PARENT
            syncDockWindowFrame(params, height)
            Log.d(TAG, "$this updateNaviWidth: display=$displayId type=${params.type} " +
                "count=$count width=$width height=$height scale=$scale icon=$itemWidth " +
                "screen=${screen.screenWidth}x${screen.screenHeight} panel=full")
            if (windowRoot.isAttachedToWindow) {
                windowManager.updateViewLayout(windowRoot, params)
            }
            val dockView = (windowRoot as? ViewGroup)?.getChildAt(0)
            val dockParams = dockView?.layoutParams as? FrameLayout.LayoutParams
            if (dockView != null && dockParams != null) {
                dockParams.width = width
                dockParams.height = height
                // Position the dock explicitly; panel windows have shown inconsistent
                // CENTER_HORIZONTAL behavior across displays/OEM window managers.
                dockParams.gravity = Gravity.TOP or Gravity.LEFT
                dockParams.leftMargin = ((screen.screenWidth - width) / 2).coerceAtLeast(0)
                dockParams.rightMargin = 0
                dockView.layoutParams = dockParams
            }
        }
    }

    /**
     * The taskbar window's on-screen height comes from [WindowManager.LayoutParams.paramsForRotation]
     * and the navigation-bar inset, not from the base height. Keep both in step with the scaled
     * dock so the layout's bottom margin stays inside the screen.
     */
    private fun syncDockWindowFrame(params: WindowManager.LayoutParams, height: Int) {
        params.height = height
        applyDockBottomInset(params, height)
        params.paramsForRotation?.forEach { rotation ->
            if (rotation != null && (rotation.gravity and Gravity.BOTTOM) == Gravity.BOTTOM) {
                rotation.height = height
                applyDockBottomInset(rotation, height)
            }
        }
    }

    private fun applyDockBottomInset(params: WindowManager.LayoutParams, height: Int) {
        val providers = params.providedInsets ?: return
        for (provider in providers) {
            val size = provider.insetsSize ?: continue
            if (size.bottom <= 0) continue
            provider.setInsetsSize(Insets.of(size.left, size.top, size.right, height))
        }
    }

    /** 系统显示配置变化前收掉所有已弹出的窗口，避免继续使用旧尺寸。 */
    fun dismissAllPopups() {
        dismissTaskPreview()
        appOverviewWindow?.dismiss()
        dockAppAdapter?.dismissContextWindow()
    }


    override fun getDockAapp(): MutableList<TaskInfo> {
        return tasks
    }

    override fun getOverviewAppData(): MutableList<AppData> {
        return overviewApps
    }

    fun reloadActivityManager(systemUIContext: Context?) {
        if (systemUIContext != null) {
            this.systemUIContext = systemUIContext
        }
        dockAppAdapter?.reloadActivityManager(systemUIContext)
    }

    private fun getFixedTaskCount(): Int {
        return tasks.count { isFixedTask(it) }
    }

    private fun getDividerCount(): Int {
        val fixedCount = getFixedTaskCount()
        val nonFixedCount = (tasks.size - fixedCount).coerceAtLeast(0)
        val persistCount = classifyPersit()
        val activeCount = classifyActive()
        var count = 0
        if (persistCount > 0 && activeCount > 0) {
            count++
        }
        if (fixedCount > 0 && nonFixedCount > 0) {
            count++
        }
        return count
    }

    private fun getDividerTotalWidth(res: android.content.res.Resources): Int {
        return getDividerCount() * DockAppItemDecoration.getDividerWidthPx(res)
    }

    override fun classifyPersit(): Int {
        val nonFixedCount = (tasks.size - getFixedTaskCount()).coerceAtLeast(0)
        return dockProvider.getPersistSize().coerceAtMost(nonFixedCount)
    }

    override fun classifyActive(): Int {
        val nonFixedCount = (tasks.size - getFixedTaskCount()).coerceAtLeast(0)
        return (nonFixedCount - classifyPersit()).coerceAtLeast(0)
    }

    override fun hasFixedDockTasks(): Boolean {
        return getFixedTaskCount() > 0
    }

    override fun dockScaleFactor(): Float {
        return dockScaleFactor
    }

    override fun onItemClick(dockContext: DockContext) {
        if(appOverviewWindow != null && appOverviewWindow?.isShowing() == true){
            appOverviewWindow?.dismiss()
//            return
        }
        if(dockContext.type == TYPE_APP){
            dockContext.app ?.let { appData ->
                try {
                    if(appData?.linuxInfo != null){
                        val intent = Intent(Intent.ACTION_VIEW)
                        intent.setDataAndType(Uri.EMPTY, "application/vnd.desktop")
                        val linuxInfo = appData.linuxInfo
                        intent.putExtra("openParams", linuxInfo?.name + "###" + linuxInfo?.path  )
                        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        context.startActivity(intent)
                    } else {
                        val intent = Intent()
                        intent.component = appData?.componentName
                        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        LaunchUtils.launch(context, intent)
                    }
                } catch (e: ActivityNotFoundException) {
                }
            }
        } else if(dockContext.taskInfo == null){
            when(dockContext.name){
                resources.getString(R.string.dock_settings) ->{
                    // Settings$TextReadingSettingsActivity 的 action
                    SettingsLauncher.open(context, Intent(TEXT_READING_ACTION))
                }
                resources.getString(R.string.close_overview) ->{
                    appOverviewWindow?.dismiss()
                }
            }
        } else {
            onItemClick(dockContext.name, dockContext.taskInfo!!)
        }

    }

    inner class GlobalSearchRecevier : BroadcastReceiver(){
        override fun onReceive(context: Context?, intent: Intent?) {
            Log.d(TAG, "onReceive() called with: context = ${context?.packageName}, intent = $intent")

            if(SYSTEM_ALL_APP_ACTION != intent?.action){
                return
            }
            Log.d(TAG, "onReceive    ${this} : ${this@DockAppsLayout}" +
                    "  $appOverviewWindow ${appOverviewWindow?.isShowing()}")
//            if(appOverviewWindow == null){
                makeOverviewWinow()
//            }


            if(appOverviewWindow?.isShowing() == true){
                appOverviewWindow?.dismiss()
            } else {
                appOverviewWindow?.showPopupWindow()
            }
        }
    }

    override fun onItemClick(action: String?, taskInfo: TaskInfo) {
        if(!ACTION_DOCK_OVERVIEW.equals(taskInfo.action)) {
            if(appOverviewWindow != null && appOverviewWindow?.isShowing() == true){
                appOverviewWindow?.dismiss()
                return
            }
        }
        if (!ACTION_SHOW_RECENTS.equals(taskInfo.action) &&
            HostDesktopMode.dismissRecentsOverviewIfActive()
        ) {
            // 概览态点击 Dock 非 Recents 图标：先退出概览，等转场落稳后再继续执行原操作；
            // 若点击的是运行中应用图标，按切到前台(show)处理而非最小化。
            val effectiveAction =
                if (action == resources.getString(R.string.minimize)) {
                    resources.getString(R.string.show)
                } else {
                    action
                }
            postDelayed({ performItemClick(effectiveAction, taskInfo) }, 120L)
            return
        }
        performItemClick(action, taskInfo)
    }

    private fun performItemClick(action: String?, taskInfo: TaskInfo) {
        when(action){
            resources.getString(R.string.exit) ->{
                activityManager.moveTaskToBack(false, taskInfo.id)
            }
            resources.getString(R.string.open) ->{
                if(ACTION_DOCK_OVERVIEW.equals(taskInfo.action)) {
//                    context.sendBroadcast(Intent(action))
                    showAppsOverview()
//                    overviewProvider?.provideAppsWithFilterSync(TYPE_ALL, null)
                }else if(ACTION_OPEN_TRASH.equals(taskInfo.action)){
                    openTrash()
                }else if(ACTION_SHOW_RECENTS.equals(taskInfo.action)){
                    showRecents()
                }else if(!TextUtils.isEmpty(taskInfo.packageName) && taskInfo.launchIntent != null){
                    val launchIntent = taskInfo.launchIntent
                    launchIntent?.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    LaunchUtils.launch(context, launchIntent!!, taskInfo)
                }
            }
            resources.getString(R.string.empty_trash) ->{
                emptyTrash()
            }
            resources.getString(R.string.show) ->{
                // Android 17: 恢复桌面任务必须走 Shell 的 showDesktopApp，
                // 否则 MinimizedDesk 里的任务用 moveTaskToFront 无法反最小化。
                if (!HostDesktopMode.showTask(taskInfo.id)) {
                    activityManager.moveTaskToFront(
                        taskInfo.id,
                        ActivityManager.MOVE_TASK_NO_USER_ACTION
                    )
                }
            }
            resources.getString(R.string.minimize) ->{
                Log.d(TAG, "onItemClick() called with: action = $action, taskInfo = $taskInfo")
                // 与标题栏最小化一致：reparent 到 MinimizedDesk + 最小化动画
                if (!HostDesktopMode.minimizeTask(taskInfo.id)) {
                    activityManager.moveTaskToBack(true, taskInfo.id)
                }
            }
            resources.getString(R.string.pin) ->{
                dockProvider.pin(taskInfo)
            }
            resources.getString(R.string.unpin) ->{
                dockProvider.unpin(taskInfo)
            }
            resources.getString(R.string.compatible_set) ->{
                val packageManager: PackageManager = context.packageManager
                try {
                    val label =
                        packageManager.getApplicationLabel(
                            packageManager.getApplicationInfo(
                                taskInfo.packageName!!,
                                PackageManager.GET_META_DATA
                            ),
                        )
                    AppUtils.toConpatiblePage(context, taskInfo.packageName, label.toString())
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            resources.getString(R.string.dock_settings) ->{
                SettingsLauncher.open(context, Intent(TEXT_READING_ACTION))
            }
            resources.getString(R.string.todesk) ->{
                val inte = Intent(ACTION_SHORT_CUT)
                inte.putExtra("packageName", taskInfo.packageName!!)
                inte.putExtra("appName", taskInfo.program!!)
                inte.setPackage("com.android.launcher3")
                context.sendBroadcast(inte)
            }
        }
    }

    private fun showAppsOverview() {
        makeOverviewWinow()
        if(appOverviewWindow?.isShowing() != true){
            // Filter the cached list locally instead of issuing a full reload on every
            // open; install/uninstall broadcasts trigger the expensive reload path.
            overviewProvider?.provideAppsWithFilterAsync(TYPE_ALL, null)
            appOverviewWindow?.updateAppList(overviewApps)
            appOverviewWindow?.showPopupWindow()
            if (dockAppAdapter?.getTopTaskId() != -1){
                launcherResumeFlag = true
//                val runningTasks = activityManager?.getRunningTasks(MAX_RUNNING_TASKS)
//                if (runningTasks != null) {
//                    for (runningTask in runningTasks){
//                        if(dockProvider?.isLauncher(context, runningTask.topActivity) == true){
//                            activityManager?.moveTaskToFront( runningTask.taskId, ActivityManager.MOVE_TASK_NO_USER_ACTION)
//                        }
//                    }
//                }
            }
            status?.visibility = View.GONE
        } else{
            appOverviewWindow?.dismiss()
        }
    }

    fun makeOverviewWinow() {
        if(appOverviewWindow == null){
            appOverviewWindow = AbsTopPopWindow.Builder(context, MATCH_PARENT, MATCH_PARENT,
                R.layout.layout_all_app_overview)
                .gravity(Gravity.START or Gravity.TOP)
                .locate(WINDOW_PADDING, WINDOW_PADDING)
                .elevation(0)
                .provider(null)
                .paramType(TYPE_SEARCH_BAR)
                .build(AbsTopPopWindow.WindowType.Overview) as AppOverviewWindow
            appOverviewWindow?.dockScaleFactor = dockScaleFactor
            appOverviewWindow?.displayId = display?.displayId
                ?: context.display?.displayId
                ?: Display.DEFAULT_DISPLAY
            appOverviewWindow?.updateAppList(overviewApps)
            appOverviewWindow?.dismissListener = object : AbsTopPopWindow.WindowDismissListener{
                override fun onWindowDismiss() {
                    status?.visibility = View.VISIBLE
//                    val runningTasks = activityManager?.getRunningTasks(MAX_RUNNING_TASKS)
//                    if (runningTasks != null && launcherResumeFlag == true) {
//                        for (runningTask in runningTasks){
//                            if(dockProvider?.isLauncher(context, runningTask.topActivity) == true){
//                                activityManager.moveTaskToBack(true, runningTask.taskId)
//                            }
//                        }
//                    }
                    launcherResumeFlag = false
                }
            }
            appOverviewWindow?.appProvider = overviewProvider
            appOverviewWindow?.dockProvider = dockProvider
        } else {
            appOverviewWindow?.dockScaleFactor = dockScaleFactor
            appOverviewWindow?.displayId = display?.displayId
                ?: context.display?.displayId
                ?: Display.DEFAULT_DISPLAY
            appOverviewWindow?.updateAppList(overviewApps)
        }
    }

    override fun onAppListUpdated(list: List<AppData>) {
        if (sameAppList(overviewApps, list)) {
            return
        }
        overviewApps.clear()
        overviewApps.addAll(list)
        dockProvider.mayFillPersistTaskInfo()
        appOverviewWindow?.updateAppList(overviewApps)
        dockAppAdapter?.notifyDataSetChangedWapper()
        Log.d(TAG, "onAppListUpdated() $dockAppAdapter overviewApps:$overviewApps : list = $list $dockAppAdapter")
    }

    override fun onUninstall(packageName: String) {
        dockProvider.unpin(packageName)
        overviewProvider?.provideAppsWithFilterAsync(TYPE_ALL, null)
        overviewProvider?.reload()
//        dockProvider.updateUninstall(packageName)
    }

    override fun onInstall(packageName: String?) {
        Log.d(TAG, "onInstall() packageName=$packageName")
        overviewProvider?.reload()
    }

    /** fde_ctrl 后台 rescan 后广播的 Linux 应用列表变化：重新拉取内存快照。
     *  reload 全链路带 token 代际与 sameAppList 短路，列表未变时不会刷新 UI。 */
    fun onLinuxAppsChanged() {
        Log.d(TAG, "onLinuxAppsChanged()")
        overviewProvider?.reload()
    }

    fun dimissWindow() {
        AbsTopPopWindow.dissmissWindow(appOverviewWindow)
    }

    fun onDestroy() {
        Log.d(TAG, "$this onDestroy() $globalSearchRecevier")
        dismissTaskPreview()
        appOverviewWindow?.dismiss()
        globalSearchRecevier?.also { receiver ->
            context.unregisterReceiver(receiver)
            globalSearchRecevier = null
        }
        accessibilityManager?.let { acm ->
            acm.unregisterSystemAction(GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS)
        }
    }

}
