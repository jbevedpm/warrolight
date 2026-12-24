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
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject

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
    private var visible = false

    private var polls = 0
    private val poll = object : Runnable {
        override fun run() {
            // With nothing connected, look around less often.
            if (Hub.current != null || polls++ % 4 == 0) refresh()
            if (visible) main.postDelayed(this, 2000)
        }
    }

    private val wifiWatch = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { main.post { search() } }
        override fun onLost(network: Network) { main.post { search() } }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Hub.init(this)
        open = true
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
        super.onStop()
    }

    override fun onDestroy() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wifiWatch)
        main.removeCallbacksAndMessages(null)
        closeRemote()
        page.destroy()
        open = false
        if (isFinishing) Hub.release()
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

    private fun tellState(joya: Joya?) = tell(
        JSONObject().put("event", "state").put("joya", joya?.state() ?: JSONObject.NULL)
            .put("wifi", Hub.onWifi).put("joined", Hub.joined).put("known", JSONArray(Hub.known())),
    )

    private fun tellError(text: String) = tell(JSONObject().put("event", "error").put("text", text))

    private var searching = false
    private var missed = 0

    private fun search() {
        if (searching) return
        searching = true
        Hub.worker.execute {
            val joya = try { Hub.find() } finally { main.post { searching = false } }
            tellState(joya)
        }
    }

    // One lost answer is normal on a crowded WiFi; two in a row means it left.
    private fun refresh() {
        val joya = Hub.current ?: return search()
        Hub.worker.execute {
            try {
                joya.refresh()
                missed = 0
                if (joya === Hub.current) tellState(joya)
            } catch (_: Exception) {
                if (++missed >= 2) {
                    missed = 0
                    main.post { search() }
                }
            }
        }
    }

    private fun join(name: String?) = Hub.join(name) { ok ->
        Hub.worker.execute {
            // The board's web server can take a moment after the WiFi is up.
            var joya: Joya? = null
            if (ok) for (attempt in 1..3) {
                joya = Hub.find(name)
                if (joya != null) break
                Thread.sleep(500)
            }
            if (joya == null) tellError(if (ok) "Me conecté, pero la Joya no contesta." else "No me pude conectar.")
            tellState(joya)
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
            "search" -> search()
            "join" -> join(m.optString("name").ifEmpty { null })
            "leave" -> { Hub.release(); search() }
            "scan" -> Hub.worker.execute {
                val joya = Hub.scanForShow()
                if (joya == null) tellError("No encontré ninguna computadora con warrolight en este WiFi.")
                tellState(joya ?: Hub.current)
            }
            "forget" -> { Hub.forget(m.getString("name")); tellState(Hub.current) }
            "wifi" -> startActivity(Intent(Settings.Panel.ACTION_WIFI))
            "tick" -> page.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            "set" -> set(m.getString("key"), m.getString("value"))
            "remote" -> openRemote()
        }
    }

    private fun set(key: String, value: String) = Hub.worker.execute {
        val joya = Hub.current ?: return@execute tellState(null)
        try {
            joya.set(key, value)
            Hub.remember(joya)
            tellState(joya)
            // The name is the WiFi's name: the board restarts its WiFi with it.
            if (key == "name" && Hub.joined) main.postDelayed({ join(value) }, 2500)
        } catch (e: Exception) {
            tellError("No llegó el cambio. ¿Seguís cerca?")
        }
    }

    // --- warrolight's own remote ------------------------------------------------

    // The full remote, in a web view of its own without the bridge. A WebView
    // cannot be given a network, so the whole app is tied to the WiFi meanwhile.
    @SuppressLint("SetJavaScriptEnabled")
    private fun openRemote() {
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
        /** Whether the app is open, on screen or behind: it then owns the WiFi it joined. */
        var open = false
            private set
        private var restarts = 0
    }
}
