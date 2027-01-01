# Contributing

Thanks for helping! Lyfra is in public beta, so testing on different phones, banks and health apps is as valuable as code.

## Ways to help
- **Bank SMS formats:** open a *Bank SMS format* issue with one sample per format. Mask amounts, account/card digits and names; keep the wording and layout.
- **Phone reports:** does collection keep running on your brand (Xiaomi, OnePlus, Vivo, Oppo, Realme…)? Open a *Device report*.
- **Code:** parsers for more banks, food/ride/shopping apps and health sources; insights; UI polish. Look for *good first issue*.

## Build the app
Requirements: JDK 17, Android SDK (API 36), a phone with Android 10+.

```bash
cd android
./gradlew assembleDebug          # app/build/outputs/apk/debug/
./gradlew testDebugUnitTest      # unit tests (parsers, insights, rules…)
```

Tip: on machines with little RAM, Gradle runs non-parallel (see `gradle.properties`). Don't run two Gradle builds at once: Room's schema export can clash.

## Run the relay locally
```bash
cd relay
npm install
npm test                          # every MCP tool against a seeded SQLite database
npx wrangler dev --port 8790      # needs .dev.vars with DEVICE_TOKEN / MCP_SECRET
```
Point the phone at it with `adb reverse tcp:8790 tcp:8790` and relay URL `http://127.0.0.1:8790`.

## Adding a bank SMS format
1. Add a test to `android/collectors/sms/src/test/.../BankSmsParserTest.kt` with an anonymised sample.
2. Make it pass in `BankSmsParser.kt` (and `Merchants.kt` for categories). Keep existing tests green: one bank's fix shouldn't break another's.

## Ground rules
- **Privacy first.** Nothing about the user leaves the phone unless it answers the user's own assistant. No analytics, no tracking.
- **Real data only.** Insights describe measured data and state their sample size; no invented estimates.
- **Small PRs** with tests. Describe what you verified and on which phone.

By contributing you agree your contribution is licensed under the [AGPL v3](LICENSE).
