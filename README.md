# Genta
An AI phone agent for Android 11+. Type a task, and Genta reads the screen and taps through it using Gemini. You can pause it, steer it with new instructions, or stop it. Free to use with your own Gemini API key. MIT licensed. Genta is original code and is not affiliated with any other product.

## Install
1. Push this folder to a GitHub repo, open **Actions → Build APK → Run workflow**, and download the `genta-apk` artifact.
2. Install the APK. Debug builds now use a fixed public debug key, so newer builds install over older ones. (Builds made before v0.6 used a different key: uninstall once.)
3. Home shows a short setup checklist: add your Gemini API key (Settings), turn on Genta in Accessibility, agree to how screen text is used.
4. If the Accessibility switch is greyed out: App info → ⋮ → **Allow restricted settings**.
5. Type a task, press **Run**. Use **Test connection** in Settings if something fails.
To publish a release, push a tag that matches `versionName`, for example `v0.6`.

## While a task runs
- **Pause / Resume:** take manual control, then resume. Genta looks at the screen again before acting.
- **Steer:** type a change ("search Kotlin instead") or answer a question Genta asked. Genta keeps its progress and changes course.
- **STOP:** no new action starts after you press it. A tap already sent to Android cannot be taken back.
- **Allow / No:** asked before risky buttons (send, delete, pay, post, allow...), before pressing Enter in a non-search box, and before replacing text that is already in a box.

## Safety and privacy (what it really does)
- Screen text goes to Google Gemini while a task runs, after you agree. Free-tier data may be used by Google to improve its products.
- Masked before sending: emails, long numbers, phone numbers, secret-looking strings, numbers on lines mentioning OTP/PIN/code/password, and the contents of text boxes whose id or hint looks like a password, code or card box. Masking is pattern based and can miss things.
- Text on screen that looks like an instruction to an AI is removed, and screen text is sent as untrusted data.
- Genta stops on password screens, and in apps whose package name looks like banking, wallet, payment, authenticator, installer, permission dialog, Play Store or system UI (this includes the lock screen and notification panel). You can add apps by name or package. This is a name check and can miss apps.
- Every AI reply is checked against a strict schema. The AI cannot turn the safety rules off.
- API key is encrypted with Android Keystore. Damaged saved data is dropped safely.
- History is optional and tasks are masked before being saved. **Delete all my data** stops the task and wipes everything. Screen text is never written to logs.
- The task you type is sent to Gemini as you typed it.

## Troubleshooting
- "API key or access was refused": check the key, then **Test connection**.
- "Model not found": change the model name in Settings.
- "Rate limited": the free tier has limits. Genta waits and retries for about a minute.
- Nothing happens: make sure Accessibility is on and the panel shows.
- "Genta does not work in this app": the app matched the safety list.

## Known limits
Not tested on real devices yet. Dark theme only. No streaming voice, screen capture or on-screen highlighting yet (planned, each needs device testing). No scheduled tasks. Not every app exposes its screen to Accessibility. Press Enter has no fallback for apps that ignore it. No UI tests (they need a device or emulator). Gradle wrapper is not included: use Android Studio or `gradle wrapper`. The source files sit in one `src/` folder by design, so an IDE may warn about package folders.

## Measuring
Each finished task records real timings (screen reading, AI reply, action) and the time STOP took. Open a task in History to see them. See `BENCHMARK.md`.

## Changelog
- 0.6: task state machine (cancel can no longer be undone by a race), live steering, Genta can ask and continue, timings, prompt-injection filter, large safety and reliability fixes from the 100-point review, stable debug signing key, Android 15 layout fix
- 0.5: setup checklist, step list, accessibility basics
- 0.4: stale-node fix, redaction, strict schema, safer network and storage
- 0.3: saved tasks, icon, release workflow
- 0.2: history, voice input, pause/resume
- 0.1: first version
