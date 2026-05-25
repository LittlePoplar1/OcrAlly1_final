package com.example.blindhelper.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ProgressBar
import com.example.blindhelper.InsightAccessibilityService
import com.example.blindhelper.R

class FloatingBallManager(private val context: Context, private val service: InsightAccessibilityService) {

    private val windowManager: WindowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var floatView: View? = null
    private var menuView: View? = null
    private var loadingProgressBar: ProgressBar? = null
    private var contentLayout: View? = null
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var menuLayoutParams: WindowManager.LayoutParams? = null
    
    // Critical: Use application context for GestureDetector to avoid memory leaks
    private val gestureDetector = GestureDetector(context.applicationContext, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            Log.d(TAG, "Double tap detected")
            service.performOcrAction()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            Log.d(TAG, "Long press detected - Showing Menu")
            showMenu()
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
             Log.d(TAG, "Single tap detected")
             return true
        }
    })

    fun showFloatingBall() {
        if (floatView != null) return

        try {
            floatView = LayoutInflater.from(context).inflate(R.layout.layout_floating_ball, null)
            loadingProgressBar = floatView?.findViewById(R.id.pb_loading)
            contentLayout = floatView?.findViewById(R.id.fl_floating_content)

            layoutParams = WindowManager.LayoutParams().apply {
                type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    WindowManager.LayoutParams.TYPE_PHONE
                }
                format = PixelFormat.TRANSLUCENT
                
                flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or 
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        
                width = WindowManager.LayoutParams.WRAP_CONTENT
                height = WindowManager.LayoutParams.WRAP_CONTENT
                gravity = Gravity.START or Gravity.TOP
                x = 0
                y = 500
            }

            setupTouchListener()
            windowManager.addView(floatView, layoutParams)
            Log.i(TAG, "Floating ball added successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to add floating view", e)
        }
    }

    private fun showMenu() {
        if (menuView != null) return // Menu already shown

        try {
            menuView = LayoutInflater.from(context).inflate(R.layout.layout_floating_menu, null)
            
            menuView?.findViewById<View>(R.id.tv_menu_ocr)?.setOnClickListener {
                closeMenu()
                service.performOcrAction()
            }
            
            menuView?.findViewById<View>(R.id.tv_menu_desc)?.setOnClickListener {
                closeMenu()
                service.performDescriptionAction()
            }
            
            menuView?.findViewById<View>(R.id.tv_menu_summary)?.setOnClickListener {
                closeMenu()
                service.performPageSummaryAction()
            }
            
            // Close menu when clicking outside (using a full screen transparent view or just auto close logic)
            // For simplicity, let's make the menu focusable so back button closes it
            
            menuLayoutParams = WindowManager.LayoutParams().apply {
                type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    WindowManager.LayoutParams.TYPE_PHONE
                }
                format = PixelFormat.TRANSLUCENT
                
                // Allow focus so back button can close it, and touch outside can be detected if we want
                flags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or 
                        WindowManager.LayoutParams.FLAG_DIM_BEHIND
                        
                dimAmount = 0.5f
                width = WindowManager.LayoutParams.WRAP_CONTENT
                height = WindowManager.LayoutParams.WRAP_CONTENT
                gravity = Gravity.START or Gravity.TOP
                x = layoutParams.x + 100 // Offset from floating ball
                y = layoutParams.y
            }

            // Setup touch listener to close menu when touching outside
            menuView?.setOnTouchListener { v, event ->
                if (event.action == MotionEvent.ACTION_OUTSIDE) {
                    closeMenu()
                    true
                } else {
                    false
                }
            }

            windowManager.addView(menuView, menuLayoutParams)
            
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show menu", e)
        }
    }

    private fun closeMenu() {
        if (menuView != null) {
            try {
                windowManager.removeView(menuView)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to remove menu view", e)
            }
            menuView = null
        }
    }

    fun removeFloatingBall() {
        closeMenu()
        if (floatView != null) {
            try {
                windowManager.removeView(floatView)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to remove floating view", e)
            }
            floatView = null
            loadingProgressBar = null
            contentLayout = null
        }
    }
    
    fun setVisible(visible: Boolean) {
        floatView?.post {
            try {
                if (visible) {
                    floatView?.visibility = View.VISIBLE
                    layoutParams.width = WindowManager.LayoutParams.WRAP_CONTENT
                    layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT
                    windowManager.updateViewLayout(floatView, layoutParams)
                } else {
                    layoutParams.width = 1
                    layoutParams.height = 1
                    windowManager.updateViewLayout(floatView, layoutParams)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error updating view visibility/layout", e)
            }
        }
    }
    
    fun setLoadingState(isLoading: Boolean) {
        if (floatView == null) return
        
        floatView?.post {
            if (isLoading) {
                loadingProgressBar?.visibility = View.VISIBLE
                contentLayout?.alpha = 0.5f 
            } else {
                loadingProgressBar?.visibility = View.GONE
                contentLayout?.alpha = 1.0f
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouchListener() {
        floatView?.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var isMoving = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                if (gestureDetector.onTouchEvent(event)) {
                    return true
                }

                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = layoutParams.x
                        initialY = layoutParams.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isMoving = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()

                        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) {
                            isMoving = true
                            layoutParams.x = initialX + dx
                            layoutParams.y = initialY + dy
                            try {
                                windowManager.updateViewLayout(floatView, layoutParams)
                            } catch (e: Exception) {
                                Log.e(TAG, "Error updating view layout", e)
                            }
                        }
                        return true
                    }
                }
                return false
            }
        })
    }

    companion object {
        private const val TAG = "FloatingBallManager"
    }
}
