# Tavern Mobile — Android 0.1.2

A separate Android front end for your existing SillyTavern instance. The first version prioritizes a **native thumbnail character library** and delegates the established chat screen to SillyTavern in an embedded browser. It does not modify your Open WebUI Android app, TrueNAS apps, Adaptive Scene Manager or databases.

## Front page

- Portrait thumbnail grid (adaptive columns, two on a normal phone), using your actual uploaded SillyTavern character avatars.
- Switch to a compact list with smaller thumbnails. Your layout preference is stored on the phone.
- Search names, favourites-only filter, favourite sorting, refresh and an empty-state message.
- Tap a character to open the existing conversation using its stable avatar filename, not a potentially changing display index.
- An embedded same-origin SillyTavern chat screen preserves your existing settings, streaming, ASM, ComfyUI and Proactive Character Messaging UI. Native message bubbles, native push notifications, and native chat editing are **not** implemented in this version.
- No sample characters are added to the live library. Initials are a fallback if an avatar image is missing or too large.

## 0.1.2 character and chat loading

The native library reads the character cards that the authenticated SillyTavern page already loaded. Only if there are no usable cards does it make the existing authenticated character-list request to distinguish an empty library from a request error. Refresh reads the current WebUI state; for a full server refresh use Reload from the web screen. Character selection now reveals the actual WebUI before invoking SillyTavern's chat-loading function, allowing its native dialogs and animations to work. Failed character/chat/session requests include the endpoint category and HTTP status when WebView reports it. No message text, passwords, or tokens are included in those diagnostics.

## 0.1.1 session fix

The library now waits for the WebUI's actual CSRF token and initial loading overlay instead of merely waiting for its JavaScript context. For HTTP 403, the adapter checks the same authenticated origin's CSRF-token endpoint and retries once only when the page token matches the session. A mismatch requests a WebUI reload (automatically at most once on initial connection); user-initiated Reload is also available. These changes do not disable CSRF, login or whitelist restrictions. Persistent 403 errors are reported explicitly. Do not reload during a reply.

## Connect on TrueNAS

1. Use the URL that already opens your SillyTavern **WebUI** in the phone's browser, not the ASM service on port 8097 or either Ollama port.
2. On first launch, enter the complete root URL including the SillyTavern port. For a plain HTTP LAN connection, acknowledge the unencrypted transport warning. HTTPS is recommended off the LAN.
3. If the server prompts for a login, authenticate in the embedded SillyTavern page. HTTP Basic auth can also prompt in the app.
4. The library opens when SillyTavern is ready. If it does not open automatically, tap **Characters** in the toolbar.
5. Tap a character. **‹ Characters** returns to the native library; **Open SillyTavern** returns to the existing web screen.
6. Verify that the selected character's latest chat, ASM and your existing extensions still work.

The mobile phone must be able to reach the server. Do not expose the NAS, SillyTavern, ASM, Ollama or ComfyUI ports directly to the public Internet; use a private VPN or properly secured HTTPS access. This version accepts root URLs and same-origin login/redirects. Cross-origin SSO and subpath reverse proxies are not yet supported. It does not disable TLS verification, CSRF or SillyTavern authentication.

## Build

Android Studio with JDK 17 and Android SDK 35:
1. Extract the ZIP.
2. Open the extracted `SillyTavernAndroid` folder in Android Studio.
3. Sync Gradle and Run on a phone or emulator.

Or run in the extracted folder:
```bash
./gradlew assembleDebug
```
APK: `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions: put the contents of this folder into a **new private repository**, for example `gdshome/sillytavern-android` (do not overwrite `openwebui-android`). The included workflow runs the tests, compiles and lints an Android debug build, then uploads the APK artifact. Debug builds are for testing and may require uninstall/reinstall if signing keys differ; preserve a dedicated signing key in a later release setup.

## Implementation and isolation

Kotlin / Jetpack Compose on the native front page. Android WebView maintains the authenticated same-origin SillyTavern session. No browser-visible ASM token or direct Ollama access. The app does not install a JavaScriptInterface or ask for API keys, and stores only the configured server address and view preference itself; the standard WebView handles cookies/storage. Thumbnail images are cached in a bounded in-memory cache, not exported or logged. The JS adapter verifies avatar identifiers, reads already-loaded character metadata and sends existing SillyTavern CSRF headers only for an empty-library check, and uses the current context selection method to switch characters. It never bypasses SillyTavern security. If the API differs in an installed ST release, the app shows an explicit connection/selection error.

The adapter is based on the SillyTavern release-branch context and endpoints in `public/script.js` and `public/scripts/st-context.js`:
- `POST /api/characters/all`
- `GET /thumbnail?type=avatar&file=…`
- `SillyTavern.getContext().selectCharacterById()`

Those are version-dependent WebUI APIs, not a guaranteed public mobile API. Selecting a character keeps the web screen active and lets SillyTavern perform the chat switch, so existing generation and save guards still apply. If switching fails, use the existing character picker and report your server version. No server plugin changes are required.

## Verification

```bash
node --test tests/bridge.test.cjs
./gradlew assembleDebug lintDebug
```

The Node tests cover authenticated request shape, character filtering, favourites, stable avatar selection, refusing busy or deleted character switches, missing session context and bounded thumbnail retrieval. A real TrueNAS/SillyTavern instance and Android SDK or emulator were not available here, so APK compilation, WebView behavior on a phone, installed-version compatibility and live testing remain to be verified. The included GitHub Actions workflow is intended to build and validate the first APK.

## Next release

A fully native chat interface with chat history and streaming replies would be a separate implementation, after confirming the character library and authentication on your phone. Keep the embedded chat as a fallback so existing extensions can still be accessed.
