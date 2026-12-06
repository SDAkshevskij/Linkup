package com.phoneuse.service

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import com.phoneuse.screen.TreeCompressor
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.BooleanSupplier
import kotlin.coroutines.resume

/** Host for the donor tree reader. A bound service leaves every window untouched until a user starts a session. */
class LinkUpAccessibilityService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val manager get() = getSystemService(WindowManager::class.java)
    @Volatile private var session: AppScreenSession? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() { session?.stop() }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnected()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnected()
        super.onDestroy()
    }

    private fun disconnected() {
        if (instance === this) instance = null
        session?.stop()
    }

    @TargetApi(34)
    private fun foregroundWindow(packageName: String): AccessibilityWindowInfo {
        val locked = getSystemService(KeyguardManager::class.java).isDeviceLocked
        val awake = getSystemService(PowerManager::class.java).isInteractive
        check(!locked && awake) { "Android screen is locked" }
        val window = windows.singleOrNull { it.isActive && it.isFocused && it.displayId == Display.DEFAULT_DISPLAY }
        check(window?.type == AccessibilityWindowInfo.TYPE_APPLICATION && window.root?.packageName?.toString() == packageName) {
            "The approved app is not in the foreground"
        }
        return window
    }

    @TargetApi(34)
    private suspend fun screenshotProbe(window: Int): Int = withTimeoutOrNull(2_000) {
        suspendCancellableCoroutine { continuation ->
            takeScreenshotOfWindow(window, { block -> block.run() }, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    result.hardwareBuffer.close()
                    if (continuation.isActive) continuation.resume(0)
                }

                override fun onFailure(errorCode: Int) {
                    if (continuation.isActive) continuation.resume(errorCode)
                }
            })
        }
    } ?: -1

    @TargetApi(34)
    private suspend fun verifyWindow(window: Int, checkCurrentWindow: () -> Unit) {
        checkCurrentWindow()
        var result = screenshotProbe(window)
        // Android can lose its own asynchronous capture callback. Retry transient failures once.
        if (result == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT || result == ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR || result == -1) {
            delay(420)
            checkCurrentWindow()
            result = screenshotProbe(window)
        }
        check(result != ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) { "Android withheld the approved window" }
        check(result == 0) { "Android window verification failed ($result)" }
    }

    class AppScreenSession internal constructor(
        private val host: LinkUpAccessibilityService,
        private val packageName: String,
        private val granted: BooleanSupplier,
        private val cancel: Runnable,
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val expiry = Runnable { stop() }
        private var indicator: Button? = null
        private var observedWindow: Int? = null

        internal fun displayIndicator() {
            val button = Button(host).apply {
                text = "Остановить просмотр"
                setTextColor(Color.BLACK)
                setBackgroundColor(0xffc5f677.toInt())
                setOnClickListener { stop() }
            }
            val overlay = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.END }
            host.manager.addView(button, overlay)
            indicator = button
            host.main.postDelayed(expiry, 120_000L)
        }

        @Synchronized fun observe(): String = runBlocking {
            check(Build.VERSION.SDK_INT >= 34) { "Window selection is unavailable" }
            checkCurrent()
            val window = host.foregroundWindow(packageName).id
            check(observedWindow == null || observedWindow == window) { "App window changed" }
            host.verifyWindow(window) { checkCurrentWindow(window) }
            checkCurrentWindow(window)
            val bounds = host.manager.currentWindowMetrics.bounds
            val screenshot = AccessibilityTreeReader(host, window, packageName).snapshot(
                bounds.width(), bounds.height(), host.resources.displayMetrics.density,
                deadline = SystemClock.uptimeMillis() + 850, maxNodes = 500,
            )
            check(!screenshot.truncated && screenshot.packageName == packageName) { "App window changed or is too large" }
            host.verifyWindow(window) { checkCurrentWindow(window) }
            checkCurrentWindow(window)
            val observation = TreeCompressor.compress(screenshot).text.take(12_000)
            observedWindow = window
            observation
        }

        @Synchronized fun verifyDisclosure() = runBlocking {
            check(Build.VERSION.SDK_INT >= 34) { "Window selection is unavailable" }
            checkCurrent()
            val window = checkNotNull(observedWindow) { "No window was observed" }
            host.verifyWindow(window) { checkCurrentWindow(window) }
            checkCurrentWindow(window)
        }

        private fun checkCurrentWindow(window: Int) {
            checkCurrent()
            check(host.foregroundWindow(packageName).id == window) { "App window changed" }
        }

        private fun checkCurrent() {
            check(!closed.get() && host.session === this && instance === host && granted.asBoolean) { "App consent expired" }
        }

        internal fun stop() {
            if (!closeSession()) return
            cancel.run()
        }

        override fun close() { closeSession() }

        private fun closeSession(): Boolean {
            if (!closed.compareAndSet(false, true)) return false
            host.main.post {
                host.main.removeCallbacks(expiry)
                indicator?.let { view -> runCatching { host.manager.removeView(view) } }
                indicator = null
                if (host.session === this) host.session = null
            }
            return true
        }
    }

    companion object {
        @Volatile private var instance: LinkUpAccessibilityService? = null

        @JvmStatic fun available(): Boolean = Build.VERSION.SDK_INT >= 34 && instance != null

        @JvmStatic fun begin(packageName: String, granted: BooleanSupplier, cancel: Runnable): AppScreenSession? {
            if (!available() || Looper.myLooper() != Looper.getMainLooper() || !granted.asBoolean) return null
            val service = instance ?: return null
            if (service.session != null) return null
            check(packageName.matches(Regex("[A-Za-z0-9._]{1,255}")) && packageName != service.packageName)
            val session = AppScreenSession(service, packageName, granted, cancel)
            return try {
                session.displayIndicator()
                service.session = session
                session
            } catch (_: RuntimeException) {
                session.close()
                null
            }
        }
    }
}
