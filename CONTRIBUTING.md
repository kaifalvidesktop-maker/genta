# Contributing
1. Open an issue first for big changes.
2. Safety rules live in `src/Safety.kt` (words, apps, masking). Where they are applied is in `src/Agent.kt` (risk, blocked apps, password stop) and `src/GentaService.kt` (screen masking, protected fields). Change both sides together and add a test in `test/`.
3. Never weaken confirmations, the password-screen stop or the blocked-app list.
4. Run `gradle testDebugUnitTest assembleDebug`. The GitHub Action does the same and must pass.
