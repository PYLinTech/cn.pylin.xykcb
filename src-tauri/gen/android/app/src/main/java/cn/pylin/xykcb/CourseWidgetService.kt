package cn.pylin.xykcb

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService

class CourseWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        CourseRemoteViewsFactory(applicationContext)
}

private class CourseRemoteViewsFactory(
    private val context: Context,
) : RemoteViewsService.RemoteViewsFactory {

    private var slots: List<CourseWidgetSlot> = emptyList()
    private var theme: CourseWidgetThemePair = CourseWidgetThemePair(
        light = CourseWidgetColors.resolve(
            themeMode = ShellPrefs.THEME_LIGHT,
            brandColorHex = ShellPrefs.DEFAULT_BRAND_HEX,
            systemNight = false,
        ),
        dark = CourseWidgetColors.resolve(
            themeMode = ShellPrefs.THEME_DARK,
            brandColorHex = ShellPrefs.DEFAULT_BRAND_HEX,
            systemNight = true,
        ),
        followSystem = true,
        systemNight = false,
    )

    override fun onCreate() {
        reload()
    }

    override fun onDataSetChanged() {
        reload()
    }

    override fun onDestroy() {
        slots = emptyList()
    }

    override fun getCount(): Int = slots.size

    override fun getViewAt(position: Int): RemoteViews {
        val item = slots.getOrNull(position) ?: return loadingView
        return CourseWidgetRenderer.buildSlotItemViews(context, item, theme)
    }

    override fun getLoadingView(): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_course_item)

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long =
        slots.getOrNull(position)?.slot?.toLong() ?: position.toLong()

    override fun hasStableIds(): Boolean = true

    private fun reload() {
        val model = CourseWidgetRenderer.loadModel(context)
        slots = model.slots
        theme = CourseWidgetRenderer.resolveTheme(context, model.appearance)
    }
}
