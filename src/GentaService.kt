package com.codone.genta

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

// One tappable or readable thing on screen, copied at read time. The live node can go stale, this cannot.
class Item(val cls: String, val label: String, val viewId: String, val bounds: Rect, val context: String)
class Screen(val text: String, val items: List<Item>, val nodes: List<AccessibilityNodeInfo>, val hasPassword: Boolean, val app: String)

class GentaService : AccessibilityService() {
    companion object { @Volatile var instance: GentaService? = null }

    private val main = Handler(Looper.getMainLooper())
    private val answers = LinkedBlockingQueue<Boolean>()
    @Volatile private var agent: Agent? = null
    private var glow: View? = null
    private var pulse: ValueAnimator? = null
    private var panel: LinearLayout? = null
    private var status: TextView? = null
    private var statusBeforePause = ""
    private var confirmRow: LinearLayout? = null
    private var pauseButton: Button? = null
    private var steerButton: Button? = null
    private var stopButton: Button? = null
    private var steerPanel: LinearLayout? = null
    private var autoClose: Runnable? = null
    private var steerResume: Runnable? = null

    val running: Boolean get() = agent?.isAlive == true
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun bg(fill: Int) = rounded(fill, resources.displayMetrics.density)
    private fun applyTopInset(v: View) {
        v.setOnApplyWindowInsetsListener { view, insets ->
            val top = insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            val p = view.layoutParams as? WindowManager.LayoutParams
            val padTop = if (p?.gravity == Gravity.TOP) dp(8) + top else dp(8)
            view.setPadding(dp(12), padTop, dp(12), dp(8))
            insets
        }
    }

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { } // another service asking for focus must not kill a running task
    override fun onUnbind(intent: Intent?): Boolean { stopTask(); instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { stopTask(); instance = null; super.onDestroy() }

    fun start(task: String, provider: AiProvider) {
        stopTask()
        showOverlay()
        performGlobalAction(GLOBAL_ACTION_HOME)
        agent = Agent(this, task, provider).also { it.start() }
    }

    // STOP: flags the agent first so no further action can start, then removes the overlay.
    fun stopTask() {
        agent?.cancel()
        agent = null
        answers.offer(false)
        hideOverlay()
    }

    fun say(from: Agent, message: String) { main.post { if (agent === from && !from.isPaused()) status?.text = message } }

    fun finishTask(from: Agent, message: String) {
        main.post {
            if (agent !== from) return@post
            status?.text = message
            confirmRow?.visibility = View.GONE
            pauseButton?.visibility = View.GONE
            steerButton?.visibility = View.GONE
            hideSteer()
            stopButton?.text = "Close"
            pulse?.cancel()
            glow?.alpha = 1f
            glow?.animate()?.alpha(0f)?.setDuration(1500)
            autoClose?.let { main.removeCallbacks(it) }
            autoClose = Runnable { autoClose = null; if (agent === from) stopTask() }.also { main.postDelayed(it, 60000) }
        }
    }

    // Blocks the agent thread until the user answers. The wait does not count time spent paused.
    fun confirm(from: Agent, question: String): Choice {
        answers.clear()
        main.post { if (agent === from) { status?.text = "Waiting for you: $question"; confirmRow?.visibility = View.VISIBLE } }
        var waited = 0L
        var choice = Choice.TIMEOUT
        while (waited < 120_000 && !from.isStopped) {
            val r = answers.poll(300, TimeUnit.MILLISECONDS)
            if (r != null) { choice = if (r) Choice.YES else Choice.NO; break }
            if (!from.isPaused()) waited += 300
        }
        main.post { confirmRow?.visibility = View.GONE }
        return if (from.isStopped) Choice.NO else choice
    }

    private fun params(height: Int, flags: Int) = WindowManager.LayoutParams(
        -1, height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, PixelFormat.TRANSLUCENT)

    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(Color.WHITE); background = bg(VIOLET); minHeight = dp(48); setOnClickListener { click() }
    }

    private fun showOverlay() {
        hideOverlay()
        statusBeforePause = ""
        val windows = getSystemService(WINDOW_SERVICE) as WindowManager
        val border = object : View(this) {
            val paint = Paint().apply { color = GLOW; style = Paint.Style.STROKE; strokeWidth = dp(8).toFloat(); maskFilter = BlurMaskFilter(dp(8).toFloat(), BlurMaskFilter.Blur.NORMAL) }
            override fun onDraw(canvas: Canvas) = canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
        border.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        border.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        windows.addView(border, params(-1, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE))
        glow = border
        pulse = ValueAnimator.ofFloat(0.2f, 1f).apply {
            duration = 1000; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
            addUpdateListener { border.alpha = it.animatedValue as Float }
            start()
        }
        status = TextView(this).apply { setTextColor(Color.WHITE); maxLines = 10; text = "Starting..."; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        confirmRow = LinearLayout(this).apply {
            visibility = View.GONE
            addView(button("Allow") { answers.offer(true) })
            addView(button("No") { answers.offer(false) })
        }
        pauseButton = button("Pause") { togglePause() }
        steerButton = button("Steer") { showSteer() }
        stopButton = button("STOP") { stopTask() }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)); background = bg(Color.BLACK)
            addView(status); addView(confirmRow)
            addView(LinearLayout(this@GentaService).apply { addView(pauseButton); addView(steerButton); addView(stopButton) })
        }
        applyTopInset(panel!!)
        windows.addView(panel, params(-2, 0).apply { gravity = Gravity.BOTTOM })
    }

    private fun togglePause() {
        val a = agent ?: return
        steerResume?.let { main.removeCallbacks(it); steerResume = null }
        if (a.isPaused()) a.resumeTask() else { statusBeforePause = status?.text?.toString() ?: ""; a.pauseTask() }
        showPaused(a.isPaused())
    }

    private fun showPaused(p: Boolean) {
        pauseButton?.text = if (p) "Resume" else "Pause"
        status?.text = if (p) "Paused. You can use your phone. Press Resume when done." else statusBeforePause.ifBlank { "Working..." }
        if (p) pulse?.pause() else pulse?.resume()
    }

    // Pauses the task and opens a small typing box. The box is removed before the task resumes so focus returns to the app.
    private fun showSteer() {
        val a = agent ?: return
        if (steerPanel != null) return
        steerResume?.let { main.removeCallbacks(it); steerResume = null }
        val wasPaused = a.isPaused()
        if (!wasPaused) { statusBeforePause = status?.text?.toString() ?: ""; a.pauseTask() }
        showPaused(true)
        val box = EditText(this).apply {
            hint = "Change the task, or answer Genta"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            background = bg(0xFF111111.toInt()); setPadding(dp(10), dp(8), dp(10), dp(8)); maxLines = 3
        }
        fun close(send: Boolean) {
            val text = box.text.toString().trim()
            hideSteer()
            if (send && text.isNotEmpty()) a.steer(text)
            if (!wasPaused) {
                steerResume = Runnable {
                    steerResume = null
                    if (agent === a && a.isPaused()) { a.resumeTask(); showPaused(false) }
                }.also { main.postDelayed(it, 400) }
            }
        }
        steerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)); background = bg(Color.BLACK)
            addView(box)
            addView(LinearLayout(this@GentaService).apply { addView(button("Send") { close(true) }); addView(button("Cancel") { close(false) }) })
        }
        applyTopInset(steerPanel!!)
        val p = WindowManager.LayoutParams(-1, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP }
        (getSystemService(WINDOW_SERVICE) as WindowManager).addView(steerPanel, p)
        box.requestFocus()
        box.post { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(box, InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun hideSteer() {
        steerResume?.let { main.removeCallbacks(it); steerResume = null }
        steerPanel?.let { try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } catch (e: IllegalArgumentException) { } }
        steerPanel = null
    }

    private fun hideOverlay() {
        autoClose?.let { main.removeCallbacks(it); autoClose = null }
        hideSteer()
        val windows = getSystemService(WINDOW_SERVICE) as WindowManager
        pulse?.cancel()
        for (v in listOf(glow, panel)) {
            if (v != null) try { windows.removeView(v) } catch (e: IllegalArgumentException) { Log.w("Genta", "Overlay was already removed") }
        }
        glow = null; panel = null; status = null; confirmRow = null; pauseButton = null; stopButton = null; steerButton = null; pulse = null
    }

    private fun hasPassword(n: AccessibilityNodeInfo?, depth: Int = 0, seen: IntArray = intArrayOf(0)): Boolean {
        if (n == null || depth > 50 || ++seen[0] > 3000) return false
        if (n.isPassword && n.isVisibleToUser) return true
        for (i in 0 until n.childCount) {
            if (hasPassword(n.getChild(i), depth + 1, seen)) return true
        }
        return false
    }

    fun screenHasPassword(): Boolean = hasPassword(rootInActiveWindow)

    fun readScreen(): Screen {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        val items = mutableListOf<Item>()
        val out = StringBuilder()
        var truncated = false
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            if (nodes.size >= 120) { truncated = true; return }
            if (n.isVisibleToUser) {
                val hidden = n.isEditable && Safety.isSensitiveField(n.viewIdResourceName ?: "", n.hintText?.toString() ?: "", n.contentDescription?.toString() ?: "")
                // Mask first, cut after, so a cut-off email or card number is never half visible.
                val label = if (hidden) "[hidden field]" else Safety.neutralize(Safety.redact(labelOf(n))).take(80)
                if (n.isClickable || n.isEditable || n.isScrollable || label.isNotEmpty()) {
                    out.append("#${nodes.size} ${n.className?.toString()?.substringAfterLast('.')} \"$label\"")
                    if (n.isClickable) out.append(" clickable")
                    if (n.isEditable) out.append(" editable")
                    if (n.isScrollable) out.append(" scrollable")
                    out.append('\n')
                    val bounds = Rect().also { n.getBoundsInScreen(it) }
                    items.add(Item(n.className?.toString() ?: "", label, n.viewIdResourceName ?: "", bounds, if (n.isClickable) Safety.redact(targetText(n)).take(600) else label))
                    nodes.add(n)
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        val root = rootInActiveWindow
        val app = root?.packageName?.toString() ?: ""
        if (app != packageName) walk(root)
        if (truncated) out.append("(more elements exist; scroll to see them)\n")
        return Screen("app: $app\n$out", items, nodes, hasPassword(root), app)
    }

    // Reads the screen again and returns the live node that matches what the AI chose, or null if it is gone.
    fun resolve(item: Item, app: String): AccessibilityNodeInfo? {
        val fresh = readScreen()
        if (fresh.app != app || fresh.hasPassword) return null
        fun gap(r: Rect) = Math.abs(r.centerX() - item.bounds.centerX()) + Math.abs(r.centerY() - item.bounds.centerY())
        val same = fresh.items.indices.filter { fresh.items[it].cls == item.cls && fresh.items[it].viewId == item.viewId }
        // Same label first. A changing label (timer, counter) still matches by id.
        val candidates = same.filter { fresh.items[it].label == item.label }.ifEmpty { if (item.viewId.isNotEmpty()) same else emptyList() }
        val best = candidates.minByOrNull { gap(fresh.items[it].bounds) } ?: return null
        return if (gap(fresh.items[best].bounds) <= dp(64)) fresh.nodes[best] else null
    }

    fun labelOf(n: AccessibilityNodeInfo): String {
        if (n.isPassword) return ""
        val text = listOf(n.text, n.contentDescription, n.hintText).firstOrNull { !it.isNullOrBlank() }
        return text?.toString()?.replace('\n', ' ')?.take(1000) ?: ""
    }

    // All text inside the button that a click would really press.
    fun targetText(node: AccessibilityNodeInfo): String {
        var n: AccessibilityNodeInfo = node
        var hops = 0
        while (!n.isClickable && hops++ < 25) n = n.parent ?: break
        val sb = StringBuilder()
        var visited = 0
        fun all(x: AccessibilityNodeInfo?, depth: Int) {
            if (x == null || depth > 25 || ++visited > 400 || sb.length >= 1500) return
            val l = labelOf(x)
            if (l.isNotEmpty()) { if (sb.isNotEmpty()) sb.append(' '); sb.append(l) }
            for (i in 0 until x.childCount) {
                if (sb.length >= 1500) return
                all(x.getChild(i), depth + 1)
            }
        }
        all(if (n.isClickable) n else node, 0)
        return sb.toString().take(1500)
    }

    fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) { "" }

    // Keeps our own panel out of the way of the next tap.
    private fun movePanel(tapY: Float) = main.post {
        val view = panel ?: return@post
        val p = view.layoutParams as WindowManager.LayoutParams
        p.gravity = if (tapY > resources.displayMetrics.heightPixels / 2) Gravity.TOP else Gravity.BOTTOM
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(view, p)
            view.requestApplyInsets()
        } catch (e: IllegalArgumentException) { }
    }

    fun click(node: AccessibilityNodeInfo): Boolean {
        if (!node.isEnabled) return false
        val r = Rect().also { node.getBoundsInScreen(it) }
        val m = resources.displayMetrics
        if (r.isEmpty || r.right <= 0 || r.bottom <= 0 || r.left >= m.widthPixels || r.top >= m.heightPixels) return false
        movePanel(r.exactCenterY())
        Thread.sleep(250)
        var n: AccessibilityNodeInfo? = node
        var hops = 0
        while (n != null && !n.isClickable && hops++ < 25) n = n.parent
        if (n != null && n.isClickable && n.isEnabled && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        return gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)
    }

    fun isProtected(node: AccessibilityNodeInfo) = node.isPassword || Safety.isSensitiveField(node.viewIdResourceName ?: "", node.hintText?.toString() ?: "", node.contentDescription?.toString() ?: "")
    fun fieldHasText(node: AccessibilityNodeInfo) = !node.isShowingHintText && !node.text.isNullOrEmpty()

    fun type(node: AccessibilityNodeInfo, value: String): Boolean {
        if (!node.isEditable || isProtected(node)) return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    // Checks the box really holds the text (ignoring case and spaces). If the app will not tell us, we assume it worked.
    fun verifyTyped(node: AccessibilityNodeInfo, value: String): Boolean {
        if (!node.refresh()) return true
        if (node.isShowingHintText) return false
        fun norm(s: String) = s.lowercase().filter { !it.isWhitespace() }
        return norm(node.text?.toString() ?: "").contains(norm(value))
    }

    fun enter(node: AccessibilityNodeInfo) = node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)

    fun scroll(down: Boolean): Boolean {
        val scrollables = readScreen().nodes.filter { it.isScrollable }.map { n -> n to Rect().also { n.getBoundsInScreen(it) } }
            .filter { (_, r) -> r.width() > 0 && r.height() > 0 }
        val box = (scrollables.filter { (_, r) -> r.height() >= r.width() }.ifEmpty { scrollables })
            .maxByOrNull { (_, r) -> r.width().toLong() * r.height() }?.first
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (box?.performAction(action) == true) return true
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        return gesture(x, m.heightPixels * if (down) 0.7f else 0.3f, x, m.heightPixels * if (down) 0.3f else 0.7f, 350)
    }

    // True only when Android reports the gesture finished, not just accepted.
    private fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        val m = resources.displayMetrics
        if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0 || x1 >= m.widthPixels || y1 >= m.heightPixels || x2 >= m.widthPixels || y2 >= m.heightPixels) return false
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val latch = CountDownLatch(1)
        var done = false
        val callback = object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { done = true; latch.countDown() }
            override fun onCancelled(g: GestureDescription?) { latch.countDown() }
        }
        if (!dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), callback, main)) return false
        latch.await(ms + 1500, TimeUnit.MILLISECONDS)
        return done
    }

    // Returns the package that was started, or null when no allowed app matches.
    fun openApp(name: String): String? {
        val q = name.trim()
        if (q.isEmpty()) return null
        val extra = Store.str(this, "blocked").take(300).split(',')
        val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it to it.loadLabel(packageManager).toString() }
            .filter { (r, label) -> r.activityInfo.packageName != packageName && !Safety.isBlockedApp(r.activityInfo.packageName, extra, label) }
        val hit = apps.firstOrNull { it.second.equals(q, true) }
            ?: (if (q.length >= 2) apps.firstOrNull { it.second.contains(q, true) } else null)
            ?: return null
        val pkg = hit.first.activityInfo.packageName
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return null
        return try { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); pkg }
        catch (e: Exception) { Log.w("Genta", "Could not launch app: ${e.javaClass.simpleName}"); null }
    }

    // Success means the app is in front, or at least the phone left the starting app/home screen (splash screens and redirects change the package).
    fun waitForApp(pkg: String, fromApp: String? = null, ms: Long = 4000): Boolean {
        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName?.takeIf { it != "android" }
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            val now = rootInActiveWindow?.packageName?.toString()
            if (now == pkg) return true
            if (now != null && now != fromApp && now != home && now != packageName && now != "com.android.systemui" && now != "android") return true
            Thread.sleep(300)
        }
        return false
    }
}
