package com.rabbitcontrol.android.ui.session

import android.content.pm.ActivityInfo
import com.rabbitcontrol.android.core.data.OrientationPreference
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionOrientationPolicyTest {

    @Test
    fun tabletsAlwaysUseUnspecifiedOrientation() {
        for (pref in OrientationPreference.entries) {
            assertEquals(
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
                resolveRequestedOrientation(pref, isTabletDevice = true),
            )
        }
    }

    @Test
    fun phonesMapOrientationPreferenceDirectly() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR,
            resolveRequestedOrientation(OrientationPreference.AutoSensor, isTabletDevice = false),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            resolveRequestedOrientation(OrientationPreference.LandscapeFirst, isTabletDevice = false),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            resolveRequestedOrientation(OrientationPreference.PortraitTrackpad, isTabletDevice = false),
        )
    }
}
