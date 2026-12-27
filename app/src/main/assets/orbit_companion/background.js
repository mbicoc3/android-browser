"use strict";

const NATIVE_APP = "orbitCompanion";

let nativePort = null;
let shieldConfig = {
  enabled: true,
  blockDomains: new Set(),
  exceptionDomains: new Set(),
  pathPatterns: [],
  thirdPartyBlockDomains: new Set(),
  nonImageBlockDomains: new Set(),
  thirdPartyNonImageBlockDomains: new Set(),
  nonImagePathPatterns: []
};

const MULTI_PART_TLDS = new Set([
  "co.uk", "org.uk", "ac.uk", "gov.uk",
  "com.au", "net.au", "org.au",
  "co.jp", "ne.jp", "or.jp",
  "co.in", "org.in", "net.in",
  "com.br", "com.mx", "com.tr", "com.bd",
  "co.kr", "co.id", "co.nz", "co.za",
  "com.sg", "com.hk", "com.tw",
  "github.io", "pages.dev", "workers.dev", "vercel.app", "netlify.app"
]);

const BASE_DOMAIN_CACHE_MAX = 256;
const BLOCKED_FLUSH_INTERVAL_MS = 250;
const BLOCKED_FLUSH_MAX_URLS = 16;
const BLOCKED_FLUSH_MAX_TOTAL = 25;

const baseDomainCache = new Map();
let lastDocUrl = "";
let lastDocHost = null;
let lastDocBase = "";

const pendingBlockedByUrl = new Map();
let blockedFlushTimer = null;
let pendingBlockedTotal = 0;

function clearBlockedQueue() {
  if (blockedFlushTimer !== null) {
    clearTimeout(blockedFlushTimer);
    blockedFlushTimer = null;
  }
  pendingBlockedByUrl.clear();
  pendingBlockedTotal = 0;
}

function flushBlockedCounts() {
  if (blockedFlushTimer !== null) {
    clearTimeout(blockedFlushTimer);
    blockedFlushTimer = null;
  }
  if (!nativePort || pendingBlockedByUrl.size === 0) {
    pendingBlockedByUrl.clear();
    pendingBlockedTotal = 0;
    return;
  }
  try {
    for (const [docUrl, count] of pendingBlockedByUrl) {
      nativePort.postMessage({
        type: "tracker_blocked",
        documentUrl: docUrl,
        count: count
      });
    }
  } catch (_e) {}
  pendingBlockedByUrl.clear();
  pendingBlockedTotal = 0;
}

function queueTrackerBlocked(docUrl) {
  const key = docUrl || "";
  pendingBlockedByUrl.set(key, (pendingBlockedByUrl.get(key) || 0) + 1);
  pendingBlockedTotal += 1;
  if (pendingBlockedByUrl.size >= BLOCKED_FLUSH_MAX_URLS || pendingBlockedTotal >= BLOCKED_FLUSH_MAX_TOTAL) {
    flushBlockedCounts();
    return;
  }
  if (blockedFlushTimer === null) {
    blockedFlushTimer = setTimeout(flushBlockedCounts, BLOCKED_FLUSH_INTERVAL_MS);
  }
}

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
        shieldConfig.thirdPartyBlockDomains = new Set(Array.isArray(msg.thirdPartyBlockDomains) ? msg.thirdPartyBlockDomains : []);
        shieldConfig.nonImageBlockDomains = new Set(Array.isArray(msg.nonImageBlockDomains) ? msg.nonImageBlockDomains : []);
        shieldConfig.thirdPartyNonImageBlockDomains = new Set(Array.isArray(msg.thirdPartyNonImageBlockDomains) ? msg.thirdPartyNonImageBlockDomains : []);
        shieldConfig.nonImagePathPatterns = Array.isArray(msg.nonImagePathPatterns) ? msg.nonImagePathPatterns : [];
      }
    });
    nativePort.onDisconnect.addListener(() => {
      nativePort = null;
      clearBlockedQueue();
      setTimeout(connectNativeBackground, 1500);
    });
    nativePort.postMessage({ type: "background_ready" });
  } catch (_e) {
    nativePort = null;
  }
}

function extractHostLower(rawUrl) {
  if (!rawUrl || typeof rawUrl !== "string") return null;
  let start = 0;
  if (rawUrl.startsWith("https://")) {
    start = 8;
  } else if (rawUrl.startsWith("http://")) {
    start = 7;
  } else {
    try {
      const u = new URL(rawUrl);
      return (u.hostname || "").toLowerCase().replace(/^www\./, "") || null;
    } catch (_e) {
      return null;
    }
  }
  let end = rawUrl.length;
  const slashIdx = rawUrl.indexOf("/", start);
  if (slashIdx >= 0 && slashIdx < end) end = slashIdx;
  const qIdx = rawUrl.indexOf("?", start);
  if (qIdx >= 0 && qIdx < end) end = qIdx;
  const hashIdx = rawUrl.indexOf("#", start);
  if (hashIdx >= 0 && hashIdx < end) end = hashIdx;
  const atIdx = rawUrl.indexOf("@", start);
  if (atIdx >= 0 && atIdx < end) start = atIdx + 1;
  let hostEnd = end;
  const colonIdx = rawUrl.indexOf(":", start);
  if (colonIdx >= 0 && colonIdx < hostEnd && rawUrl.charCodeAt(start) !== 91) {
    hostEnd = colonIdx;
  }
  if (hostEnd <= start) return null;
  let host = rawUrl.slice(start, hostEnd).toLowerCase();
  if (host.startsWith("www.")) host = host.slice(4);
  return host || null;
}

function baseDomain(host) {
  if (!host) return "";
  const cached = baseDomainCache.get(host);
  if (cached !== undefined) return cached;
  const lastDot = host.lastIndexOf(".");
  let result = host;
  if (lastDot > 0) {
    const prevDot = host.lastIndexOf(".", lastDot - 1);
    if (prevDot >= 0) {
      const lastTwo = host.slice(prevDot + 1);
      if (MULTI_PART_TLDS.has(lastTwo)) {
        const thirdDot = host.lastIndexOf(".", prevDot - 1);
        result = thirdDot >= 0 ? host.slice(thirdDot + 1) : host;
      } else {
        result = lastTwo;
      }
    }
  }
  if (baseDomainCache.size >= BASE_DOMAIN_CACHE_MAX) {
    baseDomainCache.clear();
  }
  baseDomainCache.set(host, result);
  return result;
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
  const docUrl = details.documentUrl || details.originUrl || "";
  if (docUrl !== lastDocUrl) {
    lastDocUrl = docUrl;
    lastDocHost = extractHostLower(docUrl);
    lastDocBase = lastDocHost ? baseDomain(lastDocHost) : "";
  }
  const isThirdParty = !!lastDocBase && baseDomain(reqHost) !== lastDocBase;
  const isImage = details.type === "image" || details.type === "imageset";

  if (matchesDomainSet(reqHost, shieldConfig.blockDomains)) {
    return true;
  }
  if (isThirdParty && matchesDomainSet(reqHost, shieldConfig.thirdPartyBlockDomains)) {
    return true;
  }
  if (!isImage) {
    if (matchesDomainSet(reqHost, shieldConfig.nonImageBlockDomains)) {
      return true;
    }
    if (isThirdParty && matchesDomainSet(reqHost, shieldConfig.thirdPartyNonImageBlockDomains)) {
      return true;
    }
  }
  let lowerUrl = null;
  if (shieldConfig.pathPatterns.length > 0) {
    lowerUrl = reqUrl.toLowerCase();
    for (let i = 0; i < shieldConfig.pathPatterns.length; i++) {
      const pattern = shieldConfig.pathPatterns[i];
      if (pattern && lowerUrl.includes(pattern)) {
        return true;
      }
    }
  }
  if (!isImage && shieldConfig.nonImagePathPatterns.length > 0) {
    if (lowerUrl === null) lowerUrl = reqUrl.toLowerCase();
    for (let i = 0; i < shieldConfig.nonImagePathPatterns.length; i++) {
      const pattern = shieldConfig.nonImagePathPatterns[i];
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
          queueTrackerBlocked(details.documentUrl || details.originUrl || details.url || "");
        }
        return { cancel: true };
      }
    } catch (_e) {}
    return {};
  },
  { urls: ["http://*/*", "https://*/*"] },
  ["blocking"]
);

connectNativeBackground();
