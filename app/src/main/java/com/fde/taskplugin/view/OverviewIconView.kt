package com.fde.taskplugin.view

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.widget.ImageView
import com.fde.taskplugin.utils.IconNormalizer

/**
 * ImageView that normalizes every icon through the shared 176/192 content box,
 * matching DockIconView so app overview icons have a uniform visual size.
 */
class OverviewIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ImageView(context, attrs, defStyleAttr) {

    var cacheKey: String? = null

    /** Sets a normalized icon and remembers the key for later binds/Glide callbacks. */
    fun setIconDrawable(drawable: Drawable?, cacheKey: String?) {
        this.cacheKey = cacheKey
        super.setImageDrawable(IconNormalizer.normalize(context, drawable, cacheKey))
    }

    /** Sets a drawable that has already been normalized (cache hit). */
    fun setNormalizedDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(IconNormalizer.normalize(context, drawable, cacheKey))
    }
}
