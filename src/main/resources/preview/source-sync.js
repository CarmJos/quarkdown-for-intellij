// Loaded only in the IDE's loopback preview. Quarkdown live mode alternates two iframes.
(() => {
    "use strict";
    if (location.origin !== "__ORIGIN__") return;
    const entries = __ENTRIES__;
    const token = "__TOKEN__";
    const previous = window.__quarkdownAuthoring;
    if (previous && typeof previous.dispose === "function") previous.dispose();

    let doc = null;
    let targets = [];
    let position;
    let retry;
    let attempts = 0;
    let alive = true;

    function currentDocument() {
        if (location.pathname !== "/live") return document;
        const frame = document.querySelector("iframe.content-frame.visible");
        try {
            const page = frame?.contentDocument;
            return page?.location.origin === location.origin ? page : null;
        } catch (_) {
            return null;
        }
    }

    function bind(next) {
        doc?.removeEventListener("dblclick", click, true);
        doc = next;
        targets = [];
        if (!doc?.body) return;
        const scope = doc.querySelector(".pagedjs_pages") || doc.querySelector("main") || doc.body;
        const groups = new Map();
        for (const [kind, id, ordinal] of entries) {
            let node = id ? doc.getElementById(id) : null;
            if (!node || !scope.contains(node)) {
                if (!groups.has(kind)) groups.set(kind, scope.querySelectorAll(kind));
                node = groups.get(kind)[ordinal];
            }
            targets.push(node?.closest("figure") || node || null);
        }
        doc.addEventListener("dblclick", click, true);
    }

    function click(e) {
        if (!e.isTrusted || e.button !== 0 || !alive || currentDocument() !== doc) return;
        if (e.target.closest?.("a,button,input,select,textarea,[contenteditable=true]")) return;
        let index = targets.findIndex(node => node?.contains(e.target));
        if (index < 0) {
            // For plain paragraphs use the preceding structural element in document order.
            for (let i = targets.length - 1; i >= 0; i--) {
                if (targets[i]?.compareDocumentPosition(e.target) & 4) { index = i; break; }
            }
        }
        if (index < 0) return;
        const message = token + ":" + index;
        __QUERY__
    }

    function jump() {
        clearTimeout(retry);
        if (!alive) return;
        const current = currentDocument();
        if (!current?.body || !position) return;
        if (doc !== current || targets.some(node => node && !node.isConnected)) bind(current);
        const [index, fraction, progress, slideIndex] = position;
        if (index >= 0 && !targets[index] && attempts++ < 6) {
            bind(current);
            retry = setTimeout(jump, 160);
            return;
        }
        const win = doc.defaultView;
        const node = targets[index];
        if (slideIndex >= 0 && doc.body.classList.contains("quarkdown-slides")) {
            if (win.Reveal?.isReady?.()) {
                const slide = node?.closest(".slides section");
                const indices = slide && win.Reveal.getIndices?.(slide);
                const horizontal = Math.max(indices?.h ?? 0, slideIndex);
                win.Reveal.slide(horizontal, indices?.v ?? 0);
                // At narrow widths Reveal switches to scroll view. Its slide() targets the
                // start of a transition, which Chromium can snap back to the previous page.
                // Snap to the page itself only for a one-to-one, horizontal deck.
                if (win.Reveal.isScrollView?.() && !indices?.v) {
                    const pages = doc.querySelectorAll(".slides .scroll-page");
                    if (pages.length === doc.querySelectorAll(".slides section").length) {
                        pages[horizontal]?.scrollIntoView({block: "start", behavior: "instant"});
                    }
                }
            } else if (attempts++ < 10) {
                retry = setTimeout(jump, 180);
            }
            return;
        }
        const height = Math.max(doc.documentElement.scrollHeight, doc.body.scrollHeight);
        const max = Math.max(0, height - win.innerHeight);
        let y = max * progress;
        if (node) {
            const top = node.getBoundingClientRect().top + win.scrollY;
            const next = targets[index + 1];
            const end = next ? next.getBoundingClientRect().top + win.scrollY : height;
            y = top - Math.min(48, win.innerHeight * 0.1) + Math.max(0, end - top) * fraction;
        }
        win.scrollTo({top: Math.min(Math.max(y, 0), max), behavior: "instant"});
    }

    function activate() {
        if (!alive) return;
        bind(currentDocument());
        attempts = 0;
        if (position) requestAnimationFrame(() => requestAnimationFrame(jump));
    }

    const observer = new MutationObserver(activate);
    const frames = document.querySelectorAll("iframe.content-frame");
    for (const frame of frames) {
        observer.observe(frame, {attributes: true, attributeFilter: ["class"]});
        frame.addEventListener("load", activate);
    }
    window.__quarkdownAuthoring = {
        move: (index, fraction, progress, slideIndex) => {
            position = [index, fraction, progress, slideIndex];
            attempts = 0;
            jump();
        },
        dispose: () => {
            alive = false;
            clearTimeout(retry);
            observer.disconnect();
            for (const frame of frames) frame.removeEventListener("load", activate);
            doc?.removeEventListener("dblclick", click, true);
            delete window.__quarkdownAuthoring;
        }
    };
    activate();
})();
