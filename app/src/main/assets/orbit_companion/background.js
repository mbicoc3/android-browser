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
const HOST_RULE_CACHE_MAX = 1024;
const BLOCKED_FLUSH_INTERVAL_MS = 250;
const BLOCKED_FLUSH_MAX_URLS = 16;
const BLOCKED_FLUSH_MAX_TOTAL = 25;

const SUBRESOURCE_TYPES_NO_IMAGES = [
  "sub_frame", "stylesheet", "script", "font", "object",
  "xmlhttprequest", "ping", "csp_report", "media", "websocket", "beacon", "other"
];
const SUBRESOURCE_TYPES_WITH_IMAGES = [
  "sub_frame", "stylesheet", "script", "image", "imageset", "font", "object",
  "xmlhttprequest", "ping", "csp_report", "media", "websocket", "beacon", "other"
];

const MASK_BLOCK = 1;
const MASK_THIRD_PARTY_BLOCK = 2;
const MASK_NON_IMAGE_BLOCK = 4;
const MASK_THIRD_PARTY_NON_IMAGE_BLOCK = 8;
const MASK_EXCEPTION = 16;

const baseDomainCache = new Map();
const hostRuleCache = new Map();
let lastDocUrl = "";
let lastDocHost = null;
let lastDocBase = "";

let listenerRegistered = false;
let listenerIncludesImages = false;
let pathRegex = null;
let nonImagePathRegex = null;

const pendingBlockedByUrl = new Map();
let blockedFlushTimer = null;
let pendingBlockedTotal = 0;

function escapeRegExpLiteral(str) {
  return str.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function compilePatternRegex(patterns) {
  if (!Array.isArray(patterns) || patterns.length === 0) return null;
  const cleaned = [];
  for (let i = 0; i < patterns.length; i++) {
    const p = patterns[i];
    if (p && typeof p === "string") cleaned.push(escapeRegExpLiteral(p));
  }
  if (cleaned.length === 0) return null;
  try {
    return new RegExp(cleaned.join("|"), "i");
  } catch (_e) {
    return null;
  }
}

function syncWebRequestListener() {
  const hasImageBlocking =
    shieldConfig.blockDomains.size > 0 ||
    shieldConfig.thirdPartyBlockDomains.size > 0 ||
    shieldConfig.pathPatterns.length > 0;
  const hasNonImageBlocking =
    shieldConfig.nonImageBlockDomains.size > 0 ||
    shieldConfig.thirdPartyNonImageBlockDomains.size > 0 ||
    shieldConfig.nonImagePathPatterns.length > 0;
  const shouldListen = shieldConfig.enabled && (hasImageBlocking || hasNonImageBlocking);

  if (!shouldListen) {
    if (listenerRegistered) {
      try {
        browser.webRequest.onBeforeRequest.removeListener(onBeforeRequestHandler);
      } catch (_e) {}
      listenerRegistered = false;
      listenerIncludesImages = false;
    }
    return;
  }

  if (listenerRegistered && listenerIncludesImages === hasImageBlocking) {
    return;
  }
  if (listenerRegistered) {
    try {
      browser.webRequest.onBeforeRequest.removeListener(onBeforeRequestHandler);
    } catch (_e) {}
    listenerRegistered = false;
  }
  const types = hasImageBlocking ? SUBRESOURCE_TYPES_WITH_IMAGES : SUBRESOURCE_TYPES_NO_IMAGES;
  try {
    browser.webRequest.onBeforeRequest.addListener(
      onBeforeRequestHandler,
      { urls: ["http://*/*", "https://*/*"], types: types },
      ["blocking"]
    );
    listenerRegistered = true;
    listenerIncludesImages = hasImageBlocking;
  } catch (_e) {
    try {
      browser.webRequest.onBeforeRequest.addListener(
        onBeforeRequestHandler,
        { urls: ["http://*/*", "https://*/*"] },
        ["blocking"]
      );
      listenerRegistered = true;
      listenerIncludesImages = true;
    } catch (_e2) {}
  }
}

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

function applyShieldConfig(msg) {
  shieldConfig.enabled = msg.enabled !== false;
  shieldConfig.blockDomains = new Set(Array.isArray(msg.blockDomains) ? msg.blockDomains : []);
  shieldConfig.exceptionDomains = new Set(Array.isArray(msg.exceptionDomains) ? msg.exceptionDomains : []);
  shieldConfig.pathPatterns = Array.isArray(msg.pathPatterns) ? msg.pathPatterns : [];
  shieldConfig.thirdPartyBlockDomains = new Set(Array.isArray(msg.thirdPartyBlockDomains) ? msg.thirdPartyBlockDomains : []);
  shieldConfig.nonImageBlockDomains = new Set(Array.isArray(msg.nonImageBlockDomains) ? msg.nonImageBlockDomains : []);
  shieldConfig.thirdPartyNonImageBlockDomains = new Set(Array.isArray(msg.thirdPartyNonImageBlockDomains) ? msg.thirdPartyNonImageBlockDomains : []);
  shieldConfig.nonImagePathPatterns = Array.isArray(msg.nonImagePathPatterns) ? msg.nonImagePathPatterns : [];
  pathRegex = compilePatternRegex(shieldConfig.pathPatterns);
  nonImagePathRegex = compilePatternRegex(shieldConfig.nonImagePathPatterns);
  hostRuleCache.clear();
  syncWebRequestListener();
}

function connectNativeBackground() {
  if (nativePort) return;
  try {
    nativePort = browser.runtime.connectNative(NATIVE_APP);
    nativePort.onMessage.addListener((msg) => {
      if (!msg || typeof msg !== "object") return;
      if (msg.type === "shield_config") {
        applyShieldConfig(msg);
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

function resolveHostRuleMask(host) {
  const cached = hostRuleCache.get(host);
  if (cached !== undefined) return cached;

  let mask = 0;
  let candidate = host;
  while (true) {
    if (shieldConfig.exceptionDomains.has(candidate)) {
      mask = MASK_EXCEPTION;
      break;
    }
    if ((mask & MASK_BLOCK) === 0 && shieldConfig.blockDomains.has(candidate)) {
      mask |= MASK_BLOCK;
      if (shieldConfig.exceptionDomains.size === 0) break;
    }
    if ((mask & MASK_THIRD_PARTY_BLOCK) === 0 && shieldConfig.thirdPartyBlockDomains.has(candidate)) {
      mask |= MASK_THIRD_PARTY_BLOCK;
    }
    if ((mask & MASK_NON_IMAGE_BLOCK) === 0 && shieldConfig.nonImageBlockDomains.has(candidate)) {
      mask |= MASK_NON_IMAGE_BLOCK;
    }
    if ((mask & MASK_THIRD_PARTY_NON_IMAGE_BLOCK) === 0 && shieldConfig.thirdPartyNonImageBlockDomains.has(candidate)) {
      mask |= MASK_THIRD_PARTY_NON_IMAGE_BLOCK;
    }
    const dotIdx = candidate.indexOf(".");
    if (dotIdx < 0) break;
    candidate = candidate.slice(dotIdx + 1);
  }

  if (hostRuleCache.size >= HOST_RULE_CACHE_MAX) {
    hostRuleCache.clear();
  }
  hostRuleCache.set(host, mask);
  return mask;
}

function matchesPathList(reqUrl, regex, patterns) {
  if (regex !== null) return regex.test(reqUrl);
  if (patterns.length === 0) return false;
  const lowerUrl = reqUrl.toLowerCase();
  for (let i = 0; i < patterns.length; i++) {
    const pattern = patterns[i];
    if (pattern && lowerUrl.includes(pattern.toLowerCase())) {
      return true;
    }
  }
  return false;
}

function isRequestThirdParty(reqHost, docUrl) {
  if (!docUrl) return false;
  if (docUrl !== lastDocUrl) {
    lastDocUrl = docUrl;
    lastDocHost = extractHostLower(docUrl);
    lastDocBase = lastDocHost ? baseDomain(lastDocHost) : "";
  }
  return !!lastDocBase && baseDomain(reqHost) !== lastDocBase;
}

function shouldBlockSubresource(details) {
  if (!shieldConfig.enabled) return false;
  if (!details || details.type === "main_frame") return false;
  const reqUrl = details.url || "";
  if (!reqUrl.startsWith("http://") && !reqUrl.startsWith("https://")) return false;

  const reqHost = extractHostLower(reqUrl);
  if (!reqHost) return false;

  const mask = resolveHostRuleMask(reqHost);
  if ((mask & MASK_EXCEPTION) !== 0) {
    return false;
  }
  if ((mask & MASK_BLOCK) !== 0) {
    return true;
  }

  const isImage = details.type === "image" || details.type === "imageset";
  if (!isImage && (mask & MASK_NON_IMAGE_BLOCK) !== 0) {
    return true;
  }

  const needsThirdPartyCheck =
    (mask & MASK_THIRD_PARTY_BLOCK) !== 0 ||
    (!isImage && (mask & MASK_THIRD_PARTY_NON_IMAGE_BLOCK) !== 0);
  if (needsThirdPartyCheck && isRequestThirdParty(reqHost, details.documentUrl || details.originUrl || "")) {
    return true;
  }

  if (matchesPathList(reqUrl, pathRegex, shieldConfig.pathPatterns)) {
    return true;
  }
  if (!isImage && matchesPathList(reqUrl, nonImagePathRegex, shieldConfig.nonImagePathPatterns)) {
    return true;
  }
  return false;
}

function onBeforeRequestHandler(details) {
  try {
    if (shouldBlockSubresource(details)) {
      if (nativePort) {
        queueTrackerBlocked(details.documentUrl || details.originUrl || details.url || "");
      }
      return { cancel: true };
    }
  } catch (_e) {}
  return {};
}

connectNativeBackground();
