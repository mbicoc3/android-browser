"use strict";

(function () {
  if (window.__orbitCompanionInitialized) return;
  window.__orbitCompanionInitialized = true;

  const NATIVE_APP = "orbitCompanion";
  let port = null;
  let sessionConfig = {
    isIncognito: false,
    javaScriptEnabled: true,
    keepMobileSitesInBrowser: true,
    cosmeticCss: "",
    mobileCompatCss: ""
  };

  function postToNative(msg) {
    try {
      if (!port) connectPort();
      if (port) port.postMessage(msg);
    } catch (_e) {
      port = null;
    }
  }

  function connectPort() {
    if (port) return;
    try {
      port = browser.runtime.connectNative(NATIVE_APP);
      port.onMessage.addListener(handleNativeCommand);
      port.onDisconnect.addListener(() => {
        port = null;
      });
      port.postMessage({
        type: "content_ready",
        pageUrl: window.location ? window.location.href : ""
      });
    } catch (_e) {
      port = null;
    }
  }

  function applyStyleTag(id, cssText) {
    try {
      if (!cssText) {
        const existing = document.getElementById(id);
        if (existing) existing.remove();
        return;
      }
      let el = document.getElementById(id);
      if (!el) {
        el = document.createElement("style");
        el.id = id;
        (document.head || document.documentElement).appendChild(el);
      }
      el.textContent = cssText;
    } catch (_e) {}
  }

  function isAppNagHost(hostname) {
    if (!hostname) return false;
    const h = hostname.toLowerCase();
    const bases = [
      "x.com", "twitter.com", "reddit.com", "instagram.com",
      "threads.net", "quora.com", "pinterest.com", "tiktok.com",
      "medium.com", "facebook.com"
    ];
    for (let i = 0; i < bases.length; i++) {
      if (h === bases[i] || h.endsWith("." + bases[i])) return true;
    }
    return false;
  }

  let lastCompatSig = "";
  let lastCompatOverflowCheckedHost = "";

  function applyMobileCompatGuards() {
    if (!sessionConfig.keepMobileSitesInBrowser) return;
    const compatCss = sessionConfig.mobileCompatCss || "";
    const sig = "1|" + compatCss;
    if (sig !== lastCompatSig) {
      lastCompatSig = sig;
      applyStyleTag("__orbit_mobile_compat_css", compatCss);
    }
    if (!window.__orbitMobileCompatInstalled) {
      window.__orbitMobileCompatInstalled = true;
      const blocked = /^(intent|market|twitter|x|reddit|instagram|fb|fbapi|threads|quora|pinterest|tiktok|musically|snssdk\d*|medium):/i;
      document.addEventListener(
        "click",
        (e) => {
          const el = e.target && e.target.closest ? e.target.closest("a[href]") : null;
          if (!el) return;
          const href = (el.getAttribute("href") || "").trim();
          if (blocked.test(href)) {
            e.preventDefault();
            e.stopPropagation();
          }
        },
        true
      );
    }
    try {
      const host = window.location ? window.location.hostname : "";
      if (!isAppNagHost(host) || host === lastCompatOverflowCheckedHost) return;
      lastCompatOverflowCheckedHost = host;
      const path = (window.location ? window.location.pathname : "").toLowerCase();
      const isAuthOrConsentPath = /\/(dialog|oauth|login|signin|signup|consent|checkpoint|two_step_verification|privacy\/consent|cookie)/.test(path);
      if (isAuthOrConsentPath) return;
      let hasModal = !!document.querySelector('dialog[open],[role="dialog"],[aria-modal="true"],[data-radix-portal],[data-headlessui-portal]');
      if (!hasModal) {
        try {
          hasModal = !!document.querySelector('[popover]:popover-open');
        } catch (_p) {}
      }
      if (!hasModal) {
        if (document.documentElement && getComputedStyle(document.documentElement).overflow === "hidden") {
          document.documentElement.style.setProperty("overflow", "auto", "important");
        }
        if (document.body && getComputedStyle(document.body).overflow === "hidden") {
          document.body.style.setProperty("overflow", "auto", "important");
        }
      }
    } catch (_e) {}
  }

  // ---- Password Form Detection & Autofill ----
  let pwdAttached = false;
  let lastSubSig = "";
  let lastSubAt = 0;
  let lastTyped = null;
  let hasSeenPasswordInput = false;
  let pendingUserValue = "";
  let pendingUserTimer = null;
  let lastReportedDirectImage = false;
  let mediaInspectScheduled = false;

  function storageKeyForOrigin() {
    return "__orbit_pending_user_" + (window.location ? window.location.origin : "");
  }

  function resolveScope(el) {
    if (!el) return document;
    if (el.form) return el.form;
    if (el.closest) {
      const f = el.closest('form,[role="dialog"],main,section');
      if (f) return f;
    }
    return document;
  }

  function classifyForm(root) {
    if (!root) return "login";
    const passes = root.querySelectorAll('input[type="password"]');
    if (passes.length >= 3) return "password_change";
    let hasCurrent = false;
    let hasNew = false;
    passes.forEach((p) => {
      const ac = (p.getAttribute("autocomplete") || "").toLowerCase();
      const nm = (p.name || p.id || p.placeholder || "").toLowerCase();
      if (ac === "current-password" || /old|current/.test(nm)) hasCurrent = true;
      if (ac === "new-password" || /new|confirm|repeat/.test(nm)) hasNew = true;
    });
    if (hasCurrent && hasNew) return "password_change";
    if (hasNew || passes.length >= 2) return "registration";
    return "login";
  }

  function isSearchLike(el) {
    if (!el) return false;
    const t = (el.type || "").toLowerCase();
    const role = (el.getAttribute("role") || "").toLowerCase();
    const nm = (el.name || el.id || el.placeholder || el.getAttribute("aria-label") || "").toLowerCase();
    return t === "search" || role === "searchbox" || /\b(search|query|filter|q)\b/.test(nm);
  }

  function isUsernameLikeInput(el) {
    if (!el || el.tagName !== "INPUT" || el.disabled || el.readOnly) return false;
    if (isSearchLike(el)) return false;
    const t = (el.type || "text").toLowerCase();
    if (t === "email") return true;
    if (t === "text" || t === "tel") {
      const ac = (el.getAttribute("autocomplete") || "").toLowerCase();
      const im = (el.getAttribute("inputmode") || "").toLowerCase();
      const nm = (el.name || el.id || el.placeholder || el.getAttribute("aria-label") || "").toLowerCase();
      if (/captcha|otp|totp|cvv/.test(nm)) return false;
      if (
        im === "email" ||
        ac === "username" ||
        ac === "email" ||
        /user|email|mail|login|signin|account|handle|identifier|member|phone|mobile/.test(nm)
      ) {
        return true;
      }
      const sc = resolveScope(el);
      if (sc && sc.querySelector('input[type="password"]') !== null && !/code|pin|search/.test(nm)) {
        return true;
      }
    }
    return false;
  }

  function isLoginLikeInput(el) {
    if (!el || el.tagName !== "INPUT" || el.disabled || el.readOnly) return false;
    if ((el.type || "text").toLowerCase() === "password") return true;
    return isUsernameLikeInput(el);
  }

  function findUsernameValue(scope) {
    const roots = scope && scope !== document ? [scope, document] : [document];
    let fallbackVal = "";
    for (let r = 0; r < roots.length; r++) {
      const inputs = roots[r].querySelectorAll(
        'input[type="email"],input[type="text"],input[type="tel"],input[type="hidden"],input:not([type])'
      );
      for (let i = 0; i < inputs.length; i++) {
        const el = inputs[i];
        const v = (el.value || "").trim();
        if (!v) continue;
        const ac = (el.getAttribute("autocomplete") || "").toLowerCase();
        const im = (el.getAttribute("inputmode") || "").toLowerCase();
        const nm = (el.name || el.id || el.placeholder || el.getAttribute("aria-label") || "").toLowerCase();
        if (isSearchLike(el) || /captcha|otp|totp|cvv/.test(nm)) continue;
        if (
          el.type === "email" ||
          im === "email" ||
          ac === "username" ||
          ac === "email" ||
          /user|email|mail|login|signin|account|handle|identifier/.test(nm)
        ) {
          return v;
        }
        if (!fallbackVal && el.type !== "hidden" && !/code|pin/.test(nm)) {
          fallbackVal = v;
        }
      }
    }
    if (fallbackVal) return fallbackVal;
    try {
      return (sessionStorage.getItem(storageKeyForOrigin()) || "").trim();
    } catch (_e) {
      return "";
    }
  }

  function emitSubmit(url, formType, userVal, passVal) {
    if (!passVal || sessionConfig.isIncognito) return;
    const sig = url + "|" + formType + "|" + userVal + "|" + passVal;
    const now = Date.now();
    if (sig === lastSubSig && now - lastSubAt < 700) return;
    lastSubSig = sig;
    lastSubAt = now;
    lastTyped = null;
    postToNative({
      type: "pwd_submit",
      pageUrl: url,
      formType: formType,
      username: userVal,
      password: passVal
    });
  }

  function captureScope(scope) {
    if (sessionConfig.isIncognito) return;
    const root = scope || document;
    let passes = Array.from(root.querySelectorAll('input[type="password"]')).filter((p) => (p.value || "").length > 0);
    if (passes.length === 0 && root !== document) {
      passes = Array.from(document.querySelectorAll('input[type="password"]')).filter((p) => (p.value || "").length > 0);
    }
    if (passes.length === 0) {
      const stepUser = findUsernameValue(root);
      if (stepUser) {
        try {
          sessionStorage.setItem(storageKeyForOrigin(), stepUser);
        } catch (_e) {}
        postToNative({ type: "pwd_user", pageUrl: window.location.href, username: stepUser });
      }
      return;
    }
    const chosenPass = passes[passes.length - 1].value;
    const userVal = findUsernameValue(root);
    emitSubmit(window.location.href, classifyForm(root), userVal, chosenPass);
  }

  function flushPendingUser() {
    if (pendingUserTimer !== null) {
      clearTimeout(pendingUserTimer);
      pendingUserTimer = null;
    }
    const u = pendingUserValue;
    if (!u || sessionConfig.isIncognito) return;
    try {
      sessionStorage.setItem(storageKeyForOrigin(), u);
    } catch (_e) {}
    postToNative({ type: "pwd_user", pageUrl: window.location.href, username: u });
  }

  function schedulePendingUser(u) {
    pendingUserValue = u;
    if (pendingUserTimer !== null) clearTimeout(pendingUserTimer);
    pendingUserTimer = setTimeout(flushPendingUser, 350);
  }

  function reportFocus(target) {
    if (!target || target.tagName !== "INPUT") return;
    if ((target.type || "").toLowerCase() === "password") {
      hasSeenPasswordInput = true;
    }
    if (!isLoginLikeInput(target)) return;
    window.__orbitLastFocusedInput = target;
    if (Date.now() < (window.__orbitAutofillSuppressUntil || 0)) return;
    const scope = resolveScope(target);
    const hasPass =
      hasSeenPasswordInput ||
      scope.querySelector('input[type="password"]') !== null ||
      document.querySelector('input[type="password"]') !== null;
    if (hasPass) hasSeenPasswordInput = true;
    const hasUser =
      target.type !== "password" ||
      scope.querySelector('input[type="email"],input[autocomplete="username"],input[type="text"]') !== null;
    postToNative({
      type: "pwd_focus",
      pageUrl: window.location.href,
      formType: classifyForm(scope),
      hasUser: hasUser,
      hasPass: hasPass
    });
  }

  function attachPasswordListeners() {
    if (pwdAttached) return;
    pwdAttached = true;

    document.addEventListener("focusin", (e) => reportFocus(e.target), true);

    document.addEventListener(
      "click",
      (e) => {
        const target = e.target;
        if (target && target.tagName === "INPUT" && isLoginLikeInput(target) && document.activeElement === target) {
          reportFocus(target);
        }
        if (!hasSeenPasswordInput && !lastTyped && !pendingUserValue) return;
        const btn =
          target && target.closest ? target.closest('button,input[type="submit"],input[type="button"],[role="button"]') : null;
        if (!btn) return;
        flushPendingUser();
        const scope = btn.form || (btn.closest ? btn.closest("form") : null) || resolveScope(btn);
        captureScope(scope);
      },
      true
    );

    document.addEventListener(
      "input",
      (e) => {
        if (sessionConfig.isIncognito) return;
        const target = e.target;
        if (!target || target.tagName !== "INPUT") return;
        if ((target.type || "").toLowerCase() === "password") {
          hasSeenPasswordInput = true;
          const p = target.value || "";
          if (p.length > 0) {
            const cachedUser = pendingUserValue || (lastTyped ? lastTyped.username : "");
            lastTyped = {
              url: window.location.href,
              formType: lastTyped ? lastTyped.formType : "login",
              username: cachedUser,
              password: p,
              at: Date.now()
            };
          }
        } else if (isUsernameLikeInput(target)) {
          const u = (target.value || "").trim();
          if (u) {
            schedulePendingUser(u);
          }
        }
      },
      true
    );

    document.addEventListener(
      "keydown",
      (e) => {
        if ((e.key === "Enter" || e.keyCode === 13) && e.target && e.target.tagName === "INPUT") {
          flushPendingUser();
          if (hasSeenPasswordInput || lastTyped || (e.target.type || "").toLowerCase() === "password") {
            captureScope(resolveScope(e.target));
          }
        }
      },
      true
    );

    document.addEventListener(
      "submit",
      (e) => {
        flushPendingUser();
        captureScope(e.target);
      },
      true
    );

    window.addEventListener("pagehide", () => {
      flushPendingUser();
      if (lastTyped && Date.now() - lastTyped.at < 15000) {
        emitSubmit(lastTyped.url, lastTyped.formType, lastTyped.username, lastTyped.password);
      }
    });
  }

  function setNativeInputValue(el, val) {
    if (!el || val === null || val === undefined) return;
    const rawEl = el.wrappedJSObject || el;
    const rawWin = window.wrappedJSObject || window;
    const proto = rawWin.HTMLInputElement && rawWin.HTMLInputElement.prototype;
    const desc = proto ? Object.getOwnPropertyDescriptor(proto, "value") : null;
    const tracker = rawEl._valueTracker;
    if (tracker && typeof tracker.setValue === "function") {
      tracker.setValue("");
    }
    if (desc && desc.set) {
      desc.set.call(rawEl, val);
    } else {
      el.value = val;
    }
    el.dispatchEvent(new Event("input", { bubbles: true }));
    el.dispatchEvent(new Event("change", { bubbles: true }));
  }

  function isVisibleInput(el) {
    if (!el || el.disabled || el.readOnly) return false;
    const st = window.getComputedStyle(el);
    return st && st.display !== "none" && st.visibility !== "hidden";
  }

  function fillCredentialsInDom(cmd) {
    if (cmd.expectedOrigin && window.location.origin !== cmd.expectedOrigin) return;
    window.__orbitAutofillSuppressUntil = Date.now() + 900;
    const active =
      document.activeElement && document.activeElement.tagName === "INPUT"
        ? document.activeElement
        : window.__orbitLastFocusedInput;
    const passInputs = Array.from(document.querySelectorAll('input[type="password"]')).filter(isVisibleInput);
    const scope = active && active.form ? active.form : passInputs[0] && passInputs[0].form ? passInputs[0].form : document;
    const passTarget =
      active && active.type === "password" && isVisibleInput(active)
        ? active
        : passInputs.find((p) => scope.contains(p)) || passInputs[0];

    let userCandidates = Array.from(
      scope.querySelectorAll('input[type="email"],input[type="text"],input[type="tel"],input:not([type])')
    ).filter((el) => {
      if (!isVisibleInput(el)) return false;
      const ac = (el.getAttribute("autocomplete") || "").toLowerCase();
      const nm = (el.name || el.id || el.placeholder || el.getAttribute("aria-label") || "").toLowerCase();
      const im = (el.getAttribute("inputmode") || "").toLowerCase();
      if (/search|query|captcha|otp|totp|cvv/.test(nm) || el.type === "search") return false;
      return (
        el.type === "email" ||
        im === "email" ||
        ac === "username" ||
        ac === "email" ||
        /user|email|mail|login|signin|account|handle|identifier|phone|mobile|id/.test(nm)
      );
    });
    if (userCandidates.length === 0 && passTarget) {
      userCandidates = Array.from(scope.querySelectorAll('input[type="text"],input:not([type])')).filter((el) => {
        if (!isVisibleInput(el)) return false;
        const nm = (el.name || el.id || el.placeholder || el.getAttribute("aria-label") || "").toLowerCase();
        return !/search|query|captcha|otp|totp|cvv|code/.test(nm);
      });
    }
    const userTarget =
      active && active.tagName === "INPUT" && active.type !== "password" && isVisibleInput(active)
        ? active
        : userCandidates[0];

    if (userTarget && cmd.username) {
      setNativeInputValue(userTarget, cmd.username);
      if (cmd.allowPendingStorage) {
        try {
          sessionStorage.setItem(storageKeyForOrigin(), cmd.username);
        } catch (_e) {}
      }
    }
    if (passTarget && cmd.password) {
      setNativeInputValue(passTarget, cmd.password);
    }
  }

  function fillGeneratedPasswordInDom(cmd) {
    if (cmd.expectedOrigin && window.location.origin !== cmd.expectedOrigin) return;
    window.__orbitAutofillSuppressUntil = Date.now() + 900;
    const active =
      document.activeElement && document.activeElement.tagName === "INPUT"
        ? document.activeElement
        : window.__orbitLastFocusedInput;
    const scope = active && active.form ? active.form : document;
    const passInputs = Array.from(scope.querySelectorAll('input[type="password"]')).filter(
      (el) => !el.disabled && !el.readOnly
    );
    if (passInputs.length > 0) {
      passInputs.forEach((p) => {
        const ac = (p.getAttribute("autocomplete") || "").toLowerCase();
        if (ac !== "current-password" || passInputs.length === 1) {
          setNativeInputValue(p, cmd.password);
        }
      });
    } else if (active && active.tagName === "INPUT") {
      setNativeInputValue(active, cmd.password);
    }
  }

  // ---- Media & Favicon Inspection ----
  function inspectMediaAndFavicons() {
    try {
      const ct = (document.contentType || "").toLowerCase();
      const imgs = document.images;
      const bodyChildren = document.body ? document.body.children : [];
      const isDirect =
        ct.indexOf("image/") === 0 ||
        (imgs && imgs.length === 1 && bodyChildren.length === 1 && bodyChildren[0].tagName === "IMG");
      if (isDirect && imgs && imgs.length > 0) {
        const img = imgs[0];
        const srcUrl = img.currentSrc || img.src || location.href || "";
        let sizeBytes = 0;
        try {
          if (window.performance && performance.getEntriesByName) {
            let entries = performance.getEntriesByName(srcUrl);
            if ((!entries || entries.length === 0) && location.href && location.href !== srcUrl) {
              entries = performance.getEntriesByName(location.href);
            }
            if (entries && entries.length > 0) {
              const last = entries[entries.length - 1];
              sizeBytes = last.encodedBodySize || last.transferSize || last.decodedBodySize || 0;
            }
          }
        } catch (_ignored) {}
        lastReportedDirectImage = true;
        postToNative({
          type: "direct_image",
          pageUrl: location.href,
          isImage: true,
          width: img.naturalWidth || 0,
          height: img.naturalHeight || 0,
          mimeType: ct || "image/*",
          src: srcUrl,
          sizeBytes: sizeBytes
        });
      } else if (lastReportedDirectImage) {
        lastReportedDirectImage = false;
        postToNative({
          type: "direct_image",
          pageUrl: location.href,
          isImage: false
        });
      }
    } catch (_e) {}

    try {
      const out = [];
      const pushUnique = (u) => {
        if (u && typeof u === "string" && out.indexOf(u) === -1) out.push(u);
      };
      const selectors = [
        'link[rel="apple-touch-icon"]',
        'link[rel="apple-touch-icon-precomposed"]',
        'link[rel~="icon"]',
        'link[rel="shortcut icon"]',
        'link[rel="fluid-icon"]',
        'meta[name="msapplication-TileImage"]'
      ];
      const items = [];
      selectors.forEach((sel, idx) => {
        const nodes = document.querySelectorAll(sel);
        for (let i = 0; i < nodes.length; i++) {
          const el = nodes[i];
          const u = el.href || el.content || el.getAttribute("href") || el.getAttribute("content") || "";
          if (!u) continue;
          const szAttr = (el.getAttribute("sizes") || "").toLowerCase();
          let w = 0;
          if (szAttr === "any") w = 256;
          else {
            const m = szAttr.match(/(\d+)/);
            if (m) w = parseInt(m[1], 10) || 0;
          }
          const isSvg = u.toLowerCase().indexOf(".svg") !== -1 || (el.type || "").toLowerCase().indexOf("svg") !== -1;
          items.push({ u: u, score: 100 - idx * 10 + Math.min(w, 256) / 8 - (isSvg ? 40 : 0) });
        }
      });
      items.sort((a, b) => b.score - a.score);
      items.forEach((it) => pushUnique(it.u));
      if (out.length > 0) {
        postToNative({
          type: "favicons",
          pageUrl: location.href,
          urls: out.slice(0, 8)
        });
      }
    } catch (_e) {}
  }

  // ---- Site Data Inspection & Selective Clear ----
  function readStorageBucket(store) {
    const items = [];
    let totalBytes = 0;
    try {
      if (!store) return { count: 0, totalBytes: 0, items: [] };
      const len = store.length || 0;
      for (let i = 0; i < len; i++) {
        const k = store.key(i);
        if (k === null || k === undefined) continue;
        const v = store.getItem(k) || "";
        const bytes = (k.length + v.length) * 2;
        totalBytes += bytes;
        if (items.length < 100) {
          items.push({
            k: String(k),
            v: v.length > 140 ? v.slice(0, 140) + "…" : String(v),
            b: bytes
          });
        }
      }
      return { count: len, totalBytes: totalBytes, items: items };
    } catch (_e) {
      return { count: 0, totalBytes: 0, items: [] };
    }
  }

  async function inspectSiteDataForNative(requestId) {
    const local = readStorageBucket(window.localStorage);
    const session = readStorageBucket(window.sessionStorage);
    let idbs = [];
    try {
      if (window.indexedDB && typeof window.indexedDB.databases === "function") {
        const list = await window.indexedDB.databases();
        idbs = (list || []).map((d) => ({
          name: String(d.name || "unnamed"),
          version: Number(d.version || 0)
        }));
      }
    } catch (_e) {}
    let cachesList = [];
    try {
      if (window.caches && typeof window.caches.keys === "function") {
        const names = await window.caches.keys();
        for (let i = 0; i < names.length; i++) {
          let cnt = 0;
          try {
            const c = await window.caches.open(names[i]);
            const keys = await c.keys();
            cnt = keys.length;
          } catch (_e2) {}
          cachesList.push({ name: String(names[i]), count: cnt });
        }
      }
    } catch (_e) {}
    let swList = [];
    try {
      if (navigator.serviceWorker && typeof navigator.serviceWorker.getRegistrations === "function") {
        const regs = await navigator.serviceWorker.getRegistrations();
        swList = (regs || []).map((r) => ({
          scope: String(r.scope || ""),
          scriptUrl: String(
            (r.active && r.active.scriptURL) ||
              (r.waiting && r.waiting.scriptURL) ||
              (r.installing && r.installing.scriptURL) ||
              ""
          )
        }));
      }
    } catch (_e) {}
    let cookies = [];
    try {
      const rawCookie = document.cookie || "";
      if (rawCookie) {
        const parts = rawCookie.split(";");
        for (let i = 0; i < parts.length && cookies.length < 100; i++) {
          const item = parts[i].trim();
          const eqIdx = item.indexOf("=");
          if (eqIdx > 0) {
            const name = item.slice(0, eqIdx).trim();
            const val = item.slice(eqIdx + 1).trim();
            if (name) {
              cookies.push({
                name: name,
                valuePreview: val.length > 64 ? val.slice(0, 64) + "…" : val,
                domain: window.location ? window.location.hostname : "",
                path: "/",
                secure: !!(window.location && window.location.protocol === "https:")
              });
            }
          }
        }
      }
    } catch (_e) {}
    let estUsage = 0;
    let estQuota = 0;
    try {
      if (navigator.storage && typeof navigator.storage.estimate === "function") {
        const est = await navigator.storage.estimate();
        estUsage = Number(est.usage || 0);
        estQuota = Number(est.quota || 0);
      }
    } catch (_e) {}
    postToNative({
      type: "site_data_result",
      requestId: requestId,
      payload: JSON.stringify({
        ok: true,
        local: local,
        session: session,
        indexedDb: idbs,
        caches: cachesList,
        serviceWorkers: swList,
        cookies: cookies,
        estUsage: estUsage,
        estQuota: estQuota
      })
    });
  }

  function expireCookieEverywhere(name) {
    if (!name) return;
    const host = window.location ? window.location.hostname : "";
    const parts = host ? host.split(".") : [];
    const base = name + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/";
    document.cookie = base;
    if (host) {
      document.cookie = base + "; Domain=" + host;
      if (parts.length >= 2) {
        document.cookie = base + "; Domain=." + parts.slice(-2).join(".");
      }
    }
  }

  async function clearSiteDataForNative(cmd) {
    const requestId = cmd.requestId;
    const category = cmd.category;
    const keyOrName = cmd.keyOrName || null;
    try {
      if (category === "COOKIES") {
        if (keyOrName !== null) {
          expireCookieEverywhere(keyOrName);
        } else {
          const rawCookie = document.cookie || "";
          rawCookie.split(";").forEach((pair) => {
            const name = pair.split("=")[0].trim();
            expireCookieEverywhere(name);
          });
        }
      } else if (category === "LOCAL_STORAGE" && window.localStorage) {
        if (keyOrName !== null) window.localStorage.removeItem(keyOrName);
        else window.localStorage.clear();
      } else if (category === "SESSION_STORAGE" && window.sessionStorage) {
        if (keyOrName !== null) window.sessionStorage.removeItem(keyOrName);
        else window.sessionStorage.clear();
      } else if (category === "INDEXED_DB" && window.indexedDB) {
        let names = [];
        if (keyOrName !== null) names = [keyOrName];
        else if (typeof window.indexedDB.databases === "function") {
          const dbs = await window.indexedDB.databases();
          names = (dbs || []).map((d) => d.name).filter(Boolean);
        }
        for (let i = 0; i < names.length; i++) {
          await new Promise((resolve) => {
            try {
              const req = window.indexedDB.deleteDatabase(names[i]);
              req.onsuccess = () => resolve();
              req.onerror = () => resolve();
              req.onblocked = () => resolve();
              setTimeout(resolve, 1200);
            } catch (_e) {
              resolve();
            }
          });
        }
      } else if (category === "CACHE") {
        if (window.caches) {
          if (keyOrName !== null) {
            await window.caches.delete(keyOrName);
          } else if (typeof window.caches.keys === "function") {
            const names = await window.caches.keys();
            for (let i = 0; i < names.length; i++) {
              await window.caches.delete(names[i]);
            }
          }
        }
        if (cmd.unregisterSw && navigator.serviceWorker && typeof navigator.serviceWorker.getRegistrations === "function") {
          const regs = await navigator.serviceWorker.getRegistrations();
          for (let i = 0; i < regs.length; i++) {
            await regs[i].unregister();
          }
        }
      }
    } catch (_e) {}
    postToNative({
      type: "site_data_result",
      requestId: requestId,
      payload: JSON.stringify({ ok: true })
    });
  }

  // ---- Download & Blob Support ----
  function streamBlobToNative(blobUrl, fileName, mimeHint) {
    const tid = "b_" + Date.now() + "_" + Math.floor(Math.random() * 100000);
    fetch(blobUrl)
      .then((r) => r.blob())
      .then((blob) => {
        if (!blob) {
          postToNative({ type: "blob_failed", transferId: tid, reason: "Empty blob response" });
          return;
        }
        const mime = blob.type || mimeHint || "application/octet-stream";
        const chunkSize = 196608;
        let offset = 0;
        let chunkIndex = 0;
        function sendNext() {
          if (offset >= blob.size) {
            if (chunkIndex === 0) {
              postToNative({
                type: "blob_chunk",
                transferId: tid,
                fileName: fileName || "",
                mimeType: mime,
                chunkIndex: 0,
                base64Chunk: "",
                isLastChunk: true
              });
            }
            return;
          }
          const end = Math.min(offset + chunkSize, blob.size);
          const slice = blob.slice(offset, end);
          const reader = new FileReader();
          reader.onloadend = () => {
            const res = reader.result || "";
            const comma = res.indexOf(",");
            const b64 = comma >= 0 ? res.slice(comma + 1) : res;
            const isLast = end >= blob.size;
            postToNative({
              type: "blob_chunk",
              transferId: tid,
              fileName: fileName || "",
              mimeType: mime,
              chunkIndex: chunkIndex,
              base64Chunk: b64,
              isLastChunk: isLast
            });
            offset = end;
            chunkIndex++;
            if (!isLast) sendNext();
          };
          reader.onerror = () => {
            postToNative({ type: "blob_failed", transferId: tid, reason: "Failed reading blob chunk" });
          };
          reader.readAsDataURL(slice);
        }
        sendNext();
      })
      .catch((err) => {
        postToNative({
          type: "blob_failed",
          transferId: tid,
          reason: err && err.message ? err.message : "Blob expired"
        });
      });
  }

  document.addEventListener(
    "click",
    (e) => {
      try {
        if (e.defaultPrevented) return;
        const a = e.target && e.target.closest ? e.target.closest("a[href]") : null;
        if (!a) return;
        const rawHref = (a.getAttribute("href") || "").trim();
        const resolvedHref = (a.href || rawHref).trim();
        if (!resolvedHref) return;
        const hasDownload = a.hasAttribute("download");
        const isBlob = /^blob:/i.test(resolvedHref);
        const isData = /^data:/i.test(resolvedHref);
        if (!hasDownload && !isBlob) return;
        const nameAttr = (a.getAttribute("download") || a.download || "").trim();
        const typeAttr = (a.getAttribute("type") || a.type || "").trim();
        if (isBlob) {
          e.preventDefault();
          streamBlobToNative(resolvedHref, nameAttr, typeAttr);
        } else if (isData) {
          e.preventDefault();
          postToNative({
            type: "anchor_download",
            url: resolvedHref,
            suggestedName: nameAttr,
            mimeType: typeAttr,
            refererUrl: window.location ? window.location.href : "",
            userAgent: navigator.userAgent || ""
          });
        }
      } catch (_e) {}
    },
    false
  );

  // ---- Native Command Dispatcher ----
  function handleNativeCommand(msg) {
    if (!msg || typeof msg !== "object") return;
    switch (msg.type) {
      case "session_config":
        sessionConfig = {
          isIncognito: !!msg.isIncognito,
          javaScriptEnabled: msg.javaScriptEnabled !== false,
          keepMobileSitesInBrowser: msg.keepMobileSitesInBrowser !== false,
          cosmeticCss: msg.cosmeticCss || "",
          mobileCompatCss: msg.mobileCompatCss || ""
        };
        applyStyleTag("__orbit_cosmetic", sessionConfig.cosmeticCss);
        applyMobileCompatGuards();
        break;
      case "apply_cosmetic_css":
        sessionConfig.cosmeticCss = msg.css || "";
        applyStyleTag("__orbit_cosmetic", sessionConfig.cosmeticCss);
        break;
      case "fill_credentials":
        fillCredentialsInDom(msg);
        break;
      case "fill_generated_password":
        fillGeneratedPasswordInDom(msg);
        break;
      case "fetch_blob":
        streamBlobToNative(msg.blobUrl || "", msg.fileName || "", msg.mimeType || "");
        break;
      case "site_data_inspect":
        inspectSiteDataForNative(msg.requestId);
        break;
      case "site_data_clear":
        clearSiteDataForNative(msg);
        break;
      case "inspect_media":
        inspectMediaAndFavicons();
        break;
      case "capture_html":
        try {
          postToNative({
            type: "html_snapshot",
            requestId: msg.requestId,
            html: document.documentElement ? document.documentElement.outerHTML : ""
          });
        } catch (_e) {}
        break;
    }
  }

  function scheduleMediaInspection() {
    if (mediaInspectScheduled) return;
    mediaInspectScheduled = true;
    const run = () => {
      mediaInspectScheduled = false;
      inspectMediaAndFavicons();
    };
    if (typeof window.requestIdleCallback === "function") {
      window.requestIdleCallback(run, { timeout: 600 });
    } else {
      setTimeout(run, 180);
    }
  }

  connectPort();
  attachPasswordListeners();
  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", () => {
      applyStyleTag("__orbit_cosmetic", sessionConfig.cosmeticCss);
      applyMobileCompatGuards();
      scheduleMediaInspection();
    });
  } else {
    applyStyleTag("__orbit_cosmetic", sessionConfig.cosmeticCss);
    applyMobileCompatGuards();
    scheduleMediaInspection();
  }
})();
