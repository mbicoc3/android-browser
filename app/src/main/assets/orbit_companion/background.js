"use strict";

const NATIVE_APP = "orbitCompanion";

let nativePort = null;
let shieldConfig = {
  enabled: true,
  blockDomains: new Set(),
  exceptionDomains: new Set(),
  pathPatterns: []
};

function connectNativeBackground() {
  if (nativePort) return;
  try {
    nativePort = browser.runtime.connectNative(NATIVE_APP);
    nativePort.onMessage.addListener((msg) => {
      if (!msg || typeof msg !== "object") return;
      if (msg.type === "shield_config") {
        shieldConfig.enabled = msg.enabled !== false;
        shieldConfig.blockDomains = new Set(Array.isArray(msg.blockDomains) ? msg.blockDomains : []);
        shieldConfig.exceptionDomains = new Set(Array.isArray(msg.exceptionDomains) ? msg.exceptionDomains : []);
        shieldConfig.pathPatterns = Array.isArray(msg.pathPatterns) ? msg.pathPatterns : [];
      }
    });
    nativePort.onDisconnect.addListener(() => {
      nativePort = null;
      setTimeout(connectNativeBackground, 1500);
    });
    nativePort.postMessage({ type: "background_ready" });
  } catch (_e) {
    nativePort = null;
  }
}

function extractHostLower(rawUrl) {
  if (!rawUrl || typeof rawUrl !== "string") return null;
  try {
    const u = new URL(rawUrl);
    return (u.hostname || "").toLowerCase().replace(/^www\./, "") || null;
  } catch (_e) {
    return null;
  }
}

function matchesDomainSet(host, domainSet) {
  if (!host || !domainSet || domainSet.size === 0) return false;
  if (domainSet.has(host)) return true;
  let idx = host.indexOf(".");
  while (idx >= 0) {
    const parent = host.slice(idx + 1);
    if (domainSet.has(parent)) return true;
    idx = host.indexOf(".", idx + 1);
  }
  return false;
}

function shouldBlockSubresource(details) {
  if (!shieldConfig.enabled) return false;
  if (!details || details.type === "main_frame") return false;
  const reqUrl = details.url || "";
  if (!reqUrl.startsWith("http://") && !reqUrl.startsWith("https://")) return false;

  const reqHost = extractHostLower(reqUrl);
  if (!reqHost) return false;

  if (matchesDomainSet(reqHost, shieldConfig.exceptionDomains)) {
    return false;
  }
  if (matchesDomainSet(reqHost, shieldConfig.blockDomains)) {
    return true;
  }
  if (shieldConfig.pathPatterns.length > 0) {
    const lowerUrl = reqUrl.toLowerCase();
    for (let i = 0; i < shieldConfig.pathPatterns.length; i++) {
      const pattern = shieldConfig.pathPatterns[i];
      if (pattern && lowerUrl.includes(pattern)) {
        return true;
      }
    }
  }
  return false;
}

browser.webRequest.onBeforeRequest.addListener(
  (details) => {
    try {
      if (shouldBlockSubresource(details)) {
        if (nativePort) {
          nativePort.postMessage({
            type: "tracker_blocked",
            tabId: details.tabId,
            url: details.url,
            documentUrl: details.documentUrl || details.originUrl || ""
          });
        }
        return { cancel: true };
      }
    } catch (_e) {}
    return {};
  },
  { urls: ["<all_urls>"] },
  ["blocking"]
);

connectNativeBackground();
