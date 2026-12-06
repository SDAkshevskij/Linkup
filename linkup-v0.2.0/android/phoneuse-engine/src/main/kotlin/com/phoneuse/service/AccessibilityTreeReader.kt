package com.phoneuse.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.Occlusion
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.UiNode

/** Reads the accessibility windows into the pure [UiNode] model and re-resolves nodes for actions. */
class AccessibilityTreeReader(
    private val service: AccessibilityService,
    private val permittedWindow: Int,
    private val permittedPackage: String,
) {

    /**
     * Reads the approved Android window. Stops early at [deadline] (uptime ms) or after
     * [maxNodes] nodes; the snapshot then says [ScreenSnapshot.truncated]. Each node notes whether a window
     * above covers it (see [Occlusion]).
     */
    fun snapshot(
        displayWidth: Int,
        displayHeight: Int,
        density: Float = ScreenSnapshot.DEFAULT_DENSITY,
        deadline: Long = Long.MAX_VALUE,
        maxNodes: Int = MAX_NODES,
    ): ScreenSnapshot = snapshot(displayWidth, displayHeight, density, ReadBudget(deadline, maxNodes))

    /** As above, with a [budget] that another thread may extend or stop while the read runs. */
    fun snapshot(displayWidth: Int, displayHeight: Int, density: Float, budget: ReadBudget): ScreenSnapshot {
        val windows = service.windows
        // What each window covers, for the windows below it.
        val covers = windows.map { w -> w.layer to (if (coversBelow(w)) regionRects(w) else emptyList()) }
        val appRoots = ArrayList<UiNode>()
        val otherRoots = ArrayList<UiNode>()
        val systemIds = HashSet<Int>()
        var activePackage: String? = null
        var firstAppPackage: String? = null
        var ownApp = false
        var activeIsSystem = false
        var keyboard = false
        for (w in windows) {
            // The keyboard only matters as a flag; its keys would shift every element index.
            if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                keyboard = true
                continue
            }
            if (w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue
            if (w.id != permittedWindow || w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = w.root ?: continue
            val pkg = root.packageName?.toString()
            check(pkg == permittedPackage) { "App window changed" }
            val isApp = w.type == AccessibilityWindowInfo.TYPE_APPLICATION
            if (pkg == OWN_PACKAGE) {
                if (isApp) ownApp = true
                continue
            }
            if (w.isActive && activePackage == null) {
                activePackage = pkg
                activeIsSystem = w.type != AccessibilityWindowInfo.TYPE_APPLICATION
            }
            if (isApp && firstAppPackage == null) firstAppPackage = pkg
            val above = covers.filter { it.first > w.layer }.flatMap { it.second }
            val node = convert(root, w.id, emptyList(), above, displayWidth, displayHeight, budget)
            // App windows first (keeping their order), then system windows such as the status bar.
            if (isApp) {
                appRoots.add(node)
            } else {
                otherRoots.add(node)
                systemIds.add(w.id)
            }
        }
        val packageName = activePackage ?: firstAppPackage
        return ScreenSnapshot(
            packageName = packageName,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            roots = appRoots + otherRoots,
            keyboardVisible = keyboard,
            density = density,
            systemWindowIds = systemIds,
            ownAppInFront = packageName == null && ownApp,
            activeIsSystem = activeIsSystem,
            truncated = budget.truncated,
        )
    }

    /** Windows that take the touches over the windows below them (not our overlay, which passes them through). */
    private fun coversBelow(w: AccessibilityWindowInfo): Boolean = when (w.type) {
        AccessibilityWindowInfo.TYPE_APPLICATION,
        AccessibilityWindowInfo.TYPE_INPUT_METHOD,
        AccessibilityWindowInfo.TYPE_SYSTEM,
        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER,
        -> true
        else -> false
    }

    private fun regionRects(w: AccessibilityWindowInfo): List<Bounds> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val region = Region()
            w.getRegionInScreen(region)
            val out = ArrayList<Bounds>()
            val it = RegionIterator(region)
            val r = Rect()
            while (it.next(r)) out.add(Bounds(r.left, r.top, r.right, r.bottom))
            return out
        }
        val r = Rect()
        w.getBoundsInScreen(r)
        return listOf(Bounds(r.left, r.top, r.right, r.bottom))
    }

    @Suppress("DEPRECATION") // isChecked is deprecated only on API 36.
    private fun convert(
        n: AccessibilityNodeInfo,
        windowId: Int,
        path: List<Int>,
        above: List<Bounds>,
        width: Int,
        height: Int,
        budget: ReadBudget,
    ): UiNode {
        check(n.packageName?.toString() == permittedPackage) { "Window contains a different app" }
        check(!n.isPassword && (Build.VERSION.SDK_INT < 34 || !n.isAccessibilityDataSensitive)) { "Protected field on screen" }
        val r = Rect()
        n.getBoundsInScreen(r)
        val bounds = Bounds(r.left, r.top, r.right, r.bottom)
        val visibleToUser = n.isVisibleToUser
        val offScreen = !bounds.isEmpty &&
            (bounds.right <= 0 || bounds.bottom <= 0 || bounds.left >= width || bounds.top >= height)
        val children = ArrayList<UiNode>()
        // A hidden view off the screen (a pre-laid-out page, an off-screen pager tab) shows nothing below it.
        if (!(offScreen && !visibleToUser) && !budget.spent()) {
            for (i in 0 until n.childCount) {
                if (budget.truncated) break
                val c = n.getChild(i) ?: continue
                children.add(convert(c, windowId, path + i, above, width, height, budget))
            }
        }
        var uncovered: Bounds? = null
        var covered = false
        if (above.isNotEmpty() && !bounds.isEmpty) {
            val shown = bounds.clippedTo(width, height)
            val part = Occlusion.visiblePart(shown, above)
            if (part == null) covered = true else if (part != shown) uncovered = part
        }
        // Lists offer forward / down only while there is more to see, so these say whether the list goes on.
        val acts = if (n.isScrollable) n.actionList else emptyList()
        val down = AccessibilityAction.ACTION_SCROLL_DOWN in acts
        val up = AccessibilityAction.ACTION_SCROLL_UP in acts
        val right = AccessibilityAction.ACTION_SCROLL_RIGHT in acts
        val left = AccessibilityAction.ACTION_SCROLL_LEFT in acts
        return UiNode(
            windowId = windowId,
            path = path,
            className = n.className?.toString(),
            text = if (n.isEditable || !visibleToUser) null else visibleText(n.text),
            contentDescription = if (n.isEditable || !visibleToUser) null else visibleText(n.contentDescription),
            hint = visibleText(n.hintText),
            viewId = n.viewIdResourceName,
            bounds = bounds,
            clickable = n.isClickable,
            longClickable = n.isLongClickable,
            editable = n.isEditable,
            scrollable = n.isScrollable,
            checkable = n.isCheckable,
            checked = n.isChecked,
            enabled = n.isEnabled,
            focused = n.isFocused,
            selected = n.isSelected,
            password = n.isPassword,
            moreAfter = down || right || AccessibilityAction.ACTION_SCROLL_FORWARD in acts,
            moreBefore = up || left || AccessibilityAction.ACTION_SCROLL_BACKWARD in acts,
            horizontal = (left || right) && !(up || down),
            visibleToUser = visibleToUser,
            hasRange = n.rangeInfo != null,
            uncovered = uncovered,
            covered = covered || !visibleToUser,
            children = children,
        )
    }

    /**
     * Finds a matching node at the exact approved window id and child path.
     */
    fun resolve(node: UiNode): AccessibilityNodeInfo? {
        if (node.windowId != permittedWindow) return null
        val window = service.windows.firstOrNull { it.id == node.windowId } ?: return null
        val root = window.root ?: return null
        if (root.packageName?.toString() != permittedPackage) return null
        var cur: AccessibilityNodeInfo? = root
        for (i in node.path) {
            cur = cur?.getChild(i)
            if (cur == null) break
        }
        return cur?.takeIf { it.packageName?.toString() == permittedPackage && !it.isPassword && matchesAtPath(it, node) }
    }

    /** Semantic action from OpenPhoneUse's AccessibilityDeviceController.click, scoped to the exact node. */
    fun click(node: UiNode, beforeAction: () -> Unit): Boolean {
        val live = exactNode(node) ?: return false
        if (!live.isClickable || live.isEditable ||
            live.text?.toString() != node.text || live.contentDescription?.toString() != node.contentDescription) return false
        beforeAction()
        return live.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun canEnterText(node: UiNode): Boolean = editableNode(node)?.let(::isEmptyField) == true

    /** OpenPhoneUse's ACTION_SET_TEXT path with the approved field fixed before dispatch. */
    fun enterText(node: UiNode, text: String, beforeAction: () -> Unit): Boolean {
        val live = editableNode(node)?.takeIf(::isEmptyField) ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text) }
        beforeAction()
        return live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)
    }

    fun matchesEnteredText(node: UiNode, expected: String): Boolean {
        val live = editableNode(node) ?: return false
        return !live.isShowingHintText && live.text?.toString() == expected
    }

    private fun isEmptyField(node: AccessibilityNodeInfo): Boolean = node.isShowingHintText || node.text.isNullOrEmpty()

    private fun editableNode(node: UiNode): AccessibilityNodeInfo? = exactNode(node)?.takeIf {
        it.isEditable && AccessibilityAction.ACTION_SET_TEXT in it.actionList && it.hintText?.toString() == node.hint
    }

    private fun exactNode(node: UiNode): AccessibilityNodeInfo? {
        val live = resolve(node) ?: return null
        if (!live.refresh() || !live.isVisibleToUser || !live.isEnabled || live.isPassword ||
            (Build.VERSION.SDK_INT >= 34 && live.isAccessibilityDataSensitive)) return null
        return live.takeIf {
            it.packageName?.toString() == permittedPackage && boundsOf(it) == node.bounds &&
                it.className?.toString() == node.className && it.viewIdResourceName == node.viewId
        }
    }

    private fun boundsOf(n: AccessibilityNodeInfo): Bounds {
        val r = Rect()
        n.getBoundsInScreen(r)
        return Bounds(r.left, r.top, r.right, r.bottom)
    }

    private fun matchesAtPath(live: AccessibilityNodeInfo, node: UiNode): Boolean =
        NodeMatch.atPath(
            node,
            live.className?.toString(),
            live.viewIdResourceName,
            live.text?.toString(),
            live.contentDescription?.toString(),
            boundsOf(live),
        )

    private fun visibleText(value: CharSequence?): String? = value?.toString()?.take(240)
        ?.replace(privateNumbers, "••••")?.replace(hiddenControls, " ")

    companion object {
        const val OWN_PACKAGE = "com.phoneuse"

        /** A read stops after this many nodes (the model is shown at most a few hundred elements). */
        const val MAX_NODES = 3000
        private val privateNumbers = Regex("(?<!\\p{Nd})\\p{Nd}(?:[ -]?\\p{Nd}){3,}")
        private val hiddenControls = Regex("[\\p{Cc}\\p{Cf}]")
    }
}
