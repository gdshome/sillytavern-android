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
        const c = context();
        const res = await fetch('/api/characters/all', {
            method: 'POST', credentials: 'same-origin', redirect:'error',
            headers: c.getRequestHeaders(), body: '{}'
        });
        if (!res.ok) throw new Error('Character list unavailable (HTTP '+res.status+'). Sign in and retry.');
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
    window.TavernMobileBridge = Object.freeze({ list, open, thumbnail, toCards });
})();
