/* Native character library adapter. Evaluated only within the configured ST origin.
 * No JavaScriptInterface or backend credentials. Native receives only card metadata
 * and bounded thumbnail images, not chat text, passwords or CSRF tokens.
 */
(() => {
    'use strict';
    const context = () => {
        const c = window.SillyTavern?.getContext?.();
        if (!c || !Array.isArray(c.characters) || typeof c.getRequestHeaders !== 'function') {
            throw new Error('SillyTavern is not ready. Sign in, then open Characters.');
        }
        return c;
    };
    function csrfHeader(headers) {
        if (!headers) return null;
        const raw = typeof headers.get === 'function' ? headers.get('X-CSRF-Token') :
            Object.entries(headers).find(([key]) => key.toLowerCase() === 'x-csrf-token')?.[1];
        return typeof raw === 'string' && raw.trim() && !['undefined','null'].includes(raw.trim()) ? raw : null;
    }
    function ready() {
        try {
            const c = context();
            if (!csrfHeader(c.getRequestHeaders())) return false;
            // ST fetches its session token before initializing settings and cards.
            // Avoid firing an additional POST while its initial loading overlay is visible.
            const splash = typeof document !== 'undefined' ? document.querySelector('.splash-screen') : null;
            return !splash || splash.getClientRects().length === 0;
        } catch { return false; }
    }
    const safeAvatar = value => typeof value === 'string' && value.length > 0 &&
        value.length <= 512 && value !== 'none' && !/[\\/\0]/.test(value);
    const label = (value,max=160) => String(value ?? '').trim().slice(0,max);
    function toCards(raw) {
        if (!Array.isArray(raw)) throw new Error('Unexpected character list response.');
        if (raw.length > 5000) throw new Error('Character library exceeds 5,000 cards.');
        const seen = new Set();
        return raw.filter(c => c && safeAvatar(c.avatar) && !seen.has(c.avatar) && seen.add(c.avatar))
            .map(c => ({
                avatar: c.avatar,
                name: label(c.name || c.data?.name) || 'Unnamed character',
                favourite: c.fav === true || c.fav === 'true' ||
                    c.data?.extensions?.fav === true || c.data?.extensions?.fav === 'true',
                hasChat: typeof c.chat === 'string' && c.chat.trim().length > 0
            }));
    }
    async function list() {
        context();  // Preserve a distinct sign-in error if the page is not an ST context.
        if (!ready()) throw new Error('SillyTavern is still initializing. Wait for its web page to finish loading.');
        // The WebUI already fetched its character library during startup. Reuse
        // that authenticated in-memory state instead of asking the server again.
        // A zero-card state is ambiguous (empty library or failed initial fetch),
        // so keep the authenticated request below solely for that case.
        const loadedCards = toCards(context().characters);
        if (loadedCards.length > 0) return loadedCards;
        const request = () => {
            const headers = context().getRequestHeaders();
            if (!csrfHeader(headers)) throw new Error('SillyTavern session is not ready.');
            return fetch('/api/characters/all', {
                method: 'POST', credentials: 'same-origin', redirect:'error', cache:'no-store',
                headers, body: '{}'
            });
        };
        let res = await request();
        if (res.status === 403) {
            // Ask ST for the real token attached to the existing session. Do not
            // forge tokens, bypass the protection, or export token values to Android.
            const probe = await fetch('/csrf-token', {
                method: 'GET', credentials:'same-origin', redirect:'error', cache:'no-store'
            });
            if (probe.status === 401) throw new Error('SillyTavern login expired (HTTP 401). Sign in and retry.');
            if (!probe.ok) throw new Error('Access refused by SillyTavern (HTTP '+probe.status+'). Check the server access and whitelist logs.');
            const current = await probe.json().catch(()=>null);
            const serverToken = csrfHeader({'X-CSRF-Token':current?.token});
            if (!serverToken) throw new Error('SillyTavern did not return a usable session token. Reload the WebUI.');
            if (serverToken !== csrfHeader(context().getRequestHeaders())) {
                // The page and cookie session disagree; reloading ST is safer than
                // changing its token in private module state or proceeding with stale chat state.
                if (context().isGenerating?.()) throw new Error('SillyTavern session changed. Wait for the current reply before reloading the WebUI.');
                throw new Error('SESSION_RELOAD_REQUIRED');
            }
            // Token is synchronized. Retry once only; persistent 403 remains an error.
            res = await request();
        }
        if (res.status === 401) throw new Error('SillyTavern login required (HTTP 401). Sign in and retry.');
        if (res.status === 403) throw new Error('Character API forbidden (HTTP 403). Check SillyTavern access/CSRF logs or reverse proxy.');
        if (!res.ok) throw new Error('Character list unavailable (HTTP '+res.status+'). Check SillyTavern and retry.');
        return toCards(await res.json());
    }
    async function open(avatar) {
        if (!safeAvatar(avatar)) throw new Error('Invalid character identity.');
        let c = context();
        if (c.isGenerating?.()) throw new Error('Wait for the current reply to finish.');
        let index = c.characters.findIndex(x => x.avatar === avatar);
        if (index < 0 && typeof c.getCharacters === 'function') {
            await c.getCharacters();
            c = context();
            index = c.characters.findIndex(x => x.avatar === avatar);
        }
        if (index < 0) throw new Error('Character is no longer available. Refresh the library.');
        if (typeof c.selectCharacterById !== 'function') throw new Error('This SillyTavern version does not expose character selection.');
        if (c.isGenerating?.()) throw new Error('Wait for the current reply to finish.');
        await c.selectCharacterById(index, { switchMenu:false });
        const selected = context();
        if (selected.groupId || selected.characters[selected.characterId]?.avatar !== avatar) {
            throw new Error('SillyTavern could not switch chats. Finish any active reply and retry.');
        }
        return true;
    }
    async function thumbnail(avatar) {
        if (!safeAvatar(avatar)) return null;
        context();
        // Construct only the same-origin SillyTavern thumbnail endpoint.
        const response = await fetch('/thumbnail?type=avatar&file='+encodeURIComponent(avatar), {
            credentials:'same-origin',redirect:'error'
        });
        if (!response.ok) return null;
        const contentType = (response.headers.get('content-type') || '').split(';')[0].toLowerCase();
        if (!['image/jpeg','image/png','image/webp','image/gif'].includes(contentType)) return null;
        const limit = 256*1024;
        if (Number(response.headers.get('content-length')) > limit) return null;
        const reader = response.body?.getReader?.();
        if (!reader) return null;
        let total = 0; const chunks = [];
        try {
            while (true) {
                const {done, value} = await reader.read();
                if (done) break;
                total += value.byteLength;
                if (total > limit) { await reader.cancel(); return null; }
                chunks.push(value);
            }
        } finally { reader.releaseLock(); }
        const result = new Uint8Array(total); let offset = 0;
        for(const chunk of chunks){result.set(chunk,offset);offset+=chunk.length;}
        let binary = '';
        for(let i=0;i<result.length;i+=8192) binary += String.fromCharCode(...result.subarray(i,i+8192));
        return btoa(binary);
    }
    window.TavernMobileBridge = Object.freeze({ ready, list, open, thumbnail, toCards });
})();
