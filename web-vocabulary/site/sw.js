"use strict";

const scope = self.registration.scope;
const prefix = `vocabulary:${scope}:`;
const version = `${prefix}BUILD_VERSION`;
const home = new URL("./index.html", scope).href;
const shell = [home, "app.js", "review.js", "style.css", "words.js"].map(
    file => new URL(file, scope).href,
);

self.addEventListener("install", event => {
    event.waitUntil(caches.open(version).then(cache => cache.addAll(shell)));
});

self.addEventListener("activate", event => {
    event.waitUntil(
        (async () => {
            for (const key of await caches.keys()) {
                if (key.startsWith(prefix) && key !== version) await caches.delete(key);
            }
            await self.clients.claim();
        })(),
    );
});

async function audioResponse(cache, request) {
    let response = await cache.match(request.url);
    if (!response) {
        response = await fetch(request.url);
        if (response.ok) await cache.put(request.url, response.clone());
    }
    const range = request.headers.get("Range");
    if (!range || !response.ok) return response;

    // Safari requests audio in byte ranges even for short recordings.
    const match = /^bytes=(\d*)-(\d*)$/.exec(range);
    const bytes = await response.arrayBuffer();
    const length = bytes.byteLength;
    const start = match?.[1] ? Number(match[1]) : Math.max(0, length - Number(match?.[2]));
    const end = match?.[1] && match[2] ? Math.min(length - 1, Number(match[2])) : length - 1;
    if (!match || !Number.isFinite(start) || start > end) {
        return new Response(null, {
            status: 416,
            headers: { "Content-Range": `bytes */${length}` },
        });
    }
    return new Response(bytes.slice(start, end + 1), {
        status: 206,
        headers: {
            "Accept-Ranges": "bytes",
            "Content-Type": response.headers.get("Content-Type") || "audio/wav",
            "Content-Length": end - start + 1,
            "Content-Range": `bytes ${start}-${end}/${length}`,
        },
    });
}

self.addEventListener("fetch", event => {
    const request = event.request;
    if (request.method !== "GET" || !request.url.startsWith(scope)) return;
    const relative = request.url.slice(scope.length);
    if (/^audio\/[a-f0-9]+\.wav$/.test(relative)) {
        event.respondWith(caches.open(version).then(cache => audioResponse(cache, request)));
    } else if (request.mode === "navigate" && /^(?:index\.html)?(?:\?.*)?$/.test(relative)) {
        event.respondWith(caches.open(version).then(cache => cache.match(home)));
    } else if (shell.includes(request.url)) {
        event.respondWith(caches.open(version).then(cache => cache.match(request.url)));
    }
});
