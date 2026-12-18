(function () {
    if (window.__antiDocStartV1110) return;
    window.__antiDocStartV1110 = true;

    var config = {
        isWebDark: null,
        isDesktopMode: false,
        autoConnect: false
    };
    var autoConnected = false;

    function applyTheme(dark) {
        if (typeof dark !== 'boolean') return;
        var scheme = dark ? 'dark' : 'light';
        try {
            localStorage.setItem('bcsp', scheme);
            localStorage.setItem('theme', scheme);
            localStorage.setItem('themeMode', scheme);
        } catch (e) {}

        document.documentElement.style.colorScheme = scheme;
        document.documentElement.setAttribute('data-theme', scheme);
        if (document.body) {
            document.body.classList.toggle('dark-theme', dark);
            if (document.body.classList.contains('theme-standalone') ||
                document.querySelector('.theme-standalone')) {
                document.body.classList.toggle('dark', dark);
                document.body.classList.toggle('theme-dark', dark);
                document.body.classList.toggle('theme-light', !dark);
            }
        }
    }

    var MOBILE_VIEWPORT = 'width=device-width, initial-scale=1.0, viewport-fit=cover, interactive-widget=resizes-content';
    function applyViewport() {
        var meta = document.querySelector('meta[name="viewport"]');
        if (!meta) return false;
        var target = config.isDesktopMode ? 'width=1100' : MOBILE_VIEWPORT;
        if (config.isDesktopMode && meta.getAttribute('content') !== 'width=1100') {
            meta.setAttribute('content', 'width=1100');
        } else if (!config.isDesktopMode && meta.getAttribute('content') === 'width=1100') {
            meta.setAttribute('content', target);
        }
        return true;
    }

    function runAutoConnect() {
        if (!config.autoConnect || autoConnected || window !== window.top) return;
        function tryConnect() {
            if (!config.autoConnect || autoConnected) return false;
            var els = document.querySelectorAll('button, a, [role="button"]');
            for (var i = 0; i < els.length; i++) {
                var el = els[i];
                var t = (el.textContent || '').trim().toLowerCase();
                var a = (el.getAttribute('aria-label') || '').toLowerCase();
                var textIsConnect = /(^|\s)connect(\s|$)/.test(t);
                var ariaIsConnect = /(^|\s)connect(\s|$)/.test(a);
                if ((textIsConnect || ariaIsConnect) &&
                    el.offsetParent !== null && !el.disabled &&
                    el.getAttribute('aria-disabled') !== 'true') {
                    autoConnected = true;
                    el.click();
                    return true;
                }
            }
            return false;
        }
        if (tryConnect()) return;
        var pendingTimer = null;
        var obs = new MutationObserver(function () {
            if (!config.autoConnect || autoConnected) {
                obs.disconnect();
                return;
            }
            if (pendingTimer) return;
            pendingTimer = setTimeout(function () {
                pendingTimer = null;
                if (tryConnect()) obs.disconnect();
            }, 250);
        });
        if (document.body) {
            obs.observe(document.body, { childList: true, subtree: true });
        }
        setTimeout(function () {
            obs.disconnect();
            if (pendingTimer) clearTimeout(pendingTimer);
        }, 10000);
    }

    function installPagePasteBridge() {
        try {
            var parent = document.head || document.documentElement;
            if (!parent || document.getElementById('__anti_page_paste_script')) return;
            if (typeof browser !== 'undefined' && browser.runtime && browser.runtime.getURL) {
                var s = document.createElement('script');
                s.id = '__anti_page_paste_script';
                s.src = browser.runtime.getURL('page_paste.js');
                s.onload = function () { s.remove(); };
                s.onerror = function () { s.remove(); };
                parent.appendChild(s);
            }
        } catch (e) {}
    }

    function base64ToBytes(b64) {
        var bin = atob(b64);
        var len = bin.length;
        var out = new Uint8Array(len);
        for (var i = 0; i < len; i++) {
            out[i] = bin.charCodeAt(i);
        }
        return out;
    }

    function findEditableTargetInDoc(doc) {
        var ae = doc.activeElement;
        if (ae && ae.tagName === 'IFRAME') return null;
        if (ae && ae !== doc.body && ae !== doc.documentElement) {
            if (
                ae.tagName === 'TEXTAREA' ||
                (ae.tagName === 'INPUT' && ae.type !== 'hidden' && ae.type !== 'checkbox' && ae.type !== 'radio') ||
                ae.isContentEditable
            ) {
                return ae;
            }
        }
        var selectors = [
            'textarea[data-testid*="prompt"]',
            'textarea[placeholder*="Ask"]',
            'textarea',
            '[contenteditable="true"][role="textbox"]',
            '[contenteditable="true"]'
        ];
        for (var i = 0; i < selectors.length; i++) {
            var nodes = doc.querySelectorAll(selectors[i]);
            for (var j = 0; j < nodes.length; j++) {
                var el = nodes[j];
                if (el.offsetParent !== null && !el.disabled && el.getAttribute('aria-disabled') !== 'true') {
                    return el;
                }
            }
        }
        return null;
    }

    function dispatchPasteInPageRealm(payload) {
        if (!payload || !payload.base64) return false;
        var pageWin = window.wrappedJSObject;
        if (pageWin && pageWin.__antiPagePasteV1140) {
            window.dispatchEvent(new CustomEvent('__antigravity_paste_image', {
                detail: JSON.stringify(payload)
            }));
            return true;
        }
        if (pageWin && pageWin.DataTransfer && pageWin.File && pageWin.ClipboardEvent && typeof cloneInto === 'function') {
            try {
                var target = findEditableTargetInDoc(document);
                if (!target) return false;
                var rawTarget = target.wrappedJSObject || target;
                var mimeType = payload.mimeType || 'image/png';
                var fileName = payload.fileName || ('pasted_' + Date.now() + '.png');
                var rawBytes = base64ToBytes(payload.base64);
                var pageBytes = new pageWin.Uint8Array(rawBytes.length);
                for (var i = 0; i < rawBytes.length; i++) {
                    pageBytes[i] = rawBytes[i];
                }
                var fileParts = cloneInto([pageBytes], pageWin, { wrapReflectors: true });
                var fileOpts = cloneInto({ type: mimeType, lastModified: Date.now() }, pageWin);
                var file = new pageWin.File(fileParts, fileName, fileOpts);
                var dt = new pageWin.DataTransfer();
                dt.items.add(file);

                if (document.activeElement !== target && typeof rawTarget.focus === 'function') {
                    rawTarget.focus(cloneInto({ preventScroll: true }, pageWin));
                }

                var evtInit = cloneInto({
                    bubbles: true,
                    cancelable: true,
                    clipboardData: dt
                }, pageWin, { wrapReflectors: true });
                var pasteEvt = new pageWin.ClipboardEvent('paste', evtInit);
                if (!pasteEvt.clipboardData || !pasteEvt.clipboardData.files || !pasteEvt.clipboardData.files.length) {
                    try {
                        pageWin.Object.defineProperty(pasteEvt, 'clipboardData', cloneInto({
                            configurable: true,
                            value: dt
                        }, pageWin, { wrapReflectors: true }));
                    } catch (ignored) {}
                }
                rawTarget.dispatchEvent(pasteEvt);
                return true;
            } catch (e) {}
        }
        installPagePasteBridge();
        window.dispatchEvent(new CustomEvent('__antigravity_paste_image', {
            detail: JSON.stringify(payload)
        }));
        return true;
    }

    function applyConfig(next) {
        if (!next || typeof next !== 'object') return;
        if (next.type === 'pasteImage') {
            dispatchPasteInPageRealm(next);
            return;
        }
        if (typeof next.isWebDark === 'boolean') {
            config.isWebDark = next.isWebDark;
            applyTheme(next.isWebDark);
        }
        if (typeof next.isDesktopMode === 'boolean') {
            config.isDesktopMode = next.isDesktopMode;
            applyViewport();
        }
        if (typeof next.autoConnect === 'boolean') {
            config.autoConnect = next.autoConnect;
            if (next.autoConnect && document.readyState !== 'loading') {
                runAutoConnect();
            }
        }
    }

    // Watch <head> for viewport meta when desktop mode is toggled early.
    var headObs = new MutationObserver(function () {
        if (config.isDesktopMode && applyViewport()) {
            headObs.disconnect();
        }
    });
    headObs.observe(document.documentElement, { childList: true, subtree: true });
    setTimeout(function () { headObs.disconnect(); }, 5000);

    // Allow tapping outside the slide-over sidebar drawer on narrow viewports to dismiss it.
    if (window === window.top) {
        document.addEventListener('click', function (event) {
            if (window.innerWidth >= 768) return;
            var split = document.querySelector('[data-testid="sidebar-split"]');
            if (!split) return;
            var drawer = split.firstElementChild;
            if (!drawer) return;
            var cs = getComputedStyle(drawer);
            if (cs.position !== 'fixed' || cs.visibility === 'hidden' || cs.pointerEvents === 'none') return;
            var rect = drawer.getBoundingClientRect();
            if (rect.width < 120 || event.clientX <= rect.right) return;
            var target = event.target instanceof Element ? event.target : null;
            if (target && target.closest('[role="menu"], [role="dialog"], [data-radix-menu-content]')) return;
            var toggleBtn = document.querySelector('button[data-testid="sidebar-toggle"][aria-expanded="true"], button[aria-label="Toggle Sidebar"][aria-expanded="true"]');
            if (toggleBtn && (!target || !toggleBtn.contains(target))) {
                toggleBtn.click();
            }
        }, true);
    }

    function onDomReady() {
        installPagePasteBridge();
        applyTheme(config.isWebDark);
        applyViewport();
        runAutoConnect();
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', onDomReady, { once: true });
    } else {
        onDomReady();
    }

    try {
        var port = browser.runtime.connectNative('antigravity');
        port.onMessage.addListener(function (msg) {
            applyConfig(msg);
        });
        port.postMessage({ type: 'getConfig' });
    } catch (e) {
        try {
            browser.runtime.sendNativeMessage('antigravity', { type: 'getConfig' })
                .then(applyConfig)
                .catch(function () {});
        } catch (ignored) {}
    }
})();
