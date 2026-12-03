# Orbit Browser — Alpha Version Roadmap & Phase Checklists

**Current Active Phase:** `Alpha 0.4 — Extensible Browser Tools` (`v0.4.13-alpha`, Build `17`)
**Baseline Build:** Alpha 0.1 – 0.3 Complete · Full-Project UX Audit Fixes (`launchSingleTop` navigation deduplication, external `ACTION_VIEW` pop-to-browser, `FindInPageBar` auto-focus/IME search/zero-match feedback, filtered-empty vs true-empty states with one-tap clear across Tabs/Bookmarks/History/Downloads/Offline/Collections/Snapshots/Sandboxes/SiteData, `SiteDataScreen` & `TabsScreen` search BackHandler, Start Page tap-outside-to-dismiss focus, Customize Reset & URL dialog prefill guards, `safeDrawing` + `imePadding` + FAB clearance), Zero-Layout-Jump Smooth Page Progress Loader, 1:1 Finger-Tracked Top-Header Collapse, Scroll-Time Preview Capture Elimination & Touch/EdgeEffect Polish, Dedicated Full-Page Start Page Customize, Batch & Single Tab Selection/Move-to-Group, Live-Tab Omnibox URL Submit Fix, Opera-style Portrait Tab Grid Cards & 2×2 Group Cards, Deep Image Scraping Collections, Direct Image Size Inspector, Notification Management, Phone-Lock Vault, Smart Tab Groups & Session Snapshots Added

---

## Alpha 0.1 — Core Architecture, Theme & Navigation Shell (Completed)
**Goal:** Establish scalable feature-based structure, design system, and registry foundation.
- [x] Configure unique `applicationId`, manifest permissions, `FileProvider`, and `OrbitApplication`
- [x] Bundle local typography (`Plus Jakarta Sans`, `JetBrains Mono`) and generate custom Orbit adaptive icon + UI artwork
- [x] Create `core/ui/theme/` tokens (`Color`, `Type`, `Spacing`, `OrbitShapes`, `OrbitBrowserTheme`)
- [x] Create reusable `core/ui/components/` (`OrbitTopBar`, `OrbitEmptyState`, `OrbitSurfaceCard`, `OrbitSettingSwitchRow`, `OrbitBadgeChip`, `OrbitFilterField`)
- [x] Implement `BrowserRoutes`, `BrowserToolRegistry`, `AppContainer`, and `OrbitNavHost`
- [x] Document architecture & ownership in `docs/CODEBASE_REGISTRY.md`

---

## Alpha 0.2 — WebView Engine, Tabs, Bookmarks & History (Completed)
**Goal:** Deliver a responsive, multi-tab browser with Room persistence and live autocomplete.
- [x] Implement `OrbitWebViewFactory` with AndroidX WebKit (`SAFE_BROWSING_ENABLE`, `ALGORITHMIC_DARKENING`, `WebViewRenderProcessClient`)
- [x] Implement `OrbitWebViewPool` for tab state preservation and leak-free disposal
- [x] Build `StartPageContent` (hero banner, quick-search pill, Speed Dial, registered tools strip)
- [x] Build `BrowserOmniboxBar`, `BrowserBottomBar`, `FindInPageBar`, and `ToolsMenuSheet`
- [x] Integrate Retrofit + OkHttp + Moshi (`SearchSuggestionApi`) for debounced omnibox suggestions
- [x] Build `TabsScreen` supporting Standard tabs (persisted in Room) and Incognito tabs (ephemeral in memory) with portrait tab cards & 2×2 group cards
- [x] Build `BookmarksScreen` with folder filter chips and add/delete flows
- [x] Build `HistoryScreen` with chronological date buckets, search, and clear-all confirmation

---

## Alpha 0.3 — Privacy, Keystore Vault, WorkManager Downloads & Settings (Completed)
**Goal:** Complete core privacy, background processing, encryption, and preferences infrastructure.
- [x] Implement `BrowserPreferencesDataStore` & `SettingsScreen` (search engine, tracker shield, JS, force dark web, desktop default, clear-on-exit)
- [x] Implement WebView Tracker Shield (`shouldInterceptRequest` blocking + per-tab blocked counter)
- [x] Implement `FileDownloadWorker` & `DownloadsScreen` with live OkHttp streaming progress, cancel/retry/delete, and `FileProvider` open
- [x] Implement `MaintenanceWorker` (24h periodic + manual trigger from Settings)
- [x] Implement `KeystoreCryptoManager` (`AndroidKeyStore` AES-256-GCM) + `PrivacyVaultScreen`
- [x] Implement `ToolsHubScreen` powered dynamically by `BrowserToolRegistry`

---

## Alpha 0.4 — Extensible Browser Tools (Active — Ready for Beta Promotion)
**Goal:** Incrementally add specialized browser tools into `feature/<tool>/` and register each in `BrowserToolRegistry`.
- [x] **Tool 1: Site Data Manager & Cookie/Storage Inspector** — Granular global and per-site management for Cookies (`CookieManagerCompat`), Local Storage, Session Storage, IndexedDB, and Cache/Service Workers (`WebStorageCompat` + offline same-origin probe)
- [ ] **Tool 2: Reader Mode** — Deferred (optional for Beta)
- [x] **Tool 3: Ad/Tracker & Cosmetic Shield (`feature/shield/`)** — EasyPrivacy, AdGuard, Peter Lowe's WorkManager sync, cosmetic CSS element hiding, user-editable ABP rules in Room, `WebEngineSession` engine abstraction, and optional Brave `adblock-rust` JNI bridge + GitHub Actions CI & Renovate
- [x] **Tool 4: Offline Saved Pages (WebArchive)** — Save active pages via `WebView.saveWebArchive` and read offline (`feature/offline/`)
- [ ] **Tool 5: QR Code Link Scanner & Share Generator** — Deferred (optional for Beta)
- [x] **Tool 6: Smart Tab Groups & Session Snapshots** — Opera-style 2×2 group grid cards, bottom-sheet group deck, domain auto-grouping, in-browser group tab switcher bar (`BrowserGroupBar`), and full Room/Moshi Session Snapshots (`feature/snapshots/`) supporting save, inspect, replace, merge, rename, and delete
- [x] **Alpha Stability & Robolectric Tests** — Add unit + Robolectric CUJ tests for `UrlUtils`, `KeystoreCryptoManager`, repositories, migrations, tab groups, and navigation flows

---

## Planned Beta 0.5 Scope (`Beta`)
1. **Optional Tools (if selected):** Distraction-free **Reader Mode** & **QR Code Scanner / Share Generator**.
2. **Adaptive Large-Screen & Foldable UI:** `WindowSizeClass` `NavigationRail` & List-Detail pane layouts for tablets and foldables.
3. **Autofill & Media Polish:** Android system `AutofillService` / Credential Manager integration hooks, Picture-in-Picture & media playback notification controls.
4. **Release Hardening & Play Audit:** R8/ProGuard release optimization, startup/memory profiling, and full Google Play policy compliance verification.

## Exit Criteria for Alpha -> Beta Promotion
- Every file remains modular (<550 lines unless explicitly justified).
- Zero crashes on rotation, tab switching, external `VIEW` intents, or renderer termination.
- All Alpha 0.4 tools integrated cleanly through `BrowserToolRegistry` with passing tests and clean Gradle release build.
