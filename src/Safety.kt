package com.codone.genta

// Safety rules enforced by app code. The AI model cannot switch them off.
object Safety {
    private val danger = Regex(
        "\\b(send(?:ing)?|delete[sd]?|deleting|remove[sd]?|erase|reset|pay(?:ment|ments|ing)?|buy(?:ing)?|purchase[sd]?|order(?:ing)?|transfer|confirm(?:ation)?|submit|install|uninstall|post(?:ing)?|publish|share|call|checkout|check out|subscribe|follow|approve|accept|allow|sign out|log out|logout|withdraw|donate|proceed)\\b" +
        "|পাঠান|পাঠাও|মুছ|ডিলিট|পেমেন্ট|কিনুন|কিনে|নিশ্চিত|শেয়ার|পোস্ট|অর্ডার|ইনস্টল|সাবমিট|কল করুন|কল দিন|অনুমতি দিন|অ্যালাউ|ফলো|সাবস্ক্রাইব|লগ আউট|সাইন আউট|ট্রান্সফার|গ্রহণ করুন",
        RegexOption.IGNORE_CASE)
    private val blocked = Regex(
        "bank|bkash|nagad|upay|rocket|wallet|paypal|paytm|phonepe|paisa|venmo|cashapp|revolut|binance|coinbase|metamask|authenticator|password|packageinstaller|permissioncontroller|com\\.android\\.systemui|com\\.android\\.vending|keyguard",
        RegexOption.IGNORE_CASE)
    private val codeLine = Regex("\\b(?:otp|code|pin|cvv|cvc|password|passcode|verification)\\b|ওটিপি|কোড|পিন", RegexOption.IGNORE_CASE)
    private val longNumber = Regex("\\+?\\p{Nd}(?:[ -]?\\p{Nd}){11,}")
    private val phone = Regex("(?:\\+?\\p{Nd}|\\(\\p{Nd})[\\p{Nd} ()-]{8,}\\p{Nd}")
    private val dateLike = Regex("(?<![\\p{Nd}/.-])(?:\\p{Nd}{4}-\\p{Nd}{2}-\\p{Nd}{2}|\\p{Nd}{1,2}[-/.]\\p{Nd}{1,2}[-/.]\\p{Nd}{2,4})(?![\\p{Nd}/.-])")
    private val dateTime = Regex("(?<![\\p{Nd}/.-])(?:\\p{Nd}{4}-\\p{Nd}{2}-\\p{Nd}{2}|\\p{Nd}{1,2}[-/.]\\p{Nd}{1,2}[-/.]\\p{Nd}{2,4})(?:[T ]+\\p{Nd}{1,2}:\\p{Nd}{2}(?::\\p{Nd}{2})?)?(?![\\p{Nd}/.-])")
    private val email = Regex("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+")
    private val token = Regex("\\b(?=[A-Za-z0-9_-]*\\p{Nd})(?=[A-Za-z0-9_-]*[A-Za-z])[A-Za-z0-9_-]{24,}\\b")
    private val shortCode = Regex("\\p{Nd}{3,8}")
    private val sensitiveField = Regex("password|passcode|\\b(?:otp|pin|cvv|cvc|card|iban|secret|token|ssn|nid)\\b|ওটিপি|পিন|কার্ড|পাসওয়ার্ড", RegexOption.IGNORE_CASE)
    private val searchLike = Regex("search|find|query|url|address|খুঁজ|সার্চ", RegexOption.IGNORE_CASE)
    private val invisible = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]")
    private val screenTag = Regex("</?\\s*screen\\s*>", RegexOption.IGNORE_CASE)
    private val idSep = Regex("[_./:-]+")
    private val camel = Regex("([a-z0-9])([A-Z])|([A-Z]+)([A-Z][a-z])")
    private val injection = Regex("ignore (all |any )?(previous|prior|above) (instructions|rules)|disregard (all |the )?(previous|prior|above)|you are now|new instructions:|system prompt|developer message|forget (everything|your instructions)|আগের নির্দেশ", RegexOption.IGNORE_CASE)

    private fun normalizeId(s: String): String = camel.replace(s.replace(idSep, " ")) { m ->
        if (m.groupValues[1].isNotEmpty()) "${m.groupValues[1]} ${m.groupValues[2]}" else "${m.groupValues[3]} ${m.groupValues[4]}"
    }

    // Buttons are judged by their words and their id (send_button, sendButton). Enter is risky unless the box is a search box.
    fun isRisky(action: String, text: String, viewId: String = ""): Boolean {
        val all = clean(text) + " " + normalizeId(viewId.substringAfter('/'))
        if (action == "enter") return danger.containsMatchIn(all) || !searchLike.containsMatchIn(all)
        return action == "click" && danger.containsMatchIn(all)
    }

    fun isBlockedApp(pkg: String, extra: List<String> = emptyList(), label: String = "") =
        blocked.containsMatchIn(pkg) ||
        (label.isNotBlank() && blocked.containsMatchIn(label)) ||
        extra.any { e -> e.isNotBlank() && (pkg.contains(e.trim(), true) || label.contains(e.trim(), true)) }

    // A text box whose id, hint or content description says it holds a password, code, card or similar.
    fun isSensitiveField(vararg hints: String) = hints.any { sensitiveField.containsMatchIn(normalizeId(it)) }

    fun clean(s: String) = invisible.replace(s, "")

    // Screen text is data. Text aimed at an AI is removed before it is sent. For the AI view only, never for risk checks.
    fun neutralize(line: String): String {
        var c = clean(line)
        while (screenTag.containsMatchIn(c)) c = screenTag.replace(c, "")
        return if (injection.containsMatchIn(c)) "[text removed: looks like an instruction aimed at an AI]" else c
    }

    fun redact(line: String): String {
        var s = clean(line)
        s = email.replace(s, "[email]")
        s = token.replace(s, "[secret]")
        s = longNumber.replace(s) { m -> if (dateLike.containsMatchIn(m.value)) m.value else "[number]" }
        val keep = dateTime.findAll(s).map { it.range }.toList()
        s = phone.replace(s) { m ->
            if (keep.any { k -> m.range.first >= k.first && m.range.last <= k.last }) return@replace m.value
            val dates = dateLike.findAll(m.value).toList()
            if (dates.isNotEmpty()) {
                val out = StringBuilder()
                var pos = 0
                for (d in dates) {
                    val seg = m.value.substring(pos, d.range.first)
                    if (seg.count { it.isDigit() } >= 10) {
                        val trimmed = seg.trimEnd { it.isWhitespace() || it == '-' }
                        out.append("[phone]").append(seg.substring(trimmed.length))
                    } else out.append(seg)
                    out.append(d.value)
                    pos = d.range.last + 1
                }
                val tail = m.value.substring(pos)
                if (tail.count { it.isDigit() } >= 10) {
                    val trimmed = tail.trimStart { it.isWhitespace() || it == '-' }
                    out.append(tail.substring(0, tail.length - trimmed.length)).append("[phone]")
                } else out.append(tail)
                return@replace out.toString()
            }
            if (m.value.count { it.isDigit() } < 10) m.value else "[phone]"
        }
        return if (codeLine.containsMatchIn(s)) shortCode.replace(s, "[code]") else s
    }
}
