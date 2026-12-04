package cn.pylin.xykcb

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class CourseWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val appContext = context.applicationContext
        val pending = goAsync()
        widgetExecutor.execute {
            try {
                updateWidgets(appContext, appWidgetManager, appWidgetIds)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val appContext = context.applicationContext
        val pending = goAsync()
        widgetExecutor.execute {
            try {
                updateWidgets(appContext, appWidgetManager, intArrayOf(appWidgetId))
            } finally {
                pending.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action.orEmpty()
        val appContext = context.applicationContext

        when (action) {
            ACTION_PREV_DAY -> handleDayMove(appContext, -1)
            ACTION_NEXT_DAY -> handleDayMove(appContext, 1)

            ACTION_TITLE_CLICK -> {
                if (CourseWidgetStateStore.recordTitleClickAndShouldOpenApp(appContext)) {
                    openMainApp(appContext)
                } else {
                    CourseWidgetStateStore.resetToToday(appContext)
                    enqueueUpdate(appContext, goAsync())
                }
            }

            ACTION_REFRESH,
            in SYSTEM_REFRESH_ACTIONS,
            -> {
                CourseWidgetStateStore.resetToToday(appContext)
                enqueueUpdate(appContext, goAsync())
            }

            else -> super.onReceive(context, intent)
        }
    }

    private fun handleDayMove(appContext: Context, direction: Int) {
        if (CourseDataStore.isPreparedCached()) {
            CourseWidgetStateStore.moveDay(appContext, direction)
            enqueueUpdate(appContext, goAsync())
        } else {
            val pending = goAsync()
            widgetExecutor.execute {
                try {
                    CourseWidgetStateStore.moveDay(appContext, direction)
                    updateDirty.set(true)
                    if (updateRunning.compareAndSet(false, true)) {
                        drainUpdates(appContext)
                    }
                } finally {
                    pending.finish()
                }
            }
        }
    }

    private fun openMainApp(context: Context) {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        runCatching {
            context.startActivity(launchIntent)
        }.onFailure {
            val fallback = context.packageManager.getLaunchIntentForPackage(context.packageName)
            if (fallback != null) {
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                runCatching { context.startActivity(fallback) }
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "cn.pylin.xykcb.ACTION_REFRESH"
        internal const val ACTION_PREV_DAY = "cn.pylin.xykcb.ACTION_WIDGET_PREV_DAY"
        internal const val ACTION_NEXT_DAY = "cn.pylin.xykcb.ACTION_WIDGET_NEXT_DAY"
        internal const val ACTION_TITLE_CLICK = "cn.pylin.xykcb.ACTION_WIDGET_TITLE_CLICK"

        private val widgetExecutor = Executors.newSingleThreadExecutor()
        private val updateDirty = AtomicBoolean(false)
        private val updateRunning = AtomicBoolean(false)

        private val SYSTEM_REFRESH_ACTIONS = setOf(
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED,
        )

        fun refreshAll(context: Context) {
            enqueueUpdate(context.applicationContext, null)
        }

        private fun enqueueUpdate(appContext: Context, pending: PendingResult?) {
            updateDirty.set(true)
            if (updateRunning.compareAndSet(false, true)) {
                widgetExecutor.execute {
                    try {
                        drainUpdates(appContext)
                    } finally {
                        pending?.finish()
                    }
                }
            } else {
                pending?.finish()
            }
        }

        private fun drainUpdates(appContext: Context) {
            try {
                while (updateDirty.getAndSet(false)) {
                    runCatching { updateAllNow(appContext) }
                }
            } finally {
                updateRunning.set(false)
                if (updateDirty.get() && updateRunning.compareAndSet(false, true)) {
                    drainUpdates(appContext)
                }
            }
        }

        internal fun updateAllNow(context: Context) {
            val appContext = context.applicationContext
            val manager = runCatching { AppWidgetManager.getInstance(appContext) }.getOrNull() ?: return
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(appContext, CourseWidgetProvider::class.java))
            }.getOrNull()
            if (ids == null || ids.isEmpty()) return
            updateWidgets(appContext, manager, ids)
        }

        internal fun updateWidgets(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
        ) {
            if (appWidgetIds.isEmpty()) return
            val model = CourseWidgetRenderer.loadModel(context)
            for (widgetId in appWidgetIds) {
                val views = CourseWidgetRenderer.buildWidgetViews(context, widgetId, model)
                appWidgetManager.updateAppWidget(widgetId, views)
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                @Suppress("DEPRECATION")
                appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_list)
            }
        }
    }
}
