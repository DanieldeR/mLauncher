package com.github.codeworkscreativehub.fork

/** Keep pinned apps in place and retain the existing order for ties. */
internal fun <T> rankDrawerApps(
    apps: List<T>,
    isPinned: (T) -> Boolean,
    launchCount: (T) -> Long,
): List<T> = apps
    .map { app -> app to if (isPinned(app)) Long.MAX_VALUE else launchCount(app) }
    .sortedByDescending { it.second }
    .map { it.first }
