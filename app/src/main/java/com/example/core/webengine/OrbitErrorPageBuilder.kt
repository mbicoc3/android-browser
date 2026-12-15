package com.example.core.webengine

import android.net.Uri
import com.example.core.common.UrlUtils
import org.mozilla.geckoview.WebRequestError

/**
 * Generates Orbit's modern, minimal, theme-synchronized HTML error page for failed GeckoView
 * main-frame navigations without needing external assets or JavaScript.
 */
internal object OrbitErrorPageBuilder {

    internal const val ERROR_PAGE_MARKER = "orbit-load-error-page"

    private data class ErrorPresentation(
        val headline: String,
        val summary: String,
        val diagnosticCode: String,
        val tips: List<String>,
        val iconSvg: String,
        val isSecurityAccent: Boolean = false
    )

    fun buildLoadErrorHtmlDataUri(
        uri: String?,
        error: WebRequestError,
        isDarkTheme: Boolean? = null,
        isIncognito: Boolean = false
    ): String {
        val safeUrl = uri?.trim().orEmpty()
        val displayUrl = safeUrl.ifBlank { "This page" }
        val hostLabel = UrlUtils.extractHost(safeUrl).ifBlank { "Unavailable page" }
        val presentation = mapErrorPresentation(error)
        val canRetry = safeUrl.startsWith("http://", ignoreCase = true) ||
            safeUrl.startsWith("https://", ignoreCase = true)

        val themeAttr = when (isDarkTheme) {
            true -> " data-theme=\"dark\""
            false -> " data-theme=\"light\""
            null -> ""
        }
        val incognitoAttr = if (isIncognito) " data-incognito=\"true\"" else ""
        val accentToneAttr = if (presentation.isSecurityAccent) " data-tone=\"danger\"" else ""

        val retryActionHtml = if (canRetry) {
            """
            <div class="actions">
              <a class="btn-primary" href="${escapeHtml(safeUrl)}">
                ${ICON_REFRESH}
                <span>Try Again</span>
              </a>
            </div>
            """.trimIndent()
        } else {
            ""
        }

        val tipsHtml = if (presentation.tips.isNotEmpty()) {
            buildString {
                append("<ul class=\"tips\">")
                presentation.tips.forEach { tip ->
                    append("<li>").append(escapeHtml(tip)).append("</li>")
                }
                append("</ul>")
            }
        } else {
            ""
        }

        val html = buildString {
            append("<!doctype html>")
            append("<html$themeAttr$incognitoAttr$accentToneAttr>")
            append("<head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,viewport-fit=cover\">")
            append("<!-- $ERROR_PAGE_MARKER -->")
            append("<title>").append(escapeHtml(presentation.headline)).append("</title>")
            append("<style>").append(BASE_STYLES).append("</style>")
            append("</head><body>")
            append("<main class=\"stage\" role=\"main\">")
            append("<div class=\"hero-row\">")
            append("<div class=\"icon-badge\" aria-hidden=\"true\">").append(presentation.iconSvg).append("</div>")
            append("<span class=\"host-chip\">").append(escapeHtml(hostLabel)).append("</span>")
            append("</div>")
            append("<h1>").append(escapeHtml(presentation.headline)).append("</h1>")
            append("<p class=\"lead\">").append(escapeHtml(presentation.summary)).append("</p>")
            append(tipsHtml)
            append(retryActionHtml)
            append("<details class=\"tech-details\">")
            append("<summary>")
            append("<span class=\"summary-label\">Technical details</span>")
            append("<span class=\"summary-meta\">")
            append("<span class=\"code-pill\">").append(escapeHtml(presentation.diagnosticCode)).append(" · ").append(error.code).append("</span>")
            append(ICON_CHEVRON)
            append("</span>")
            append("</summary>")
            append("<div class=\"details-panel\">")
            append("<div class=\"detail-row\"><span class=\"detail-key\">Address</span><span class=\"detail-val\">")
            append(escapeHtml(displayUrl))
            append("</span></div>")
            append("<div class=\"detail-row\"><span class=\"detail-key\">Error code</span><span class=\"detail-val\">")
            append(escapeHtml("${presentation.diagnosticCode} (${error.code})"))
            append("</span></div>")
            append("</div>")
            append("</details>")
            append("</main></body></html>")
        }
        return "data:text/html;charset=utf-8,${Uri.encode(html)}"
    }

    private fun mapErrorPresentation(error: WebRequestError): ErrorPresentation {
        return when (error.code) {
            WebRequestError.ERROR_OFFLINE -> ErrorPresentation(
                headline = "You're offline",
                summary = "Orbit can't load this page without an internet connection.",
                diagnosticCode = "ERR_INTERNET_DISCONNECTED",
                tips = listOf(
                    "Turn off Airplane mode if enabled",
                    "Reconnect to Wi-Fi or mobile data"
                ),
                iconSvg = ICON_WIFI_OFF
            )
            WebRequestError.ERROR_UNKNOWN_HOST -> ErrorPresentation(
                headline = "Server not found",
                summary = "The address could not be resolved. The site may not exist or DNS is temporarily unreachable.",
                diagnosticCode = "ERR_NAME_NOT_RESOLVED",
                tips = listOf(
                    "Check the web address for typos",
                    "Verify your connection or try a different DNS resolver"
                ),
                iconSvg = ICON_GLOBE_ALERT
            )
            WebRequestError.ERROR_NET_TIMEOUT -> ErrorPresentation(
                headline = "Connection timed out",
                summary = "The server took too long to respond. It may be busy or unreachable from your network.",
                diagnosticCode = "ERR_CONNECTION_TIMED_OUT",
                tips = listOf(
                    "Reload the page in a few moments",
                    "Check whether other sites load normally"
                ),
                iconSvg = ICON_GLOBE_ALERT
            )
            WebRequestError.ERROR_CONNECTION_REFUSED,
            WebRequestError.ERROR_PORT_BLOCKED -> ErrorPresentation(
                headline = "Connection refused",
                summary = "The host declined the connection or the requested port is restricted.",
                diagnosticCode = if (error.code == WebRequestError.ERROR_PORT_BLOCKED) {
                    "ERR_UNSAFE_PORT"
                } else {
                    "ERR_CONNECTION_REFUSED"
                },
                tips = listOf(
                    "The server may be offline or blocking incoming traffic",
                    "Try again later or switch networks"
                ),
                iconSvg = ICON_GLOBE_ALERT
            )
            WebRequestError.ERROR_NET_INTERRUPT,
            WebRequestError.ERROR_NET_RESET -> ErrorPresentation(
                headline = "Connection interrupted",
                summary = "The network link dropped before this page finished loading.",
                diagnosticCode = "ERR_CONNECTION_RESET",
                tips = listOf(
                    "Try reloading the page",
                    "Make sure your network signal is stable"
                ),
                iconSvg = ICON_GLOBE_ALERT
            )
            WebRequestError.ERROR_REDIRECT_LOOP -> ErrorPresentation(
                headline = "Too many redirects",
                summary = "This page redirected repeatedly and stopped to avoid an endless loop.",
                diagnosticCode = "ERR_TOO_MANY_REDIRECTS",
                tips = listOf(
                    "Clearing cookies for this site often fixes redirect loops"
                ),
                iconSvg = ICON_GLOBE_ALERT
            )
            WebRequestError.ERROR_SECURITY_SSL,
            WebRequestError.ERROR_SECURITY_BAD_CERT,
            WebRequestError.ERROR_BAD_HSTS_CERT -> ErrorPresentation(
                headline = "Connection isn't private",
                summary = "Orbit couldn't verify this site's security certificate, so loading was stopped to protect your data.",
                diagnosticCode = if (error.code == WebRequestError.ERROR_SECURITY_SSL) {
                    "ERR_SSL_PROTOCOL_ERROR"
                } else {
                    "ERR_CERT_AUTHORITY_INVALID"
                },
                tips = listOf(
                    "Check that your device date and time are accurate",
                    "Avoid entering passwords if this network is untrusted"
                ),
                iconSvg = ICON_SHIELD_ALERT,
                isSecurityAccent = true
            )
            WebRequestError.ERROR_HTTPS_ONLY -> ErrorPresentation(
                headline = "Secure connection unavailable",
                summary = "HTTPS-Only mode blocked an unencrypted HTTP request to protect your traffic.",
                diagnosticCode = "ERR_HTTPS_ONLY_REQUIRED",
                tips = listOf(
                    "Verify the site supports HTTPS or adjust HTTPS-Only settings"
                ),
                iconSvg = ICON_SHIELD_ALERT,
                isSecurityAccent = true
            )
            WebRequestError.ERROR_PROXY_CONNECTION_REFUSED,
            WebRequestError.ERROR_UNKNOWN_PROXY_HOST -> ErrorPresentation(
                headline = "Proxy connection failed",
                summary = "Orbit couldn't route this request through the active unblock or proxy tunnel.",
                diagnosticCode = "ERR_PROXY_CONNECTION_FAILED",
                tips = listOf(
                    "Switch Site Unblock mode or retry with a fresh connection"
                ),
                iconSvg = ICON_GLOBE_ALERT
            )
            WebRequestError.ERROR_MALFORMED_URI,
            WebRequestError.ERROR_UNKNOWN_PROTOCOL -> ErrorPresentation(
                headline = "Invalid web address",
                summary = "This link format or protocol isn't valid or supported.",
                diagnosticCode = "ERR_INVALID_URL",
                tips = listOf(
                    "Check the address bar for missing or invalid characters"
                ),
                iconSvg = ICON_FILE_ALERT
            )
            WebRequestError.ERROR_FILE_NOT_FOUND,
            WebRequestError.ERROR_FILE_ACCESS_DENIED -> ErrorPresentation(
                headline = "File unavailable",
                summary = "The requested local file could not be found or read.",
                diagnosticCode = "ERR_FILE_NOT_FOUND",
                tips = listOf(
                    "Verify the file still exists and hasn't been moved"
                ),
                iconSvg = ICON_FILE_ALERT
            )
            else -> when (error.category) {
                WebRequestError.ERROR_CATEGORY_SAFEBROWSING -> ErrorPresentation(
                    headline = "Unsafe site blocked",
                    summary = "This page was flagged for phishing, malware, or unwanted software.",
                    diagnosticCode = "ERR_SAFEBROWSING_BLOCKED",
                    tips = listOf(
                        "Go back to stay protected"
                    ),
                    iconSvg = ICON_SHIELD_ALERT,
                    isSecurityAccent = true
                )
                WebRequestError.ERROR_CATEGORY_SECURITY -> ErrorPresentation(
                    headline = "Security check failed",
                    summary = "Secure transport (TLS/HTTPS) could not be verified for this site.",
                    diagnosticCode = "ERR_SSL_SECURITY_ERROR",
                    tips = listOf(
                        "Verify your network isn't intercepting secure traffic"
                    ),
                    iconSvg = ICON_SHIELD_ALERT,
                    isSecurityAccent = true
                )
                WebRequestError.ERROR_CATEGORY_PROXY -> ErrorPresentation(
                    headline = "Proxy unreachable",
                    summary = "The local unblock proxy couldn't reach this destination.",
                    diagnosticCode = "ERR_PROXY_ERROR",
                    tips = listOf(
                        "Try reloading or changing Site Unblock settings"
                    ),
                    iconSvg = ICON_GLOBE_ALERT
                )
                WebRequestError.ERROR_CATEGORY_CONTENT -> ErrorPresentation(
                    headline = "Page couldn't be rendered",
                    summary = "The server response was corrupted or uses an unsupported content encoding.",
                    diagnosticCode = "ERR_CONTENT_DECODING_FAILED",
                    tips = listOf(
                        "Reload the page to request a fresh response"
                    ),
                    iconSvg = ICON_FILE_ALERT
                )
                else -> ErrorPresentation(
                    headline = "This site can't be reached",
                    summary = "The page couldn't be loaded right now. The host may be blocking requests or temporarily unavailable.",
                    diagnosticCode = "ERR_LOAD_FAILED",
                    tips = listOf(
                        "Check your internet connection",
                        "Try reloading or using Site Unblock from the menu"
                    ),
                    iconSvg = ICON_GLOBE_ALERT
                )
            }
        }
    }

    internal fun escapeHtml(raw: String): String = buildString(raw.length) {
        raw.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private const val ICON_GLOBE_ALERT =
        "<svg width=\"22\" height=\"22\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.85\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M3.6 9h16.8M3.6 15h9.4\"/><path d=\"M12 3a14 14 0 0 0 0 18\"/><path d=\"M12 3a14 14 0 0 1 3.6 9\"/><circle cx=\"18\" cy=\"18\" r=\"3.2\"/><path d=\"M18 16.7v1.1\"/></svg>"

    private const val ICON_WIFI_OFF =
        "<svg width=\"22\" height=\"22\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.85\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><path d=\"M2 2l20 20\"/><path d=\"M8.5 16.5a5 5 0 0 1 7 0\"/><path d=\"M5 12.85a10 10 0 0 1 5.17-2.69\"/><path d=\"M13.83 10.16a10 10 0 0 1 5.17 2.69\"/><path d=\"M2 8.82a15 15 0 0 1 4.17-2.65\"/><path d=\"M10.66 5c4.01-.36 8.14.9 11.34 3.76\"/><circle cx=\"12\" cy=\"20\" r=\"1\"/></svg>"

    private const val ICON_SHIELD_ALERT =
        "<svg width=\"22\" height=\"22\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.85\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><path d=\"M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z\"/><path d=\"M12 8v4\"/><path d=\"M12 16h.01\"/></svg>"

    private const val ICON_FILE_ALERT =
        "<svg width=\"22\" height=\"22\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.85\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><path d=\"M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z\"/><polyline points=\"14 2 14 8 20 8\"/><line x1=\"12\" y1=\"12\" x2=\"12\" y2=\"16\"/><line x1=\"12\" y1=\"19\" x2=\"12.01\" y2=\"19\"/></svg>"

    private const val ICON_REFRESH =
        "<svg width=\"16\" height=\"16\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.1\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><path d=\"M21 12a9 9 0 1 1-2.64-6.36\"/><polyline points=\"21 3 21 9 15 9\"/></svg>"

    private const val ICON_CHEVRON =
        "<svg class=\"chev\" width=\"14\" height=\"14\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><polyline points=\"6 9 12 15 18 9\"/></svg>"

    private const val BASE_STYLES =
        ":root{color-scheme:light dark;--bg:#F5F6F8;--surface:#FFFFFF;--surface-subtle:#ECEEF2;--fg:#1C1F26;--fg-muted:#636873;--border:#DDE1E8;--accent:#0078D4;--on-accent:#FFFFFF;--icon-bg:#FFFFFF;--icon-fg:#2D3139;}" +
            "@media(prefers-color-scheme:dark){html:not([data-theme=\"light\"]){--bg:#141517;--surface:#1E1F23;--surface-subtle:#26282E;--fg:#F4F5F7;--fg-muted:#B2B5BD;--border:#34363C;--accent:#3AA0F3;--on-accent:#002440;--icon-bg:#24262B;--icon-fg:#E4E6EB;}}" +
            "html[data-theme=\"dark\"]{color-scheme:dark;--bg:#141517;--surface:#1E1F23;--surface-subtle:#26282E;--fg:#F4F5F7;--fg-muted:#B2B5BD;--border:#34363C;--accent:#3AA0F3;--on-accent:#002440;--icon-bg:#24262B;--icon-fg:#E4E6EB;}" +
            "html[data-theme=\"light\"]{color-scheme:light;--bg:#F5F6F8;--surface:#FFFFFF;--surface-subtle:#ECEEF2;--fg:#1C1F26;--fg-muted:#636873;--border:#DDE1E8;--accent:#0078D4;--on-accent:#FFFFFF;--icon-bg:#FFFFFF;--icon-fg:#2D3139;}" +
            "html[data-incognito=\"true\"][data-theme=\"dark\"]{--bg:#181622;--surface:#221F2F;--surface-subtle:#2B283A;--border:#3B364F;--accent:#A78BFA;--on-accent:#1E1B4B;--icon-bg:#272436;--icon-fg:#DDD6FE;}" +
            "html[data-incognito=\"true\"][data-theme=\"light\"]{--accent:#5B21B6;--on-accent:#FFFFFF;--icon-fg:#5B21B6;}" +
            "html[data-tone=\"danger\"]{--icon-fg:#D13438;}" +
            "html[data-tone=\"danger\"][data-theme=\"dark\"]{--icon-fg:#F87171;}" +
            "*{box-sizing:border-box;}" +
            "html,body{margin:0;padding:0;min-height:100%;background:var(--bg);color:var(--fg);font-family:system-ui,-apple-system,\"Segoe UI\",Roboto,sans-serif;-webkit-font-smoothing:antialiased;}" +
            "body{display:flex;align-items:center;justify-content:center;min-height:100dvh;padding:28px 20px 44px;}" +
            ".stage{width:100%;max-width:420px;}" +
            ".hero-row{display:flex;align-items:center;gap:12px;margin-bottom:20px;flex-wrap:wrap;}" +
            ".icon-badge{width:46px;height:46px;border-radius:14px;background:var(--icon-bg);border:1px solid var(--border);color:var(--icon-fg);display:inline-flex;align-items:center;justify-content:center;flex-shrink:0;}" +
            ".host-chip{display:inline-flex;align-items:center;max-width:calc(100% - 60px);padding:6px 12px;border-radius:999px;background:var(--surface-subtle);border:1px solid var(--border);color:var(--fg-muted);font-size:12.5px;font-weight:500;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}" +
            "h1{margin:0 0 10px 0;font-size:23px;line-height:1.25;font-weight:650;letter-spacing:-0.02em;color:var(--fg);}" +
            ".lead{margin:0 0 16px 0;font-size:14.5px;line-height:1.55;color:var(--fg-muted);}" +
            ".tips{margin:0 0 24px 0;padding-left:18px;color:var(--fg-muted);font-size:13.5px;line-height:1.6;}" +
            ".tips li{margin:4px 0;}" +
            ".actions{display:flex;align-items:center;gap:12px;flex-wrap:wrap;}" +
            ".btn-primary{display:inline-flex;align-items:center;justify-content:center;gap:8px;min-height:44px;padding:0 22px;border-radius:999px;background:var(--accent);color:var(--on-accent);text-decoration:none;font-size:14px;font-weight:600;letter-spacing:0.01em;transition:transform .12s ease,opacity .15s ease;}" +
            ".btn-primary:active{transform:scale(0.97);opacity:0.9;}" +
            ".tech-details{margin-top:28px;border-top:1px solid var(--border);padding-top:14px;}" +
            ".tech-details summary{list-style:none;display:flex;align-items:center;justify-content:space-between;gap:10px;cursor:pointer;padding:6px 0;color:var(--fg-muted);font-size:13px;font-weight:500;user-select:none;}" +
            ".tech-details summary::-webkit-details-marker{display:none;}" +
            ".summary-meta{display:inline-flex;align-items:center;gap:6px;}" +
            ".code-pill{font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:11.5px;padding:3px 8px;border-radius:6px;background:var(--surface-subtle);color:var(--fg-muted);}" +
            ".chev{transition:transform .18s ease;opacity:0.75;}" +
            ".tech-details[open] .chev{transform:rotate(180deg);}" +
            ".details-panel{margin-top:10px;padding:12px 14px;border-radius:12px;background:var(--surface);border:1px solid var(--border);display:flex;flex-direction:column;gap:10px;}" +
            ".detail-row{display:flex;flex-direction:column;gap:2px;}" +
            ".detail-key{font-size:11px;font-weight:600;text-transform:uppercase;letter-spacing:0.05em;color:var(--fg-muted);}" +
            ".detail-val{font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:12px;line-height:1.45;color:var(--fg);word-break:break-all;}"
}
