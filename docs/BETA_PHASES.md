# Orbit Browser — Beta Version Roadmap & Phase Checklists

**Current Active Phase:** `Beta 0.6 — Mozilla GeckoView Engine Migration & WebExtension Support` (`v0.6.2-beta`, Build `24`)
**Promoted From:** `Alpha 0.1 – 0.4` (see `docs/ALPHA_PHASES.md`) & `Beta 0.5` (`v0.5.3-beta`, Build `21`)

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

## Beta 0.6 — Mozilla GeckoView Engine Migration & WebExtension Support (Active — `0.6.2-beta`, Build 24)
- [x] **Full Engine Migration (`minSdk = 26`):** Replaced Android System `WebView` (`android.webkit` / `androidx.webkit`) with Mozilla `GeckoView` (`153.0.20260810162159`), unified via `GeckoRuntimeManager`, `GeckoWebEngineSession`, `GeckoSessionDelegates`, `OrbitSessionPool`, and `OrbitGeckoContainer`
- [x] **Built-in Companion WebExtension (`orbit_companion`):** Bundled native background/content scripts (`OrbitCompanionBridge`) for Shield `webRequest` ad/tracker blocking, cosmetic & mobile-compat CSS injection, direct-image/favicon probes, password autofill/save prompts, `GeckoSiteDataExecutor`, and chunked `blob:` download staging (`GeckoBlobStagingHelper`)
- [x] **Firefox / AMO WebExtensions Support (`feature/extensions/`):** Enabled `extensionsWebAPIEnabled = true` (`mozAddonManager` installs from `addons.mozilla.org`), `AddonManagerDelegate`/`DebuggerDelegate`/`ExtensionProcessDelegate` live list & recovery sync, local `.xpi` installation via zero-permission `ActivityResultContracts.OpenDocument` + stale temp cleanup, Extensions Manager UI (`ExtensionsScreen` — enable/disable, private-browsing toggle, options/popup, uninstall), interactive `ExtensionPermissionDialog`, and browser/tools-menu `ExtensionPopupSheet` (`window.close()`, external tab routing, & `imePadding()`)
- [x] **Interactive Extension Popups, OAuth Tabs & Browser Menus (`0.6.1-beta`):** Added real unopened `GeckoSession` tab creation for `WebExtension.TabDelegate.onNewTab` (`browser.tabs.create`), popup JS dialogs (`alert`/`confirm`/`prompt`/file picker) & progress/reload/options controls inside `ExtensionPopupSheet`, async `WebExtension`/`Action` icon loading across `BrowserPageMoreMenu`, `ToolsMenuSheet`, and `ExtensionsScreen`, and fixed options-button routing
- [x] **GeckoView Engine Reliability & Stability Hardening (`0.6.2-beta`):** Fixed `OrbitGeckoContainer` `releaseSession()` before session swap, added `ContentDelegate.onCrash`/`onKill` recovery with loop protection & background resume restore, attached `PermissionDelegate` (autoplay/DRM/storage with least-privilege checks), coalesced compositor/layout scroll streams in `GeckoSessionRuntimeSupport`, fixed deferred extension tab lifecycle & `browser.tabs.update` Start Page transitions, preserved `canGoBack`/`canGoForward`/`lastDispatchedUrl` across hibernation restore, cleared stale error masks & blank `onPageStop` spinners, hardened `OrbitCompanionBridge`/`GeckoCompanionSessionHost` listener/port queuing & cancellation, and kept global preferences synced cleanly across `OrbitSessionPool` & `GeckoRuntimeManager`
- [x] **Isolated Contexts, DoH, Anti-DPI Proxy & PDF Offline Pages:** Migrated `SandboxProfileEngine` to GeckoView `contextId` isolation, wired DoH settings to GeckoView TRR (`TRR_MODE_FIRST` / `TRR_MODE_OFF`), routed GeckoView HTTP/HTTPS traffic through `OrbitLocalUnblockProxy` (`GeckoProxyConfigurator` + `GeckoPreferenceController`) when `DOH_AND_DPI` is active, and upgraded `OfflinePagesRepository` to `.pdf` snapshots via `GeckoSession.saveAsPdf`
- [x] **ABI-Split Release Packaging & R8 Verification:** Configured `abi` splits (`arm64-v8a` ~190 MB & `armeabi-v7a` ~153 MB) without `ndk.abiFilters` conflicts, cleaned GeckoView/Moshi/JNI R8 rules in `proguard-rules.pro`, and verified signed `assembleRelease` R8/resource-shrunk APKs in Gradle & GitHub Actions CI/Release artifacts

---

## Beta 0.7 — Release Hardening & Play Store Readiness (Planned)
- [ ] R8/ProGuard release shrinking & startup/memory profiling across low-RAM devices
- [ ] Full Google Play Developer Program & Creator Track policy audit (targetSdk, Photo Picker, least-privilege permissions)
- [ ] Expanded Robolectric UI & release smoke coverage

## Exit Criteria for Beta -> Production (`1.0.0`)
- Zero P0/P1 crashes across cold start, rotation, external `ACTION_VIEW` intents, multi-tab switching, and GeckoView session termination.
- All modified/new Kotlin files stay modular (`<= 550` lines) with centralized `OrbitBrowserTheme` tokens and `core/ui/components/`.
- Clean passing unit tests, Android Lint, and signed Universal Release APK build in GitHub Actions.
