package cn.pylin.xykcb

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.pylin.xykcb.ui.AppSettingsScreen
import cn.pylin.xykcb.ui.components.AppToastController
import cn.pylin.xykcb.ui.components.AppToastHost
import cn.pylin.xykcb.ui.components.AppToastTone
import cn.pylin.xykcb.ui.components.UpdateDialogHost
import cn.pylin.xykcb.ui.theme.XykcbTheme

class AppSettingsActivity : ComponentActivity() {

    private val toastController = AppToastController()
    private lateinit var updateManager: UpdateManager

    private var remindBeforeMinutes by mutableIntStateOf(15)
    private var dailyHour by mutableIntStateOf(22)
    private var dailyMinute by mutableIntStateOf(0)
    private var notificationsAllowed by mutableStateOf(true)
    private var showWidgetGuideDialog by mutableStateOf(false)

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsAllowed = ShellStatus.notificationsAllowed(this)
            if (granted) {
                val appContext = applicationContext
                ShellExecutors.io.execute {
                    CourseNotificationManager.refreshSchedules(appContext, emitDueNow = true)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        ShellPrefs.ensureInitialized(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        updateManager = UpdateManager(this) { text, tone -> toastController.show(text, tone) }
        syncReminderState()

        val versionName = ShellStatus.currentVersionName(this)
        val versionCode = ShellStatus.currentVersionCode(this)

        setContent {
            val appearance by ShellPrefs.appearance.collectAsStateWithLifecycle()
            val updateState by updateManager.uiState.collectAsStateWithLifecycle()

            val isDark = when (appearance.themeMode) {
                ShellPrefs.THEME_DARK -> true
                ShellPrefs.THEME_LIGHT -> false
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(isDark) {
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }

            XykcbTheme(appearance = appearance) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AppSettingsScreen(
                        remindBeforeMinutes = remindBeforeMinutes,
                        dailyHour = dailyHour,
                        dailyMinute = dailyMinute,
                        notificationsAllowed = notificationsAllowed,
                        showWidgetGuideDialog = showWidgetGuideDialog,
                        versionName = versionName,
                        versionCode = versionCode,
                        updateState = updateState,
                        onBack = { finish() },
                        onOpenNotificationPermission = { openOrRequestNotificationPermission() },
                        onDismissWidgetGuideDialog = { showWidgetGuideDialog = false },
                        onConfirmWidgetGuideDialog = {
                            showWidgetGuideDialog = false
                            requestPinCourseWidget()
                        },
                        onRemindBeforeCommit = { minutes -> updateRemindBefore(minutes) },
                        onDailyTimeCommit = { hour, minute -> updateDailyTime(hour, minute) },
                        onCheckUpdate = { updateManager.checkForUpdates(manual = true) },
                        onAddWidget = { showWidgetGuideDialog = true },
                    )

                    UpdateDialogHost(state = updateState, manager = updateManager)
                    AppToastHost(controller = toastController)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        syncReminderState()
        updateManager.refreshInstallPermissionState()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncReminderState()
    }

    override fun onDestroy() {
        updateManager.release()
        super.onDestroy()
    }

    private fun syncReminderState() {
        remindBeforeMinutes = CourseNotificationManager.getClassReminderBeforeMinutes(this)
        dailyHour = CourseNotificationManager.getDailyReminderHour(this)
        dailyMinute = CourseNotificationManager.getDailyReminderMinute(this)
        val allowedNow = ShellStatus.notificationsAllowed(this)
        if (!notificationsAllowed && allowedNow) {
            val appContext = applicationContext
            ShellExecutors.io.execute {
                CourseNotificationManager.refreshSchedules(appContext, emitDueNow = true)
            }
        }
        notificationsAllowed = allowedNow
    }

    private fun updateRemindBefore(minutes: Int) {
        val snapped = (minutes / CourseNotificationManager.REMIND_BEFORE_STEP_MINUTES) *
            CourseNotificationManager.REMIND_BEFORE_STEP_MINUTES
        val safe = snapped.coerceIn(
            CourseNotificationManager.MIN_REMIND_BEFORE_MINUTES,
            CourseNotificationManager.MAX_REMIND_BEFORE_MINUTES,
        )
        remindBeforeMinutes = safe
        requestNotificationPermissionIfPossible()
        val appContext = applicationContext
        ShellExecutors.io.execute {
            CourseNotificationManager.setClassReminderBeforeMinutes(appContext, safe)
        }
    }

    private fun updateDailyTime(hour: Int, minute: Int) {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        dailyHour = safeHour
        dailyMinute = safeMinute
        requestNotificationPermissionIfPossible()
        val appContext = applicationContext
        ShellExecutors.io.execute {
            CourseNotificationManager.setDailyReminderTime(appContext, safeHour, safeMinute)
        }
    }

    private fun requestNotificationPermissionIfPossible(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val canAsk = !ShellPrefs.notificationAsked(this) ||
            shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        if (!canAsk) return false
        ShellPrefs.markNotificationAsked(this)
        return runCatching {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            true
        }.getOrDefault(false)
    }

    private fun openOrRequestNotificationPermission() {
        if (requestNotificationPermissionIfPossible()) return
        val opened = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    },
                )
                true
            }.getOrDefault(false)
        } else {
            false
        }
        if (!opened) {
            val detailsOpened = runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null),
                    ),
                )
                true
            }.getOrDefault(false)
            if (!detailsOpened) {
                toastController.show(
                    ShellPrefs.localizedContext(this).getString(R.string.settings_no_system_page),
                    AppToastTone.ERROR,
                )
            }
        }
    }

    private fun requestPinCourseWidget() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val appWidgetManager = AppWidgetManager.getInstance(this)
        if (!appWidgetManager.isRequestPinAppWidgetSupported) return
        val provider = ComponentName(this, CourseWidgetProvider::class.java)
        runCatching {
            appWidgetManager.requestPinAppWidget(provider, null, null)
        }
    }
}
