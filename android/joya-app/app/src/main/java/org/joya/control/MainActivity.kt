package org.joya.control

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The app's one screen: assets/index.html, which draws everything and asks this
 * class for the network. The page calls Native.send({...}); answers come back
 * through window.onNative({...}).
 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var page: WebView
    private var remote: WebView? = null

    private var polls = 0
    private val poll = object : Runnable {
        override fun run() {
            // With nothing connected, look around less often.
            if (waiting) Unit else if (Hub.current != null || polls++ % 4 == 0) refresh()
            if (visible) main.postDelayed(this, 2000)
        }
    }

    private val wifiWatch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { main.post { if (!waiting) search() } }
        override fun onLost(network: Network) { main.post { if (!waiting) search() } }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Hub.init(this)
        page = WebView(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.textZoom = 100
            // This page has the bridge, so it never leaves the app's own files.
            webViewClient = object : WebViewClient() {
                // Android may stop the page's process to free memory: start over instead of closing.
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (restarts++ < 3) recreate() else finish()
                    return true
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            }
            // Both web views share one process: a full remote that hangs would leave this
            // page dead after closing it. Then start the page over.
            setWebViewRenderProcessClient(mainExecutor, object : WebViewRenderProcessClient() {
                override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) {
                    if (remote != null) return
                    restarts = 0
                    renderer?.terminate()
                }
                override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) = Unit
            })
            addJavascriptInterface(Bridge(), "Native")
            loadUrl("file:///android_asset/index.html")
        }
        root = FrameLayout(this)
        root.setBackgroundColor(getColor(R.color.bg))
        root.addView(page, ViewGroup.LayoutParams(-1, -1))
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                WindowInsets.CONSUMED
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                @Suppress("DEPRECATION")
                insets.consumeSystemWindowInsets()
            }
        }
        setContentView(root)
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(request, wifiWatch)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        polls = 0
        Hub.keep()
        main.post(poll)
    }

    override fun onStop() {
        visible = false
        main.removeCallbacks(poll)
        Hub.releaseSoon()
        super.onStop()
    }

    override fun onDestroy() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wifiWatch)
        main.removeCallbacksAndMessages(null)
        closeRemote()
        page.destroy()
        if (isFinishing) {
            Hub.keep()
            Hub.release()
        }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (remote != null) closeRemote() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // --- to the page ----------------------------------------------------------

    private fun tell(message: JSONObject) {
        main.post { if (!isDestroyed) page.evaluateJavascript("window.onNative&&onNative($message)", null) }
    }

    /** `done`: this answers something the person asked for, and is not just news. */
    private fun tellState(joya: Joya?, done: Boolean = false) = tell(
        JSONObject().put("event", "state").put("done", done).put("joya", joya?.state() ?: JSONObject.NULL)
            .put("wifi", Hub.onWifi).put("joined", Hub.joined).put("known", JSONArray(Hub.known())),
    )

    private fun tellError(text: String) = tell(JSONObject().put("event", "error").put("text", text))

    private var searching = false
    private var missed = 0
    /** A search or a join the person asked for is under way; the routine looks stay out of it. */
    private var waiting = false
    /** Changes on their way: until the last one, what the board says is already old. */
    private val pending = AtomicInteger()

    private fun search() {
        if (searching) return
        searching = true
        Hub.work {
            val joya = try { Hub.find() } finally { main.post { searching = false } }
            if (pending.get() == 0) tellState(joya)
        }
    }

    // One lost answer is normal on a crowded WiFi; two in a row means it left.
    private fun refresh() {
        val joya = Hub.current ?: return search()
        Hub.work {
            try {
                joya.refresh()
                missed = 0
                if (joya === Hub.current && pending.get() == 0) tellState(joya)
            } catch (_: Exception) {
                if (++missed >= 2) {
                    missed = 0
                    main.post { if (!waiting) search() }
                }
            }
        }
    }

    /** Runs `job` on the worker while the page waits; it returns the Joya, or null after saying what went wrong. */
    private fun answer(job: () -> Joya?) {
        waiting = true
        Hub.work {
            var joya: Joya? = null
            try {
                joya = job()
            } catch (_: Exception) {
                tellError("Algo salió mal. Probá de nuevo.")
            } finally {
                main.post { waiting = false }
                tellState(joya ?: Hub.current, done = true)
            }
        }
    }

    private fun join(name: String?) {
        waiting = true
        Hub.work {
            // Already on its WiFi: nothing to ask Android for.
            val here = if (name != null && Hub.current?.name == name) Hub.find(name) else null
            main.post {
                if (isDestroyed) return@post
                if (here != null) {
                    waiting = false
                    return@post tellState(here, done = true)
                }
                Hub.join(name) { ok -> answer { if (ok) joined(name) else null.also { tellError("No me pude conectar.") } } }
            }
        }
    }

    // The board's web server can take a moment after the WiFi is up.
    private fun joined(name: String?): Joya? {
        for (attempt in 1..3) {
            Hub.find(name)?.let { return it }
            Thread.sleep(500)
        }
        tellError("Me conecté, pero la Joya no contesta.")
        return null
    }

    /** Goes back to a warrolight computer seen before, on whatever WiFi the phone is on. */
    private fun findShow(name: String) {
        val leaving = Hub.joined
        Hub.release() // a board's WiFi: the computer is on the usual one
        answer {
            var joya = Hub.find(name)
            for (attempt in 1..3) {
                if (joya != null || !leaving) break
                Thread.sleep(2000) // the phone takes a moment to go back to it
                joya = Hub.find(name)
            }
            if (joya == null) tellError("No encuentro $name. Poné el celu en su WiFi y probá de nuevo.")
            joya
        }
    }

    // --- from the page ----------------------------------------------------------

    inner class Bridge {
        @JavascriptInterface
        fun send(text: String) {
            val m = JSONObject(text)
            main.post { handle(m) }
        }
    }

    private fun handle(m: JSONObject) {
        when (m.getString("do")) {
            "show" -> findShow(m.getString("name"))
            "join" -> join(m.optString("name").ifEmpty { null })
            "scan" -> answer {
                Hub.scanForShow() ?: null.also { tellError("No encontré ninguna computadora con warrolight en este WiFi.") }
            }
            "forget" -> { Hub.forget(m.getString("name")); tellState(Hub.current) }
            "wifi" -> startActivity(Intent(Settings.Panel.ACTION_WIFI))
            "tick" -> page.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            "set" -> set(m.getString("key"), m.getString("value"))
            "remote" -> openRemote()
        }
    }

    /** The last value asked for each key: a slider's older ones are skipped if the WiFi is slow. */
    private val latest = ConcurrentHashMap<String, String>()

    private fun set(key: String, value: String) {
        latest[key] = value
        pending.incrementAndGet()
        Hub.work {
            val joya = Hub.current
            try {
                if (joya == null || (key in SLIDERS && latest[key] != value)) return@work
                val old = joya.name
                joya.set(key, value)
                if (key == "name" && joya.name != old) {
                    Hub.renamed(old, joya.name)
                    // The name is the WiFi's name: the board restarts its WiFi with it.
                    val new = joya.name
                    if (Hub.joined) main.postDelayed({ if (visible) join(new) }, 2500)
                }
                if (key != "drop") Hub.remember(joya)
            } catch (e: Exception) {
                tellError("No llegó el cambio. ¿Seguís cerca?")
            } finally {
                if (pending.decrementAndGet() == 0 && key != "drop") tellState(Hub.current)
            }
        }
    }

    // --- warrolight's own remote ------------------------------------------------

    // The full remote, in a web view of its own without the bridge. A WebView
    // cannot be given a network, so the whole app is tied to the WiFi meanwhile.
    @SuppressLint("SetJavaScriptEnabled")
    private fun openRemote() {
        if (remote != null) return // a second tap
        val joya = Hub.current as? Show ?: return
        val host = splitPort(joya.state().getString("host"), 8080).first
        getSystemService(ConnectivityManager::class.java).bindProcessToNetwork(Hub.currentNetwork)
        remote = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    closeRemote()
                    return true
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.host != host
            }
            loadUrl("http://$host:3000/")
            root.addView(this, ViewGroup.LayoutParams(-1, -1))
        }
    }

    private fun closeRemote() {
        remote?.let { root.removeView(it); it.destroy() }
        remote = null
        getSystemService(ConnectivityManager::class.java).bindProcessToNetwork(null)
    }

    companion object {
        /** Whether the app is on screen: it then keeps the WiFi it joined. */
        var visible = false
            private set
        private val SLIDERS = setOf("bri", "speed")
        private var restarts = 0
    }
}
