package com.threadmind.app.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import com.threadmind.app.MainActivity
import com.threadmind.app.R
import kotlin.math.abs

/** A draggable button over other apps that opens ThreadMind. It reads nothing from the screen. */
class BubbleService : Service() {
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private var bubble: ImageView? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        if (intent?.action == ACTION_STOP || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        if (bubble == null) showBubble()
        return START_STICKY
    }

    private fun startInForeground() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("bubble", "Floating bubble", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "bubble")
            .setSmallIcon(R.drawable.ic_mono)
            .setContentTitle("ThreadMind bubble is on")
            .setContentIntent(PendingIntent.getActivity(this, 0, openIntent(), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, notification)
    }

    private fun openIntent() = Intent(this, MainActivity::class.java).setAction(ACTION_OPEN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    private fun showBubble() {
        val dp = resources.displayMetrics.density
        val size = (56 * dp).toInt()
        val view = ImageView(this).apply {
            setImageResource(R.drawable.ic_fg)
            contentDescription = "Open ThreadMind"
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(getColor(R.color.ic_bg)) }
            elevation = 6 * dp
            setOnClickListener { startActivity(openIntent()) }
        }
        val lp = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.LEFT; x = resources.displayMetrics.widthPixels - size; y = resources.displayMetrics.heightPixels / 3 }

        var startX = 0; var startY = 0; var downX = 0f; var downY = 0f; var dragging = false
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startX = lp.x; startY = lp.y; downX = e.rawX; downY = e.rawY; dragging = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop) dragging = true
                    if (dragging) {
                        lp.x = startX + (e.rawX - downX).toInt()
                        lp.y = startY + (e.rawY - downY).toInt()
                        windows.updateViewLayout(v, lp)
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragging) v.performClick() else {
                    // Settle against the nearer side so it never covers the conversation.
                    val width = resources.displayMetrics.widthPixels
                    lp.x = if (lp.x + size / 2 < width / 2) 0 else width - size
                    windows.updateViewLayout(v, lp)
                }
            }
            true
        }
        windows.addView(view, lp)
        bubble = view
    }

    override fun onDestroy() {
        running = false
        bubble?.let { windows.removeView(it) }
        bubble = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_OPEN = "com.threadmind.app.OPEN_FROM_BUBBLE"
        private const val ACTION_STOP = "com.threadmind.app.STOP_BUBBLE"
        @Volatile var running = false
            private set
    }
}
