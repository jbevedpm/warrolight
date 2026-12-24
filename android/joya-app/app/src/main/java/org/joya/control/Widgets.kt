package org.joya.control

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.SizeF
import android.widget.RemoteViews

open class JoyaWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        Hub.init(context)
        Widgets.update(context)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        Hub.init(context)
        ids.forEach { Hub.setWidgetTarget(it, null) }
    }
}

class JoyaMiniWidget : JoyaWidget()

object Widgets {
    private val buttons = mapOf(
        R.id.power to Action.POWER, R.id.prev to Action.PREV, R.id.next to Action.NEXT,
        R.id.dim to Action.DIMMER, R.id.bright to Action.BRIGHTER, R.id.extra to Action.EXTRA,
    )

    fun update(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        for ((provider, layout) in listOf(
            JoyaWidget::class.java to R.layout.widget_full,
            JoyaMiniWidget::class.java to R.layout.widget_mini,
        )) {
            manager.getAppWidgetIds(ComponentName(context, provider)).forEach { id ->
                val views = views(context, id, layout)
                // Tall enough for two rows of buttons: bigger ones, easier to hit in the dark.
                val best = if (layout == R.layout.widget_full && Build.VERSION.SDK_INT >= 31) RemoteViews(mapOf(
                    SizeF(180f, 60f) to views,
                    SizeF(180f, 150f) to views(context, id, R.layout.widget_tall),
                )) else views
                manager.updateAppWidget(id, best)
            }
        }
    }

    private fun views(context: Context, id: Int, layout: Int): RemoteViews {
        val full = layout != R.layout.widget_mini
        val target = Hub.widgetTarget(id)
        val known = Hub.known()
        val joya = if (target != null) known.firstOrNull { it.getString("name") == target } else known.firstOrNull()
        return RemoteViews(context.packageName, layout).apply {
            setTextViewText(R.id.name, joya?.getString("name") ?: target ?: "Joya")
            val on = joya == null || joya.optInt("power") != 0
            val show = joya?.optString("kind") == "show"
            paint(R.id.power, joya != null && on)
            if (full) {
                setTextViewText(R.id.status, when {
                    joya == null -> "Tocá para buscar una Joya"
                    !on -> "Apagada"
                    joya.optInt("auto") != 0 -> "Automático"
                    else -> joya.optString("effectName")
                })
                setImageViewResource(R.id.extra, if (show) R.drawable.ic_drop else R.drawable.ic_auto)
                paint(R.id.extra, !show && on && joya?.optInt("auto") == 1)
                setOnClickPendingIntent(R.id.open, open(context))
            } else {
                setOnClickPendingIntent(R.id.name, open(context))
            }
            for ((view, action) in buttons) {
                if (!full && action != Action.POWER && action != Action.NEXT) continue
                setOnClickPendingIntent(view, if (joya == null) open(context) else tap(context, id, action))
            }
        }
    }

    private fun RemoteViews.paint(view: Int, on: Boolean) {
        setInt(view, "setBackgroundResource", if (on) R.drawable.w_on else R.drawable.w_btn)
        setInt(view, "setColorFilter", if (on) 0xFF0C0C0C.toInt() else 0xFFEDEDED.toInt())
    }

    private fun open(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    // An activity, not a broadcast: only something on screen may ask Android to
    // join the Joya's WiFi. It stays invisible when the phone is already on it.
    private fun tap(context: Context, id: Int, action: Action) = PendingIntent.getActivity(
        context, 0,
        Intent(context, QuickActivity::class.java).setData(Uri.parse("joya://widget/$id/${action.name}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
