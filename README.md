# SilentCut v5.0 — Flagship Edition (for iQOO Z10R)

Engineered for **0 MB idle RAM / 0% idle CPU**, **120 Hz native Material 3 AMOLED polish**, and complete Indian spam + delivery-rider intelligence.

## Complete Feature Suite
- **Zero-Idle-RAM Call Screening:** Event-driven `CallScreeningService` with singleton WAL SQLite, indexed queries, cached custom rules, zero-regex `< 1 ms` scoring hot path, and R8 full shrinking.
- **iQOO Control Center Shortcut (`Delivery Pass`):** One-tap tile (`OFF → 30m → 1h → OFF`) + in-app **+ Add to Control Center** button + Home Screen long-press shortcuts so Blinkit, Zepto, Swiggy, and Amazon riders always ring straight through.
- **Live On-Device AI Simulator:** Type any number inside the app and tap **Test AI** to preview its live risk score and verdict (`AUTO-CUT`, `VOICE AI`, or `RINGS NORMALLY`).
- **Hinglish AI Voice Screener + Instant FCM Push Alerts:** Greets uncertain callers in Hinglish without ringing your phone, cuts bots/sales reps, recognizes Indian delivery riders as genuine humans, and pushes instant notifications with **Call Back** and **Save Contact**.
- **Cut Call Logs + Storage-Freeing Wipe:** Dedicated **Cut Calls** view with live KB storage display, one-tap **Call Back** / **Report** (SHA-256 privacy-first), and a confirmation-guarded **Delete All Call Logs & Free Storage** button (`wal_checkpoint(TRUNCATE)` + `VACUUM`).
- **Smart Prefix Auto-Learning:** Automatically suggests blocking a 6-digit corporate block once you block 2+ numbers from the same prefix.
