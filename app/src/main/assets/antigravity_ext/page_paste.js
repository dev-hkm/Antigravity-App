(function () {
    if (window.__antiPagePasteV1140) return;
    window.__antiPagePasteV1140 = true;

    function base64ToUint8Array(b64) {
        var bin = atob(b64);
        var len = bin.length;
        var bytes = new Uint8Array(len);
        for (var i = 0; i < len; i++) {
            bytes[i] = bin.charCodeAt(i);
        }
        return bytes;
    }

    function findPasteTarget() {
        var ae = document.activeElement;
        if (ae && ae.tagName === 'IFRAME') {
            return null;
        }
        if (ae && ae !== document.body && ae !== document.documentElement) {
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
            var candidates = document.querySelectorAll(selectors[i]);
            for (var j = 0; j < candidates.length; j++) {
                var el = candidates[j];
                if (el.offsetParent !== null && !el.disabled && el.getAttribute('aria-disabled') !== 'true') {
                    return el;
                }
            }
        }
        return null;
    }

    window.addEventListener('__antigravity_paste_image', function (evt) {
        try {
            var raw = evt && evt.detail;
            var payload = typeof raw === 'string' ? JSON.parse(raw) : raw;
            if (!payload || !payload.base64) return;

            var target = findPasteTarget();
            if (!target) return;

            var mimeType = payload.mimeType || 'image/png';
            var fileName = payload.fileName || ('pasted_' + Date.now() + '.png');
            var bytes = base64ToUint8Array(payload.base64);
            var file = new File([bytes], fileName, { type: mimeType, lastModified: Date.now() });

            var dt = new DataTransfer();
            dt.items.add(file);

            if (document.activeElement !== target && typeof target.focus === 'function') {
                target.focus({ preventScroll: true });
            }

            var pasteEvent;
            try {
                pasteEvent = new ClipboardEvent('paste', {
                    bubbles: true,
                    cancelable: true,
                    clipboardData: dt
                });
            } catch (e) {
                pasteEvent = new Event('paste', { bubbles: true, cancelable: true });
            }

            if (!pasteEvent.clipboardData || !pasteEvent.clipboardData.files || !pasteEvent.clipboardData.files.length) {
                try {
                    Object.defineProperty(pasteEvent, 'clipboardData', {
                        configurable: true,
                        value: dt
                    });
                } catch (ignored) {}
            }

            target.dispatchEvent(pasteEvent);
        } catch (err) {
            if (window.console && console.warn) {
                console.warn('[Antigravity] Page paste failed:', err);
            }
        }
    });
})();
