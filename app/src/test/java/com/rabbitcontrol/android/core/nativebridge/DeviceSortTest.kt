package com.rabbitcontrol.android.core.nativebridge

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceSortTest {
    private fun dev(id: String, name: String) = RemoteDevice(id = id, name = name, os = "macos", online = true, busy = false, disabled = false)

    @Test
    fun sortsByNameThenIdRegardlessOfServerOrder() {
        val a = listOf(dev("3", "mac mini"), dev("1", "Office PC"), dev("2", "MacBook"), dev("4", "Mac Mini"))
        val expected = listOf("2", "3", "4", "1")
        assertEquals(expected, a.sortedForDisplay().map { it.id })
        assertEquals(expected, a.reversed().sortedForDisplay().map { it.id })
    }

    @Test
    fun ordersChineseNamesByPinyin() {
        val list = listOf(dev("1", "张三的电脑"), dev("2", "办公室"), dev("3", "客厅"))
        assertEquals(listOf("2", "3", "1"), list.sortedForDisplay().map { it.id })
    }
}
