package io.github.gdshome.tavernmobile

import android.webkit.WebView
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI
import java.util.UUID
import kotlin.coroutines.resume

/** Root server URLs only. LAN HTTP is an explicit choice, not a TLS bypass. */
internal fun serverUrl(input: String): String {
    val raw = input.trim()
    val uri = URI(raw)
    val scheme = uri.scheme?.lowercase() ?: error("Include http:// or https://")
    require(scheme == "http" || scheme == "https") { "Use HTTP or HTTPS." }
    require(uri.host != null && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
        "Enter a server address without credentials, query or fragment."
    }
    require(uri.path.isNullOrEmpty() || uri.path == "/") { "Use the root SillyTavern server address." }
    require(uri.port == -1 || uri.port in 1..65535) { "Invalid server port." }
    val port = if ((scheme=="http" && uri.port==80) || (scheme=="https" && uri.port==443)) -1 else uri.port
    return URI(scheme, null, uri.host.lowercase(), port, "/", null, null).toASCIIString()
}

internal fun originOf(url: String?): String? = try {
    val uri = URI(url ?: "")
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https" || uri.host == null || uri.rawUserInfo != null) null
    else {
        val port = if ((scheme=="http" && uri.port==80) || (scheme=="https" && uri.port==443)) -1 else uri.port
        URI(scheme, null, uri.host.lowercase(), port, null, null, null).toASCIIString()
    }
} catch (_: Exception) { null }

internal class TavernBridge(private val web: WebView, private val expectedOrigin: String, private val asset: String) {
    private fun verifyOrigin() {
        check(originOf(web.url) == expectedOrigin) { "Open the configured SillyTavern server and sign in first." }
    }
    private suspend fun evaluate(script: String): String = suspendCancellableCoroutine { cont ->
        verifyOrigin()
        web.evaluateJavascript(script) { raw ->
            if (cont.isActive) cont.resume(raw ?: "null")
        }
    }
    private val expected = JSONObject.quote(expectedOrigin)

    suspend fun ready() {
        withTimeout(60_000) {
            while (true) {
                val result = evaluate("""(() => {
                    if(location.origin !== $expected) return false;
                    if(!window.TavernMobileBridge) { $asset }
                    return window.TavernMobileBridge.ready();
                })()""")
                if (result == "true") return@withTimeout
                delay(300)
            }
        }
    }

    suspend fun isGenerating(): Boolean = evaluate("""(() => {
        if(location.origin!==$expected) return true;
        return window.SillyTavern?.getContext?.()?.isGenerating?.() === true;
    })()""") == "true"

    suspend fun call(method: String, argument: String? = null): Any? {
        require(method in setOf("list", "open", "thumbnail"))
        val id = JSONObject.quote(UUID.randomUUID().toString())
        val action = JSONObject.quote(method)
        val arg = argument?.let { JSONObject.quote(it) } ?: "null"
        val start = """
          (() => {
            if(location.origin !== $expected) return false;
            if(!window.TavernMobileBridge) { $asset }
            const jobs=window.__TavernMobileJobs ||= Object.create(null);
            jobs[$id]={pending:true};
            Promise.resolve().then(()=>window.TavernMobileBridge[$action]($arg))
              .then(value=>{if(jobs[$id]) jobs[$id]={done:true,value};},
                err=>{if(jobs[$id]) jobs[$id]={done:true,error:String(err?.message||err).slice(0,300)};});
            return true;
          })()
        """.trimIndent()
        check(evaluate(start) == "true") { "Could not start the SillyTavern request." }
        try {
            return withTimeout(if(method=="thumbnail") 15_000 else 30_000) {
                var value: Any? = null
                while (true) {
                    val raw = evaluate("""(() => {
                        if(location.origin !== $expected) return null;
                        return JSON.stringify(window.__TavernMobileJobs?.[$id] || {missing:true});
                    })()""")
                    val encoded = JSONTokener(raw).nextValue() as? String ?: error("Server page changed.")
                    val job = JSONObject(encoded)
                    check(!job.optBoolean("missing")) { "Server page changed." }
                    if (job.optBoolean("done")) {
                        if (job.has("error")) error(job.getString("error"))
                        value = job.opt("value").takeUnless { it == JSONObject.NULL }
                        break
                    }
                    delay(if(method=="thumbnail") 180 else 250)
                }
                value
            }
        } finally {
            if(originOf(web.url) == expectedOrigin) {
                web.evaluateJavascript("""if(location.origin===$expected)delete window.__TavernMobileJobs?.[$id]""",null)
            }
        }
    }
}
