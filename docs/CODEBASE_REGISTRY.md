# Orbit Browser — Codebase Registry & Module Architecture

## Overview
Orbit is built on a **Feature-Based + Registry-Driven Clean MVVM** architecture designed so future tools and browser capabilities can be added without altering the project structure.

## Directory & Module Ownership

### 1. `core/` (Shared Infrastructure & Design System)
- `core/common/` — `UiState`, `UrlUtils`, `SearchEngine`, `FormatUtils`, `OrbitShareHelper`, `OrbitClipboardHelper`
- `core/navigation/` — `BrowserRoutes` (single source of truth for navigation keys including `CUSTOMIZE_HOME`)
- `core/registry/` — `BrowserFeatureModule` & `BrowserToolRegistry` (plug-in discovery for tools & modules)
- `core/database/` — Room `OrbitDatabase` (v12), entities (`BookmarkEntity`, `ImageCollectionEntity`, `HistoryEntity`, `BrowserTabEntity`, `TabGroupEntity`, `SessionSnapshotEntity`, `DownloadEntity`, `OfflinePageEntity`, `VaultNoteEntity`, `SpeedDialEntity`, `SiteRecordEntity`, `FilterListEntity`, `FilterRuleEntity`, `PasswordVaultMetadataEntity`, `PasswordCredentialEntity`, `PasswordFolderEntity`, `NeverSaveDomainEntity`, `SandboxEntity`), and DAOs (`TabGroupDao`, `SessionSnapshotDao`, etc.)
- `core/datastore/` — `BrowserPreferences` & `BrowserPreferencesDataStore`
- `core/network/` — `NetworkClientFactory` (OkHttp + Moshi), `SearchSuggestionApi`, & `FilterListApi` (Retrofit)
- `core/notifications/` — `OrbitNotificationManager` (`NotificationChannel`, `POST_NOTIFICATIONS` status check, download/test alerts, OS notification settings intent)
- `core/worker/` — WorkManager `FileDownloadWorker` & `MaintenanceWorker`
- `core/security/` — `KeystoreCryptoManager` (Android Keystore `AES/GCM/NoPadding`)
- `core/webengine/` — `WebEngineContracts` (`WebEngineSession`, `ContentBlockerEngine`), `EngineUiHandlers` (`EngineSessionCallbacks`, `EngineChromeUiHandlers`, `EngineDownloadRequest`), `GeckoRuntimeManager`, `GeckoProxyConfigurator`, `GeckoWebEngineSession`, `GeckoWebSessionDelegateBinder`, `GeckoSessionDelegates`, `GeckoSessionRuntimeSupport`, `GeckoCompanionSessionHost`, `GeckoBlobStagingHelper`, `OrbitCompanionBridge`, `OrbitGeckoContainer`, `OrbitSessionPool`, `OrbitSessionPoolCallbacks`
- `core/telemetry/` — `OrbitCrashReporter` (privacy-first local crash diagnostics)
- `core/ui/theme/` — `Color.kt`, `Type.kt` (`Plus Jakarta Sans` + `JetBrains Mono`), `Spacing.kt`, `Theme.kt`
- `core/ui/components/` — Centralized MS Edge-style Compose primitives (`OrbitCommonComponents` [`OrbitTopBar`, `OrbitEmptyState`, `OrbitFilterField`], `OrbitControls` [`OrbitControlTokens`, `OrbitSurfacePalette`, `OrbitPrimaryButton`, `OrbitSecondaryButton`, `OrbitGhostButton`, `OrbitFloatingActionButton`, `OrbitExtendedFloatingActionButton`, `OrbitTextField`, `OrbitSearchPillSurface`], `OrbitPills` [`OrbitSegmentPill`, `OrbitActionPill`, `OrbitBadgeChip`, `OrbitSheetStatusPill`], `OrbitSelectionControls` [`OrbitSwitch`, `OrbitCompactSwitchTile`, `OrbitSettingSwitchRow`, `OrbitCheckboxRow`, `OrbitRadioOptionRow`, `OrbitSlider`], `OrbitCards` [`OrbitSectionHeader`, `OrbitSurfaceCard`, `OrbitSelectableOptionCard`, `OrbitNoticeBanner`], `OrbitDialog` / `OrbitConfirmDialog`, `OrbitPopupMenu` / `OrbitPopupMenuItem` / `OrbitPopupMenuDivider`, `OrbitBottomSheet` / `OrbitBottomSheetItems`)
- `core/di/` — `AppContainer` manual dependency container and ViewModel factories

### 2. `feature/` (Self-Contained Feature Modules)
- `feature/browser/` — GeckoView coordination (`OrbitWebScrollCoordinator` [`WebChromeScrollCoordinator` + `OrbitPullRefreshMath` + `OrbitScrollBarMath` + `OrbitWebPullRefreshOverlay`], `MobileWebCompatHelper`, `WebTabHibernationStore`), `WebContextMenuTarget`, `OmniboxSmartHelper`, `WallpaperCropMath`, `WallpaperStorageHelper`, `BrowserRepository`, `BrowserViewModel`, `BrowserMemoryHandler`, `BrowserTabGroupHandler`, `BrowserSessionSnapshotHandler`, `BrowserScreen`, `BrowserWebViewport` (`BrowserWebStage` + `BrowserWebTopChrome` + `BrowserWebViewport`), `BrowserBlockedSiteBanner`, `BrowserGroupBar`, `BrowserScreenCallbacks`, `BrowserWebChromeDialogs`, `BrowserOverlays`, `BrowserBottomBar` (`BrowserBottomBar` + `BrowserBottomChromeSection`), `BrowserBottomBarButtons`, `StartPageContent`, `StartPageComponents`, `SpeedDialDialogs`, `HomeCustomizeScreen`, `HomeCustomizeComponents`, `WallpaperAdjustDialog`, `BrowserToolbar`, `BrowserToolbarGestures`, `BrowserPageProgressBar`, `BrowserPageMoreMenu`, `OmniboxMultiPurposePanel`, `OmniboxMultiPurposeComponents`, `FindInPageBar`, `ToolsMenuSheet`, `WebContextMenuSheet`
- `feature/extensions/` — `ExtensionModels`, `ExtensionSessionCoordinator`, `ExtensionRuntimeDelegateBinder` (`ExtensionPermissionPromptCoordinator` + runtime addon delegates), `ExtensionPopupSessionHelper` (`ExtensionIconStore`, popup `contentDelegate`/`progressDelegate`/`promptDelegate`/`navigationDelegate` & XPI temp cleanup), `GeckoExtensionManager` (AMO + `.xpi` installs, deferred `onNewTab` sessions, tab-scoped actions/badges, popup sessions), `ExtensionsViewModel`, `ExtensionsScreen`, `ExtensionPermissionDialog`, `ExtensionPopupSheet`
- `feature/tabs/` — `TabPreviewStore` (memory-bounded portrait `RGB_565` `LruCache` with OS trim support), `TabPreviewViewport` (`TabFaviconAvatar`, `StartPageMiniPreview`), `TabSwipeToClose` (GPU-accelerated `TabSwipeToCloseContainer` with direction lock, flick velocity commit, reverse-flick cancellation & threshold haptics), `TabItemCards` (Opera-style portrait `TabGridCard` + `TabListRow` with sleeping indicator), `TabMemoryActionsBar` (live/sleeping telemetry chip, Sleep Inactive, Clean Duplicates, Jump to Active), `TabGroupSectionCard` (2×2 mini-grid `TabGroupGridCard` + list `TabGroupSectionCard`), `TabGroupSheets` (`TabGroupDetailSheet`, `TabGroupPickerSheet`, `TabGroupEditorDialog`), `TabsOverlays`, `TabSelectionComponents` (batch/single selection top bar, action dock with batch sleep, section header & switcher pills), `TabsScreen` (`Tabs`/`Private` switcher, inline search, batch & single group/sleep/close selection, Card & List view)
- `feature/snapshots/` — `SessionSnapshotModels` (`SessionSnapshotCodec` + Moshi codegen), `SessionSnapshotRepository`, `SessionSnapshotsViewModel`, `SessionSnapshotsScreen`, `SessionSnapshotDialogs` (save, inspect, replace, merge, rename, and delete workspace snapshots)
- `feature/bookmarks/` — `BookmarkRepository`, `BookmarksViewModel`, `BookmarksScreen`
- `feature/collections/` — `CollectionScrapeModels`, `DeepImageScraper` (BFS nested-link & direct/srcset/JSON-LD scraper), `CollectionThumbnailLoader` (dedicated RAM-only `RGB_565` thumbnail pipeline), `ImageCollectionRepository` (batch Room transactions), `ImageCollectionsViewModel`, `ImageCollectionsScreen`, `ImageCollectionDialogs`, `ScrapeImagesSheet`
- `feature/history/` — `HistoryRepository`, `HistoryViewModel`, `HistoryScreen`
- `feature/offline/` — `OfflinePagesRepository`, `OfflinePagesViewModel`, `OfflinePagesScreen` (complete `.pdf` web archives via `GeckoSession.saveAsPdf`)
- `feature/downloads/` — `DownloadModels`, `DownloadFolderHelper` (SAF + MediaStore + remote HTTP probing), `ChunkedDownloadEngine` (parallel HTTP Range + pause/resume checkpointing), `DownloadRepository`, `DownloadsViewModel`, `DownloadItemCard`, `DownloadConfirmSheet`, `DownloadSettingsSheet`, `DownloadsScreen`
- `feature/vault/` — `VaultRepository`, `VaultViewModel`, `PrivacyVaultScreen` (Keystore AES-GCM encrypted notes)
- `feature/shield/` — `ShieldModels`, `BuiltInFilterRules`, `NativeAdblockBridge`, `OrbitFilterEngine`, `FilterListApi`, `FilterListSyncWorker`, `ShieldRepository`, `ShieldViewModel`, `ShieldComponents`, `ShieldUpdateAndEngineCard`, `ShieldScreen`
- `feature/sitedata/` — `SiteDataModels`, `GeckoSiteDataExecutor`, `SiteDataRepository`, `SiteDataViewModel`, `SiteDataScreen`, `SiteDataOverviewCards`, `SiteDetailView`
- `feature/sandbox/` — `SandboxModels`, `SandboxProfileEngine` (GeckoView `contextId` container isolation + `StorageController` cleanup), `SandboxRepository`, `SandboxesViewModel`, `SandboxDialogs`, `SandboxesScreen`
- `feature/passwords/` — Local Argon2id + AES-256-GCM Password Vault, Biometric/Phone Lock gate (`VaultGateScreen`), `PasswordsScreen`, `CredentialsListAndDetail`, `CredentialDialogs`, `PasswordSecurityAndBackupTabs`, `VaultSettingsTab`, `PasswordGeneratorAndProtonTabs`, `BrowserPasswordPrompts`, and Android System `AutofillService` (`OrbitAutofillService`, `AutofillAuthActivity`, `OrbitAutofillSettingsActivity`, `AssistStructureParser`, `OrbitAutofillPayloadBuilder`, `AutofillTransientSessionStore`, `SystemAutofillHelper`, `SystemAutofillModels`)
- `feature/settings/` — `SettingsViewModel`, `SettingsStartBackgroundSection`, `DnsPrivacySection`, `MemorySaverSettingsSection`, `NotificationSettingsSection`, `SettingsDiagnosticsSection`, `SettingsScreen`
- `feature/tools/` — `ToolsHubScreen` (renders all registered modules from `BrowserToolRegistry`)

### 3. `app/`, Native Bridge & CI/CD
- `OrbitApplication.kt` — Installs `OrbitCrashReporter`, configures Coil `ImageLoaderFactory` (24 MB disk cache + on-demand `CachePolicy.DISABLED` built-in gallery + DoH OkHttp), initializes `AppContainer`, and schedules WorkManager maintenance + filter sync
- `assets/orbit_companion/` — Built-in Companion WebExtension (`manifest.json`, `background.js`, `content.js`) handling Shield `webRequest` blocking, cosmetic/compat CSS injection, direct-image/favicon/form inspection, and chunked `blob:` download bridging
- `MainActivity.kt` — Edge-to-edge host, intent handling, `GeckoRuntimeManager` listener, and `OrbitSessionPool` lifecycle
- `app/OrbitNavHost.kt` — Navigation Compose graph + global `ExtensionPermissionDialog` and `ExtensionPopupSheet` host
- `native/adblock-rust/` — Optional Brave `adblock-rust` Cargo crate & JNI bridge (`liborbit_adblock_rust.so`)
- `.github/workflows/android-ci.yml` & `.github/renovate.json` — Free GitHub Actions CI (ABI-split APKs: `arm64-v8a` & `armeabi-v7a`) and Renovate dependency automation

## How to Add a New Browser Tool in 3 Steps
1. Create `feature/<new_tool>/` with its `repository/`, `viewmodel/`, and `ui/` files (keeping each file under 550 lines).
2. Add its route constant in `BrowserRoutes` and register a `BrowserFeatureModule` in `BrowserToolRegistry`.
3. Add its `composable(...)` destination in `OrbitNavHost.kt` (and factory in `AppContainer.kt` if it needs a ViewModel).
