package org.joya.control

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle

/** Picks which Joya a widget controls. */
class WidgetConfigActivity : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Hub.init(this)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(RESULT_CANCELED, result)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        val names = Hub.known().map { it.getString("name") }.sorted()
        val labels = listOf("La que esté conectada") + names
        AlertDialog.Builder(this)
            .setTitle("¿Qué Joya maneja este widget?")
            .setSingleChoiceItems(labels.toTypedArray(), names.indexOf(Hub.widgetTarget(id) ?: "") + 1) { dialog, which ->
                Hub.setWidgetTarget(id, names.getOrNull(which - 1))
                Widgets.update(this)
                setResult(RESULT_OK, result)
                dialog.dismiss()
            }
            .setOnDismissListener { finish() }
            .show()
    }
}
