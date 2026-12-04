package cn.pylin.xykcb

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.widget.RemoteViews
import androidx.core.content.edit
import androidx.core.net.toUri
import java.util.Calendar
import kotlin.math.roundToInt

data class CourseWidgetViewState(
    val currentDay: Int,
    val currentWeekOffset: Int,
)

internal data class CourseWidgetSlot(
    val slot: Int,
    val primary: Course?,
    val conflictCount: Int,
)

internal data class CourseWidgetModel(
    val weekText: String,
    val dateText: String,
    val slots: List<CourseWidgetSlot>,
    val appearance: AppearanceState,
    val isRtl: Boolean,
)

data class CourseWidgetPalette(
    val isDark: Boolean,
    val surfaceArgb: Int,
    val headerArgb: Int,
    val headerTextColor: Int,
    val textPrimary: Int,
    val textSecondary: Int,
)

internal data class CourseWidgetThemePair(
    val light: CourseWidgetPalette,
    val dark: CourseWidgetPalette,
    val followSystem: Boolean,
    val systemNight: Boolean,
) {
    val active: CourseWidgetPalette
        get() = if (followSystem) {
            if (systemNight) dark else light
        } else {
            light
        }
}

object CourseWidgetNavigation {
    fun moveDay(
        currentDay: Int,
        currentWeekOffset: Int,
        direction: Int,
        showWeekend: Boolean,
        baseWeek: Int,
        totalWeeks: Int,
    ): CourseWidgetViewState {
        var nextDay = currentDay.coerceIn(1, 7)
        var nextOffset = currentWeekOffset
        if (direction > 0) {
            if (nextDay == 7 || (!showWeekend && nextDay >= 5)) {
                if (baseWeek + nextOffset < totalWeeks) {
                    nextOffset++
                    nextDay = 1
                }
            } else {
                nextDay++
            }
        } else if (!showWeekend && nextDay >= 6) {
            nextDay = 5
        } else if (nextDay == 1) {
            if (baseWeek + nextOffset > 1) {
                nextOffset--
                nextDay = if (showWeekend) 7 else 5
            }
        } else {
            nextDay--
        }
        return CourseWidgetViewState(currentDay = nextDay, currentWeekOffset = nextOffset)
    }
}

object CourseWidgetClickLogic {
    const val DOUBLE_CLICK_INTERVAL_MS = 500L

    fun isDoubleClick(lastClickMs: Long, nowMs: Long): Boolean =
        lastClickMs > 0L && nowMs >= lastClickMs && (nowMs - lastClickMs) < DOUBLE_CLICK_INTERVAL_MS
}

object CourseWidgetColors {
    private const val DEFAULT_BRAND_RGB = 0x34C759
    private const val DARK_SURFACE_ALPHA = 0x4D
    private const val LIGHT_SURFACE_ALPHA = 0xBF
    private const val HEADER_ALPHA = 0xB3

    fun parseHexColorInt(hex: String, fallback: Int = (0xFF000000L or DEFAULT_BRAND_RGB.toLong()).toInt()): Int {
        val clean = hex.trim().removePrefix("#")
        if (clean.length != 6) return fallback
        val value = clean.toLongOrNull(16) ?: return fallback
        return (0xFF000000L or value).toInt()
    }

    fun blendRgb(fgRgb: Int, bgRgb: Int, fgRatio: Float): Int {
        val ratio = fgRatio.coerceIn(0f, 1f)
        val inv = 1f - ratio
        val r = (((fgRgb shr 16) and 0xFF) * ratio + ((bgRgb shr 16) and 0xFF) * inv).roundToInt().coerceIn(0, 255)
        val g = (((fgRgb shr 8) and 0xFF) * ratio + ((bgRgb shr 8) and 0xFF) * inv).roundToInt().coerceIn(0, 255)
        val b = ((fgRgb and 0xFF) * ratio + (bgRgb and 0xFF) * inv).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun withAlpha(rgb: Int, alpha: Int): Int =
        ((alpha.coerceIn(0, 255)) shl 24) or (rgb and 0x00FFFFFF)

    private fun headerForeground(headerRgb: Int): Int {
        val r = (headerRgb shr 16) and 0xFF
        val g = (headerRgb shr 8) and 0xFF
        val b = headerRgb and 0xFF
        val luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
        return if (luminance > 0.68) 0xFF111827.toInt() else 0xFFFFFFFF.toInt()
    }

    fun resolve(themeMode: String, brandColorHex: String, systemNight: Boolean): CourseWidgetPalette {
        val isDark = when (themeMode) {
            ShellPrefs.THEME_DARK -> true
            ShellPrefs.THEME_LIGHT -> false
            else -> systemNight
        }
        val brandRgb = parseHexColorInt(brandColorHex) and 0x00FFFFFF
        val headerRgb = if (isDark) {
            blendRgb(brandRgb, 0x0E1117, 0.84f) and 0x00FFFFFF
        } else {
            brandRgb
        }
        val headerTextColor = headerForeground(headerRgb)

        return if (isDark) {
            CourseWidgetPalette(
                isDark = true,
                surfaceArgb = withAlpha(0x000000, DARK_SURFACE_ALPHA),
                headerArgb = withAlpha(headerRgb, HEADER_ALPHA),
                headerTextColor = headerTextColor,
                textPrimary = 0xFFFFFFFF.toInt(),
                textSecondary = 0xD9FFFFFF.toInt(),
            )
        } else {
            CourseWidgetPalette(
                isDark = false,
                surfaceArgb = withAlpha(0xFFFFFF, LIGHT_SURFACE_ALPHA),
                headerArgb = withAlpha(headerRgb, HEADER_ALPHA),
                headerTextColor = headerTextColor,
                textPrimary = 0xFF111827.toInt(),
                textSecondary = 0xD9111827.toInt(),
            )
        }
    }
}

object CourseWidgetStateStore {
    private const val PREFS_NAME = "CourseWidgetPrefs"
    private const val KEY_DAY = "currentDay"
    private const val KEY_WEEK_OFFSET = "currentWeekOffset"
    private const val KEY_LAST_DATE = "lastDateKey"
    private const val KEY_LAST_TITLE_CLICK = "last_title_click"

    private val stateLock = Any()

    @Volatile
    private var cachedDateKey: String? = null

    @Volatile
    private var cachedState: CourseWidgetViewState? = null

    fun todayDayOfWeek(calendar: Calendar = Calendar.getInstance()): Int {
        val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK)
        return (dayOfWeek + 5) % 7 + 1
    }

    fun readState(context: Context): CourseWidgetViewState {
        val now = Calendar.getInstance()
        val todayKey = CourseNotificationPlanner.dateKey(now)
        synchronized(stateLock) {
            if (cachedDateKey == todayKey) {
                cachedState?.let { return it }
            }
            val p = prefs(context)
            val savedDate = p.getString(KEY_LAST_DATE, null)
            val resolved = if (savedDate != todayKey) {
                val today = todayDayOfWeek(now)
                p.edit {
                    putString(KEY_LAST_DATE, todayKey)
                    putInt(KEY_DAY, today)
                    putInt(KEY_WEEK_OFFSET, 0)
                }
                CourseWidgetViewState(currentDay = today, currentWeekOffset = 0)
            } else {
                val day = p.getInt(KEY_DAY, todayDayOfWeek(now)).coerceIn(1, 7)
                val offset = p.getInt(KEY_WEEK_OFFSET, 0)
                CourseWidgetViewState(currentDay = day, currentWeekOffset = offset)
            }
            cachedDateKey = todayKey
            cachedState = resolved
            return resolved
        }
    }

    fun resetToToday(context: Context) {
        val now = Calendar.getInstance()
        val today = todayDayOfWeek(now)
        val todayKey = CourseNotificationPlanner.dateKey(now)
        val next = CourseWidgetViewState(currentDay = today, currentWeekOffset = 0)
        synchronized(stateLock) {
            cachedDateKey = todayKey
            cachedState = next
            prefs(context).edit {
                putString(KEY_LAST_DATE, todayKey)
                putInt(KEY_DAY, today)
                putInt(KEY_WEEK_OFFSET, 0)
            }
        }
    }

    fun moveDay(context: Context, direction: Int) {
        val schedule = CourseDataManager.prepare(context)
        val now = Calendar.getInstance()
        val todayKey = CourseNotificationPlanner.dateKey(now)
        val todayStr = CourseScheduleEngine.formatDateStr(now)
        val baseWeek = schedule.getCurrentWeek(todayStr)
        val totalWeeks = schedule.getTotalWeeks(todayStr)
        synchronized(stateLock) {
            val current = readState(context)
            val next = CourseWidgetNavigation.moveDay(
                currentDay = current.currentDay,
                currentWeekOffset = current.currentWeekOffset,
                direction = direction,
                showWeekend = schedule.weekendEnabled,
                baseWeek = baseWeek,
                totalWeeks = totalWeeks,
            )
            cachedDateKey = todayKey
            cachedState = next
            prefs(context).edit {
                putString(KEY_LAST_DATE, todayKey)
                putInt(KEY_DAY, next.currentDay)
                putInt(KEY_WEEK_OFFSET, next.currentWeekOffset)
            }
        }
    }

    fun recordTitleClickAndShouldOpenApp(context: Context): Boolean {
        val now = System.currentTimeMillis()
        val p = prefs(context)
        val lastClick = p.getLong(KEY_LAST_TITLE_CLICK, 0L)
        return if (CourseWidgetClickLogic.isDoubleClick(lastClick, now)) {
            p.edit { remove(KEY_LAST_TITLE_CLICK) }
            true
        } else {
            p.edit { putLong(KEY_LAST_TITLE_CLICK, now) }
            false
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}

internal object CourseWidgetRenderer {
    private const val REQ_PREV_DAY = 101
    private const val REQ_NEXT_DAY = 102
    private const val REQ_TITLE_CLICK = 103

    private data class WidgetStrings(
        val lang: String,
        val weekFormat: String,
        val todayFormat: String,
        val weekdays: Array<String>,
    )

    @Volatile
    private var cachedStrings: WidgetStrings? = null
    private val stringsLock = Any()
    private val pendingIntentCache = HashMap<String, PendingIntent>(4)

    fun loadModel(context: Context): CourseWidgetModel {
        ShellPrefs.ensureInitialized(context)
        val state = CourseWidgetStateStore.readState(context)
        val schedule = CourseDataManager.prepare(context)
        val now = Calendar.getInstance()
        val todayStr = CourseScheduleEngine.formatDateStr(now)

        val currentWeek = schedule.getCurrentWeek(todayStr)
        val totalWeeks = schedule.getTotalWeeks(todayStr)
        val displayWeek = (currentWeek + state.currentWeekOffset).coerceIn(1, totalWeeks)
        val largeSection = schedule.largeSectionEnabled
        val periodCount = schedule.getDailyPeriodCount(todayStr)
        val weeklyCourses = schedule.getWeeklyCourses(todayStr)

        val appearance = ShellPrefs.appearance.value
        val strings = resolveStrings(context, appearance.language)
        val days = strings.weekdays
        val dayLabel = days[(state.currentDay - 1 + days.size) % days.size]
        val weekText = String.format(strings.weekFormat, displayWeek, dayLabel)
        val dateText = formatDisplayDate(strings, state.currentDay, state.currentWeekOffset, now)

        val dayCourses = weeklyCourses.getOrNull(state.currentDay - 1).orEmpty()
        val slots = (1..periodCount).map { displaySlot ->
            val matched = dayCourses.filter { course ->
                val matchesSlot = if (largeSection) {
                    course.isInTimeSlot(state.currentDay, displaySlot)
                } else {
                    course.isInSection(state.currentDay, displaySlot)
                }
                course.isInWeek(displayWeek) && matchesSlot
            }
            CourseWidgetSlot(
                slot = displaySlot,
                primary = matched.firstOrNull(),
                conflictCount = matched.size,
            )
        }
        val isRtl = ShellPrefs.isRtl(appearance.language)

        return CourseWidgetModel(
            weekText = weekText,
            dateText = dateText,
            slots = slots,
            appearance = appearance,
            isRtl = isRtl,
        )
    }

    private fun resolveStrings(context: Context, lang: String): WidgetStrings {
        cachedStrings?.let { if (it.lang == lang) return it }
        return synchronized(stringsLock) {
            cachedStrings?.let { if (it.lang == lang) return@synchronized it }
            val localized = ShellPrefs.localizedContext(context)
            val res = localized.resources
            WidgetStrings(
                lang = lang,
                weekFormat = res.getString(R.string.widget_week_format),
                todayFormat = res.getString(R.string.widget_today_format),
                weekdays = res.getStringArray(R.array.widget_weekdays),
            ).also { cachedStrings = it }
        }
    }

    fun resolveTheme(context: Context, appearance: AppearanceState): CourseWidgetThemePair {
        val systemNight = (
            context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            ) == Configuration.UI_MODE_NIGHT_YES
        val followSystem = appearance.themeMode == ShellPrefs.THEME_SYSTEM
        return if (followSystem) {
            CourseWidgetThemePair(
                light = CourseWidgetColors.resolve(ShellPrefs.THEME_LIGHT, appearance.brandColorHex, systemNight),
                dark = CourseWidgetColors.resolve(ShellPrefs.THEME_DARK, appearance.brandColorHex, systemNight),
                followSystem = true,
                systemNight = systemNight,
            )
        } else {
            val fixed = CourseWidgetColors.resolve(appearance.themeMode, appearance.brandColorHex, systemNight)
            CourseWidgetThemePair(
                light = fixed,
                dark = fixed,
                followSystem = false,
                systemNight = systemNight,
            )
        }
    }

    fun buildWidgetViews(
        context: Context,
        appWidgetId: Int,
        model: CourseWidgetModel = loadModel(context),
    ): RemoteViews {
        val theme = resolveTheme(context, model.appearance)
        val views = RemoteViews(context.packageName, R.layout.widget_course_layout)

        applyThemedBackground(views, R.id.widget_header, theme) { headerArgb }
        applyThemedBackground(views, R.id.widget_body, theme) { surfaceArgb }

        applyThemedTextColor(views, R.id.widget_lastday, theme) { headerTextColor }
        applyThemedTextColor(views, R.id.widget_nextday, theme) { headerTextColor }
        applyThemedTextColor(views, R.id.widget_date_text, theme) { headerTextColor }
        applyThemedTextColor(views, R.id.widget_week_text, theme) { headerTextColor }

        views.setTextViewText(R.id.widget_date_text, model.dateText)
        views.setTextViewText(R.id.widget_week_text, model.weekText)

        views.setOnClickPendingIntent(
            R.id.widget_lastday,
            actionPendingIntent(
                context = context,
                action = if (model.isRtl) CourseWidgetProvider.ACTION_NEXT_DAY else CourseWidgetProvider.ACTION_PREV_DAY,
                requestCode = REQ_PREV_DAY,
            ),
        )
        views.setOnClickPendingIntent(
            R.id.widget_nextday,
            actionPendingIntent(
                context = context,
                action = if (model.isRtl) CourseWidgetProvider.ACTION_PREV_DAY else CourseWidgetProvider.ACTION_NEXT_DAY,
                requestCode = REQ_NEXT_DAY,
            ),
        )
        views.setOnClickPendingIntent(
            R.id.widget_date_container,
            actionPendingIntent(
                context = context,
                action = CourseWidgetProvider.ACTION_TITLE_CLICK,
                requestCode = REQ_TITLE_CLICK,
            ),
        )

        bindCollection(context, appWidgetId, views, model, theme)
        return views
    }

    fun buildSlotItemViews(
        context: Context,
        item: CourseWidgetSlot,
        theme: CourseWidgetThemePair,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_course_item)
        views.setTextViewText(R.id.widget_period_text, item.slot.toString())
        applyThemedTextColor(views, R.id.widget_period_text, theme) { textPrimary }

        val course = item.primary
        if (course != null) {
            val rawName = course.courseName.trim()
            val titleText = if (rawName.isNotEmpty() && item.conflictCount > 1) {
                "$rawName (+${item.conflictCount - 1})"
            } else {
                rawName
            }
            val metaText = listOf(
                CourseScheduleEngine.processLocation(course.location),
                course.teacher.trim(),
            ).filter { it.isNotEmpty() }.joinToString(" · ")

            views.setTextViewText(R.id.widget_course_name, titleText)
            views.setTextViewText(R.id.widget_course_meta, metaText)
        } else {
            views.setTextViewText(R.id.widget_course_name, "")
            views.setTextViewText(R.id.widget_course_meta, "")
        }

        applyThemedTextColor(views, R.id.widget_course_name, theme) { textPrimary }
        applyThemedTextColor(views, R.id.widget_course_meta, theme) { textSecondary }
        return views
    }

    private fun bindCollection(
        context: Context,
        appWidgetId: Int,
        views: RemoteViews,
        model: CourseWidgetModel,
        theme: CourseWidgetThemePair,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val builder = RemoteViews.RemoteCollectionItems.Builder()
                .setHasStableIds(true)
                .setViewTypeCount(1)
            model.slots.forEach { slot ->
                builder.addItem(
                    slot.slot.toLong(),
                    buildSlotItemViews(context = context, item = slot, theme = theme),
                )
            }
            views.setRemoteAdapter(R.id.widget_list, builder.build())
        } else {
            val serviceIntent = Intent(context, CourseWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = toUri(Intent.URI_INTENT_SCHEME).toUri()
            }
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(R.id.widget_list, serviceIntent)
        }
    }

    private inline fun applyThemedBackground(
        views: RemoteViews,
        viewId: Int,
        theme: CourseWidgetThemePair,
        selector: CourseWidgetPalette.() -> Int,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val lightColor = if (theme.followSystem) theme.light.selector() else theme.active.selector()
            val darkColor = if (theme.followSystem) theme.dark.selector() else theme.active.selector()
            views.setColorInt(viewId, "setBackgroundColor", lightColor, darkColor)
        } else {
            views.setInt(viewId, "setBackgroundColor", theme.active.selector())
        }
    }

    private inline fun applyThemedTextColor(
        views: RemoteViews,
        viewId: Int,
        theme: CourseWidgetThemePair,
        selector: CourseWidgetPalette.() -> Int,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val lightColor = if (theme.followSystem) theme.light.selector() else theme.active.selector()
            val darkColor = if (theme.followSystem) theme.dark.selector() else theme.active.selector()
            views.setColorInt(viewId, "setTextColor", lightColor, darkColor)
        } else {
            views.setTextColor(viewId, theme.active.selector())
        }
    }

    private fun actionPendingIntent(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent {
        val key = "$action#$requestCode"
        synchronized(pendingIntentCache) {
            pendingIntentCache[key]?.let { return it }
            val intent = Intent(context.applicationContext, CourseWidgetProvider::class.java).apply {
                this.action = action
            }
            return PendingIntent.getBroadcast(
                context.applicationContext,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ).also { pendingIntentCache[key] = it }
        }
    }

    private fun formatDisplayDate(
        strings: WidgetStrings,
        currentDay: Int,
        weekOffset: Int,
        now: Calendar = Calendar.getInstance(),
    ): String {
        val today = CourseWidgetStateStore.todayDayOfWeek(now)
        val cal = (now.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, currentDay - today + weekOffset * 7)
        }
        val date = "${cal.get(Calendar.MONTH) + 1}.${cal.get(Calendar.DAY_OF_MONTH)}"
        if (currentDay == today && weekOffset == 0) {
            return String.format(strings.todayFormat, date)
        }
        return date
    }
}
