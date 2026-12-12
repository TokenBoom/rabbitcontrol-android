package com.rabbitcontrol.android.core.session

/** Classification of core `SessionUpdate` kinds (`#[serde(tag = "kind", rename_all = "snake_case")]`). */
internal object SessionUpdateKinds {
    /**
     * Core v0.2.59 single-app seamless window mode family (`SessionUpdate::Window*`). Android does not
     * advertise window mode yet, so these must never touch the session lifecycle status.
     */
    fun isWindowModeEvent(kind: String): Boolean = kind.startsWith("window_")
}
