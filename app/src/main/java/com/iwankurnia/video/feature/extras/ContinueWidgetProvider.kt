package com.iwankurnia.video.feature.extras

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Shared by both sizes: draw when added or when the launcher asks. */
abstract class BaseContinueWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        scope.launch {
            try {
                ContinueWidgets.draw(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

/** Continue watching, 4x2. */
class ContinueWidgetProvider : BaseContinueWidgetProvider()

/** Continue watching, 4x1 pill. */
class ContinueSmallWidgetProvider : BaseContinueWidgetProvider()
