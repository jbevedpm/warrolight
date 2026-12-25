package org.joya.control

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Handler
import android.os.Looper
import android.os.PatternMatcher
import android.os.SystemClock
import android.util.Log
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.util.Optional
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Finds the Joya on the phone's WiFi, joins a board's WiFi, remembers Joyas. */
@SuppressLint("StaticFieldLeak") // only ever holds the application context
object Hub {
    private lateinit var app: Context
    private val cm by lazy { app.getSystemService(ConnectivityManager::class.java) }
    private val prefs by lazy { app.getSharedPreferences("joyas", Context.MODE_PRIVATE) }
    private val main = Handler(Looper.getMainLooper())
    private val pool: ExecutorService = Executors.newCachedThreadPool()

    /** One at a time: commands, probes. */
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()

    /** Runs `job` on the worker. A surprise in there is logged, it does not close the app. */
    fun work(job: () -> Unit) = worker.execute {
        try { job() } catch (e: Exception) { Log.w("Joya", "worker", e) }
    }

    @Volatile var current: Joya? = null
        private set
    @Volatile var currentNetwork: Network? = null
        private set

    fun init(context: Context) {
        if (!::app.isInitialized) app = context.applicationContext
    }

    // --- networks -----------------------------------------------------------

    // Every request goes through the WiFi's own sockets, so mobile data can
    // stay on: Android otherwise prefers it over a WiFi without internet.
    @Suppress("DEPRECATION") // the replacement is asynchronous; a widget tap needs the answer now
    private fun wifis(): List<Network> = cm.allNetworks.filter {
        cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    val onWifi: Boolean get() = wifis().isNotEmpty()

    private fun httpFor(network: Network, timeoutMs: Long = 2500): OkHttpClient =
        client(network.socketFactory, object : Dns {
            override fun lookup(hostname: String) = network.getAllByName(hostname).toList()
        }, timeoutMs)

    private fun gateways(link: LinkProperties?) =
        link?.routes.orEmpty().mapNotNull { it.gateway as? Inet4Address }.filter { !it.isAnyLocalAddress }.map { it.hostAddress!! }

    /**
     * The Joya on the WiFi the phone is on, or null. With `name`, only that one.
     * Blocking: call it inside `work`.
     */
    fun find(name: String? = null): Joya? {
        val before = current
        if (before != null && currentNetwork in wifis() && (name == null || before.name == name)) {
            try {
                before.refresh()
                return before
            } catch (_: Exception) {
                // Gone, or on another WiFi by now: look again.
            }
        }
        for (network in wifis()) {
            val link = cm.getLinkProperties(network)
            val http = httpFor(network)
            // The show router hands out the show computer as the DNS server.
            val dns = link?.dnsServers.orEmpty().filterIsInstance<Inet4Address>()
                .filter { it.isSiteLocalAddress }.map { it.hostAddress!! }
            val probes = (gateways(link) + listOf("4.3.2.1", "192.168.4.1")).distinct()
                .map { host -> Callable<Joya?> { Board.probe(http, host) } } +
                (dns + savedShows() + listOf("192.168.0.100", "joya.local")).distinct()
                    .map { host -> Callable<Joya?> { Show.probe(http, host) } }
            val pick = firstOf(probes) { name == null || it.name == name }
            if (pick != null) {
                adopt(pick, network)
                return pick
            }
        }
        adopt(null, null)
        return null
    }

    // The first match wins; the ones that answer later are closed.
    private fun firstOf(probes: List<Callable<Joya?>>, wanted: (Joya) -> Boolean): Joya? {
        val answers = LinkedBlockingQueue<Optional<Joya>>()
        val taken = AtomicBoolean(false)
        probes.forEach { probe ->
            pool.execute {
                val joya = try { probe.call() } catch (_: Exception) { null }
                val pick = joya != null && wanted(joya) && taken.compareAndSet(false, true)
                if (!pick) joya?.close()
                answers.add(Optional.ofNullable(if (pick) joya else null))
            }
        }
        repeat(probes.size) {
            val joya = answers.poll(6, TimeUnit.SECONDS) ?: return null
            if (joya.isPresent) return joya.get()
        }
        return null
    }

    private fun adopt(joya: Joya?, network: Network?) {
        if (current !== joya) current?.close()
        current = joya
        currentNetwork = network
        if (joya != null) remember(joya)
    }

    /** Looks for a warrolight computer at every address of the WiFi. Blocking, a few seconds. */
    fun scanForShow(): Joya? {
        for (network in wifis()) {
            val link = cm.getLinkProperties(network) ?: continue
            val own = link.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>().firstOrNull() ?: continue
            if (!own.isSiteLocalAddress) continue
            val prefix = own.hostAddress!!.substringBeforeLast('.')
            val scan = Executors.newFixedThreadPool(48)
            val open = (1..254).map { "$prefix.$it" }.map { host ->
                scan.submit(Callable {
                    try {
                        network.socketFactory.createSocket().use { it.connect(InetSocketAddress(host, 8080), 500) }
                        host
                    } catch (_: Exception) {
                        null
                    }
                })
            }.mapNotNull { it.get() }
            scan.shutdown()
            for (host in open) {
                val show = Show.probe(httpFor(network), host) ?: continue
                adopt(show, network)
                return show
            }
        }
        return null
    }

    // --- joining a board's WiFi ---------------------------------------------

    private var held: ConnectivityManager.NetworkCallback? = null

    /**
     * Joins a board's WiFi for this app only. Without a name Android shows its
     * own list of the "Joya ..." networks around, so the app needs no location
     * permission. The app must be on screen. `done` runs on the main thread.
     */
    fun join(name: String?, done: (Boolean) -> Unit) {
        keep()
        release()
        val specifier = WifiNetworkSpecifier.Builder().apply {
            if (name != null) setSsid(name) else setSsidPattern(PatternMatcher("Joya ", PatternMatcher.PATTERN_PREFIX))
        }.build()
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier).build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var answered = false
            private fun answer(ok: Boolean) {
                if (!answered) {
                    answered = true
                    done(ok)
                }
            }
            override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
                if (link.linkAddresses.any { it.address is Inet4Address }) answer(true) // the board gave an address
            }
            override fun onUnavailable() {
                if (held === this) held = null
                answer(false)
            }
        }
        held = callback
        cm.requestNetwork(request, callback, main, 90_000)
    }

    /** Leaves the WiFi joined with `join`; the phone goes back to its usual one. */
    fun release() {
        held?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        held = null
    }

    // An alarm and not a Handler: Android freezes an app that is off screen, and
    // a frozen app would never give the WiFi back.
    private val alarms by lazy { app.getSystemService(AlarmManager::class.java) }
    private val leave by lazy {
        PendingIntent.getBroadcast(app, 0, Intent(app, LeaveReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
    }

    /** Off screen: stays about five minutes in case of more taps, then gives the phone its usual WiFi back. */
    fun releaseSoon() {
        if (held == null) return
        alarms.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 5 * 60_000, leave)
    }

    fun keep() = alarms.cancel(leave)

    val joined: Boolean get() = held != null

    // --- memory ---------------------------------------------------------------

    fun remember(joya: Joya) {
        val s = joya.state()
        val all = known().filter { it.getString("name") != joya.name }.toMutableList()
        all.add(0, JSONObject().put("name", joya.name).put("kind", joya.kind).put("host", s.optString("host"))
            .put("power", s.optInt("power")).put("auto", s.optInt("auto")).put("effectName", s.optString("effectName")))
        prefs.edit().putString("known", JSONArray(all.take(30)).toString()).apply()
        Widgets.update(app)
    }

    /** Joyas seen before, the latest first. */
    fun known(): List<JSONObject> {
        val a = JSONArray(prefs.getString("known", "[]"))
        return (0 until a.length()).map(a::getJSONObject)
    }

    fun forget(name: String) {
        prefs.edit().putString("known", JSONArray(known().filter { it.getString("name") != name }).toString()).apply()
        Widgets.update(app)
    }

    /** A board has a new name: its old one goes, and its widgets follow it. */
    fun renamed(old: String, new: String) {
        val widgets = prefs.all.filter { it.key.startsWith("widget") && it.value == old }.keys
        prefs.edit().apply { widgets.forEach { putString(it, new) } }.apply()
        forget(old)
    }

    private fun savedShows() = known().filter { it.getString("kind") == "show" }.map { it.getString("host") }

    /** The Joya a widget is tied to, or null for "the one at hand". */
    fun widgetTarget(id: Int): String? = prefs.getString("widget$id", null)
    fun setWidgetTarget(id: Int, name: String?) = prefs.edit().putString("widget$id", name).apply()
}

/** The alarm set by Hub.releaseSoon. */
class LeaveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Hub.init(context)
        if (!MainActivity.visible) Hub.release()
    }
}
