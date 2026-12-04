package com.rabbitcontrol.android

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import com.rabbitcontrol.android.core.data.AccountRepository
import com.rabbitcontrol.android.core.data.AppLockStore
import com.rabbitcontrol.android.core.diag.DebugLogManager
import com.rabbitcontrol.android.core.i18n.AppLocaleManager
import com.rabbitcontrol.android.core.nativebridge.NativeLibraryLoader
import com.rabbitcontrol.android.core.nativebridge.NativeRuntimeBootstrap
import com.rabbitcontrol.android.core.session.NetworkInterfaceSnapshotMonitor
import com.rabbitcontrol.android.core.session.NetworkRouteMonitor
import com.rabbitcontrol.android.core.session.NsdLanDiscovery
import com.rabbitcontrol.android.di.dataModule
import com.rabbitcontrol.android.di.sessionModule
import com.rabbitcontrol.android.di.viewModelModule
import org.koin.android.ext.android.getKoin
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class RabbitControlApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(base))
    }

    override fun onCreate() {
        super.onCreate()
        AppLocaleManager.init(this)
        DebugLogManager.applyProcessEnvFromSavedPref(this)
        NativeLibraryLoader.bindApplication(this)
        // Kick off hardware decoder probing & Rust runtime initialization off the UI thread
        NativeRuntimeBootstrap.startAsync(this)

        startKoin {
            androidContext(this@RabbitControlApp)
            modules(dataModule, sessionModule, viewModelModule)
        }

        registerForegroundTracker()
        runCatching { NetworkInterfaceSnapshotMonitor.start(this) }
        runCatching { NetworkRouteMonitor.start(this) }
        runCatching { NsdLanDiscovery.start(this) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLocaleManager.refreshLocalizedContext(this, newConfig)
    }

    private fun registerForegroundTracker() {
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                private var startedCount = 0

                override fun onActivityStarted(activity: Activity) {
                    val wasBackground = startedCount == 0
                    startedCount += 1
                    if (wasBackground) {
                        runCatching {
                            getKoin().getOrNull<AccountRepository>()?.onAppForegroundChanged(true)
                            getKoin().getOrNull<AppLockStore>()?.onAppForegrounded()
                        }
                        NsdLanDiscovery.onAppForegroundChanged(true)
                    }
                }

                override fun onActivityStopped(activity: Activity) {
                    startedCount = (startedCount - 1).coerceAtLeast(0)
                    if (startedCount == 0 && !activity.isChangingConfigurations) {
                        runCatching {
                            getKoin().getOrNull<AccountRepository>()?.onAppForegroundChanged(false)
                            getKoin().getOrNull<AppLockStore>()?.onAppBackgrounded()
                        }
                        NsdLanDiscovery.onAppForegroundChanged(false)
                    }
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }
}
