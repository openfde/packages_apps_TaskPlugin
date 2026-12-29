package com.fde.taskplugin.adapter

import android.app.ActivityManager
import android.app.ActivityManager.RunningTaskInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.core.view.postDelayed
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.Adapter
import com.fde.taskplugin.GlobalSystemUIContext
import com.fde.taskplugin.R
import com.fde.taskplugin.TaskInfo
import com.fde.taskplugin.TaskInfo.Companion.PLATFORM_TYPE_X11
import com.fde.taskplugin.TaskInfo.Companion.STATE_RUNNING
import com.fde.taskplugin.TaskInfo.Companion.STATE_TOP
import com.fde.taskplugin.TaskInfo.Companion.STATE_UNFEFINED
import com.fde.taskplugin.provider.DockAppsProvider.Companion.ACTION_DOCK_OVERVIEW
import com.fde.taskplugin.provider.DockAppsProvider.Companion.ACTION_OPEN_TRASH
import com.fde.taskplugin.provider.DockAppsProvider.Companion.ACTION_SHOW_RECENTS
import com.fde.taskplugin.provider.DockAppsProvider.Companion.MAX_RUNNING_TASKS
import com.fde.taskplugin.utils.AppUtils
import com.fde.taskplugin.utils.HostDesktopMode
import com.fde.taskplugin.utils.IconNormalizer
import com.fde.taskplugin.utils.ImageUtils
import com.fde.taskplugin.utils.Utils
import com.fde.taskplugin.view.AbsTopPopWindow
import com.bumptech.glide.Glide
import com.fde.taskplugin.data.DockContext
import com.fde.taskplugin.utils.SPUtils
import com.fde.taskplugin.view.DockAppsLayout
import com.fde.taskplugin.view.DockContextWindow
import com.fde.taskplugin.view.DockIconView
import com.fde.taskplugin.view.LoadedDockContextRecycleView.Companion.TYPE_ACTION
import com.fde.taskplugin.view.LoadedDockContextRecycleView.Companion.TYPE_APP
import com.fde.taskplugin.view.LoadedDockContextRecycleView.Companion.TYPE_NAME
import com.fde.taskplugin.view.DockIconView.Companion.RELEASE_DURATION
import com.fde.taskplugin.utils.DocumentsUiHelper
import android.provider.Settings


class DockAppAdapter(private val context: Context) :
    Adapter<DockAppAdapter.ViewHolder>() {
    var dockScaleFactor: Float = 1.0f
    private val TAG: String = "DockAppAdapter"
    private val apps: MutableList<TaskInfo> = ArrayList()
    // setData() 的暂存。apps 只会在 dispatchDataDiff() 开头被 syncPendingData()
    // 更新并紧跟通知派发，保证“数据变更”与“通知”对 RecyclerView 是原子的。
    private var pendingTasks: List<TaskInfo>? = null
    private var systemUIActivityManager: ActivityManager
    private val packageManager: PackageManager
    private var topTaskId = -1
    private var topTaskInfo :TaskInfo ?= null
    private var contextWindow : DockContextWindow ?= null
    var listener: DockItemClickListener ?= null
    var dockAppLayout: DockAppsLayout ? = null
    var animating : Boolean ?= null
    // 上一次已提交给 RecyclerView 的数据快照，用于做增量更新（增删/移动/内容变化）。
    private var boundApps: MutableList<TaskInfo> = ArrayList()
    private var boundSignatures: List<String> = ArrayList()

    companion object {
        private const val TAG = "DockAppAdapter"
        const val CONTEXT_WINDOW_PADDING_X = 0
        const val CONTEXT_WINDOW_PADDING_Y = 0
    }

    init {
        systemUIActivityManager =
            context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        packageManager = context.packageManager
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val dockAppsLayout = LayoutInflater.from(context)
            .inflate(R.layout.dock_app_item, parent, false) as ViewGroup
        return ViewHolder(dockAppsLayout)
    }

    override fun getItemCount(): Int {
        return apps.size
    }

    fun getItem(position: Int): TaskInfo? = apps.getOrNull(position)

    private fun updateIconPath(info: TaskInfo) {
        val app = info.packageName
        if(!TextUtils.isEmpty(info.linuxInfo?.iconPath)){
            if(TextUtils.isEmpty(SPUtils.getAppIconPath(app))){
                SPUtils.putIconPath(app, info.linuxInfo?.iconPath)
            }
        }
    }

   

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val app = apps[position]
        val currentItemKey = itemKey(app)
        if (holder.boundItemKey != null && holder.boundItemKey != currentItemKey) {
            (holder.iconIV as? DockIconView)?.resetScaleAnimation()
        }
        holder.boundItemKey = currentItemKey
        val info = app.linuxInfo
        Log.d("DockIconDbg", "bind pkg=${app.packageName} platform=${app.platformType}"
                + " appIcon=${app.icon} info=${info != null} iconPath=${info?.iconPath}"
                + " iconType=${info?.iconType}")
        var loadMsg: String? = null
        Glide.with(GlobalSystemUIContext.getContext()!!).clear(holder.iconIV) 
        if(ACTION_OPEN_TRASH.equals(app.action)){
            holder.iconIV.setIconDrawable(
                app.icon ?: context.getDrawable(R.drawable.icon_trash),
                "dock:trash"
            )
            loadMsg = "load TRASH"
        } else if(ACTION_SHOW_RECENTS.equals(app.action)){
            holder.iconIV.setIconDrawable(
                app.icon ?: context.getDrawable(R.drawable.icon_recents),
                "dock:recents"
            )
            loadMsg = "load RECENTS"
        } else if(app.program.equals("Apps")){
            holder.iconIV.setIconDrawable(
                context.getDrawable(R.drawable.icon_menu),
                "dock:menu"
            )
            loadMsg = "load ICON_MENU"
        } else if( !app.isLinux()){
            try {
                val appIcon = packageManager.getApplicationIcon(app.packageName)
                holder.iconIV.setIconDrawable(appIcon, "android:${app.packageName}")
                loadMsg = "load ANDROID"
            } catch (e: Exception) {
                loadMsg = "load ANDROID ${e.message}"
                e.printStackTrace()
            }
        } else if(app.icon != null && app.platformType == PLATFORM_TYPE_X11) {
            // X11 运行中窗口：优先用 TaskInfo.icon（DockAppsProvider 从窗口的
            // taskDescription.icon 写入的真实程序图标）。放在 iconPath 分支之前，
            // 否则会被"按窗口标题匹配应用列表"得到的 png/svg 路径覆盖/丢失。
            holder.iconIV.setImageDrawable(app.icon)
            loadMsg = "load X11 TASK ICON"
        } else if(info != null && info.iconType.equals(ImageUtils.SURFFIX_PNG)){
            val iconPath = "${Utils.linuxRootPath}${info.iconPath}"
            Log.d(TAG, "Glide with png: $iconPath")
            updateIconPath(app)
            Glide.with(GlobalSystemUIContext.getContext()!!)
                .load(iconPath)
                .dontTransform()
                .override(IconNormalizer.CANONICAL_SIZE, IconNormalizer.CANONICAL_SIZE)
                .placeholder(context.getDrawable(R.drawable.icon_menu))
                .into(holder.iconIV)
            loadMsg = "load LINUX PNG"
        } else if(info?.iconType == ImageUtils.SURFFIX_SVG || info?.iconType == ImageUtils.SURFFIX_SVGZ){
            val iconPath = "${Utils.linuxRootPath}${info?.iconPath}"
            Log.d(TAG, "Glide with svg: $iconPath")
            updateIconPath(app)
            val cacheKey = "linux-svg:$iconPath"
            val cached = IconNormalizer.getCachedDrawable(context, cacheKey)
            if (cached != null) {
                holder.iconIV.setIconDrawable(cached, cacheKey)
            } else {
                val svgDrawable = ImageUtils.getSVGDrawable(
                    iconPath,
                    context
                )
                Log.d(TAG, "onBindViewHolder: $svgDrawable")
                holder.iconIV.setIconDrawable(svgDrawable, cacheKey)
            }
            loadMsg = "load LINUX SVG"
        } else if(app.icon != null){
            holder.iconIV.setIconDrawable(app.icon, "drawable:${app.packageName}:${app.program}")
            loadMsg = "load ICON DRAWABLE"
        } else if(app.isLinux()){
            val appIconPath = "${Utils.linuxRootPath}${SPUtils.getAppIconPath(app.packageName)}"
            Glide.with(GlobalSystemUIContext.getContext()!!)
                .load(appIconPath)
                .dontTransform()
                .override(IconNormalizer.CANONICAL_SIZE, IconNormalizer.CANONICAL_SIZE)
                .placeholder(context.getDrawable(R.drawable.icon_menu))
                .into(holder.iconIV);
            loadMsg = "load LINUX SP path:$appIconPath"
        }
        Log.d(TAG, "onBindViewHolder: ${app.program}  ${app.packageName} ${info != null && info.iconType.equals(ImageUtils.SURFFIX_PNG)} loadMsg={$loadMsg}")

        if(app.getState() == STATE_UNFEFINED){
            holder.viewStatus.background = null
        } else if (app.getState() == STATE_TOP){
            holder.viewStatus.setBackgroundResource(R.drawable.dock_app_select)
        } else if (app.getState() == STATE_RUNNING){
            holder.viewStatus.setBackgroundResource(R.drawable.dock_app_unselect)
        }
        holder.x11Iv.visibility = if(app.platformType == PLATFORM_TYPE_X11) View.VISIBLE else View.GONE

        // --- 无障碍 / 自动化 ---
        // 所有 dock item 的 id 都是 app_ll，必须靠 contentDescription 区分是哪个应用
        holder.appll.contentDescription = app.program.ifBlank { app.packageName }
        // 前台应用 -> selected=true，可用 element.get_attribute("selected") 断言
        holder.appll.isSelected = app.getState() == STATE_TOP
        // 运行态 -> checkable/checked（含前台），Appium 读 checked
        val running = app.getState() != STATE_UNFEFINED
        holder.appll.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.isCheckable = true
                info.isChecked = running
            }
        }
        // 装饰性节点不暴露，避免和父节点重复或把父节点拆开
        holder.iconIV.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        holder.viewStatus.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        holder.x11Iv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO

        if(app.id == 0){
            holder.appll.tooltipText = app.program
        } else {
            holder.appll.tooltipText = null
        }
        holder.appll.setOnClickListener{
            handleDockItemClick(app, holder.appll)
        }
        holder.iconIV.setOnClickListener{
            Log.d(TAG, "iconIV click ${holder.iconIV}")
            animating = true
            handleDockItemClick(app, holder.iconIV)
            holder.iconIV.postDelayed( RELEASE_DURATION, {
                animating = false
            })
        }
//        holder.appll.setOnHoverListener { v, event ->
//            Log.d(TAG, "appll hover : _ = $v, event = $event")
//            when (event.action) {
//                MotionEvent.ACTION_HOVER_ENTER ->
//                    dockAppLayout?.onDockItemHover(app, holder.appll, true)
//                MotionEvent.ACTION_HOVER_EXIT ->
//                    dockAppLayout?.onDockItemHover(app, holder.appll, false)
//            }
//            false
//        }
        // DockIconView is clickable, so View.onHoverEvent() consumes hover events and they never
        // bubble up to appll. Attach the same listener to the icon as well.
        holder.iconIV.setOnHoverListener { v, event ->
            if (event.action == MotionEvent.ACTION_HOVER_ENTER
                || event.action == MotionEvent.ACTION_HOVER_EXIT) {
                Log.d(
                    TAG,
                    "icon hover action=${MotionEvent.actionToString(event.action)}" +
                            " app=${app.program} id=${app.id} state=${app.getState()}" +
                            " raw=(${event.rawX},${event.rawY})"
                )
            }
            when (event.action) {
                MotionEvent.ACTION_HOVER_ENTER ->
                    dockAppLayout?.onDockItemHover(app, holder.appll, true)
                MotionEvent.ACTION_HOVER_EXIT ->
                    dockAppLayout?.onDockItemHover(app, holder.appll, false)
            }
            false
        }
        holder.appll.setOnContextClickListener { v->
            dockAppLayout?.dismissTaskPreview()
            // 最近任务图标不需要右键菜单
            if (ACTION_SHOW_RECENTS.equals(app.action)) {
                return@setOnContextClickListener true
            }
            if (HostDesktopMode.dismissRecentsOverviewIfActive()) {
                // 概览态右键点击 Dock 图标：先退出概览，再弹出右键菜单。
                v.postDelayed({ makeListContexWindow(app, v) }, 120L)
                return@setOnContextClickListener true
            }
            if(!ACTION_DOCK_OVERVIEW.equals(app.action)) {
//                makeAndFillContextWindow(app, v)
            }
            makeListContexWindow(app, v)
            true
        }

        val layoutParams = holder.iconIV.layoutParams as FrameLayout.LayoutParams
        val dimensionPixelSize = context.resources.getDimensionPixelSize(R.dimen.dock_icon_width)
        // 图标始终按“实际生效的缩放”等比缩放。这里不要再对 scale<0.8 额外减 6px：
        // 那会让 0.8 附近出现一个突变（0.79 -> 27px，0.80 -> 34px），dock 宽度变化时
        // 图标尺寸会突然跳一档。
        val iconSize = (dimensionPixelSize * dockScaleFactor + 0.5f).toInt().coerceAtLeast(1)
        layoutParams.width = iconSize
        layoutParams.height = iconSize
        holder.iconIV?.layoutParams = layoutParams

        val layoutParamsBadge = holder.x11Iv.layoutParams as FrameLayout.LayoutParams
        val dimensionPixelSizeBadge = context.resources.getDimensionPixelSize(R.dimen.dock_badge_width)
        val badgeSize = (dimensionPixelSizeBadge * dockScaleFactor + 0.5f).toInt()
        layoutParamsBadge.width = badgeSize
        layoutParamsBadge.height = badgeSize
        holder.x11Iv?.layoutParams = layoutParamsBadge

        var factor: Float = 1.0f
//        if(dockScaleFactor > 0.8f){
        factor = dockScaleFactor
//        }
        val layoutParamsStatus = holder.viewStatus.layoutParams as FrameLayout.LayoutParams
        val dimensionPixelSizeStatus = context.resources.getDimensionPixelSize(R.dimen.dock_status_margin)
        val statusSize = (dimensionPixelSizeStatus * factor ).toInt()

        val dimensionPixelSizeStatusWidth = context.resources.getDimensionPixelSize(R.dimen.dock_status_width)
        val statusSizeWidth = (dimensionPixelSizeStatusWidth * factor ).toInt()

        layoutParamsStatus.bottomMargin = statusSize
        layoutParamsStatus.width = statusSizeWidth
        holder.viewStatus?.layoutParams = layoutParamsStatus

    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        holder.boundItemKey = null
        (holder.iconIV as? DockIconView)?.resetScaleAnimation()
    }

    public fun makeListContexWindow(
        taskInfo: TaskInfo,
        v: View
    ) {
        val location = IntArray(2)
        v.getLocationOnScreen(location)
        val x = location[0]
        makeListContexWindow(taskInfo, x, v )
    }

    public fun makeListContexWindow(
        app: TaskInfo,
        x: Int, anchorView: View?
    ) {
        val width = context.resources.getDimension(R.dimen.dock_context_width_expand).toInt()
        var achorWidth: Int = if (anchorView == null) 0 else anchorView.width / 2
        val paddingX = x - width/2 + achorWidth

        if(contextWindow != null && contextWindow?.isShowing() == true){
            contextWindow?.dismiss()
        }
        contextWindow =  AbsTopPopWindow.Builder(context, WRAP_CONTENT, WRAP_CONTENT, R.layout.dock_context_layout)
            .gravity(Gravity.BOTTOM or Gravity.LEFT)
            .locate( paddingX , 0)
            .build(AbsTopPopWindow.WindowType.DockContext) as DockContextWindow
        if(anchorView != null){
            contextWindow?.enterView = anchorView
        }
        contextWindow?.showPopupWindow()
        Utils.setBackgroundBlurRadius(contextWindow?.getContentView()?.findViewById(R.id.root_blur), 40, 8f)
//        contextWindow?.dismissListener = object : AbsTopPopWindow.WindowDismissListener {
//            override fun onWindowDismiss() {
//
//            }
//        }
        contextWindow?.listener = listener
        contextWindow?.divider = -1
        contextWindow?.setData(createContextActionList(app),
            ACTION_DOCK_OVERVIEW.equals(app.action))
    }

    public fun makeListContextWindowAt(
        x: Int, anchorView: View?
    ) {
        val width = context.resources.getDimension(R.dimen.dock_context_width_small).toInt()
        var achorWidth: Int = if (anchorView == null) 0 else anchorView.width / 2
        val paddingX = x - width/2 + achorWidth

        if(contextWindow != null && contextWindow?.isShowing() == true){
            contextWindow?.dismiss()
        }
        contextWindow =  AbsTopPopWindow.Builder(context, WRAP_CONTENT, WRAP_CONTENT, R.layout.dock_context_layout)
            .gravity(Gravity.BOTTOM or Gravity.LEFT)
            .locate( paddingX , 0)
            .build(AbsTopPopWindow.WindowType.DockContext) as DockContextWindow
        if(anchorView != null){
            contextWindow?.enterView = anchorView
        }
        contextWindow?.showPopupWindow()
        Utils.setBackgroundBlurRadius(contextWindow?.getContentView()?.findViewById(R.id.root_blur), 40, 8f)
        contextWindow?.listener = listener
        val list: MutableList<DockContext> =ArrayList()
        list.add(DockContext(context.resources.getString(R.string.dock_settings),
            TYPE_NAME, context.resources.getString(R.string.dock_settings), null, null))
        contextWindow?.divider = -1
        contextWindow?.setData(list)
        Log.d(TAG, "makeListContextWindowAt() called with: x = $x, anchorView = $anchorView")
    }


    private fun createContextActionList(taskInfo: TaskInfo) : MutableList<DockContext>{
        val list: MutableList<DockContext> =ArrayList()

        // 回收站固定图标：只有"打开"和"清空"
        if (ACTION_OPEN_TRASH.equals(taskInfo.action)) {
            list.add(DockContext(context.resources.getString(R.string.open),
                TYPE_NAME, context.resources.getString(R.string.open), null, taskInfo))
            list.add(DockContext(context.resources.getString(R.string.empty_trash),
                TYPE_NAME, context.resources.getString(R.string.empty_trash), null, taskInfo))
            return list
        }

        val isOverView = ACTION_DOCK_OVERVIEW.equals(taskInfo.action)
        val showing = isShowing(taskInfo.id)
        val persist = taskInfo.isPersist()
        val running = taskInfo.isRunning()
        val top = taskInfo.isTop()
        val linux = taskInfo.isLinux()

        if(isOverView){

            dockAppLayout?.overviewApps?.forEach { app ->
                val dockApp = DockContext(null, TYPE_APP, app.name, app, taskInfo)
                list.add(dockApp)
            }
            val overviewShowing = dockAppLayout?.appOverviewWindow?.isShowing()
            val dockSetting = DockContext(context.resources.getString(R.string.dock_settings),
                TYPE_NAME, context.resources.getString(R.string.dock_settings), null, taskInfo)
            if(overviewShowing == true){
                val overviewClose = DockContext(ACTION_DOCK_OVERVIEW, TYPE_ACTION, context.resources.getString(R.string.close_overview), null, taskInfo)
                list.add(overviewClose)
            } else {
                val overviewOpen = DockContext(ACTION_DOCK_OVERVIEW, TYPE_ACTION, context.resources.getString(R.string.open), null, taskInfo)
                list.add(overviewOpen)
            }
            list.add(dockSetting)
        } else {
            when {
                !running ->
                    list.add(DockContext(context.resources.getString(R.string.open),
                        TYPE_NAME, context.resources.getString(R.string.open), null, taskInfo))
                top->
                    list.add(DockContext(context.resources.getString(R.string.minimize),
                        TYPE_NAME, context.resources.getString(R.string.minimize), null, taskInfo))
                showing ->
                    list.add(DockContext(context.resources.getString(R.string.show),
                        TYPE_NAME, context.resources.getString(R.string.show), null, taskInfo))
                else ->
                    list.add(DockContext(context.resources.getString(R.string.show),
                        TYPE_NAME, context.resources.getString(R.string.show), null, taskInfo))
            }

            list.add(DockContext(context.resources.getString(R.string.compatible_set),
                TYPE_NAME, context.resources.getString(R.string.compatible_set), null, taskInfo))

            if (persist)
                list.add(DockContext(context.resources.getString(R.string.unpin),
                    TYPE_NAME, context.resources.getString(R.string.unpin), null, taskInfo))
            else
                list.add(DockContext(context.resources.getString(R.string.pin),
                    TYPE_NAME, context.resources.getString(R.string.pin), null, taskInfo))

            list.add(DockContext(context.resources.getString(R.string.dock_settings),
                TYPE_NAME, context.resources.getString(R.string.dock_settings), null, taskInfo))

            list.add(DockContext(context.resources.getString(R.string.todesk),
                TYPE_NAME, context.resources.getString(R.string.todesk), null, taskInfo, !linux))

            if(running){
                contextWindow?.divider = list.size
                list.add(DockContext(context.resources.getString(R.string.exit),
                    TYPE_NAME, context.resources.getString(R.string.exit), null, taskInfo))
            }
        }
        return list
    }

    private fun makeAndFillContextWindow(app: TaskInfo, v: View) {
        val width = context.resources.getDimension(R.dimen.dock_context_width_expand).toInt()
        val location = IntArray(2)
        v.getLocationOnScreen(location)
        val x = location[0]
        val paddingX = x + 3 - width/2 + v.width/2
        val showing = isShowing(app.id)
        val persist = app.isPersist()
        val running = app.isRunning()
        val top = app.isTop()
        if (contextWindow == null){
            contextWindow =  AbsTopPopWindow.Builder(context, WRAP_CONTENT, WRAP_CONTENT, R.layout.dock_app_context)
                .gravity(Gravity.BOTTOM or Gravity.LEFT)
                .locate( paddingX - 16 , CONTEXT_WINDOW_PADDING_Y)
                .build(AbsTopPopWindow.WindowType.Default) as DockContextWindow
            contextWindow?.showPopupWindow()
            Utils.setBackgroundBlurRadius(contextWindow?.getContentView()?.findViewById(R.id.root_blur), 40, 8f)
        } else {
            if(contextWindow?.isShowing() == true && paddingX == contextWindow?.offsetX){
                contextWindow?.dismiss()
            }else if (contextWindow?.isShowing() != true){
                contextWindow?.updateLayoutParams(width, WRAP_CONTENT, paddingX - 16, CONTEXT_WINDOW_PADDING_Y,
                    Gravity.BOTTOM or Gravity.LEFT)
                contextWindow?.showPopupWindow()
                Utils.setBackgroundBlurRadius(contextWindow?.getContentView()?.findViewById(R.id.root_blur), 40, 8f)
            }
        }

        val windowOperator: TextView? = contextWindow?.getContentView()?.findViewById<TextView>(R.id.window_tv)
        val pinOperator: TextView? = contextWindow?.getContentView()?.findViewById<TextView>(R.id.dock_tv)
        val divide: View? = contextWindow?.getContentView()?.findViewById<View>(R.id.divide)
        val exitView: TextView? = contextWindow?.getContentView()?.findViewById<TextView>(R.id.exit_tv)
        val comptView: TextView? = contextWindow?.getContentView()?.findViewById<TextView>(R.id.compat_tv)
        val settingsTv: TextView? = contextWindow?.getContentView()?.findViewById<TextView>(R.id.settings_tv)
        comptView?.visibility = if(app.platformType == TaskInfo.PLATFORM_TYPE_ANDROID) View.VISIBLE else View.GONE
        val desktopTv: TextView? = contextWindow?.getContentView()?.findViewById<TextView>(R.id.todesk_tv)


        exitView?.visibility = if (running) View.VISIBLE else View.GONE
        divide?.visibility = if (running) View.VISIBLE else View.GONE
        windowOperator?.setText(
            when {
                !running -> R.string.open
                top-> R.string.minimize
                showing -> R.string.show
                else -> R.string.show
            }
        )
        pinOperator?.setText(if (persist) R.string.unpin else R.string.pin)

        exitView?.setOnClickListener{
            contextWindow?.dismiss()
            listener?.onItemClick(exitView.text.toString(), app)
        }
        comptView?.setOnClickListener{
            contextWindow?.dismiss()
            try {
                val label =
                    packageManager.getApplicationLabel(
                        packageManager.getApplicationInfo(
                            app.packageName!!,
                            PackageManager.GET_META_DATA
                        ),
                    )
                AppUtils.toConpatiblePage(context, app.packageName, label.toString())
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        pinOperator?.setOnClickListener{
            contextWindow?.dismiss()
            listener?.onItemClick(pinOperator.text.toString(), app)
        }
        windowOperator?.setOnClickListener{
            contextWindow?.dismiss()
            if (windowOperator.text == context.resources.getString(R.string.minimize)) {
                reportMinimizeTarget(app, v)
            }
            listener?.onItemClick(windowOperator.text.toString(), app)
        }
        settingsTv?.setOnClickListener {
            contextWindow?.dismiss()
            listener?.onItemClick(settingsTv.text.toString(), app)
        }
        desktopTv?.setOnClickListener {
            contextWindow?.dismiss()
            listener?.onItemClick(desktopTv?.text.toString(), app)
        }
    }

    /**
     * 点击 dock 图标最小化时，把图标当前位置作为一次性动画目标传给 Shell。
     * 标题栏最小化则使用 [DockAppsLayout] 周期性上报的包名/位置缓存。
     */
    private fun reportMinimizeTarget(app: TaskInfo, anchor: View) {
        if (app.id == TaskInfo.ID_UNDEFINED) {
            return
        }
        val icon = anchor.findViewById<View>(R.id.app_icon_iv) ?: anchor
        if (!icon.isShown) {
            return
        }
        val bounds = Utils.getScaledBoundsOnScreen(icon)
        if (bounds.isEmpty) {
            return
        }
        HostDesktopMode.setMinimizeAnimationTarget(app.id, bounds)
    }

    private fun handleDockItemClick(app: TaskInfo, anchor: View) {
        contextWindow?.dismiss()
        dockAppLayout?.dismissTaskPreview()
        if (app.id == 0) {
            listener?.onItemClick(context.resources.getString(R.string.open), app)
        } else if (!isFocusedTask(app.id)) {
            // 桌面模式下多个窗口可以同时可见，非焦点窗口点击后应置顶/恢复而不是最小化。
            listener?.onItemClick(context.resources.getString(R.string.show), app)
        } else {
            reportMinimizeTarget(app, anchor)
            listener?.onItemClick(context.resources.getString(R.string.minimize), app)
        }
    }

    private fun isFocusedTask(id: Int): Boolean {
        val runningTasks = systemUIActivityManager.getRunningTasks(MAX_RUNNING_TASKS)
        for (task in runningTasks) {
            if (task.taskId == id) {
                return task.isFocused
            }
        }
        return false
    }

    private fun isShowing(id: Int): Boolean {
        val runningTasks = systemUIActivityManager.getRunningTasks(MAX_RUNNING_TASKS)
        var runningTask: RunningTaskInfo? = null
        for (task in runningTasks) {
            if (task.taskId == id) {
                runningTask = task
                break
            }
        }
        return runningTask?.isVisible ?: false
    }

    fun notifyDataSetChangedWapper() {
//        Log.d(TAG, "notifyDataSetChangedWapper() called")
//        val runningTasks = systemUIActivityManager.getRunningTasks(MAX_RUNNING_TASKS)
//        for (task in runningTasks) {
//            val label = task.taskDescription?.label
//            val taskPackageName = getRunningTaskInfoPackageName(task)
//            Log.d(TAG, "notifyDataSetChangedWapper: label:$label taskPackageName:$taskPackageName")
//        }
        val layout = dockAppLayout
        if(animating == true && layout != null){
            // 此时数据只进了 pending、apps 未动，动画期间无论发生多少次布局，
            // RecyclerView 看到的都是上一次已通知的快照；重试会带着最新 pending
            // 走 dispatchDataDiff()，不存在“数据已变、通知未发”的窗口。
            layout.post {
                notifyDataSetChangedWapper()
            }
        } else {
            dispatchDataDiff()
        }
    }

    /**
     * 强制刷新某个包对应的 dock 图标，不依赖增量 diff 的 changed 判定。
     *
     * 任务关闭后 TaskInfo 的 id/state 会被复位（DockAppsLayout.removeTask ->
     * TaskInfo.finshTask），但打开态下划线是 onBindViewHolder 写入 status_v 的
     * 背景资源，只有重新 bind 才会清除。notifyDataSetChangedWapper() 走签名
     * diff，且在 animating 时只 post 重试，本次刷新可能整体丢失，图标就会一直
     * 保留“打开中”指示（issue #507）。这里先派发一次 diff 处理增删/位移，再对
     * 目标 item 强制 notifyItemChanged，保证状态复位后一定重绑。
     */
    fun forceRefreshItem(packageName: String?) {
        dispatchDataDiff()
        val position =
            if (packageName == null) {
                -1
            } else {
                apps.indexOfFirst { TextUtils.equals(it.packageName, packageName) }
            }
        if (position >= 0) {
            notifyItemChanged(position)
        }
    }

    /**
     * 强制所有 dock 图标重绑一次，并同步快照。
     *
     * 用于状态可能已经失配、但签名 diff 判定不出变化的兜底刷新：例如 TaskInfo.id 已
     * 复位成 0、状态却仍停在 RUNNING/TOP 时，图标会一直显示“打开中”（issue #507）。
     *
     * 通过 DiffUtil 原地重绑而非 notifyDataSetChanged()，避免所有 ViewHolder 经由
     * RecycledViewPool 错位复用、把正在执行的点击缩放动画带到其他图标上。
     */
    fun forceRefreshAll() {
        dispatchDataDiff(forceRebindAll = true)
    }

    /**
     * 用 DiffUtil 做增量刷新，只对发生变化的图标派发通知，
     * 这样 RecyclerView 才能跑新增/移除/位移动画，而不是整列表瞬间重刷。
     */
    private fun dispatchDataDiff(forceRebindAll: Boolean = false) {
        // 先把 pending 落到 apps 再算 diff：数据落地与通知派发在同一次主线程调用里
        // 完成，中间不可能插入 RecyclerView 布局。
        syncPendingData()
        val oldApps = boundApps
        val oldSignatures = boundSignatures
        val newApps = ArrayList(apps)
        val newSignatures = newApps.map { signatureOf(it) }
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = oldApps.size

            override fun getNewListSize(): Int = newApps.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                itemKey(oldApps[oldItemPosition]) == itemKey(newApps[newItemPosition])

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                !forceRebindAll && oldSignatures[oldItemPosition] == newSignatures[newItemPosition]
        })
        boundApps = newApps
        boundSignatures = newSignatures
        diff.dispatchUpdatesTo(this)
    }

    private fun itemKey(taskInfo: TaskInfo): String {
        return when (taskInfo.action) {
            ACTION_DOCK_OVERVIEW, ACTION_OPEN_TRASH, ACTION_SHOW_RECENTS -> taskInfo.action!!
            else -> taskInfo.packageName
        }
    }

    private fun signatureOf(taskInfo: TaskInfo): String {
        // 带上实例标识：同一个 key 换成了新的 TaskInfo 实例时必须重新绑定，
        // 否则点击回调里捕获的还是旧实例。
        return "${taskInfo.getState()}|${taskInfo.dockType}|${taskInfo.platformType}" +
                "|${taskInfo.iconPath}|${taskInfo.program}|${taskInfo.icon?.hashCode()}" +
                "|$dockScaleFactor|${System.identityHashCode(taskInfo)}"
    }

    fun getRunningTaskInfoPackageName(runningTaskInfo: RunningTaskInfo): String? {
        return if (runningTaskInfo.baseActivity == null) {
            null
        } else {
            runningTaskInfo.baseActivity!!.packageName
        }
    }


    fun setTopTaskId(info: TaskInfo?) {
        if(info == null){
            topTaskId = -1
//            topTaskInfo?.unTopState()
            topTaskInfo = null
        } else{
            topTaskId = info.id
            info.setState(STATE_TOP, apps)
            topTaskInfo = info
//            Log.d(TAG, "setTopTaskId: package:${info?.packageName}")
//            Log.d(TAG, "setTopTaskId: state:${info?.getState()}")
        }
    }

    /**
     * 只把最新数据存入 pending，不直接改 apps：apps 始终等于上一次已经随通知一起
     * 提交给 RecyclerView 的快照。
     *
     * 背景：旧实现先改 apps 再通知，而 notifyDataSetChangedWapper() 在图标点击
     * 缩放动画（animating）期间会把通知 post 推迟。推迟窗口里 updateNaviWidth()
     * 改窗口宽度/动画帧都会触发一次布局，RecyclerView 读到新的 itemCount 却复用
     * 上一次布局的 holder，抛 “Inconsistency detected. Invalid view holder
     * adapter position”，launcher 进程直接崩溃（boot 期 LINUX_APPS_CHANGED 热更新
     * 广播触发全量 dock 重建撞上该窗口时就是这个堆栈）。改成 pending 后，推迟期间
     * RecyclerView 看到的仍是上一次已通知的快照，任意时刻布局都自洽；动画期间的
     * post 重试也会带着最新 pending 走 dispatchDataDiff()，不再丢刷新（issue #507）。
     */
    fun setData(tasks: MutableList<TaskInfo>) {
//        Log.d(TAG, "setData() called with: tasks = $tasks")
        pendingTasks = ArrayList(tasks)
    }

    /** 把 pending 应用到 apps。只在 dispatchDataDiff() 开头（主线程）调用。 */
    private fun syncPendingData() {
        val pending = pendingTasks ?: return
        apps.clear()
        apps.addAll(pending)
        pendingTasks = null
    }

    fun moveItem(from: Int, to: Int) {
        if (from < 0 || to < 0 || from >= apps.size || to >= apps.size || from == to) {
            return
        }
        val item = apps.removeAt(from)
        apps.add(to, item)
        notifyItemMoved(from, to)
        // 同步快照，避免后续增量刷新重复派发这次移动
        boundApps = ArrayList(apps)
        boundSignatures = apps.map { signatureOf(it) }
    }

    fun reloadActivityManager(context: Context?) {
        systemUIActivityManager =
            context!!.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    }

    fun getTopTaskId(): Int {
        return topTaskId
    }

    /** dock 右键菜单是否正在显示。右键菜单期间不再弹任务预览。 */
    fun isContextWindowShowing(): Boolean {
        return contextWindow?.isShowing() == true
    }

    /** 收起右键菜单窗口（系统 size/density/字体缩放变化时使用）。 */
    fun dismissContextWindow() {
        contextWindow?.dismiss()
        contextWindow = null
    }


    class ViewHolder(viewGroup: ViewGroup) :
        RecyclerView.ViewHolder(viewGroup) {
        val iconIV: DockIconView = viewGroup.findViewById(R.id.app_icon_iv)!!
        val viewStatus: View = viewGroup.findViewById(R.id.status_v)!!
        val appll : FrameLayout = viewGroup.findViewById(R.id.app_ll)!!
        val x11Iv : ImageView = viewGroup.findViewById(R.id.x11_badge)!!
        var boundItemKey: String? = null

    }

    interface DockItemClickListener{
        fun onItemClick(dockContext: DockContext)
        fun onItemClick(action: String?,  taskInfo: TaskInfo)
    }

}
