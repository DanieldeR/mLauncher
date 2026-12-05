package com.github.codeworkscreativehub.fork

import android.content.Context
import android.os.UserHandle
import android.os.UserManager
import androidx.core.content.edit
import com.github.codeworkscreativehub.mlauncher.data.AppCategory
import com.github.codeworkscreativehub.mlauncher.data.AppListItem

/** Counts successful dLauncher launches locally, without Android Usage Access. */
internal class DrawerLaunchHistory(context: Context) {
    private val counts = context.getSharedPreferences("drawer_launch_history", Context.MODE_PRIVATE)
    private val users = context.getSystemService(UserManager::class.java)

    private fun profileKey(user: UserHandle): String {
        val serial = runCatching { users?.getSerialNumberForUser(user) }.getOrNull() ?: -1L
        return if (serial >= 0) "serial:$serial" else "handle:${user.hashCode()}"
    }

    fun recordLaunch(packageName: String, user: UserHandle) {
        val key = "${profileKey(user)}:$packageName"
        val previous = counts.getLong(key, 0)
        if (previous < Long.MAX_VALUE - 1) counts.edit { putLong(key, previous + 1) }
    }

    fun order(apps: List<AppListItem>): List<AppListItem> {
        val profileKeys = apps.map { it.user }.distinct().associateWith(::profileKey)
        return rankDrawerApps(apps, { it.category == AppCategory.PINNED }) { app ->
            counts.getLong("${profileKeys[app.user]}:${app.activityPackage}", 0)
        }
    }
}
