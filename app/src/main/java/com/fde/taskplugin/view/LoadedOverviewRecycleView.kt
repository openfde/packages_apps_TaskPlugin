package com.fde.taskplugin.view

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.text.TextUtils
import android.util.AttributeSet
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.KeyEvent.KEYCODE_ENTER
import android.view.KeyEvent.KEYCODE_TAB
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.View.DRAG_FLAG_GLOBAL
import android.view.View.OnFocusChangeListener
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fde.taskplugin.GlobalSystemUIContext
import com.fde.taskplugin.R
import com.fde.taskplugin.data.AppData
import com.fde.taskplugin.data.DockContext
import com.fde.taskplugin.utils.AppUtils
import com.fde.taskplugin.utils.IconNormalizer
import com.fde.taskplugin.utils.ImageUtils
import com.fde.taskplugin.utils.LaunchUtils
import com.fde.taskplugin.utils.Utils
import com.bumptech.glide.Glide

class LoadedOverviewRecycleView
@JvmOverloads
constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0,
) : RecyclerView(context, attrs, defStyle) {
    private var appListAdapter: AppListAdapter
    var overviewWindow: AppOverviewWindow ?= null
    var list: MutableList<AppData> ?= null
    private var rowSpacingDecoration: RowSpacingDecoration? = null
    private var tapDownX = -1f
    private var tapDownY = -1f
    private var tapOnBlankCandidate = false

    companion object {
        public const val NUMBER_OF_COLUMNS = 7
        private const val TAG = "LoadedRecycleView"
        const val MIME_APP_LAUNCH = "com.fde.taskplugin/app-launch"
    }

    init {
        val layoutManager = GridLayoutManager(context, NUMBER_OF_COLUMNS)
        setLayoutManager(layoutManager)
        appListAdapter = AppListAdapter(context)
        adapter = appListAdapter
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tapOnBlankCandidate = isPrimaryPointer(ev)
                tapDownX = ev.x
                tapDownY = ev.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (tapOnBlankCandidate) {
                    val slop = ViewConfiguration.get(context).scaledTouchSlop
                    if (Math.abs(ev.x - tapDownX) > slop || Math.abs(ev.y - tapDownY) > slop) {
                        tapOnBlankCandidate = false
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                val candidate = tapOnBlankCandidate
                tapOnBlankCandidate = false
                val handled = super.dispatchTouchEvent(ev)
                if (candidate && !isOnAppClickView(tapDownX, tapDownY)) {
                    overviewWindow?.dismiss()
                }
                return handled
            }
            MotionEvent.ACTION_CANCEL -> {
                tapOnBlankCandidate = false
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun isPrimaryPointer(ev: MotionEvent): Boolean {
        if (ev.isButtonPressed(MotionEvent.BUTTON_SECONDARY) ||
            ev.isButtonPressed(MotionEvent.BUTTON_TERTIARY)) {
            return false
        }
        return true
    }

    private fun isOnAppClickView(x: Float, y: Float): Boolean {
        val item = findChildViewUnder(x, y) ?: return false
        val clickView = item.findViewById<View>(R.id.app_click_view) ?: return false
        val localX = x - item.left
        val localY = y - item.top
        return localX >= clickView.left && localX <= clickView.right &&
                localY >= clickView.top && localY <= clickView.bottom
    }

    fun setData(apps: MutableList<AppData>) {
        this.list = apps
        appListAdapter.setWindow(overviewWindow)
        appListAdapter.setData(apps)
    }

    fun setGridConfig(rowsPerPage: Int, rowSpacingPx: Int) {
        rowSpacingDecoration?.let { removeItemDecoration(it) }
        if (rowsPerPage > 1 && rowSpacingPx > 0) {
            rowSpacingDecoration = RowSpacingDecoration(NUMBER_OF_COLUMNS, rowSpacingPx)
            addItemDecoration(rowSpacingDecoration!!)
        } else {
            rowSpacingDecoration = null
        }
    }

    /**
     * The RecyclerView itself keeps filling the page (paging/scroll behaviour is unchanged); this
     * padding keeps the full-page grid vertically centered inside it while ensuring incomplete
     * pages (last page, filtered result) start their first row at the exact same Y offset.
     */
    fun setGridVerticalPadding(paddingPx: Int) {
        if (paddingTop == paddingPx && paddingBottom == paddingPx) {
            return
        }
        setPadding(paddingLeft, paddingPx, paddingRight, paddingPx)
    }

    private class RowSpacingDecoration(private val columns: Int, private val rowSpacingPx: Int) :
        RecyclerView.ItemDecoration() {
        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State
        ) {
            val position = parent.getChildAdapterPosition(view)
            if (position == NO_POSITION) {
                return
            }
            val itemCount = state.itemCount
            val totalRows = (itemCount + columns - 1) / columns
            val rowIndex = position / columns
            if (rowIndex < totalRows - 1) {
                outRect.bottom = rowSpacingPx
            }
        }
    }


    private class AppListAdapter(private val context: Context) :
        Adapter<AppListAdapter.ViewHolder>() {

        val languageCode = context.getResources().getConfiguration().getLocales().get(0).language;
        private var appOverviewWindow: AppOverviewWindow? = null
        private val apps: MutableList<AppData?> = ArrayList()
        private var contextWindow :AbsTopPopWindow ?= null
        private var contextAnchorPackage: String? = null

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
        ): ViewHolder {
            val appInfoLayout =
                LayoutInflater.from(context).inflate(R.layout.layout_app_info_overview,
                    parent, false)
                        as ViewGroup
            return ViewHolder(appInfoLayout)
        }


        override fun onBindViewHolder(
            holder: ViewHolder,
            position: Int,
        ) {
            val appData = apps[position]
            Glide.with(GlobalSystemUIContext.getContext()).clear(holder.iconIV!!)
            if(appData?.linuxInfo != null){
                val iconPath = "${Utils.linuxRootPath}${appData?.iconPath}"
                Log.d(TAG, "onBindViewHolder() linuxpath=$iconPath")
                if(appData.linuxInfo?.iconType == ImageUtils.SURFFIX_SVG || appData.linuxInfo?.iconType == ImageUtils.SURFFIX_SVGZ){
                    val cacheKey = "overview:linux-svg:$iconPath"
                    val cached = IconNormalizer.getCachedDrawable(context, cacheKey)
                    if (cached != null) {
                        holder.iconIV?.cacheKey = cacheKey
                        holder.iconIV?.setNormalizedDrawable(cached)
                    } else {
                        val svgDrawable = ImageUtils.getSVGDrawable(iconPath, context)
                        holder.iconIV?.setIconDrawable(svgDrawable, cacheKey)
                    }
                } else {
                    holder.iconIV?.setIconDrawable(
                        context.getDrawable(R.drawable.linux_x11),
                        "overview:placeholder:linux_x11"
                    )
                    val cacheKey = "overview:linux-png:$iconPath"
                    holder.iconIV?.cacheKey = cacheKey
                    Glide.with(GlobalSystemUIContext.getContext())
                        .load(iconPath)
                        .dontTransform()
                        .override(IconNormalizer.CANONICAL_SIZE, IconNormalizer.CANONICAL_SIZE)
                        .into(holder.iconIV!!)
                }
                holder.badgeIv?.visibility = VISIBLE
                if ("zh".equals(languageCode) && !TextUtils.isEmpty(appData?.linuxInfo?.zhName)) {
                    holder.nameTV?.text = appData?.linuxInfo?.zhName
                } else {
                    holder.nameTV?.text = appData?.name
                }
            } else {
                holder.nameTV?.text = appData?.name
                val iconKey = "overview:android:${appData?.packageName}:${appData?.componentName}"
                val icon = appData?.icon ?: context.getDrawable(R.drawable.linux_x11)
                holder.iconIV?.setIconDrawable(icon, iconKey)
            }
            holder.clickView?.setOnClickListener{
                if(contextWindow?.isShowing() == true){
                    contextWindow?.dismiss()
                } else {
                    shouldStartApp(appData)
                }
            }
            holder.clickView?.background = null
            holder.clickView?.setOnContextClickListener { v->
                if (appData != null) {
                    makeAndFillContextWindow(appData, v)
                }
                true
            }
            if (appData != null && appData.linuxInfo == null) {
                holder.clickView?.setOnLongClickListener {
                    startDragToLauncher(appData, holder.iconIV)
                    true
                }
            } else {
                holder.clickView?.setOnLongClickListener(null)
            }
            holder.itemView.isFocusable = true
            holder.itemView.isClickable = true
            holder.itemView.isFocusableInTouchMode = true
            if(appOverviewWindow?.focusView == null){
                appOverviewWindow?.focusView = holder.itemView
            }
            holder.itemView.setOnKeyListener { v, keyCode, event ->
                if (appOverviewWindow?.handleOverviewKey(keyCode, event) == true) {
                    return@setOnKeyListener true
                } else if(keyCode == KEYCODE_TAB && event.action == KeyEvent.ACTION_DOWN){
                    return@setOnKeyListener true
                } else if(keyCode == KEYCODE_TAB && event.action == KeyEvent.ACTION_UP) {
                    appOverviewWindow?.searchEt?.requestFocus()
                    return@setOnKeyListener true
                } else if(keyCode == KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP) {
                    if(holder.itemView == appOverviewWindow?.focusView){
                        holder.clickView?.performClick()
                        return@setOnKeyListener true
                    } else {
                        return@setOnKeyListener false
                    }
                } else {
                    return@setOnKeyListener false
                }
            }
            holder.itemView.onFocusChangeListener = OnFocusChangeListener { v, hasFocus ->
                if( hasFocus){
                    appOverviewWindow?.focusView = v
                }
                Log.d(TAG, "initViews() called with: v = $v, hasFocus = $hasFocus")
            }
        }

        private fun shouldStartApp(appData: AppData?) {
            appOverviewWindow?.dismiss()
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
                Log.e(TAG, "shouldStartApp: ${e.message}")
            }
        }

        private fun makeAndFillContextWindow(appData: AppData, v: View) {
            val width = context.resources.getDimension(R.dimen.overview_context_width).toInt()
            val height = context.resources.getDimension(R.dimen.overview_context_height).toInt()
            val location = IntArray(2)
            v.getLocationOnScreen(location)
            val x = location[0] + 80
            val y = location[1] + 32

            val sameAnchor = contextAnchorPackage == appData.packageName
            val showing = contextWindow?.isShowing() == true &&
                    contextWindow?.getContentView()?.isAttachedToWindow == true
            if (sameAnchor) {
                // 再次右键同一个图标：收起菜单（外部点击可能已经先关掉了它，这里不再重新弹）
                contextAnchorPackage = null
                if (showing) {
                    contextWindow?.dismiss()
                } else {
                    contextWindow?.dismissImmediately()
                    contextWindow = null
                }
                return
            }
            if (!showing && contextWindow != null) {
                // 退出动画未结束或窗口已被移除：丢弃重建，避免在残留窗口上“弹出又消失”
                contextWindow?.dismissImmediately()
                contextWindow = null
            }
            if (contextWindow == null) {
                val window = AbsTopPopWindow.Builder(context, WRAP_CONTENT,
                    WRAP_CONTENT, R.layout.layout_app_context_overview)
                    .gravity(Gravity.TOP or Gravity.START)
                    .locate(x, y)
                    .build(AbsTopPopWindow.WindowType.Default)
                window.dismissListener = object : AbsTopPopWindow.WindowDismissListener {
                    override fun onWindowDismiss() {
                        if (contextWindow === window) {
                            contextAnchorPackage = null
                        }
                    }
                }
                contextWindow = window
                window.showPopupWindow()
                window.runWindowAnim(AbsTopPopWindow.WindowGravity.topLeft, true)
                Utils.setBackgroundBlurRadius(window.getContentView()?.findViewById(R.id.root_blur), 40, 8f)
            } else {
                // 已显示时右键另一个图标：菜单移到新位置，内容在下面更新
                contextWindow?.updateLayoutParams(WRAP_CONTENT, WRAP_CONTENT, x, y,
                    Gravity.TOP or Gravity.START)
            }
            contextAnchorPackage = appData.packageName
            Log.d(TAG, "makeAndFillContextWindow() called with: width = $width, v = $v")
            val isLinuxApp = appData.linuxInfo != null
            var isSystem = false
            if(!isLinuxApp){
                val applicationInfo = context.packageManager.getApplicationInfo(appData.packageName!!, 0)
                isSystem =
                    applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            }
            val isPersistDockApp =
                appOverviewWindow?.dockProvider?.isPersistDockApp(appData.packageName!!)

            val openTv: TextView? = contextWindow?.getContentView()?.findViewById<TextView>(R.id.open_tv)
            val compatTv: TextView? = contextWindow?.getContentView()?.findViewById<TextView>(R.id.compat_tv)
            val shortTv: TextView ?= contextWindow?.getContentView()?.findViewById<TextView>(R.id.short_tv)
            val ifPinTv: TextView? = contextWindow?.getContentView()?.findViewById<TextView>(R.id.ifpin_tv)
            ifPinTv?.setText(if(isPersistDockApp == true) R.string.unpin else R.string.pin)
            val divide: View? = contextWindow?.getContentView()?.findViewById<View>(R.id.divide)
            val uninstallTv: TextView? = contextWindow?.getContentView()?.findViewById<TextView>(R.id.uninstall_tv)
            val root: LinearLayout? = contextWindow?.getContentView()?.findViewById<LinearLayout>(R.id.root)
            val contexLl: LinearLayout? = contextWindow?.getContentView()?.findViewById<LinearLayout>(R.id.contex_ll)
            // Selection lives on the overview, not the menu window. Recreating the menu
            // drops enterView, which left every previously right-clicked icon highlighted.
            contextWindow?.enterView = v
            appOverviewWindow?.showContextAnchor(v)
//            Utils.setBackgroundBlurRadius(root, 40)
            if(isSystem || isLinuxApp){
                divide?.visibility = View.GONE
                uninstallTv?.visibility = View.GONE
            } else {
                divide?.visibility = View.VISIBLE
                uninstallTv?.visibility = View.VISIBLE
            }

            openTv?.setOnClickListener{
                contextWindow?.dismiss()
                shouldStartApp(appData)
            }
            compatTv?.setOnClickListener{
                contextWindow?.dismiss()
                shouldStartCompat(appData)
            }
            ifPinTv?.setOnClickListener{
                contextWindow?.dismiss()
                if (isPersistDockApp == true) appOverviewWindow?.dockProvider?.unpin(appData.packageName!!)
                else appOverviewWindow?.dockProvider?.pin(appData.packageName!!)
            }
            uninstallTv?.setOnClickListener{
                contextWindow?.dismiss()
                appOverviewWindow?.dismiss()
                AppUtils.uninstallApp(context, appData)
            }
            if(isLinuxApp){
                shortTv?.setTextColor(context.resources.getColor(R.color.md_theme_dark_outline))
            } else {
                shortTv?.setTextColor(context.resources.getColor(R.color.notification_text_color))
                shortTv?.setOnClickListener {
                    contextWindow?.dismiss()
                    appOverviewWindow?.dismiss()
                    createShortcut( appData)
                }
            }
            appOverviewWindow?.contextWindow = contextWindow

            var list: MutableList<View?> = ArrayList()

            list.add(openTv)
            list.add(compatTv)
            if(!isLinuxApp){
                list.add(shortTv)
            }
            list.add(ifPinTv)
            list.add(uninstallTv)

            list.forEach {
                it?.setOnHoverListener(hoverListener)
            }
        }

        private val hoverListener = OnHoverListener { v, event ->
            val what = event?.action
            when (what) {
                MotionEvent.ACTION_HOVER_ENTER -> {
                    v?.setBackgroundResource(R.drawable.round_rect_4dp)
                }

                MotionEvent.ACTION_HOVER_EXIT -> {
                    v?.setBackgroundResource(R.drawable.round_rect_4dp_null)
                }
            }
            false
        }

        private fun shouldStartCompat(appData: AppData) {
            try {
                appOverviewWindow?.dismiss()
                val packageNam = appData.componentName?.packageName
                val appNam = appData.name
                if (packageNam != null && appNam != null) {
                    AppUtils.toConpatiblePage(context, packageNam,appNam)
                }
            } catch (e: ActivityNotFoundException) {
                Log.e(TAG, "shouldStartCompat: ${e.message}")
            }
        }

        override fun getItemCount(): Int {
            return apps.size
        }

        fun setData(apps: List<AppData>?) {
            this.apps.clear()
            this.apps.addAll(apps!!)
            notifyDataSetChanged()

        }

        fun setWindow(window: AppOverviewWindow?) {
            this.appOverviewWindow = window
            this.appOverviewWindow?.focusView = null
        }


        private class ViewHolder(appInfoLayout: ViewGroup) :
            RecyclerView.ViewHolder(
                appInfoLayout,
            ) {
            val iconIV = appInfoLayout.findViewById<OverviewIconView?>(R.id.app_info_icon)
            val nameTV = appInfoLayout.findViewById<TextView?>(R.id.app_info_name)
            var clickView = appInfoLayout.findViewById<FrameLayout?>(R.id.app_click_view)
            var badgeIv = appInfoLayout.findViewById<ImageView?>(R.id.app_info_badge)

        }

        fun createShortcut(app: AppData) {
            com.fde.taskplugin.Log.d(TAG, "createShortcut() called with: app = [${app.name}]")
            AppUtils.createShortcut(context, app)
        }

        private fun startDragToLauncher(appData: AppData, iconView: ImageView?) {
            val view = iconView ?: return
            val intent = Intent().apply {
                action = Intent.ACTION_MAIN
                setPackage(appData.packageName)
                putExtra("appName", appData.name)
            }
            val clipData = ClipData(
                "",
                arrayOf(MIME_APP_LAUNCH),
                ClipData.Item(intent)
            )
            view.startDragAndDrop(clipData, AppIconDragShadowBuilder(view), null, DRAG_FLAG_GLOBAL)
            appOverviewWindow?.dismiss()
        }

        private class AppIconDragShadowBuilder(v: View?) : View.DragShadowBuilder(v) {
            private var shadow: Drawable? = null

            init {
                shadow = if (v is ImageView && v.drawable != null) {
                    v.drawable.mutate().constantState?.newDrawable()
                } else {
                    ColorDrawable(Color.LTGRAY)
                }
            }

            override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
                val v = view ?: return
                val width = v.width
                val height = v.height
                shadow?.setBounds(0, 0, width, height)
                outShadowSize.set(width, height)
                outShadowTouchPoint.set(width / 2, height / 2)
            }

            override fun onDrawShadow(canvas: Canvas) {
                shadow?.draw(canvas)
            }
        }

    }
}
