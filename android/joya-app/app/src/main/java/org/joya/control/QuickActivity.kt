package org.joya.control

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/** A widget tap: finds the Joya (joining its WiFi if needed), does it, goes away. */
class QuickActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var card: TextView
    private var tap = 0

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Hub.init(this)
        val dp = resources.displayMetrics.density
        card = TextView(this).apply {
            setBackgroundResource(R.drawable.w_bg)
            setTextColor(getColor(R.color.fg))
            textSize = 15f
            val p = (18 * dp).toInt()
            setPadding(p, p, p, p)
            visibility = View.GONE
        }
        setContentView(FrameLayout(this).apply {
            setOnClickListener { finish() }
            addView(card, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply {
                val m = (24 * dp).toInt()
                setMargins(m, m, m, m)
            })
        })
        run(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        run(intent)
    }

    private fun run(intent: Intent) {
        val path = intent.data?.pathSegments ?: return finish()
        val id = path.getOrNull(0)?.toIntOrNull() ?: return finish()
        val action = Action.entries.firstOrNull { it.name == path.getOrNull(1) } ?: return finish()
        val mine = ++tap
        val fixed = Hub.widgetTarget(id)
        val last = Hub.known().firstOrNull { fixed == null || it.getString("name") == fixed }
        val label = fixed ?: last?.getString("name") ?: "la Joya"
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ say("Buscando $label…") }, 700)
        Hub.worker.execute {
            val joya = Hub.find(fixed)
            if (joya != null) return@execute act(joya, action, mine)
            main.post {
                if (mine != tap || isFinishing) return@post
                if (last == null || last.getString("kind") == "show") {
                    return@post fail("No encuentro $label. Fijate que el celu esté en su WiFi.")
                }
                say("Conectando con ${last.getString("name")}…")
                Hub.join(last.getString("name")) { ok ->
                    if (mine != tap) return@join
                    if (!ok) return@join fail("No pude conectar con ${last.getString("name")}. ¿Está prendida y cerca?")
                    Hub.worker.execute {
                        val found = Hub.find(last.getString("name"))
                        if (found != null) act(found, action, mine)
                        else main.post { fail("${last.getString("name")} no contesta.") }
                    }
                }
            }
        }
    }

    private fun act(joya: Joya, action: Action, mine: Int) {
        try {
            joya.act(action)
            Hub.remember(joya)
            main.post { if (mine == tap) finish() }
        } catch (e: Exception) {
            main.post { if (mine == tap) fail(e.message ?: "No se pudo.") }
        }
    }

    private fun say(text: String) {
        card.text = text
        card.visibility = View.VISIBLE
    }

    private fun fail(text: String) {
        main.removeCallbacksAndMessages(null)
        say(text)
        main.postDelayed({ finish() }, 3500)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (!MainActivity.open) Hub.releaseSoon()
        super.onDestroy()
    }
}
