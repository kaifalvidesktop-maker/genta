package com.codone.genta

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowInsets
import android.widget.*
import java.text.DateFormat
import java.util.Date

const val VIOLET = 0xFF5B21B6.toInt()
const val GLOW = 0xFF8B5CF6.toInt()
private const val CARD = 0xFF0D0B14.toInt()

fun rounded(fill: Int, d: Float = android.content.res.Resources.getSystem().displayMetrics.density) = GradientDrawable().apply {
    setColor(fill); cornerRadius = 12f * d; setStroke(maxOf(1, d.toInt()), GLOW)
}

class MainActivity : Activity() {
    private lateinit var content: FrameLayout
    private var taskField: EditText? = null
    private var shownEnabled = false
    private var draft = ""
    private var tab = 0
    @Volatile private var testProvider: GeminiProvider? = null
    private val modelName = Regex("[A-Za-z0-9._-]{1,60}")
    private fun cleanModel(s: String) = s.trim().removePrefix("models/")
    private val templates = listOf("Open Settings and show battery usage", "Open YouTube and search for lofi music", "ইউটিউবে গান খুঁজে চালাও")

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun bg(fill: Int) = rounded(fill, resources.displayMetrics.density)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun text(s: String, size: Float = 15f, color: Int = Color.WHITE) = TextView(this).apply { text = s; textSize = size; setTextColor(color) }
    private fun input(hintText: String, value: String = "") = EditText(this).apply {
        hint = hintText; setText(value); setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
        background = bg(CARD); setPadding(dp(14), dp(12), dp(14), dp(12))
    }
    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label; setTextColor(Color.WHITE); background = bg(VIOLET); isAllCaps = false; minHeight = dp(48); setOnClickListener { click() }
    }
    private fun title(s: String, size: Float) = text(s, size, GLOW).apply { isAccessibilityHeading = true }

    // One line of the setup checklist: a tick when done, otherwise an action button.
    private fun step(done: Boolean, label: String, action: String, click: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(text((if (done) "✓ " else "○ ") + label, 15f, if (done) GLOW else Color.WHITE))
        if (!done) addView(button(action, click))
    }

    private fun column(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(20))
        views.forEach { put(it) }
    }
    private fun LinearLayout.put(v: View) = addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    private fun card(vararg views: View) = column(*views).apply { background = bg(CARD) }
    private fun show(page: View) { content.removeAllViews(); content.addView(ScrollView(this).apply { addView(page) }) }
    private fun ask(title: String, message: String, yes: String, action: () -> Unit) =
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton(yes) { _, _ -> action() }.setNegativeButton("Cancel", null).show()

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab); out.putString("draft", draft) }

    override fun onDestroy() { testProvider?.cancel(); testProvider = null; super.onDestroy() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        tab = state?.getInt("tab") ?: 0
        draft = state?.getString("draft") ?: ""
        content = FrameLayout(this)
        val nav = LinearLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            listOf("Home", "History", "Settings").forEachIndexed { i, label ->
                addView(Button(this@MainActivity).apply {
                    text = label; isAllCaps = false; setTextColor(GLOW); setBackgroundColor(Color.BLACK); minHeight = dp(48)
                    setOnClickListener { tab = i; showTab() }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK)
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f)); addView(nav)
            // Android 15 draws apps edge to edge: keep content clear of the status bar, navigation bar and keyboard.
            setOnApplyWindowInsetsListener { v, insets ->
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                WindowInsets.CONSUMED
            }
        })
        showTab()
    }

    private fun showTab() = show(when (tab) { 1 -> history(); 2 -> settings(); else -> home() })

    override fun onResume() { super.onResume(); if (tab == 0 && taskField != null && shownEnabled != (GentaService.instance != null)) show(home()) }

    private fun home(): View {
        val field = input("Type a task, or tap the mic", draft).also { taskField = it }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { draft = s?.toString() ?: "" }
        })
        shownEnabled = GentaService.instance != null
        val page = column(title("Genta", 34f), text("Your AI phone agent", 14f, Color.GRAY))
        val keyOk = SecureKey.has(this)
        val consentOk = Store.hasConsent(this)
        if (!(keyOk && shownEnabled && consentOk)) {
            page.put(card(
                title("Get ready", 18f),
                step(keyOk, "Add your Gemini API key", "Open Settings") { tab = 2; showTab() },
                step(shownEnabled, "Turn on Genta in Accessibility", "Open Accessibility") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                step(consentOk, "Read how screen text is used", "Read and agree") { showConsent { showTab() } },
                text("Switch greyed out? App info → ⋮ → Allow restricted settings.", 12f, Color.GRAY)))
        }
        val lost = Store.interrupted(this)
        if (lost != null && GentaService.instance?.running != true) {
            page.put(card(text("Your last task was interrupted:", 13f, Color.GRAY), text(lost, 15f),
                button("Put it back in the box") { field.setText(lost); Store.clearRunning(this); showTab() },
                button("Dismiss") { Store.clearRunning(this); showTab() }))
        }
        page.put(field)
        page.put(LinearLayout(this).apply {
            addView(button("Mic") { listen() }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("Run") { run(field.text.toString().trim()) }, LinearLayout.LayoutParams(0, -2, 2f))
        })
        page.put(button("Save this task") {
            val t = field.text.toString().trim()
            when {
                t.isEmpty() -> toast("Type a task first")
                t.length > 1000 -> toast("Task is too long (max 1000 characters)")
                else -> { Store.addSaved(this, t); showTab() }
            }
        })
        val saved = Store.saved(this)
        if (saved.isNotEmpty()) {
            page.put(text("Saved (hold to delete)", 13f, Color.GRAY))
            saved.forEach { t ->
                page.put(button(t) { field.setText(t) }.apply { setOnLongClickListener { ask("Delete saved task?", t, "Delete") { Store.removeSaved(this@MainActivity, t); showTab() }; true } })
            }
        }
        page.put(text("Try one", 13f, Color.GRAY))
        templates.forEach { t -> page.put(button(t) { field.setText(t) }) }
        page.put(text("Screen text is sent to Google Gemini while a task runs. Needs internet.", 12f, Color.GRAY))
        return page
    }

    private fun run(task: String) {
        val service = GentaService.instance
        val key = SecureKey.load(this)
        val model = cleanModel(Store.str(this, "model")).ifBlank { "gemini-3.5-flash-lite" }
        when {
            service == null -> toast("Enable Genta in Accessibility first")
            service.running -> toast("A task is already running. Stop it first.")
            key.isEmpty() -> toast(when {
                SecureKey.transientFailure -> "Could not read the saved key right now. Try again."
                SecureKey.unreadable(this) -> "Your saved API key could not be read. Please enter it again in Settings."
                else -> "Add your API key in Settings" })
            task.isEmpty() -> toast("Type a task first")
            task.length > 1000 -> toast("Task is too long (max 1000 characters)")
            !online() -> toast("No internet connection")
            !Store.hasConsent(this) -> showConsent { run(task) }
            else -> service.start(task, GeminiProvider(this, key, model))
        }
    }

    private fun showConsent(after: () -> Unit) = ask("How Genta uses your screen",
        "While a task runs, the visible text of your screen is sent to Google Gemini using your API key. Long numbers, emails, codes and password fields are masked first, but masking can miss things. Genta stops on password screens and in banking apps. Free-tier data may be used by Google to improve its products.",
        "I agree") { Store.setConsent(this); after() }

    private fun online(): Boolean {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private fun listen() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Store.str(this, "lang").ifBlank { "bn-BD" })
        try { startActivityForResult(intent, 1) } catch (e: ActivityNotFoundException) { toast("No speech service on this phone") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request == 1 && result == RESULT_OK) data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { taskField?.setText(it) }
    }

    private fun history(): View {
        taskField = null
        val page = column(title("History", 28f))
        if (!Store.historyEnabled(this)) page.put(text("History is turned off in Settings.", 14f, Color.GRAY))
        val items = Store.history(this)
        if (items.isEmpty() && Store.historyEnabled(this)) page.put(text("No tasks yet. Run one from Home.", 14f, Color.GRAY))
        for (e in items) {
            val whenText = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(e.at))
            val stepsView = text(e.steps.joinToString("\n"), 12f, Color.GRAY).apply { visibility = View.GONE }
            val hint = if (e.steps.isEmpty()) "" else " · tap for steps"
            page.put(card(text(e.task, 16f), text(e.result, 14f, GLOW), text("$whenText · ${e.seconds}s$hint", 12f, Color.GRAY), stepsView).apply {
                if (e.steps.isNotEmpty()) setOnClickListener {
                    val open = stepsView.visibility == View.GONE
                    stepsView.visibility = if (open) View.VISIBLE else View.GONE
                    stateDescription = if (open) "Expanded" else "Collapsed"
                }
            })
        }
        if (items.isNotEmpty()) page.put(button("Clear history") { ask("Clear history?", "All saved task history will be deleted.", "Clear") { Store.clearHistory(this); showTab() } })
        return page
    }

    private fun settings(): View {
        taskField = null
        val key = input("New API key (saved encrypted)").apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val keyLabel = when {
            SecureKey.has(this) -> "API key: saved ✓"
            SecureKey.unreadable(this) -> "API key: saved key could not be read, please enter it again"
            else -> "API key: not set"
        }
        val keyStatus = text(keyLabel, 13f, if (SecureKey.has(this)) GLOW else Color.GRAY)
        val model = input("Model", cleanModel(Store.str(this, "model")).ifBlank { "gemini-3.5-flash-lite" })
        val instructions = input("Custom instructions, e.g. always reply in Bangla", Store.str(this, "instructions"))
        val blocked = input("Extra blocked apps (name or package), comma separated", Store.str(this, "blocked"))
        val lang = Button(this).apply {
            fun label() = if (Store.str(this@MainActivity, "lang") == "en-US") "Voice language: English" else "Voice language: Bangla"
            text = label(); isAllCaps = false; setTextColor(Color.WHITE); background = bg(CARD); minHeight = dp(48)
            setOnClickListener { Store.put(this@MainActivity, "lang", if (Store.str(this@MainActivity, "lang") == "en-US") "bn-BD" else "en-US"); text = label() }
        }
        val historySwitch = Switch(this).apply {
            text = "Save task history on this phone"; setTextColor(Color.WHITE); isChecked = Store.historyEnabled(this@MainActivity)
            var listener: CompoundButton.OnCheckedChangeListener? = null
            listener = CompoundButton.OnCheckedChangeListener { b, on ->
                if (!on && Store.history(this@MainActivity).isNotEmpty()) {
                    b.setOnCheckedChangeListener(null); b.isChecked = true; b.setOnCheckedChangeListener(listener)
                    ask("Turn off history?", "Your saved history will be deleted.", "Turn off") { Store.setHistoryEnabled(this@MainActivity, false); showTab() }
                } else Store.setHistoryEnabled(this@MainActivity, on)
            }
            setOnCheckedChangeListener(listener)
        }
        return column(
            title("Settings", 28f), keyStatus, key, model, instructions, blocked, lang,
            button("Save") {
                val m = cleanModel(model.text.toString())
                if (!modelName.matches(m)) { toast("Model name may only use letters, numbers, dots and dashes"); return@button }
                if (key.text.isNotBlank() && !SecureKey.save(this, key.text.toString().trim())) { toast("Could not save the key securely on this phone"); return@button }
                Store.put(this, "model", m)
                Store.put(this, "instructions", instructions.text.toString().trim().take(500))
                Store.put(this, "blocked", blocked.text.toString().trim().take(300))
                toast("Saved"); showTab()
            },
            button("Test connection") {
                if (testProvider != null) { toast("Already testing..."); return@button }
                val typed = key.text.toString().trim()
                val k = typed.ifEmpty { SecureKey.load(this) }
                val m = cleanModel(model.text.toString())
                when {
                    k.isEmpty() -> toast(when {
                        typed.isEmpty() && SecureKey.transientFailure -> "Could not read the saved key right now. Try again."
                        typed.isEmpty() && SecureKey.unreadable(this) -> "Your saved API key could not be read. Please enter it again."
                        else -> "Add a key first" })
                    !modelName.matches(m) -> toast("Check the model name")
                    else -> {
                        val p = GeminiProvider(applicationContext, k, m)
                        testProvider = p
                        toast("Testing...")
                        Thread {
                            val msg = try { p.ask("Reply with JSON only.", "Reply with {\"ok\":true}"); "Connection works" }
                                catch (e: InterruptedException) { null }
                                catch (e: AiException) { e.message ?: "Failed" }
                                catch (e: Exception) { "Failed: ${e.javaClass.simpleName}" }
                                finally { if (testProvider === p) testProvider = null }
                            if (msg != null) runOnUiThread { if (!isDestroyed && !isFinishing) toast(msg) }
                        }.start()
                    }
                }
            },
            button("Remove saved key") { ask("Remove key?", "You will need to enter it again before running tasks.", "Remove") { SecureKey.remove(this); showTab() } },
            card(title("Privacy", 16f), historySwitch,
                button("Delete all my data") {
                    ask("Delete everything?", "This stops any running task and removes your API key, history, saved tasks, usage and settings from this phone.", "Delete") {
                        GentaService.instance?.stopTask(); Store.wipeAll(this); draft = ""; toast("All data deleted"); showTab()
                    }
                }),
            card(title("API usage", 16f), text(Store.usageSummary(this), 13f, Color.GRAY), button("Reset usage") { Store.resetUsage(this); showTab() }),
            text("Genta stops on password screens and in apps whose names look like banking, wallet, payment or system apps. This check is rule based and can miss apps. Task history stays on this phone.", 12f, Color.GRAY)
        )
    }
}
