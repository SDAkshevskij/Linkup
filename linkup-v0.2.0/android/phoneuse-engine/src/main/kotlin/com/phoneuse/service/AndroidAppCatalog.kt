package com.phoneuse.service

import android.content.Context
import android.content.Intent
import com.phoneuse.agent.AppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Launcher discovery from AccessibilityDeviceController.installedApps, independent of screen access. */
object AndroidAppCatalog {
    suspend fun installedApps(context: Context): List<AppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return withContext(Dispatchers.Default) {
            pm.queryIntentActivities(intent, 0)
                .distinctBy { it.activityInfo.packageName }
                .map {
                    val id = it.activityInfo.packageName
                    val label = it.loadLabel(pm).toString().replace(unsafeControls, " ").trim().take(96)
                    AppInfo(id, label.ifEmpty { id })
                }
        }
    }

    private val unsafeControls = Regex("[\\p{Cc}\\p{Cf}]")
}
