package com.example.feature.browser.webview

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

internal sealed interface MobileNavigationAction {
    data object LoadInWebView : MobileNavigationAction
    data object AllowExternalIntent : MobileNavigationAction
    data object BlockStayInBrowser : MobileNavigationAction
    data class LoadFallbackUrl(val url: String) : MobileNavigationAction
}

/**
 * Pure helper keeping websites like X (Twitter), Reddit, Instagram, Quora, and Pinterest running
 * inside Orbit's mobile WebView rather than showing "unsupported browser" walls or forcing native
 * app / Play Store redirects.
 */
internal object MobileWebCompatHelper {

    private const val FALLBACK_MOBILE_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val WV_TOKEN_REGEX = Regex("""(?:;\s*wv\b|\bwv\s*;\s*|\(\s*wv\s*\))""", RegexOption.IGNORE_CASE)
    private val VERSION_TOKEN_REGEX = Regex("""\bVersion/\d+(?:\.\d+)*\s*""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

    private val ESSENTIAL_EXTERNAL_SCHEMES = setOf(
        "tel", "mailto", "sms", "smsto", "geo",
        "upi", "tez", "phonepe", "paytmmp", "bhim",
        "whatsapp", "tg", "sgnl"
    )

    private val ESSENTIAL_INTENT_PACKAGES = setOf(
        "com.google.android.apps.nbu.paisa.user",
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp"
    )

    private val BLOCKED_INTENT_PACKAGES = setOf(
        "com.twitter.android",
        "com.reddit.frontpage",
        "com.instagram.android",
        "com.facebook.katana",
        "com.facebook.orca",
        "com.quora.android",
        "com.pinterest",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.medium.reader",
        "com.google.android.youtube",
        "com.android.vending"
    )

    private val BLOCKED_APP_SCHEMES = setOf(
        "market", "twitter", "x", "reddit", "instagram", "fb", "fbapi",
        "fb-messenger", "threads", "quora", "pinterest", "tiktok",
        "musically", "snssdk", "snssdk1233", "medium", "linkedin",
        "youtube", "vnd.youtube", "twitch", "discord", "spotify"
    )

    private val APP_NAG_HOSTS = setOf(
        "x.com", "twitter.com", "mobile.twitter.com", "mobile.x.com",
        "reddit.com", "www.reddit.com", "old.reddit.com",
        "instagram.com", "www.instagram.com",
        "threads.net", "www.threads.net",
        "quora.com", "www.quora.com",
        "pinterest.com", "www.pinterest.com",
        "tiktok.com", "www.tiktok.com",
        "medium.com", "facebook.com", "m.facebook.com"
    )

    private val INTENT_FALLBACK_REGEX = Regex(
        """(?:^|;)S\.browser_fallback_url=([^;]+)""",
        RegexOption.IGNORE_CASE
    )

    fun buildMobileBrowserUserAgent(defaultUserAgent: String?): String {
        val raw = defaultUserAgent?.trim().orEmpty()
        if (raw.isEmpty()) return FALLBACK_MOBILE_CHROME_UA

        val cleaned = raw
            .replace(WV_TOKEN_REGEX, "")
            .replace(VERSION_TOKEN_REGEX, "")
            .replace("(; ", "(")
            .replace("; )", ")")
            .replace("()", "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

        return cleaned.ifEmpty { FALLBACK_MOBILE_CHROME_UA }
    }

    fun resolveNavigationAction(
        rawUrl: String,
        currentDocHost: String?,
        isRedirect: Boolean,
        keepInBrowser: Boolean
    ): MobileNavigationAction {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return MobileNavigationAction.LoadInWebView

        val scheme = extractSchemeLower(trimmed)
        if (scheme == "http" || scheme == "https" || scheme == "about" ||
            scheme == "data" || scheme == "blob" || scheme == "file" ||
            scheme == "javascript"
        ) {
            if (keepInBrowser && (scheme == "http" || scheme == "https")) {
                val targetHost = com.example.core.common.UrlUtils.extractHost(trimmed)
                    .lowercase()
                    .takeIf { it.isNotBlank() }
                if (isForcedStoreUrl(trimmed, targetHost) &&
                    targetHost != currentDocHost &&
                    (isRedirect || isKnownAppNagHost(currentDocHost))
                ) {
                    return MobileNavigationAction.BlockStayInBrowser
                }
            }
            return MobileNavigationAction.LoadInWebView
        }

        if (scheme in ESSENTIAL_EXTERNAL_SCHEMES) {
            return MobileNavigationAction.AllowExternalIntent
        }

        if (scheme == "intent") {
            if (isEssentialIntentUri(trimmed)) {
                return MobileNavigationAction.AllowExternalIntent
            }
            val fallback = extractIntentFallbackUrl(trimmed)
            if (keepInBrowser) {
                return if (fallback != null) {
                    MobileNavigationAction.LoadFallbackUrl(fallback)
                } else {
                    MobileNavigationAction.BlockStayInBrowser
                }
            }
            return MobileNavigationAction.AllowExternalIntent
        }

        if (keepInBrowser && scheme in BLOCKED_APP_SCHEMES) {
            val fallback = extractQueryFallbackUrl(trimmed)
            return if (fallback != null) {
                MobileNavigationAction.LoadFallbackUrl(fallback)
            } else {
                MobileNavigationAction.BlockStayInBrowser
            }
        }

        return MobileNavigationAction.AllowExternalIntent
    }

    fun buildMobileCompatCss(host: String?): String {
        val normalizedHost = host?.lowercase().orEmpty()
        val extraCss = siteSpecificAppNagCss(normalizedHost)
        return BASE_APP_NAG_CSS + if (extraCss.isNotEmpty()) " $extraCss" else ""
    }

    fun buildMobileCompatScript(host: String?): String {
        val totalCss = buildMobileCompatCss(host)
        val escapedCss = escapeJsSingleQuoted(totalCss)
        val unlockScrollForHost = isKnownAppNagHost(host?.lowercase())

        return """
            (function(){
              try {
                var cssId='__orbit_mobile_compat_css';
                var style=document.getElementById(cssId);
                if(!style){
                  style=document.createElement('style');
                  style.id=cssId;
                  (document.head||document.documentElement).appendChild(style);
                }
                style.textContent='$escapedCss';
                if(!window.__orbitMobileCompatInstalled){
                  window.__orbitMobileCompatInstalled=true;
                  var blocked=/^(intent|market|twitter|x|reddit|instagram|fb|fbapi|threads|quora|pinterest|tiktok|musically|snssdk\d*|medium):/i;
                  document.addEventListener('click',function(e){
                    var el=e.target&&e.target.closest?e.target.closest('a[href]'):null;
                    if(!el)return;
                    var href=(el.getAttribute('href')||'').trim();
                    if(blocked.test(href)){
                      e.preventDefault();
                      e.stopPropagation();
                    }
                  },true);
                  var origOpen=window.open;
                  if(typeof origOpen==='function'){
                    window.open=function(u){
                      if(typeof u==='string'&&blocked.test(u.trim()))return null;
                      return origOpen.apply(this,arguments);
                    };
                  }
                }
                if(${unlockScrollForHost}){
                  var p=(location.pathname||'').toLowerCase();
                  var isAuthOrConsent=/\/(dialog|oauth|login|signin|signup|consent|checkpoint|two_step_verification|privacy\/consent|cookie)/.test(p);
                  var hasModal=isAuthOrConsent||!!document.querySelector('dialog[open],[role="dialog"],[aria-modal="true"],[data-radix-portal],[data-headlessui-portal]');
                  if(!hasModal){
                    try{hasModal=!!document.querySelector('[popover]:popover-open');}catch(_p){hasModal=false;}
                  }
                  if(!hasModal){
                    var htmlEl=document.documentElement;
                    var htmlUnlocked=false;
                    if(htmlEl&&getComputedStyle(htmlEl).overflow==='hidden'&&htmlEl.scrollHeight>window.innerHeight+2){
                      htmlEl.style.setProperty('overflow-y','auto','important');
                      htmlUnlocked=true;
                    }
                    var bodyEl=document.body;
                    if(!htmlUnlocked&&bodyEl&&getComputedStyle(bodyEl).overflow==='hidden'&&bodyEl.scrollHeight>bodyEl.clientHeight+2){
                      bodyEl.style.setProperty('overflow-y','auto','important');
                    }
                  }
                }
              } catch(e){if(typeof console!=='undefined'&&console.debug)console.debug('orbit-compat',e);}
            })();
        """.trimIndent()
    }

    private fun isEssentialIntentUri(intentUri: String): Boolean {
        val lower = intentUri.lowercase()
        val firstHash = lower.indexOf('#')
        if (firstHash < 0 || !lower.startsWith("#intent;", firstHash)) return false
        if (lower.lastIndexOf("#intent;") != firstHash) return false

        val metadata = intentUri.substring(firstHash + "#Intent;".length)
        var intentScheme: String? = null
        var intentPackage: String? = null
        for (segment in metadata.split(';')) {
            val token = segment.trim()
            if (token.equals("end", ignoreCase = true)) break
            if (token.equals("SEL", ignoreCase = true)) return false
            val eqIdx = token.indexOf('=')
            if (eqIdx <= 0) continue
            val key = token.substring(0, eqIdx).trim().lowercase()
            val value = token.substring(eqIdx + 1).trim().lowercase()
            when (key) {
                "scheme" -> intentScheme = value
                "package" -> intentPackage = value
            }
        }
        if (intentPackage != null && intentPackage in BLOCKED_INTENT_PACKAGES) {
            return false
        }
        if (intentScheme != null) {
            return intentScheme in ESSENTIAL_EXTERNAL_SCHEMES
        }
        return intentPackage != null && intentPackage in ESSENTIAL_INTENT_PACKAGES
    }

    internal fun extractIntentFallbackUrl(intentUri: String): String? {
        val markerIdx = intentUri.indexOf("#Intent;", ignoreCase = true)
        val metadata = if (markerIdx >= 0) intentUri.substring(markerIdx) else return null
        val match = INTENT_FALLBACK_REGEX.find(metadata) ?: return null
        val encoded = match.groupValues.getOrNull(1)?.trim().orEmpty()
        if (encoded.isEmpty()) return null
        val decoded = runCatching {
            URLDecoder.decode(encoded, StandardCharsets.UTF_8.name())
        }.getOrDefault(encoded).trim()
        return decoded.takeIf { isHttpUrl(it) }
    }

    private fun extractQueryFallbackUrl(rawUrl: String): String? {
        val queryStart = rawUrl.indexOf('?')
        if (queryStart < 0 || queryStart + 1 >= rawUrl.length) return null
        val query = rawUrl.substring(queryStart + 1).substringBefore('#')
        for (pair in query.split('&')) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val key = pair.substring(0, eqIdx).lowercase()
            if (key == "fallback_url" || key == "browser_fallback_url" || key == "url" || key == "link") {
                val rawVal = pair.substring(eqIdx + 1)
                val decoded = runCatching {
                    URLDecoder.decode(rawVal, StandardCharsets.UTF_8.name())
                }.getOrDefault(rawVal).trim()
                if (isHttpUrl(decoded)) return decoded
            }
        }
        return null
    }

    private fun isForcedStoreUrl(rawUrl: String, host: String?): Boolean {
        if (host == null) return false
        if (host == "play.google.com") {
            return rawUrl.contains("/store/apps", ignoreCase = true)
        }
        return host == "apps.apple.com" || host == "itunes.apple.com"
    }

    internal fun isKnownAppNagHost(host: String?): Boolean {
        val clean = host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        return clean in APP_NAG_HOSTS ||
            clean.endsWith(".x.com") ||
            clean.endsWith(".twitter.com") ||
            clean.endsWith(".reddit.com") ||
            clean.endsWith(".instagram.com") ||
            clean.endsWith(".threads.net") ||
            clean.endsWith(".quora.com") ||
            clean.endsWith(".pinterest.com") ||
            clean.endsWith(".tiktok.com") ||
            clean.endsWith(".medium.com") ||
            clean.endsWith(".facebook.com")
    }

    private fun siteSpecificAppNagCss(host: String): String = when {
        host == "x.com" || host.endsWith(".x.com") ||
            host == "twitter.com" || host.endsWith(".twitter.com") ->
            """[data-testid="OpenInApp"],a[href*="play.google.com/store/apps/details?id=com.twitter.android"]{display:none!important;}"""
        host == "reddit.com" || host.endsWith(".reddit.com") ->
            """shreddit-async-loader[bundlename="bottom_bar_xpromo"],shreddit-experience-tree,faceplate-tracker[source="xpromo"],.XPromoPopup,[slot="xpromo-app-selector"]{display:none!important;}"""
        host == "quora.com" || host.endsWith(".quora.com") ->
            """div[class*="OpenInApp"],div[class*="AppInstallBanner"]{display:none!important;}"""
        host == "pinterest.com" || host.endsWith(".pinterest.com") ->
            """[data-test-id="open-app-button"],[data-test-id="app-banner"]{display:none!important;}"""
        else -> ""
    }

    private fun extractSchemeLower(url: String): String {
        val colon = url.indexOf(':')
        if (colon <= 0) return ""
        return url.substring(0, colon).lowercase()
    }

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) ||
            url.startsWith("http://", ignoreCase = true)

    private fun escapeJsSingleQuoted(input: String): String = buildString(input.length + 16) {
        for (c in input) {
            when (c) {
                '\\' -> append("\\\\")
                '\'' -> append("\\'")
                '\n', '\r' -> append(' ')
                else -> append(c)
            }
        }
    }

    private const val BASE_APP_NAG_CSS =
        """[data-testid="open-in-app-button"],[data-testid="app-banner"],.smartbanner,#branch-banner-iframe,.branch-journeys-top,a[href^="twitter://"],a[href^="x://"],a[href^="intent://"]{display:none!important;}"""
}
