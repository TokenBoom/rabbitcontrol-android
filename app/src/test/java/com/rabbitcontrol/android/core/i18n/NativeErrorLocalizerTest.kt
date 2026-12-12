package com.rabbitcontrol.android.core.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeErrorLocalizerTest {

    @Test
    fun mapsFileAlreadyExistsToFriendlyText() {
        assertEquals("/Users/a/Desktop/x.txt", NativeErrorLocalizer.fileAlreadyExistsTarget("file.already_exists: /Users/a/Desktop/x.txt"))
        assertEquals("", NativeErrorLocalizer.fileAlreadyExistsTarget("file.already_exists"))
        assertNull(NativeErrorLocalizer.fileAlreadyExistsTarget("连接超时"))
        assertEquals("目标位置已存在同名文件：C:\\x.txt", NativeErrorLocalizer.localize(" file.already_exists: C:\\x.txt "))
        assertEquals("目标位置已存在同名文件", NativeErrorLocalizer.localize("file.already_exists"))
        assertEquals("连接超时", NativeErrorLocalizer.localize("连接超时"))
    }
}
