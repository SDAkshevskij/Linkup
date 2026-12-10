package com.phoneuse.service

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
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
import android.widget.LinearLayout
import android.widget.TextView
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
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
        private var indicator: LinearLayout? = null
        private var observedWindow: Int? = null
        private var presented: Presented? = null
        @Volatile private var decision: CompletableDeferred<Boolean>? = null

        private data class Presented(val id: String, val screen: CompressedScreen)

        internal fun displayIndicator() {
            val stop = Button(host).apply {
                text = "Остановить агента"
                setTextColor(0xffffb1a9.toInt())
                background = surface(0xff352520.toInt(),0xff835048.toInt())
                setPadding(dp(12),0,dp(12),0)
                setOnClickListener { stop() }
            }
            val controls = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                addView(stop)
            }
            val overlay = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(8)
                y = dp(8)
            }
            host.manager.addView(controls, overlay)
            indicator = controls
            host.main.postDelayed(expiry, 120_000L)
        }

        @Synchronized fun observe(): String = runBlocking {
            check(Build.VERSION.SDK_INT >= 34) { "Window selection is unavailable" }
            checkCurrent()
            val window = host.foregroundWindow(packageName).id
            check(observedWindow == null || observedWindow == window) { "App window changed" }
            host.verifyWindow(window) { checkCurrentWindow(window) }
            checkCurrentWindow(window)
            val screenshot = readTree(window)
            check(!screenshot.truncated && screenshot.packageName == packageName) { "App window changed or is too large" }
            host.verifyWindow(window) { checkCurrentWindow(window) }
            checkCurrentWindow(window)
            val screen = TreeCompressor.compress(screenshot, maxElements = 120)
            val id = UUID.randomUUID().toString()
            val observation = "snapshot $id\n${screen.text}".take(12_000)
            observedWindow = window
            presented = Presented(id, screen)
            observation
        }

        @Synchronized fun click(snapshot: String, element: Int): String = runBlocking {
            checkCurrent()
            val current = presented?.takeIf { it.id == snapshot } ?: return@runBlocking "stale"
            val node = visibleTarget(current,element)?.takeIf { it.clickable && !it.editable } ?: return@runBlocking "unavailable"
            val label = (node.text ?: node.contentDescription)?.takeIf { it.isNotBlank() && it.length <= 80 }
                ?: return@runBlocking "unavailable"
            val window = checkNotNull(observedWindow)
            checkCurrentWindow(window)
            presented = null
            if (!confirmAction(label,"Подтвердить нажатие")) return@runBlocking "declined"
            val fresh = recheckTarget(window,node) ?: return@runBlocking "stale"
            checkCurrentWindow(window)
            if (!AccessibilityTreeReader(host, window, packageName).click(node) { checkCurrentWindow(window) }) {
                return@runBlocking "unavailable"
            }
            for (attempt in 1..3) {
                delay(180)
                checkCurrent()
                val nextWindow = host.foregroundWindow(packageName).id
                if (nextWindow != window) return@runBlocking confirmNewWindow(nextWindow)
                host.verifyWindow(window) { checkCurrentWindow(window) }
                val changed = readTree(window)
                checkCurrentWindow(window)
                if (!changed.truncated && changed.packageName == packageName &&
                    TreeCompressor.compress(changed, maxElements = 120).text != fresh.text) return@runBlocking "changed"
            }
            "accepted_without_visible_change"
        }

        private suspend fun confirmNewWindow(window: Int): String {
            host.verifyWindow(window) { checkCurrentWindow(window) }
            if (!confirmAction("Агенту нужен доступ к новому окну","Разрешить просмотр")) {
                return "window_declined"
            }
            host.verifyWindow(window) { checkCurrentWindow(window) }
            checkCurrentWindow(window)
            observedWindow = window
            return "window_approved"
        }

        @Synchronized fun enterText(snapshot: String, element: Int, text: String): String = runBlocking {
            checkCurrent()
            if (text.isBlank() || text.length > 160 || text.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) {
                return@runBlocking "unavailable"
            }
            val current = presented?.takeIf { it.id == snapshot } ?: return@runBlocking "stale"
            val node = visibleTarget(current,element)?.takeIf { it.editable } ?: return@runBlocking "unavailable"
            val label = node.hint?.takeIf { it.isNotBlank() && it.length <= 80 } ?: return@runBlocking "unavailable"
            val window = checkNotNull(observedWindow)
            host.verifyWindow(window) { checkCurrentWindow(window) }
            val reader = AccessibilityTreeReader(host,window,packageName)
            if (!reader.canEnterText(node)) return@runBlocking "unavailable"
            presented = null
            if (!confirmAction(label,"Ввести текст",text)) return@runBlocking "declined"
            if (recheckTarget(window,node) == null) return@runBlocking "stale"
            if (!reader.enterText(node,text) { checkCurrentWindow(window) }) return@runBlocking "unavailable"
            for (attempt in 1..3) {
                delay(180)
                host.verifyWindow(window) { checkCurrentWindow(window) }
                if (reader.matchesEnteredText(node,text)) {
                    checkCurrentWindow(window)
                    return@runBlocking "entered"
                }
            }
            "accepted_without_text_confirmation"
        }

        private fun visibleTarget(current: Presented, element: Int): UiNode? = current.screen.elements[element]?.takeIf {
            it.enabled && !it.covered && it.visibleToUser && it.uncovered == null &&
                current.screen.text.take(11_900).lineSequence().any { line -> line.startsWith("[$element] ") }
        }

        private suspend fun recheckTarget(window: Int, node: UiNode): CompressedScreen? {
            host.verifyWindow(window) { checkCurrentWindow(window) }
            val stable = readTree(window)
            check(!stable.truncated && stable.packageName == packageName) { "App window changed or is too large" }
            val fresh = TreeCompressor.compress(stable, maxElements = 120)
            return fresh.takeIf { screen -> screen.elements.values.any { it.path == node.path && it == node } }
        }

        private fun readTree(window: Int): ScreenSnapshot {
            val bounds = host.manager.currentWindowMetrics.bounds
            return AccessibilityTreeReader(host, window, packageName).snapshot(
                bounds.width(), bounds.height(), host.resources.displayMetrics.density,
                deadline = SystemClock.uptimeMillis() + 850, maxNodes = 500,
            )
        }

        private suspend fun confirmAction(target: String, verb: String, value: String? = null): Boolean {
            val reply = CompletableDeferred<Boolean>()
            decision = reply
            host.main.post {
                val overlay = indicator
                if (closed.get() || !granted.asBoolean || overlay == null || reply.isCompleted) {
                    reply.complete(false)
                    return@post
                }
                val prompt = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    background = surface(0xff1a2417.toInt(),0xff7c9950.toInt())
                    val inset = dp(8)
                    setPadding(inset, inset, inset, inset)
                    addView(TextView(host).apply {
                        text = target
                        maxWidth = dp(240)
                        setTextColor(Color.WHITE)
                        setPadding(inset, inset, inset, inset)
                    })
                    if (value != null) addView(TextView(host).apply {
                        text = value
                        setTextColor(Color.WHITE)
                        maxWidth = dp(240)
                        setPadding(inset,0,inset,inset)
                    })
                    addView(Button(host).apply {
                        text = verb
                        setTextColor(Color.BLACK)
                        background = surface(0xffc5f677.toInt(),0xffc5f677.toInt())
                        setPadding(inset,0,inset,0)
                        setOnClickListener { reply.complete(true) }
                    })
                    addView(Button(host).apply {
                        text = "Пропустить"
                        setTextColor(0xffc5f677.toInt())
                        setBackgroundColor(Color.TRANSPARENT)
                        setOnClickListener { reply.complete(false) }
                    })
                }
                overlay.addView(prompt)
                reply.invokeOnCompletion { host.main.post { overlay.removeView(prompt) } }
            }
            return try { withTimeoutOrNull(25_000) { reply.await() } == true }
            finally {
                reply.complete(false)
                decision = null
            }
        }

        private fun dp(value: Int): Int = (value * host.resources.displayMetrics.density).toInt()

        private fun surface(fill: Int, stroke: Int) = GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(1).coerceAtLeast(1),stroke)
            cornerRadius = dp(12).toFloat()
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
            decision?.complete(false)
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
