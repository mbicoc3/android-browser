package com.example.feature.extensions.engine

/**
 * Firefox-parity human-readable catalog for WebExtension API permissions, host origin patterns,
 * and Mozilla data-collection permissions. Pure Kotlin for fast JVM unit testing.
 */
object ExtensionPermissionCatalog {

    const val TECHNICAL_AND_INTERACTION_PERMISSION = "technicalAndInteraction"

    private val API_PERMISSION_DESCRIPTIONS = mapOf(
        "tabs" to "Access browser tabs",
        "activeTab" to "Access the active tab when you use this extension",
        "cookies" to "Read and modify site cookies",
        "history" to "Access browsing history",
        "bookmarks" to "Read and modify bookmarks",
        "downloads" to "Download files and read/modify download history",
        "downloads.open" to "Open downloaded files",
        "clipboardRead" to "Get data from the clipboard",
        "clipboardWrite" to "Input data to the clipboard",
        "notifications" to "Display notifications to you",
        "geolocation" to "Access your location",
        "storage" to "Store data locally on your device",
        "unlimitedStorage" to "Store unlimited amounts of client-side data",
        "webRequest" to "Monitor network requests",
        "webRequestBlocking" to "Block or modify network requests",
        "declarativeNetRequest" to "Block content on any page",
        "declarativeNetRequestFeedback" to "Read matched content-blocking rules",
        "declarativeNetRequestWithHostAccess" to "Block or modify requests on allowed sites",
        "scripting" to "Inject scripts and styles into allowed websites",
        "contextMenus" to "Add items to the browser context menu",
        "menus" to "Add items to the browser menu",
        "alarms" to "Schedule background tasks",
        "idle" to "Detect when your device is idle",
        "management" to "Monitor extension usage and manage themes/add-ons",
        "nativeMessaging" to "Exchange messages with programs other than Orbit",
        "privacy" to "Read and modify privacy settings",
        "proxy" to "Control browser proxy settings",
        "browsingData" to "Clear browsing history, cookies, cache, and site data",
        "sessions" to "Access recently closed tabs",
        "topSites" to "Read your most visited sites",
        "webNavigation" to "Access browser activity during navigation",
        "find" to "Find text in open webpages",
        "theme" to "Read and change the browser theme",
        "contextualIdentities" to "Create and manage isolated container tabs",
        "dns" to "Resolve domain names via custom DNS queries",
        "captivePortal" to "Check network captive portal status",
        "browserSettings" to "Read and modify browser settings",
        "devtools" to "Extend developer tools",
        "pkcs11" to "Provide cryptographic authentication services",
        "search" to "Run searches with your search engines",
        "identity" to "Sign in using third-party accounts",
        "power" to "Prevent the device from sleeping",
        "userScripts" to "Run custom user scripts on websites",
        "tabHide" to "Hide and show browser tabs",
        "trial.ml" to "Run local machine-learning models",
        "geckoProfiler" to "Collect performance profiling data",
        "contentSettings" to "Change per-site content settings",
        "fontSettings" to "Read and modify browser font settings",
        "pageCapture" to "Save full webpages offline"
    )

    private val DATA_COLLECTION_DESCRIPTIONS = mapOf(
        "none" to "Does not collect personal data",
        "authenticationInfo" to "Authentication info (usernames, tokens, or credentials)",
        "bookmarksInfo" to "Bookmarks info",
        "browsingActivity" to "Browsing activity (pages visited or URLs)",
        "financialAndPaymentInfo" to "Financial and payment info",
        "healthInfo" to "Health info",
        "locationInfo" to "Location info",
        "personalCommunications" to "Personal communications (emails, messages, or posts)",
        "personallyIdentifyingInfo" to "Personally identifying info (name, address, phone, or ID)",
        "searchTerms" to "Search terms",
        "technicalAndInteraction" to "Technical and interaction data",
        "websiteActivity" to "Website activity (clicks, scrolls, or usage)",
        "websiteContent" to "Website content (text, images, or media viewed)"
    )

    fun describePermission(permission: String): String {
        val clean = permission.trim()
        API_PERMISSION_DESCRIPTIONS[clean]?.let { return it }
        DATA_COLLECTION_DESCRIPTIONS[clean]?.let { return it }
        if (clean.contains("://") || clean == "<all_urls>") {
            return describeOrigin(clean)
        }
        return "Use $clean capability"
    }

    fun describeDataCollection(permission: String): String {
        val clean = permission.trim()
        return DATA_COLLECTION_DESCRIPTIONS[clean] ?: "Collects $clean data"
    }

    fun describeOrigin(origin: String): String {
        val clean = origin.trim()
        return when {
            clean == "<all_urls>" ||
                clean == "*://*/*" ||
                clean == "http://*/*" ||
                clean == "https://*/*" -> "Access your data for all websites"
            clean.startsWith("file://") -> "Access local files on your device"
            clean.contains("://") -> {
                val hostPart = clean
                    .substringAfter("://")
                    .substringBefore("/")
                    .removePrefix("*.")
                    .trim()
                when {
                    hostPart.isBlank() || hostPart == "*" -> "Access your data for all websites"
                    clean.substringAfter("://").startsWith("*.") ->
                        "Access your data for sites in the $hostPart domain"
                    else -> "Access your data for $hostPart"
                }
            }
            else -> "Access your data for $clean"
        }
    }

    fun isBroadAllUrls(origin: String): Boolean {
        val clean = origin.trim()
        return clean == "<all_urls>" ||
            clean == "*://*/*" ||
            clean == "*:///*" ||
            clean == "https://*/*" ||
            clean == "http://*/*"
    }

    fun isDataCollectionPermission(permission: String): Boolean =
        DATA_COLLECTION_DESCRIPTIONS.containsKey(permission.trim())

    fun shouldShowTechnicalDataConsent(dataCollectionPermissions: Collection<String>): Boolean =
        dataCollectionPermissions.any { it.trim() == TECHNICAL_AND_INTERACTION_PERMISSION }
}
