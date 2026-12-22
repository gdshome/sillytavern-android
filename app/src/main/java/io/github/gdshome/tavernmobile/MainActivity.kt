package io.github.gdshome.tavernmobile

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.util.LruCache
import android.view.View
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal data class CharacterCard(val avatar: String, val name: String, val favourite: Boolean, val hasChat: Boolean)
private enum class Screen { SETUP, WEB, LIBRARY }

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var bridgeSource: String
    private val prefs by lazy { getSharedPreferences("tavern_mobile", MODE_PRIVATE) }
    private var configured by mutableStateOf("")
    private var screen by mutableStateOf(Screen.SETUP)
    private var cards by mutableStateOf<List<CharacterCard>>(emptyList())
    private var busy by mutableStateOf(false)
    private var notice by mutableStateOf("")
    private var grid by mutableStateOf(true)
    private var thumbnailRevision by mutableIntStateOf(0)
    private var autoDiscover = false
    private var sessionReloadAttempted = false
    private var lastApiError: String? = null
    private var discovery: Job? = null
    private var requestGeneration = 0
    private val thumbnailSlots = Semaphore(3)
    private val thumbs = object : LruCache<String,Bitmap>(8*1024*1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window,false)
        bridgeSource = assets.open("bridge.js").bufferedReader().use { it.readText() }
        grid = prefs.getBoolean("grid",true)
        configured = prefs.getString("server","").orEmpty()
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportMultipleWindows(false)
            settings.javaScriptCanOpenWindowsAutomatically = false
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this,false)
            webViewClient = object: WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    val allowed = originOf(configured) != null && originOf(request.url.toString()) == originOf(configured)
                    if (!allowed) notice = "External page blocked. Open it separately in your browser."
                    return !allowed
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    if (originOf(url) != originOf(configured)) {
                        view.stopLoading()
                        notice = "A redirect left the configured server."
                        autoDiscover = false
                    }
                }
                override fun onPageFinished(view: WebView, url: String?) {
                    CookieManager.getInstance().flush()
                    if (autoDiscover && screen==Screen.WEB && originOf(url)==originOf(configured)) {
                        val path=try { java.net.URI(url ?: "").path } catch(_:Exception){null}
                        if(path=="/login"||path=="/login/"){
                            discovery?.cancel();requestGeneration++;busy=false
                            notice="Sign in to SillyTavern. The character library will load after login."
                        } else launchRefresh(auto=true)
                    }
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if(request.isForMainFrame) notice = "Could not load server. Check Wi-Fi, server address and port."
                }
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                    if(originOf(request.url.toString()) != originOf(configured)) return
                    val label = if(request.isForMainFrame) "SillyTavern page" else when(request.url.path) {
                        "/api/characters/all" -> "Character list"
                        "/api/characters/get" -> "Character details"
                        "/api/characters/chats" -> "Chat list"
                        "/api/chats/get" -> "Chat history"
                        "/csrf-token" -> "Session token"
                        else -> return
                    }
                    val status = errorResponse.statusCode
                    val message = "$label request failed (HTTP $status)."
                    lastApiError = message
                    if ((busy || request.isForMainFrame) && screen==Screen.WEB) notice = message
                    if(request.isForMainFrame && status != 401) {
                        autoDiscover=false
                        discovery?.cancel()
                        requestGeneration++
                        busy=false
                    }
                }
                override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
                    val expectedHost=try { java.net.URI(configured).host } catch(_:Exception){null}
                    if (!host.equals(expectedHost,ignoreCase=true) ||
                        (view.url!=null && originOf(view.url)!=originOf(configured))) {
                        handler.cancel();return
                    }
                    requestHttpLogin(handler)
                }
            }
            // Default WebView SSL handling rejects certificate errors. Do not bypass it.
        }
        setContent { TavernTheme { Content() } }
        if(configured.isNotBlank()) connect(configured)
    }

    private fun requestHttpLogin(handler: HttpAuthHandler) {
        val username = EditText(this).apply { hint="Username"; setSingleLine(true) }
        val password = EditText(this).apply {
            hint="Password"; inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val form = LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(48,16,48,8)
            addView(username);addView(password)
        }
        AlertDialog.Builder(this).setTitle("Sign in to SillyTavern")
            .setView(form).setPositiveButton("Sign in"){_,_->handler.proceed(username.text.toString(),password.text.toString())}
            .setNegativeButton("Cancel"){_,_->handler.cancel()}
            .setOnCancelListener { handler.cancel() }.show()
    }

    private fun connect(value:String) {
        val url = try { serverUrl(value) } catch(e:Exception) { notice=e.message ?: "Invalid server address."; return }
        discovery?.cancel(); requestGeneration++; busy=false
        lastApiError=null; autoDiscover=true; sessionReloadAttempted=false; cards=emptyList(); thumbs.evictAll(); thumbnailRevision++
        configured=url
        prefs.edit().putString("server",url).apply()
        screen=Screen.WEB
        notice="Sign in if prompted. Your character library will open when ready."
        web.stopLoading()
        web.loadUrl(url)
    }
    private fun bridge()=TavernBridge(web,originOf(configured) ?: error("Configure your server first."),bridgeSource)

    private fun launchRefresh(auto: Boolean=false) {
        if (busy && !auto) return
        discovery?.cancel()
        val generation=++requestGeneration
        busy=true
        notice="Waiting for SillyTavern session and characters…"
        discovery=lifecycleScope.launch {
            try {
                val api=bridge()
                api.ready()
                val raw=api.call("list") as? JSONArray ?: error("Invalid character response.")
                val items=buildList {
                    for(i in 0 until raw.length()){
                        val c=raw.getJSONObject(i)
                        add(CharacterCard(c.getString("avatar"),c.getString("name"),c.optBoolean("favourite"),c.optBoolean("hasChat")))
                    }
                }
                if(generation != requestGeneration) return@launch
                cards=items.sortedWith(compareByDescending<CharacterCard>{it.favourite}.thenBy{it.name.lowercase()})
                thumbs.evictAll()
                thumbnailRevision++
                autoDiscover=false
                sessionReloadAttempted=false
                notice=""
                screen=Screen.LIBRARY
            } catch(e: TimeoutCancellationException) {
                if(generation==requestGeneration) notice=lastApiError ?: "SillyTavern is not ready. Wait for the WebUI, sign in if needed, then tap Characters or Reload."
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                if(generation==requestGeneration) {
                    if(e.message=="SESSION_RELOAD_REQUIRED") {
                        if(auto && !sessionReloadAttempted && screen==Screen.WEB) {
                            sessionReloadAttempted=true
                            notice="Resynchronizing SillyTavern session…"
                            web.reload()
                        } else {
                            autoDiscover=false
                            notice="SillyTavern session changed. Tap Reload, then Characters. Wait for active replies before reloading."
                            if(screen!=Screen.WEB) screen=Screen.WEB
                        }
                    } else notice=lastApiError?.let { "$it ${e.message.orEmpty()}" } ?: (e.message ?: "Could not load the character library.")
                }
            } finally { if(generation==requestGeneration) busy=false }
        }
    }

    private fun reloadWeb() {
        if(busy) return
        lifecycleScope.launch {
            try {
                if(bridge().isGenerating()){
                    notice="Wait for the current reply before reloading."
                    return@launch
                }
                lastApiError=null
                sessionReloadAttempted=false
                autoDiscover=true
                notice="Reloading SillyTavern…"
                web.reload()
            } catch(e:Exception) {
                notice="Cannot reload the current page. Open Settings and reconnect."
            }
        }
    }

    private fun openCharacter(card:CharacterCard) {
        if(busy) return
        val generation=++requestGeneration
        // Give SillyTavern a visible, active WebView before starting the chat
        // switch. Its animations, dialogs and chat-load recovery must be usable.
        lastApiError=null
        autoDiscover=false
        busy=true; notice="Opening ${card.name}…"
        screen=Screen.WEB
        discovery=lifecycleScope.launch {
            try {
                withTimeout(5_000) {
                    while(!web.isShown) delay(50)
                }
                val api=bridge()
                api.ready()
                val result=api.call("open",card.avatar)
                check(result==true) { "SillyTavern could not open this chat." }
                if(generation!=requestGeneration) return@launch
                autoDiscover=false
                screen=Screen.WEB
                notice=""
            } catch(e: TimeoutCancellationException) {
                if(generation==requestGeneration) notice=lastApiError ?: "Chat switch timed out. Check the SillyTavern page for a message or try its character picker."
            } catch(e:CancellationException){throw e}
            catch(e:Exception){if(generation==requestGeneration) notice=lastApiError?.let { "$it ${e.message.orEmpty()}" } ?: (e.message ?: "Could not open this chat.")}
            finally { if(generation==requestGeneration) busy=false }
        }
    }

    private suspend fun thumbnail(card:CharacterCard, revision:Int): Bitmap? = thumbnailSlots.withPermit {
        val key="$configured:$revision:${card.avatar}"
        thumbs.get(key)?.let { return@withPermit it }
        try {
            val encoded=bridge().call("thumbnail",card.avatar) as? String ?: return@withPermit null
            if (encoded.length > 350_000) return@withPermit null
            val image=withContext(Dispatchers.Default) {
                val bytes=Base64.decode(encoded,Base64.DEFAULT)
                val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                if(bounds.outWidth<=0||bounds.outHeight<=0||bounds.outWidth>8192||bounds.outHeight>8192) null
                else {
                    val options=BitmapFactory.Options().apply {
                        inSampleSize=1
                        while(maxOf(bounds.outWidth,bounds.outHeight)/inSampleSize>800) inSampleSize*=2
                    }
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
                }
            }
            if(image!=null && thumbnailRevision==revision) thumbs.put(key,image)
            image
        } catch(e:TimeoutCancellationException){null}
        catch(e:CancellationException){throw e}
        catch(_:Exception){null}
    }

    private fun settingsScreen() {
        discovery?.cancel();requestGeneration++;busy=false;autoDiscover=false;notice=""
        screen=Screen.SETUP
    }
    private fun showWeb() { autoDiscover=false;notice="";screen=Screen.WEB }

    @Composable
    private fun Content() {
        val activeScreen=screen
        BackHandler(activeScreen!=Screen.SETUP || configured.isNotBlank()) {
            when {
                busy -> Unit
                activeScreen==Screen.SETUP && configured.isNotBlank() -> if(cards.isNotEmpty()) screen=Screen.LIBRARY else showWeb()
                activeScreen==Screen.WEB && cards.isNotEmpty() -> {notice="";screen=Screen.LIBRARY}
                activeScreen==Screen.WEB && web.canGoBack() -> web.goBack()
                activeScreen==Screen.LIBRARY -> showWeb()
                else -> finish()
            }
        }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().imePadding()) {
            Column(Modifier.fillMaxSize()) {
                if(activeScreen==Screen.WEB) {
                    Surface(color=MaterialTheme.colorScheme.surface) {
                        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                            TextButton(enabled=!busy,onClick={launchRefresh()}){Text("‹ Characters")}
                            TextButton(enabled=!busy,onClick={reloadWeb()}){Text("Reload")}
                            TextButton(enabled=!busy,onClick={settingsScreen()}){Text("Settings")}
                        }
                    }
                    if(notice.isNotBlank()) Notice(notice,busy)
                }
                AndroidView(
                    factory={web},
                    update={it.visibility=if(activeScreen==Screen.WEB) View.VISIBLE else View.INVISIBLE},
                    modifier=Modifier.fillMaxWidth().weight(1f)
                )
            }
            when(activeScreen) {
                Screen.SETUP -> ServerSetup(configured,notice,canReturn=configured.isNotBlank(),
                    onConnect=::connect,onCancel={if(cards.isNotEmpty())screen=Screen.LIBRARY else showWeb()})
                Screen.LIBRARY -> CharacterLibrary(
                    cards=cards,grid=grid,busy=busy,notice=notice,server=configured,
                    revision=thumbnailRevision,
                    onGrid={grid=it;prefs.edit().putBoolean("grid",it).apply()},
                    onRefresh={launchRefresh()},onSettings={settingsScreen()},onWeb={showWeb()},
                    onOpen=::openCharacter,loadThumbnail=::thumbnail
                )
                Screen.WEB -> Unit
            }
        }
    }

    override fun onDestroy() {
        discovery?.cancel()
        if(::web.isInitialized) {
            web.stopLoading()
            (web.parent as? android.view.ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }
}
