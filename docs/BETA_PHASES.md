# Orbit Browser — Beta Version Roadmap & Phase Checklists

**Current Active Phase:** `Beta 0.5 — Release Stabilization & Adaptive Polish` (`v0.5.3-beta`, Build `21`)
**Promoted From:** `Alpha 0.1 – 0.4` (see `docs/ALPHA_PHASES.md`)

---

## Beta 0.5 — Promotion, Stability & Core Feature Polish (Active)
**Goal:** Graduate Orbit Browser from Alpha to an official Beta channel with rock-solid navigation, modular architecture, automated CI releases, and responsive UI.
- [x] Officially graduate codebase from `0.4.13-alpha` (Build 17) to `0.5.3-beta` (Build 21) across Gradle build config, Settings About UI (`BuildConfig`), Crash Diagnostics, and GitHub Actions APK/Release workflows
- [x] Carry forward full Alpha feature set: Multi-tab WebView pooling, Standard/Private tabs & groups, Session Snapshots, Opera-style Start Page & Custom Wallpapers, Multi-chunk WorkManager Downloads, Keystore Privacy Vault, Local Argon2id + Biometric Password Vault, Site Data Manager, Offline WebArchives, Image Collections & Deep Scraper, Ad/Tracker Shield (EasyPrivacy, AdGuard, Peter Lowe's + Cosmetic CSS + 7-day WorkManager auto-sync), and DoH DNS
- [x] **RAM Saver, Tab Hibernation & Many-Tab Optimization (`0.5.1-beta`):** Bounded LRU WebView pool (`Gentle`/`Balanced`/`Maximum`), idle auto-sleep sweep, per-WebView `onPause`/`onResume`, `WebView.saveState`/`restoreState` in-RAM hibernation (preserving navigation stack & scroll position with zero-disk Incognito safety), `onTrimMemory` OS pressure response, cold-start suspended background tabs, and many-tab controls (`Sleep Inactive`, `Clean Dupes`, `Jump to Active Tab`, batch sleep, sleeping indicator)
- [x] **UX Stabilization & Material 3 Polish (`0.5.2-beta`):** Zero-toast `OrbitClipboardHelper` MIME checks, deduplicated `BrowserPageProgressBar` smoothly tracking top chrome, clipped-touch-target fixes (`BrowserBottomBar`, `BrowserToolbar`), clean `selectTab` omnibox/find reset, Incognito Start Page contrast polish, theme-tokenized wallpaper preview, unified `34.dp`/`32.dp` circular icon wells across `OrbitSettingSwitchRow`/`BookmarksScreen`/`HistoryScreen`/`ToolsHubScreen`, `OrbitTopBar` hairline dividers, and Bookmarks URL normalization & validation
- [x] **Full-Stack Performance & Memory Optimization (`0.5.3-beta`):** Offloaded cold-start WorkManager scheduling to IO, unified OkHttp/Moshi singletons & DoH connection pools across app, Coil, and thumbnails, enabled Room SQLite Write-Ahead Logging, zero-allocation host parsing & bounded cosmetic CSS caching in `OrbitFilterEngine` (with JNI guard + streamed filter disk writes), extracted `WebViewRequestHelper`, deduplicated WebView callback state updates, parallelized & debounced Omnibox local search, and eliminated per-keystroke Start Page clipboard IPC
- [ ] **Adaptive Large-Screen & Foldable UI:** `WindowSizeClass` `NavigationRail` & List-Detail layouts for tablets and foldables
- [ ] **Optional Tools (if prioritized):** Distraction-free **Reader Mode** & **QR Code Scanner / Share Generator**
- [x] **Shield Auto-Update & Engine Options (`0.5.3-beta`):** Configurable filter sync cadence (`1d` / `3d` / `7d` / `14d` / `30d` / `Manual only`) & Wi-Fi-only toggle with immediate WorkManager rescheduling, read-write-locked `NativeAdblockBridge` toggle & graceful Kotlin fallback status UI, fixed `adblock-rust` 0.13 JNI crate + unit tests (`native/adblock-rust/`), and opt-in Gradle/CI NDK+Rust compilation of `liborbit_adblock_rust.so` (`-PenableNativeRustAdblock=true`)
- [x] **Android System `AutofillService` (`0.5.3-beta`):** Cross-app & cross-browser `OrbitAutofillService` (API 26+), spoofing-resistant `AssistStructureParser` (`androidapp://` isolation vs trusted browsers), `AutofillTransientSessionStore`, Compose `AutofillAuthActivity` (`FLAG_SECURE` + Biometric/Device Lock/Master Password + Search Picker + Save confirmation), and System Autofill status toggles in Vault Settings & Browser Settings
- [ ] **Media Polish:** Picture-in-Picture and media playback notification controls

---

## Beta 0.6 — Release Hardening & Play Store Readiness (Planned)
- [ ] R8/ProGuard release shrinking & startup/memory profiling across low-RAM devices
- [ ] Full Google Play Developer Program & Creator Track policy audit (targetSdk, Photo Picker, least-privilege permissions)
- [ ] Expanded Robolectric UI & instrumented release smoke coverage

## Exit Criteria for Beta -> Production (`1.0.0`)
- Zero P0/P1 crashes across cold start, rotation, external `ACTION_VIEW` intents, multi-tab switching, and WebView renderer termination.
- All modified/new Kotlin files stay modular (`<= 550` lines) with centralized `OrbitBrowserTheme` tokens and `core/ui/components/`.
- Clean passing unit tests, Android Lint, and signed Universal Release APK build in GitHub Actions.
