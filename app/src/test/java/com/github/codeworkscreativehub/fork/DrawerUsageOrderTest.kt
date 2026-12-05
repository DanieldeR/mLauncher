package com.github.codeworkscreativehub.fork

import org.junit.Assert.assertEquals
import org.junit.Test

class DrawerUsageOrderTest {
    private data class App(val label: String, val pinned: Boolean = false, val launches: Long = 0)

    @Test
    fun mostUsedFirstWithoutDisplacingPinnedApps() {
        val pinned = App("Pinned", pinned = true)
        val neverUsed = App("Calculator")
        val occasional = App("Camera", launches = 2)
        val frequent = App("Maps", launches = 9)

        assertEquals(
            listOf(pinned, frequent, occasional, neverUsed),
            rankDrawerApps(listOf(pinned, neverUsed, occasional, frequent), App::pinned, App::launches)
        )
    }

    @Test
    fun tiesAndPinnedAppsKeepTheirOriginalOrder() {
        val apps = listOf(
            App("Z pinned", pinned = true),
            App("A pinned", pinned = true, launches = 10),
            App("Mail", launches = 3),
            App("Maps", launches = 3),
            App("Clock"),
            App("Files")
        )
        assertEquals(apps, rankDrawerApps(apps, App::pinned, App::launches))
    }
}
