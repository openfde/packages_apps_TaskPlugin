package com.fde.taskplugin.view

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.KeyEvent
import android.view.KeyEvent.KEYCODE_ENTER
import android.view.KeyEvent.KEYCODE_TAB
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import androidx.core.view.doOnLayout
import androidx.viewpager.widget.PagerAdapter
import androidx.viewpager.widget.ViewPager.OnPageChangeListener
import androidx.viewpager.widget.ViewPager.SCROLL_STATE_DRAGGING
import androidx.viewpager.widget.ViewPager.SCROLL_STATE_IDLE
import androidx.viewpager.widget.ViewPager.SCROLL_STATE_SETTLING
import com.fde.taskplugin.R
import com.fde.taskplugin.data.AppData
import com.fde.taskplugin.data.sameAppList
import com.fde.taskplugin.provider.AppProvider
import com.fde.taskplugin.provider.DockAppsProvider
import com.fde.taskplugin.utils.ImageUtils
import com.fde.taskplugin.utils.ScreenSizeUtils
import com.fde.taskplugin.utils.Utils
import com.fde.taskplugin.view.AppOverviewWindow.Companion.TYPE_ALL
import com.fde.taskplugin.view.LoadedOverviewRecycleView.Companion.NUMBER_OF_COLUMNS
import kotlin.math.max

class AppOverviewWindow(
    context: Context,
    width: Int,
    height: Int,
    gravity: Int,
    layoutResId: Int,
    typeParam: Int
)
    : AbsTopPopWindow(context, width, height, gravity, layoutResId, typeParam), View.OnClickListener{


    var contextWindow: AbsTopPopWindow ?= null
    var focusView: View ?= null
    /** Icon currently showing the right-click selection background. Only one at a time. */
    private var contextAnchorView: View? = null
    private var dismissing = false
    /**
     * Only the primary display's overview participates in the launcher's APP_OVERVIEW state.
     * A secondary overview must not hide the primary desktop icons.
     */
    private var overlayVisibleNotified = false
    private var contentAnimator: AnimatorSet? = null
    // Material Motion emphasized easing, matching the launcher popup animations.
    private val emphasizedDecelerate = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    private val emphasizedAccelerate = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
    private val apps: MutableList<AppData> = ArrayList()
    private var appPages: MutableList<MutableList<AppData>> = ArrayList()
    var wallpaperView: ImageView ?= null
    //    private var recycleView: LoadedRecycleView?= null
    var searchEt: EditText ?= null
    var searchLl: LinearLayout ?= null
    var bgView : View ?= null
    var appsVp: LoadedViewPager ?= null
    private var indicatorMi: LoadedIndicator ?= null
    private var runnable: FilterRunnable ?= null
    var appProvider : AppProvider ?= null
    var dockProvider : DockAppsProvider ?= null
    var appsPagerAdapter : AppsPagerAdapter ?= null
    var wallpaperManager :WallpaperManager ?= null
    var wallpaperBitmap : Bitmap ?= null
    var blurWallPaperRadius : Float ?= 0.0f
    var div : Int  = 1
    var rowSpacingPx: Int = 0
    /** Height (px) available for the app grid, between the search bar and the indicator. */
    private var gridAvailableHeightPx: Int = 0
    /** Height (px) of one app cell, i.e. overview_app_height. */
    private var gridItemHeightPx: Int = 0
    var dockScaleFactor: Float = 1.0f
        set(value) {
            if (field == value) {
                return
            }
            field = value
            refreshOverviewLayout()
        }

    companion object {
        const val WINDOW_PADDING = 100
        const val TAG:String = "AppOverviewWindow"
        const val TYPE_LINUX = 1
        const val TYPE_ANDROID = 2
        const val TYPE_ALL = 3
        const val MAX_RUNNING_TASKS  = 50
        const val MAX_TASKS_ONE_PAGE  = 28
        const val OVERVIEW_BG_RADIUS = 120

        // Enter: converge inward (scale down from the edges) + fade in.
        // Exit: expand outward + fade out.
        private const val ENTER_START_SCALE = 1.1f
        private const val EXIT_END_SCALE = 1.1f
        private const val ENTER_SCALE_DURATION = 220L
        private const val ENTER_FADE_DURATION = 120L
        private const val EXIT_SCALE_DURATION = 200L
        private const val EXIT_FADE_DURATION = 100L
        private const val EXIT_FADE_START_DELAY = 80L
    }

    private fun isPrimaryDisplay(): Boolean {
        return displayId == android.view.Display.DEFAULT_DISPLAY
    }

    override fun showPopupWindow() {
        dismissing = false
        super.showPopupWindow()
        if (isPrimaryDisplay()) {
            overlayVisibleNotified = true
            Utils.notifyOverlayVisible(getContext(), true)
        }
        ImageUtils.set("vendor.sys.click_as_touch", "true")
        initViews()
        playEnterAnimation()
        blurWallPaper(1.0f * OVERVIEW_BG_RADIUS)
    }

    private fun initViews() {
        searchEt = mContentView?.findViewById(R.id.search_et)
        searchLl = mContentView?.findViewById(R.id.search_ll)
        appsVp = mContentView?.findViewById(R.id.apps_vp)
        appsVp?.overviewWindow = this
        bgView = mContentView?.findViewById(R.id.bg_view)
        indicatorMi = mContentView?.findViewById(R.id.indicator_mi)
        updateIndicatorBottomMargin()

        updateGridMetrics()
        appPages = apps.chunked(NUMBER_OF_COLUMNS * div) as MutableList<MutableList<AppData>>
        appsPagerAdapter = AppsPagerAdapter(appPages, this)
        appsVp?.adapter = appsPagerAdapter
        appsVp?.setOnClickListener(this)
        bgView?.setOnClickListener(this)
        searchLl?.setOnClickListener(this)
        mContentView?.setOnClickListener(this)
        updateChannel()
        if(runnable == null){
            runnable = appProvider?.let { FilterRunnable(it)}
        }
        searchEt?.setText("")
        searchEt?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            }

            override fun afterTextChanged(s: Editable?) {
                searchEt?.isCursorVisible = !s.isNullOrEmpty()
                filterApps(s.toString(), 100)
            }
        })


        searchEt?.setOnFocusChangeListener { v, hasFocus ->
            if(hasFocus){
                // Empty field stays focused for typing, but the caret stays hidden until text appears.
                searchEt?.isCursorVisible = !searchEt?.text.isNullOrEmpty()
                if(getContentView()?.findViewById<View>(R.id.search_iv)?.layoutParams == null){
                    return@setOnFocusChangeListener
                }

                val layoutParams1 =
                    getContentView()?.findViewById<View>(R.id.search_iv)?.layoutParams as LinearLayout.LayoutParams
                layoutParams1.leftMargin = 10
                getContentView()?.findViewById<View>(R.id.search_iv)?.layoutParams = layoutParams1
                getContentView()?.findViewById<View>(R.id.search_iv)?.requestLayout()
            } else {
                if(getContentView()?.findViewById<View>(R.id.search_iv)?.layoutParams == null){
                    return@setOnFocusChangeListener
                }
                val layoutParams1 =
                    getContentView()?.findViewById<View>(R.id.search_iv)?.layoutParams as LinearLayout.LayoutParams
                layoutParams1.leftMargin = 100
                getContentView()?.findViewById<View>(R.id.search_iv)?.layoutParams = layoutParams1
                getContentView()?.findViewById<View>(R.id.search_iv)?.requestLayout()
                searchEt?.isCursorVisible = false
                searchEt?.getText()?.clear();
            }
        }
        // Stay focused so hardware keys type into the field. Caret blinks only after input starts.
        searchEt?.requestFocus()
        searchEt?.isCursorVisible = false
        searchEt?.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                searchEt?.isCursorVisible = true
            }
            false
        }
        searchEt?.setOnKeyListener { v, keyCode, event ->
            if (handleOverviewKey(keyCode, event)) {
                return@setOnKeyListener true
            } else if(keyCode == KEYCODE_TAB && event.action == KeyEvent.ACTION_DOWN){
                return@setOnKeyListener true
            } else if(keyCode == KEYCODE_TAB && event.action == KeyEvent.ACTION_UP) {
                focusView?.requestFocus()
                return@setOnKeyListener true
            } else if(keyCode == KEYCODE_ENTER && event.action == KeyEvent.ACTION_UP){
                return@setOnKeyListener true
            } else {
                return@setOnKeyListener false
            }
        }
        mContentView?.setOnKeyListener { _, keyCode, event ->
            handleOverviewKey(keyCode, event)
        }

    }

    fun handleOverviewKey(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                dismiss()
            }
            return true
        }
        return false
    }

    private fun blurWallPaper(radius: Float) {
        if(blurWallPaperRadius == radius && blurWallPaperRadius != 120f){
            return
        }
        this.blurWallPaperRadius = radius
        wallpaperView = getContentView()?.findViewById<ImageView>(R.id.bg_iv)
//        Log.d(TAG, "blurWallPaper() called with: radius = $radius  ${radius.toInt()}")
        if(Utils.getProperty("vendor.sys.blur_level", 0) == 0){
            Utils.setBackgroundBlurRadius(getContentView(), radius.toInt())
            wallpaperView?.visibility = View.GONE
        } else {
            wallpaperManager = WallpaperManager.getInstance(getContext())
            if(wallpaperBitmap == null){
                val wallpaperDrawable = wallpaperManager?.drawable as Drawable
                wallpaperBitmap =
                    (wallpaperDrawable as BitmapDrawable?)!!.bitmap
            }
            wallpaperView?.setImageBitmap(wallpaperBitmap)
            updateBlurEffect(radius)
        }
    }

    private fun updateBlurEffect(radius: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val blurEffect = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            wallpaperView?.setRenderEffect(blurEffect)
        }
    }


    fun runFadeAnimationSet(
        isEnter: Boolean,
        onStart: (() -> Unit)?,
        onEnd: (() -> Unit)?
    ) {

        val startAlpha = if (isEnter) 0f else 1f
        val endAlpha = if (isEnter) 1f else 0f

        ObjectAnimator.ofFloat(appsVp, View.ALPHA, startAlpha, endAlpha).apply {
            duration = 120
            interpolator = LinearInterpolator()
            addListener(object : Animator.AnimatorListener {
                override fun onAnimationStart(animation: Animator) {
                }
                override fun onAnimationEnd(animation: Animator) {
                    if(isEnter){
                        blurWallPaper(OVERVIEW_BG_RADIUS * 1.0f)
                    } else {
                        destroy()
                    }
                }
                override fun onAnimationCancel(animation: Animator) {}
                override fun onAnimationRepeat(animation: Animator) {}
            })
            var fraction = if(isEnter) 0.0f else 1.0f
            addUpdateListener( object : ValueAnimator.AnimatorUpdateListener{
                override fun onAnimationUpdate(animation: ValueAnimator) {
                    if(isEnter){
                        if(animation.animatedFraction < 0.3f ){
                            fraction = 0.3f
                        } else if(animation.animatedFraction == 1.0f ){
                            fraction = 1.0f
                        } else if(animation.animatedFraction - fraction > 0.2f ){
                            fraction = animation.animatedFraction
                        }
                        if(fraction > 0 ){
//                            blurWallPaper(fraction * OVERVIEW_BG_RADIUS)
                        }
                    } else {
                        if(1 - animation.animatedFraction < 0.3f ){
                            fraction = 0.3f
                        } else if( 1- animation.animatedFraction == 1.0f ){
                            fraction = 1.0f
                        } else if(fraction - animation.animatedFraction > 0.2f ){
                            fraction = animation.animatedFraction
                        }
                        if(fraction < 1 ){
//                            blurWallPaper(fraction * OVERVIEW_BG_RADIUS)
                        }
                    }

                }
            })
            start()
        }
    }

    private fun filterApps(filter: String?, delay: Long) {
        Log.d(TAG, "filterApps() called with: filter = $filter, delay = $delay")
        handler.removeCallbacks(runnable!!)
        runnable!!.filter = filter
        handler.postDelayed(runnable!!, delay)
    }

    private fun updateChannel() {
        if(appPages.size < 2){
            return
        }
        val scaleCircleNavigator = ScaleCircleNavigator(getContext())
        scaleCircleNavigator.setCircleCount(appPages.size)
        scaleCircleNavigator.setCircleClickListener { index -> appsVp?.setCurrentItem(index) }
        indicatorMi?.setNavigator(scaleCircleNavigator)
        appsVp?.addOnPageChangeListener(object :OnPageChangeListener{
            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int
            ) {
                Log.d(
                    TAG,
                    "onPageScrolled() called with: position = $position, positionOffset = $positionOffset, positionOffsetPixels = $positionOffsetPixels"
                )
                indicatorMi?.onPageScrolled(position, positionOffset, positionOffsetPixels)
            }

            override fun onPageSelected(position: Int) {
                Log.d(TAG, "onPageSelected() called with: position = $position")
                indicatorMi?.onPageSelected(position)

            }

            override fun onPageScrollStateChanged(state: Int) {
                Log.d("ViewPager", "onPageScrollStateChanged() called with: state = $state")
                indicatorMi?.onPageScrollStateChanged(state)
                if(state == SCROLL_STATE_IDLE){
                    appsVp?.blockScroll = false
                }
            }
        })
    }

    override fun dismiss() {
        if (dismissing) {
            return
        }
        dismissing = true
        ImageUtils.set("vendor.sys.click_as_touch", "false")
        // Let the launcher state animate back together with the window exit animation.
        Utils.notifyOverlayVisible(getContext(), false)
        playExitAnimation()
    }

    /**
     * Enter animation: the whole window converges inward (starts slightly larger) while fading in.
     */
    private fun playEnterAnimation() {
        val content = getContentView() ?: return
        contentAnimator?.cancel()
        content.scaleX = ENTER_START_SCALE
        content.scaleY = ENTER_START_SCALE
        content.alpha = 0f
        content.doOnLayout {
            if (dismissing || getContentView() !== content) {
                return@doOnLayout
            }
            content.pivotX = content.width / 2f
            content.pivotY = content.height / 2f
            val scaleX = ObjectAnimator.ofFloat(content, View.SCALE_X, ENTER_START_SCALE, 1f)
            val scaleY = ObjectAnimator.ofFloat(content, View.SCALE_Y, ENTER_START_SCALE, 1f)
            val alpha = ObjectAnimator.ofFloat(content, View.ALPHA, 0f, 1f)
            scaleX.duration = ENTER_SCALE_DURATION
            scaleY.duration = ENTER_SCALE_DURATION
            scaleX.interpolator = emphasizedDecelerate
            scaleY.interpolator = emphasizedDecelerate
            alpha.duration = ENTER_FADE_DURATION
            alpha.interpolator = LinearInterpolator()
            val anim = AnimatorSet()
            anim.playTogether(scaleX, scaleY, alpha)
            contentAnimator = anim
            anim.start()
        }
    }

    /**
     * Exit animation: the whole window expands outward while fading out, then the view is removed.
     */
    private fun playExitAnimation() {
        val content = getContentView()
        if (content == null || !content.isAttachedToWindow) {
            destroy()
            return
        }
        contentAnimator?.cancel()
        content.pivotX = content.width / 2f
        content.pivotY = content.height / 2f
        val scaleX = ObjectAnimator.ofFloat(content, View.SCALE_X, content.scaleX, EXIT_END_SCALE)
        val scaleY = ObjectAnimator.ofFloat(content, View.SCALE_Y, content.scaleY, EXIT_END_SCALE)
        val alpha = ObjectAnimator.ofFloat(content, View.ALPHA, content.alpha, 0f)
        scaleX.duration = EXIT_SCALE_DURATION
        scaleY.duration = EXIT_SCALE_DURATION
        scaleX.interpolator = emphasizedAccelerate
        scaleY.interpolator = emphasizedAccelerate
        alpha.duration = EXIT_FADE_DURATION
        alpha.interpolator = LinearInterpolator()
        alpha.startDelay = EXIT_FADE_START_DELAY
        val anim = AnimatorSet()
        anim.playTogether(scaleX, scaleY, alpha)
        anim.addListener(object : Animator.AnimatorListener {
            override fun onAnimationStart(animation: Animator) {}
            override fun onAnimationEnd(animation: Animator) {
                // Skip if the dismissal was interrupted by a new show.
                if (dismissing) {
                    destroy()
                }
            }

            override fun onAnimationCancel(animation: Animator) {}
            override fun onAnimationRepeat(animation: Animator) {}
        })
        contentAnimator = anim
        anim.start()
    }

    fun showContextAnchor(anchor: View) {
        if (contextAnchorView !== anchor) {
            contextAnchorView?.background = null
            contextAnchorView = anchor
        }
        anchor.setBackgroundResource(R.drawable.round_rect_20dp)
    }

    fun clearContextAnchor() {
        contextAnchorView?.background = null
        contextAnchorView = null
    }

    fun destroy(){
        super.dismiss()
        if (overlayVisibleNotified) {
            overlayVisibleNotified = false
            Utils.notifyOverlayVisible(getContext(), false)
        }
        runnable?.let { handler.removeCallbacks(it) }
        appsVp = null
        indicatorMi = null
        searchEt = null
        searchLl = null
        bgView = null
        focusView = null
        clearContextAnchor()
        contextWindow?.dismissImmediately()
        contextWindow = null
    }


    override fun onClick(v: View?) {
        if(v == getContentView()){
            dismiss()
        } else if (v == searchLl) {
            searchEt?.requestFocus()
            searchEt?.isCursorVisible = true
            searchEt?.setSelection(searchEt?.text?.length ?: 0)
        } else if( v == appsVp){
            dismiss()
        } else if( v == bgView){
            dismiss()
        } else if( v == searchEt){

        }
    }

    fun updateAppList(apps: MutableList<AppData>) {
        if (sameAppList(this.apps, apps)) {
            return
        }
        val currentPage = appsVp?.currentItem ?: 0
        this.apps.clear()
        this.apps.addAll(apps)
        appPages = apps.chunked(NUMBER_OF_COLUMNS * div) as MutableList<MutableList<AppData>>
        val viewPager = appsVp
        if (viewPager != null && viewPager.isAttachedToWindow) {
            viewPager.adapter = AppsPagerAdapter(appPages, this)
            val lastPage = max(0, appPages.size - 1)
            if (currentPage > 0) {
                viewPager.setCurrentItem(minOf(currentPage, lastPage), false)
            }
            updateChannel()
        }
    }

    private fun calculateRowsPerPage(
        availableHeight: Int,
        itemHeight: Int,
        minRowSpacing: Int,
        tolerance: Int = 0,
    ): Int {
        var rows = max(1, (availableHeight + tolerance) / max(1, itemHeight))
        while (rows > 1) {
            val requiredHeight = rows * itemHeight + (rows - 1) * minRowSpacing
            if (requiredHeight <= availableHeight + tolerance) {
                break
            }
            rows--
        }
        return max(1, rows)
    }

    /**
     * Row spacing used to lay out [rows] rows in [availableHeight].
     *
     * The spare height is shared between all the gaps of the grid (above the first row, between
     * rows and below the last row), so the grid stays centered. The spacing itself is capped at
     * [maxRowSpacing] so a page that only fits one or two rows (e.g. display size set to its
     * maximum) keeps them together as a compact block in the middle instead of pinning one row to
     * the search bar and the next one to the dock. Whatever the cap leaves is turned into the
     * top/bottom padding by [gridVerticalPaddingFor] using the full-page row capacity ([div]).
     */
    private fun calculateRowSpacing(
        availableHeight: Int,
        itemHeight: Int,
        rows: Int,
        minRowSpacing: Int,
        maxRowSpacing: Int,
    ): Int {
        if (rows <= 1) {
            return 0
        }
        val contentHeight = rows * itemHeight + (rows - 1) * minRowSpacing
        val spare = max(0, availableHeight - contentHeight)
        // An extra gap above, between and below the rows: rows + 1 slots.
        val evenExtra = spare / (rows + 1)
        val maxExtra = max(0, maxRowSpacing - minRowSpacing)
        return minRowSpacing + minOf(evenExtra, maxExtra)
    }

    /**
     * Padding (px) that vertically centers the full-page ([div]-row) grid inside the pager area.
     *
     * Every non-empty page — including the last page and filtered search results — uses this same
     * full-page padding so row 0 stays at the exact same vertical position across pages instead of
     * jumping upward on an incomplete last page or floating into the middle of the screen.
     */
    fun gridVerticalPaddingFor(itemCount: Int): Int {
        if (itemCount <= 0 || gridItemHeightPx <= 0) {
            return 0
        }
        val rows = max(1, div)
        val contentHeight = rows * gridItemHeightPx + max(0, rows - 1) * rowSpacingPx
        return max(0, (gridAvailableHeightPx - contentHeight) / 2)
    }

    private fun updateGridMetrics() {
        // 刷新一次，确保分辨率/密度在运行时变化后这里拿到的是最新值
        val screen = ScreenSizeUtils.getInstance(getContext())
        screen.refresh(getContext())
        val screenHeight = screen.screenHeight
        val topInset =
            getContext().resources.getDimensionPixelSize(R.dimen.overview_margin_top)
        val bottomInset = getOverviewContentBottomInset()
        val itemHeight =
            getContext().resources.getDimensionPixelSize(R.dimen.overview_app_height)
        val minRowSpacing =
            getContext().resources.getDimensionPixelSize(R.dimen.overview_row_spacing_min)
        val maxRowSpacing =
            getContext().resources.getDimensionPixelSize(R.dimen.overview_row_spacing_max)
        val availableHeight = max(0, screenHeight - topInset - bottomInset)
        // The original 190dp item only fits two rows on the secondary HDMI density. Allow a
        // small tolerance (5% of one item) on secondary displays so a row that overflows by
        // only a few pixels still counts; primary keeps its original exact row count.
        val displayId = getContext().display?.displayId
            ?: android.view.Display.DEFAULT_DISPLAY
        val tolerance = if (displayId != android.view.Display.DEFAULT_DISPLAY) {
            max(1, itemHeight / 20)
        } else {
            0
        }
        div = calculateRowsPerPage(availableHeight, itemHeight, minRowSpacing, tolerance)
        rowSpacingPx = calculateRowSpacing(
            availableHeight,
            itemHeight,
            div,
            minRowSpacing,
            maxRowSpacing,
        )
        gridAvailableHeightPx = availableHeight
        gridItemHeightPx = itemHeight
        Log.d(
            TAG,
            "updateGridMetrics: $topInset $bottomInset $screenHeight $itemHeight " +
                "$div $rowSpacingPx padding=${gridVerticalPaddingFor(div * NUMBER_OF_COLUMNS)}",
        )
    }

    private fun getOverviewContentBottomInset(): Int {
        val resources = getContext().resources
        val dockHeight = resources.getDimensionPixelSize(R.dimen.dock_app_layout_height)
        val middleGap = resources.getDimensionPixelSize(R.dimen.overview_indicator_middle_gap)
        val indicatorHeight = resources.getDimensionPixelSize(R.dimen.overview_indicator_height)
        val dockOffset = (dockHeight * dockScaleFactor + 0.5f).toInt()
        return dockOffset + middleGap + indicatorHeight + middleGap
    }

    private fun updateIndicatorBottomMargin() {
        val indicatorView = indicatorMi ?: return
        val params = indicatorView.layoutParams as? RelativeLayout.LayoutParams ?: return
        val appsView = appsVp ?: return
        val appsParams = appsView.layoutParams as? RelativeLayout.LayoutParams ?: return
        val resources = getContext().resources
        val dockHeight = resources.getDimensionPixelSize(R.dimen.dock_app_layout_height)
        val middleGap = resources.getDimensionPixelSize(R.dimen.overview_indicator_middle_gap)
        val indicatorHeight = resources.getDimensionPixelSize(R.dimen.overview_indicator_height)
        val dockOffset = (dockHeight * dockScaleFactor + 0.5f).toInt()
        params.bottomMargin = dockOffset + middleGap
        indicatorView.layoutParams = params
        appsParams.bottomMargin = dockOffset + middleGap + indicatorHeight + middleGap
        appsView.layoutParams = appsParams
    }

    private fun refreshOverviewLayout() {
        updateIndicatorBottomMargin()
        if (appsVp == null) {
            return
        }
        updateGridMetrics()
        if (apps.isNotEmpty()) {
            updateAppList(apps.toMutableList())
        }
    }
}

class AppsPagerAdapter(
    private val appPages: MutableList<MutableList<AppData>>,
    private val appOverviewWindow: AppOverviewWindow
) : PagerAdapter() {

    val TAG = "AppsPagerAdapter"

    override fun getCount(): Int {
        return appPages.size
    }

    override fun isViewFromObject(view: View, `object`: Any): Boolean {
        return view == `object`
    }

    override fun instantiateItem(container: ViewGroup, position: Int): Any {
        val view = LayoutInflater.from(container.context)
            .inflate(R.layout.layout_overview_item, container, false)

        val recycleView = view.findViewById<LoadedOverviewRecycleView>(R.id.loaded_overview_recycle_view) as LoadedOverviewRecycleView
//        val recycleView = LoadedOverviewRecycleView(container.context)
        recycleView.overviewWindow = appOverviewWindow
        recycleView.setGridConfig(appOverviewWindow.div, appOverviewWindow.rowSpacingPx)
        recycleView.setGridVerticalPadding(
            appOverviewWindow.gridVerticalPaddingFor(appPages[position].size)
        )
        recycleView.setData(appPages[position])
        val params = LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        container.addView(view, params)
        return view
    }

    override fun destroyItem(container: ViewGroup, position: Int, `object`: Any) {
        container.removeView(`object` as View)
    }

    override fun getItemPosition(`object`: Any): Int {
        val view = `object` as View
        val recycleView = view.findViewById<LoadedOverviewRecycleView>(R.id.loaded_overview_recycle_view) as LoadedOverviewRecycleView
        val list : MutableList<AppData>? = recycleView.list
        val index = appPages.indexOf(list)
        if(index >= 0){
            return index
        }
        return POSITION_NONE
    }

}

class FilterRunnable(private val provider: AppProvider): Runnable {
    var filter: String? = null

    override fun run() {
        provider.provideAppsWithFilterAsync(TYPE_ALL, filter)
    }
}
