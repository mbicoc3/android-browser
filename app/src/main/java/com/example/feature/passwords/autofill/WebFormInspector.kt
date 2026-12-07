package com.example.feature.passwords.autofill

import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.example.core.common.UrlUtils
import com.example.feature.passwords.domain.DomainMatcher
import com.example.feature.passwords.model.WebFormType
import org.json.JSONObject

/**
 * Constrained WebView form inspector and user-triggered autofill injector.
 *  - Supports classic <form>, React/Vue/SPA <div>-based logins, and 2-step email -> password flows.
 *  - On field focus/tap: reports only form metadata (never input values).
 *  - On submit / Enter / button click / SPA navigation: reports candidate credential for recognized password forms.
 *  - On explicit user pick: fills username/password via native value setter + React _valueTracker reset + input/change events,
 *    never auto-submitting the form.
 */
object WebFormInspector {

    const val BRIDGE_NAME = "OrbitPasswordBridge"

    class JsBridge(
        private val tabId: String,
        private val onFieldFocused: (tabId: String, pageUrl: String, formType: WebFormType, hasUser: Boolean, hasPass: Boolean) -> Unit,
        private val onUsernameEntered: (tabId: String, pageUrl: String, username: String) -> Unit = { _, _, _ -> },
        private val onFormSubmitted: (tabId: String, pageUrl: String, formType: WebFormType, username: String, password: String) -> Unit
    ) {
        @JavascriptInterface
        fun notifyFocus(pageUrl: String?, formTypeRaw: String?, hasUser: Boolean, hasPass: Boolean) {
            val url = pageUrl?.trim().orEmpty()
            if (DomainMatcher.parseOrigin(url) == null) return
            onFieldFocused(tabId, url, parseFormType(formTypeRaw), hasUser, hasPass)
        }

        @JavascriptInterface
        fun notifyUsernameEntered(pageUrl: String?, username: String?) {
            val url = pageUrl?.trim().orEmpty()
            val cleanUser = username?.trim().orEmpty()
            if (cleanUser.isEmpty() || DomainMatcher.parseOrigin(url) == null) return
            onUsernameEntered(tabId, url, cleanUser)
        }

        @JavascriptInterface
        fun notifySubmit(pageUrl: String?, formTypeRaw: String?, username: String?, password: String?) {
            val url = pageUrl?.trim().orEmpty()
            if (DomainMatcher.parseOrigin(url) == null) return
            val pass = password.orEmpty()
            if (pass.isEmpty()) return
            onFormSubmitted(tabId, url, parseFormType(formTypeRaw), username?.trim().orEmpty(), pass)
        }

        private fun parseFormType(raw: String?): WebFormType = when (raw?.lowercase()) {
            "registration" -> WebFormType.REGISTRATION
            "password_change" -> WebFormType.PASSWORD_CHANGE
            else -> WebFormType.LOGIN
        }
    }

    fun attachFormDetector(webView: WebView, pageUrl: String, isIncognito: Boolean = false) {
        if (UrlUtils.isStartPage(pageUrl)) return
        if (DomainMatcher.parseOrigin(pageUrl) == null) return
        val incognitoFlagScript = "window.__orbitIsIncognito=${if (isIncognito) "true" else "false"};"
        webView.evaluateJavascript(incognitoFlagScript + ATTACH_SCRIPT, null)
    }

    fun fillCredentials(
        webView: WebView,
        expectedPageUrl: String,
        username: String,
        password: String,
        isIncognito: Boolean = false
    ) {
        val currentOrigin = DomainMatcher.parseOrigin(webView.url)?.originKey
        val targetOrigin = DomainMatcher.parseOrigin(expectedPageUrl)?.originKey
        if (currentOrigin == null || currentOrigin != targetOrigin) return

        val quotedUser = JSONObject.quote(username)
        val quotedPass = JSONObject.quote(password)
        val allowPendingStorage = !isIncognito
        val script = """
            (function(uVal, pVal, allowPendingStorage) {
              try {
                window.__orbitAutofillSuppressUntil = Date.now() + 900;
                function setNativeValue(el, val) {
                  if (!el || val === null || val === undefined) return;
                  var proto = window.HTMLInputElement && window.HTMLInputElement.prototype;
                  var desc = proto ? Object.getOwnPropertyDescriptor(proto, 'value') : null;
                  var tracker = el._valueTracker;
                  if (tracker && typeof tracker.setValue === 'function') {
                    tracker.setValue('');
                  }
                  if (desc && desc.set) {
                    desc.set.call(el, val);
                  } else {
                    el.value = val;
                  }
                  el.dispatchEvent(new Event('input', { bubbles: true }));
                  el.dispatchEvent(new Event('change', { bubbles: true }));
                }
                function isVisible(el) {
                  if (!el || el.disabled || el.readOnly) return false;
                  var st = window.getComputedStyle(el);
                  return st && st.display !== 'none' && st.visibility !== 'hidden';
                }
                var active = (document.activeElement && document.activeElement.tagName === 'INPUT')
                  ? document.activeElement
                  : window.__orbitLastFocusedInput;
                var passInputs = Array.from(document.querySelectorAll('input[type="password"]')).filter(isVisible);
                var scope = (active && active.form) ? active.form : (passInputs[0] && passInputs[0].form ? passInputs[0].form : document);
                var passTarget = (active && active.type === 'password' && isVisible(active))
                  ? active
                  : passInputs.find(function(p){ return scope.contains(p); }) || passInputs[0];
                var userCandidates = Array.from(scope.querySelectorAll('input[type="email"],input[type="text"],input[type="tel"],input:not([type])')).filter(function(el) {
                  if (!isVisible(el)) return false;
                  var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
                  var nm = (el.name || el.id || el.placeholder || el.getAttribute('aria-label') || '').toLowerCase();
                  var im = (el.getAttribute('inputmode') || '').toLowerCase();
                  if (/search|query|captcha|otp|totp|cvv/.test(nm) || el.type === 'search') return false;
                  return el.type === 'email' || im === 'email' || ac === 'username' || ac === 'email' || /user|email|mail|login|signin|account|handle|identifier|phone|mobile|id/.test(nm);
                });
                if (userCandidates.length === 0 && passTarget) {
                  userCandidates = Array.from(scope.querySelectorAll('input[type="text"],input:not([type])')).filter(function(el) {
                    if (!isVisible(el)) return false;
                    var nm = (el.name || el.id || el.placeholder || el.getAttribute('aria-label') || '').toLowerCase();
                    return !/search|query|captcha|otp|totp|cvv|code/.test(nm);
                  });
                }
                var userTarget = (active && active.tagName === 'INPUT' && active.type !== 'password' && isVisible(active))
                  ? active
                  : userCandidates[0];
                if (userTarget && uVal) {
                  setNativeValue(userTarget, uVal);
                  if (allowPendingStorage) {
                    try { sessionStorage.setItem('__orbit_pending_user_' + window.location.origin, uVal); } catch (_) {}
                  }
                }
                if (passTarget && pVal) {
                  setNativeValue(passTarget, pVal);
                }
              } catch (e) {}
            })($quotedUser, $quotedPass, $allowPendingStorage);
        """.trimIndent()
        webView.evaluateJavascript(script, null)
    }

    fun fillGeneratedPassword(
        webView: WebView,
        expectedPageUrl: String,
        generatedPassword: String
    ) {
        val currentOrigin = DomainMatcher.parseOrigin(webView.url)?.originKey
        val targetOrigin = DomainMatcher.parseOrigin(expectedPageUrl)?.originKey
        if (currentOrigin == null || currentOrigin != targetOrigin) return

        val quotedPass = JSONObject.quote(generatedPassword)
        val script = """
            (function(pVal) {
              try {
                window.__orbitAutofillSuppressUntil = Date.now() + 900;
                function setNativeValue(el, val) {
                  if (!el) return;
                  var proto = window.HTMLInputElement && window.HTMLInputElement.prototype;
                  var desc = proto ? Object.getOwnPropertyDescriptor(proto, 'value') : null;
                  var tracker = el._valueTracker;
                  if (tracker && typeof tracker.setValue === 'function') {
                    tracker.setValue('');
                  }
                  if (desc && desc.set) desc.set.call(el, val); else el.value = val;
                  el.dispatchEvent(new Event('input', { bubbles: true }));
                  el.dispatchEvent(new Event('change', { bubbles: true }));
                }
                var active = (document.activeElement && document.activeElement.tagName === 'INPUT')
                  ? document.activeElement
                  : window.__orbitLastFocusedInput;
                var scope = (active && active.form) ? active.form : document;
                var passInputs = Array.from(scope.querySelectorAll('input[type="password"]')).filter(function(el) {
                  return !el.disabled && !el.readOnly;
                });
                if (passInputs.length > 0) {
                  passInputs.forEach(function(p) {
                    var ac = (p.getAttribute('autocomplete') || '').toLowerCase();
                    if (ac !== 'current-password' || passInputs.length === 1) {
                      setNativeValue(p, pVal);
                    }
                  });
                } else if (active && active.tagName === 'INPUT') {
                  setNativeValue(active, pVal);
                }
              } catch (e) {}
            })($quotedPass);
        """.trimIndent()
        webView.evaluateJavascript(script, null)
    }

    private val ATTACH_SCRIPT = """
        (function() {
          try {
            if (window.__orbitPwdAttached) return;
            window.__orbitPwdAttached = true;
            var bridge = window.$BRIDGE_NAME;
            if (!bridge) return;
            var storageKey = '__orbit_pending_user_' + window.location.origin;
            var lastSubSig = '';
            var lastSubAt = 0;
            var lastTyped = null;

            function classifyForm(root) {
              if (!root) return 'login';
              var passes = root.querySelectorAll('input[type="password"]');
              if (passes.length >= 3) return 'password_change';
              var hasCurrent = false, hasNew = false;
              passes.forEach(function(p) {
                var ac = (p.getAttribute('autocomplete') || '').toLowerCase();
                var nm = (p.name || p.id || p.placeholder || '').toLowerCase();
                if (ac === 'current-password' || /old|current/.test(nm)) hasCurrent = true;
                if (ac === 'new-password' || /new|confirm|repeat/.test(nm)) hasNew = true;
              });
              if (hasCurrent && hasNew) return 'password_change';
              if (hasNew || passes.length >= 2) return 'registration';
              return 'login';
            }

            function isSearchLike(el) {
              if (!el) return false;
              var t = (el.type || '').toLowerCase();
              var role = (el.getAttribute('role') || '').toLowerCase();
              var nm = (el.name || el.id || el.placeholder || el.getAttribute('aria-label') || '').toLowerCase();
              return t === 'search' || role === 'searchbox' || /\b(search|query|filter|q)\b/.test(nm);
            }

            function isUsernameLikeInput(el) {
              if (!el || el.tagName !== 'INPUT' || el.disabled || el.readOnly) return false;
              if (isSearchLike(el)) return false;
              var t = (el.type || 'text').toLowerCase();
              if (t === 'email') return true;
              if (t === 'text' || t === 'tel') {
                var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
                var im = (el.getAttribute('inputmode') || '').toLowerCase();
                var nm = (el.name || el.id || el.placeholder || el.getAttribute('aria-label') || '').toLowerCase();
                if (/captcha|otp|totp|cvv/.test(nm)) return false;
                if (im === 'email' || ac === 'username' || ac === 'email' ||
                  /user|email|mail|login|signin|account|handle|identifier|member|phone|mobile/.test(nm)) {
                  return true;
                }
                var sc = resolveScope(el);
                if (sc && sc.querySelector('input[type="password"]') !== null && !/code|pin|search/.test(nm)) {
                  return true;
                }
              }
              return false;
            }

            function isLoginLikeInput(el) {
              if (!el || el.tagName !== 'INPUT' || el.disabled || el.readOnly) return false;
              var t = (el.type || 'text').toLowerCase();
              if (t === 'password') return true;
              return isUsernameLikeInput(el);
            }

            function resolveScope(el) {
              if (!el) return document;
              if (el.form) return el.form;
              if (el.closest) {
                var f = el.closest('form,[role="dialog"],main,section');
                if (f) return f;
              }
              return document;
            }

            function findUsernameValue(scope) {
              var roots = (scope && scope !== document) ? [scope, document] : [document];
              var fallbackVal = '';
              for (var r = 0; r < roots.length; r++) {
                var inputs = roots[r].querySelectorAll('input[type="email"],input[type="text"],input[type="tel"],input[type="hidden"],input:not([type])');
                for (var i = 0; i < inputs.length; i++) {
                  var el = inputs[i];
                  var v = (el.value || '').trim();
                  if (!v) continue;
                  var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
                  var im = (el.getAttribute('inputmode') || '').toLowerCase();
                  var nm = (el.name || el.id || el.placeholder || el.getAttribute('aria-label') || '').toLowerCase();
                  if (isSearchLike(el) || /captcha|otp|totp|cvv/.test(nm)) continue;
                  if (el.type === 'email' || im === 'email' || ac === 'username' || ac === 'email' ||
                      /user|email|mail|login|signin|account|handle|identifier/.test(nm)) {
                    return v;
                  }
                  if (!fallbackVal && el.type !== 'hidden' && !/code|pin/.test(nm)) {
                    fallbackVal = v;
                  }
                }
              }
              if (fallbackVal) return fallbackVal;
              try {
                return (sessionStorage.getItem(storageKey) || '').trim();
              } catch (_) {
                return '';
              }
            }

            function emitSubmit(url, formType, userVal, passVal) {
              if (!passVal || window.__orbitIsIncognito) return;
              var sig = url + '|' + formType + '|' + userVal + '|' + passVal;
              var now = Date.now();
              if (sig === lastSubSig && (now - lastSubAt) < 700) return;
              lastSubSig = sig;
              lastSubAt = now;
              lastTyped = null;
              bridge.notifySubmit(url, formType, userVal, passVal);
            }

            function captureScope(scope) {
              if (window.__orbitIsIncognito) return;
              if (!scope) scope = document;
              var passes = Array.from(scope.querySelectorAll('input[type="password"]')).filter(function(p) {
                return (p.value || '').length > 0;
              });
              if (passes.length === 0 && scope !== document) {
                passes = Array.from(document.querySelectorAll('input[type="password"]')).filter(function(p) {
                  return (p.value || '').length > 0;
                });
              }
              if (passes.length === 0) {
                var stepUser = findUsernameValue(scope);
                if (stepUser) {
                  try { sessionStorage.setItem(storageKey, stepUser); } catch (_) {}
                  bridge.notifyUsernameEntered(window.location.href, stepUser);
                }
                return;
              }
              var chosenPass = passes[passes.length - 1].value;
              var userVal = findUsernameValue(scope);
              emitSubmit(window.location.href, classifyForm(scope), userVal, chosenPass);
            }

            function reportFocus(target) {
              if (!isLoginLikeInput(target)) return;
              window.__orbitLastFocusedInput = target;
              if (Date.now() < (window.__orbitAutofillSuppressUntil || 0)) return;
              var scope = resolveScope(target);
              var hasPass = scope.querySelector('input[type="password"]') !== null ||
                document.querySelector('input[type="password"]') !== null;
              var hasUser = target.type !== 'password' ||
                scope.querySelector('input[type="email"],input[autocomplete="username"],input[type="text"]') !== null;
              bridge.notifyFocus(window.location.href, classifyForm(scope), hasUser, hasPass);
            }

            document.addEventListener('focusin', function(e) {
              reportFocus(e.target);
            }, true);

            document.addEventListener('click', function(e) {
              var target = e.target;
              if (isLoginLikeInput(target) && document.activeElement === target) {
                reportFocus(target);
              }
              var btn = target && target.closest
                ? target.closest('button,input[type="submit"],input[type="button"],[role="button"]')
                : null;
              if (!btn) return;
              var scope = btn.form || (btn.closest ? btn.closest('form') : null) || resolveScope(btn);
              captureScope(scope);
            }, true);

            document.addEventListener('input', function(e) {
              if (window.__orbitIsIncognito) return;
              var target = e.target;
              if (!target || target.tagName !== 'INPUT') return;
              if (isUsernameLikeInput(target)) {
                var u = (target.value || '').trim();
                if (u) {
                  try { sessionStorage.setItem(storageKey, u); } catch (_) {}
                  bridge.notifyUsernameEntered(window.location.href, u);
                }
              } else if ((target.type || '').toLowerCase() === 'password') {
                var scope = resolveScope(target);
                var p = target.value || '';
                if (p.length > 0) {
                  lastTyped = {
                    url: window.location.href,
                    formType: classifyForm(scope),
                    username: findUsernameValue(scope),
                    password: p,
                    at: Date.now()
                  };
                }
              }
            }, true);

            document.addEventListener('keydown', function(e) {
              if (e.key === 'Enter' || e.keyCode === 13) {
                var target = e.target;
                if (target && target.tagName === 'INPUT') {
                  captureScope(resolveScope(target));
                }
              }
            }, true);

            document.addEventListener('submit', function(e) {
              captureScope(e.target);
            }, true);

            window.addEventListener('pagehide', function() {
              if (lastTyped && (Date.now() - lastTyped.at) < 15000) {
                emitSubmit(lastTyped.url, lastTyped.formType, lastTyped.username, lastTyped.password);
              }
            });
          } catch (err) {}
        })();
    """.trimIndent()
}
