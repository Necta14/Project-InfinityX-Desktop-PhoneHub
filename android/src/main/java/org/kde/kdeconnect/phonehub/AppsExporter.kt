/*
 * SPDX-FileCopyrightText: 2026 Phone Hub
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.phonehub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread

/**
 * Phone Hub "Cast My Apps": exports the launcher's apps (label, package, real icon) so the laptop
 * can show them and open each one in its own window (scrcpy virtual display).
 *
 * Output: <external files>/apps/apps.json + apps/icons/<package>.png + apps/done
 * (= /sdcard/Android/data/ro.necta.phonehub/files/apps, readable by `adb pull`).
 */
object AppsExporter {
    private const val TAG = "PhoneHub/AppsExporter"
    private const val ICON_SIZE = 160

    fun export(context: Context): File {
        val root = File(context.getExternalFilesDir(null), "apps")
        val icons = File(root, "icons")
        icons.mkdirs()
        File(root, "done").delete()

        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = pm.queryIntentActivities(launcher, 0)
            .distinctBy { it.activityInfo.packageName }

        val list = JSONArray()
        val keep = HashSet<String>()
        for (ri in activities) {
            val info = ri.activityInfo
            val pkg = info.packageName
            try {
                val label = ri.loadLabel(pm).toString()
                val iconFile = File(icons, "$pkg.png")
                if (!iconFile.exists() || iconFile.lastModified() < lastUpdate(context, pkg)) {
                    val drawable = ri.loadIcon(pm)
                    val bitmap = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
                    drawable.setBounds(0, 0, ICON_SIZE, ICON_SIZE)
                    drawable.draw(Canvas(bitmap))
                    FileOutputStream(iconFile).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                }
                keep += iconFile.name
                list.put(
                    JSONObject()
                        .put("pkg", pkg)
                        .put("name", label)
                        .put("activity", info.name)
                        .put("system", (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
                )
            } catch (e: Exception) {
                Log.w(TAG, "Skipping $pkg", e)
            }
        }
        // Drop icons of uninstalled apps
        icons.listFiles()?.forEach { if (it.name !in keep) it.delete() }

        File(root, "apps.json").writeText(list.toString())
        File(root, "done").writeText(System.currentTimeMillis().toString())
        Log.i(TAG, "Exported ${list.length()} apps")
        return root
    }

    private fun lastUpdate(context: Context, pkg: String): Long = try {
        context.packageManager.getPackageInfo(pkg, 0).lastUpdateTime
    } catch (e: Exception) {
        0L
    }
}

/**
 * Triggered by the laptop over ADB:
 *   am broadcast -a ro.necta.phonehub.EXPORT_APPS -n ro.necta.phonehub/org.kde.kdeconnect.phonehub.AppsExportReceiver
 * Protected by android.permission.DUMP in the manifest, so only the shell (ADB) or the system can call it.
 */
class AppsExportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        thread(name = "PhoneHubAppsExport") {
            try {
                AppsExporter.export(context.applicationContext)
            } catch (e: Exception) {
                Log.e("PhoneHub/AppsExporter", "Export failed", e)
            } finally {
                pending.finish()
            }
        }
    }
}
