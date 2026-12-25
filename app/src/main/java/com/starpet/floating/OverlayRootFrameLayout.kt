package com.starpet.floating

import android.content.Context
import android.util.AttributeSet
import android.view.KeyEvent
import android.widget.FrameLayout

/**
 * Root container for full-screen WindowManager overlays that intercepts hardware/gesture Back press.
 */
class OverlayRootFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onBackPressedListener: (() -> Unit)? = null

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                onBackPressedListener?.invoke()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
