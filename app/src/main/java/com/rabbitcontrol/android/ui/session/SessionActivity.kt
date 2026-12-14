package com.rabbitcontrol.android.ui.session

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rabbitcontrol.android.error.RcErrorAction
import com.rabbitcontrol.android.MainActivity
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.AppLockStore
import com.rabbitcontrol.android.core.data.DeviceToolKind
import com.rabbitcontrol.android.core.data.InteractionPrefsStore
import com.rabbitcontrol.android.core.data.OrientationPreference
import com.rabbitcontrol.android.core.i18n.AppLocaleManager
import com.rabbitcontrol.android.core.i18n.AppStrings
import com.rabbitcontrol.android.core.session.SessionStatus
import com.rabbitcontrol.android.core.session.needsDesktopMedia
import com.rabbitcontrol.android.ui.session.window.WindowModeScreen
import com.rabbitcontrol.android.ui.components.AppLockOverlay
import com.rabbitcontrol.android.ui.components.RabbitToast
import com.rabbitcontrol.android.ui.components.RabbitToastHost
import com.rabbitcontrol.android.ui.components.RcErrorHost
import com.rabbitcontrol.android.ui.theme.RabbitTheme
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

internal fun resolveRequestedOrientation(
    pref: OrientationPreference,
    isTabletDevice: Boolean,
): Int = if (isTabletDevice) {
    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
} else {
    when (pref) {
        OrientationPreference.AutoSensor -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        OrientationPreference.LandscapeFirst -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        OrientationPreference.PortraitTrackpad -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
}

class SessionActivity : FragmentActivity() {
    private val viewModel: SessionViewModel by viewModel()
    private val appLockStore: AppLockStore by inject()
    private val prefsStore: InteractionPrefsStore by inject()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyRequestedOrientation(
            pref = prefsStore.state.value.orientationPref,
            isTabletDevice = resources.configuration.smallestScreenWidthDp >= 600,
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        setContent {
            val prefs by viewModel.prefs.collectAsStateWithLifecycle()
            val session by viewModel.sessionState.collectAsStateWithLifecycle()
            val appLock by appLockStore.state.collectAsStateWithLifecycle()
            val windowMode by viewModel.windowModeState.collectAsStateWithLifecycle()
            val resumeDesktopMedia = !appLock.locked && !windowMode.active && session.needsDesktopMedia()
            LaunchedEffect(resumeDesktopMedia) {
                if (resumeDesktopMedia) viewModel.upgradeToDesktop()
            }
            val isTabletDevice = LocalConfiguration.current.smallestScreenWidthDp >= 600
            LaunchedEffect(prefs.orientationPref, isTabletDevice) {
                applyRequestedOrientation(prefs.orientationPref, isTabletDevice)
            }
            RabbitTheme(darkTheme = true) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (windowMode.active) {
                        WindowModeScreen(viewModel = viewModel, onExitSession = { finish() }, appLocked = appLock.locked)
                    } else DesktopSessionScreen(
                        viewModel = viewModel,
                        onOpenTool = { kind ->
                            val route = when (kind) {
                                DeviceToolKind.FileTransfer -> "transfer"
                                DeviceToolKind.Terminal -> "terminal"
                                DeviceToolKind.PortMap -> "portmap"
                                DeviceToolKind.WatchMode, DeviceToolKind.AppWindows -> return@DesktopSessionScreen
                            }
                            startActivity(
                                Intent(this@SessionActivity, MainActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                    .putExtra(MainActivity.EXTRA_NAV_TOOL, route),
                            )
                        },
                        onExitSession = { finish() },
                    )
                    AppLockOverlay(appLockStore = appLockStore)
                    RabbitToastHost(modifier = Modifier.align(Alignment.TopCenter))
                    RcErrorHost(
                        onAction = { action, err, onRetry ->
                            when (action) {
                                RcErrorAction.RETRY -> onRetry?.invoke()
                                RcErrorAction.OPEN_PERMISSIONS -> {
                                    runCatching {
                                        startActivity(
                                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                }
                                RcErrorAction.CONTACT_ADMIN -> {
                                    RabbitToast.info(
                                        AppStrings.get(
                                            R.string.err_contact_admin_code,
                                            "请联系管理员并附上错误码：${err.code}",
                                            err.code,
                                        ),
                                    )
                                }
                                else -> Unit
                            }
                        },
                    )
                }
            }
        }

        applyImmersiveBars()
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveBars()
        viewModel.onForeground()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveBars() else viewModel.resetCapsLockInput()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLocaleManager.refreshLocalizedContext(this, newConfig)
        applyImmersiveBars()
    }

    override fun onPause() {
        val kg = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        val locked = kg?.isKeyguardLocked == true
        viewModel.onBackground(locked)
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (viewModel.windowModeState.value.active) {
            if (!appLockStore.state.value.locked && event.keyCode != KeyEvent.KEYCODE_BACK &&
                event.keyCode != KeyEvent.KEYCODE_VOLUME_UP && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN &&
                viewModel.windowKeyHandler?.invoke(event) == true) return true
            return super.dispatchKeyEvent(event)
        }
        val isStreaming = viewModel.sessionState.value.status is SessionStatus.Streaming &&
            !viewModel.isFirstFrameOverlayActive()
        if (isStreaming &&
            !viewModel.drawerOpen.value &&
            event.keyCode != KeyEvent.KEYCODE_BACK &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            if (viewModel.dispatchRemoteKeyEvent(event)) return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun applyRequestedOrientation(pref: OrientationPreference, isTabletDevice: Boolean) {
        val target = resolveRequestedOrientation(pref, isTabletDevice)
        if (requestedOrientation != target) {
            requestedOrientation = target
        }
    }

    private fun applyImmersiveBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.decorView.post {
                runCatching {
                    window.decorView.windowInsetsController?.let { controller ->
                        controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                        controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                }
            }
        }
    }
}
