package com.fde.taskplugin.view

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.Context
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.MotionEvent.BUTTON_PRIMARY
import android.view.MotionEvent.BUTTON_SECONDARY
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.appcompat.widget.AppCompatImageView
import com.fde.taskplugin.utils.IconNormalizer

class DockIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageView(context, attrs, defStyleAttr) {

    companion object {
        private const val PRESS_DURATION = 120L
        const val RELEASE_DURATION = 300L
        private const val TAG = "DockIconView"
    }

    private var releaseAnimator: AnimatorSet? = null

    init {
        isClickable = true

        setOnTouchListener { _, event ->

            Log.d(TAG, "ontouch event = ${event}")


            when (event.action) {
                MotionEvent.ACTION_DOWN -> animatePress()
                MotionEvent.ACTION_UP -> {
                    animateRelease()
//                    if(event.deviceId == 3){
//                        performClick()
//                    }
                }
                MotionEvent.ACTION_CANCEL -> animateRelease()
            }
            false
        }
    }

    private fun cancelRunningAnimations() {
        animate().cancel()
        releaseAnimator?.cancel()
        releaseAnimator = null
    }

    fun resetScaleAnimation() {
        cancelRunningAnimations()
        scaleX = 1f
        scaleY = 1f
    }

    override fun onDetachedFromWindow() {
        resetScaleAnimation()
        super.onDetachedFromWindow()
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(IconNormalizer.normalize(context, drawable))
    }

    /**
     * Sets a Dock icon through the shared 176/192 size normalization.
     * A stable [cacheKey] avoids re-rasterizing the same icon on every bind.
     */
    fun setIconDrawable(drawable: Drawable?, cacheKey: String? = null) {
        super.setImageDrawable(IconNormalizer.normalize(context, drawable, cacheKey))
    }

    private fun animatePress() {
        Log.d(TAG, "animatePress() $this")
        cancelRunningAnimations()
        animate()
            .scaleX(0.85f)
            .scaleY(0.85f)
            .setDuration(PRESS_DURATION)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun animateRelease() {
//        Log.d(TAG, "animateRelease $this")
        cancelRunningAnimations()

        // 创建动画序列：弹起 -> 轻微过冲 -> 恢复
        val animatorSet = AnimatorSet()

        val scaleUp = ObjectAnimator.ofPropertyValuesHolder(
            this,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1.1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.1f)
        ).apply {
            duration = RELEASE_DURATION / 2
            interpolator = OvershootInterpolator()
        }

        val scaleDown = ObjectAnimator.ofPropertyValuesHolder(
            this,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f)
        ).apply {
            duration = RELEASE_DURATION / 2
            interpolator = AccelerateDecelerateInterpolator()
        }

        animatorSet.playSequentially(scaleUp, scaleDown)
        animatorSet.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (releaseAnimator === animatorSet) {
                    releaseAnimator = null
                }
            }
        })
        releaseAnimator = animatorSet
        animatorSet.start()
    }
}