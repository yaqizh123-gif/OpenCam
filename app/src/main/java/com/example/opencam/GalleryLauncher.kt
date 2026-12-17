package com.example.opencam

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import java.util.Locale

/**
 * Membuka hasil jepretan di aplikasi galeri bawaan sesuai merek HP.
 * Daftar paket di bawah hanya "kandidat": dipakai hanya kalau aplikasinya
 * memang terpasang dan bisa menangani file tersebut. Kalau tidak ada yang cocok,
 * dipakai galeri default sistem.
 */
object GalleryLauncher {

    private val brandPackages: Map<String, List<String>> = mapOf(
        "samsung" to listOf("com.sec.android.gallery3d"),
        "xiaomi" to listOf("com.miui.gallery"),
        "redmi" to listOf("com.miui.gallery"),
        "poco" to listOf("com.miui.gallery"),
        "blackshark" to listOf("com.miui.gallery"),
        "oppo" to listOf("com.coloros.gallery3d", "com.oplus.gallery"),
        "realme" to listOf("com.coloros.gallery3d", "com.oplus.gallery"),
        "oneplus" to listOf("com.oneplus.gallery", "com.oplus.gallery", "com.coloros.gallery3d", "com.google.android.apps.photos"),
        "vivo" to listOf("com.vivo.gallery", "com.vivo.album", "com.android.gallery3d"),
        "iqoo" to listOf("com.vivo.gallery", "com.vivo.album", "com.android.gallery3d"),
        "huawei" to listOf("com.huawei.photos", "com.huawei.hwgallery"),
        "honor" to listOf("com.hihonor.photos", "com.huawei.photos"),
        "google" to listOf("com.google.android.apps.photos"),
        "motorola" to listOf("com.motorola.gallery", "com.google.android.apps.photos"),
        "sony" to listOf("com.sonyericsson.album", "com.sonymobile.album"),
        "asus" to listOf("com.asus.gallery"),
        "nothing" to listOf("com.nothing.gallery", "com.google.android.apps.photos"),
        "infinix" to listOf("com.gallery20", "com.transsion.gallery", "com.google.android.apps.photos"),
        "tecno" to listOf("com.gallery20", "com.transsion.gallery", "com.google.android.apps.photos"),
        "itel" to listOf("com.gallery20", "com.transsion.gallery", "com.google.android.apps.photos")
    )

    fun open(activity: Activity, uri: Uri?, mime: String) {
        if (uri == null) {
            openGalleryApp(activity)
            return
        }
        val pm = activity.packageManager
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        @Suppress("DEPRECATION")
        val handlers = pm.queryIntentActivities(view, 0).map { it.activityInfo.packageName }.distinct()

        val keys = listOf(Build.MANUFACTURER, Build.BRAND).map { it.lowercase(Locale.ROOT) }
        val pkg = keys.flatMap { brandPackages[it].orEmpty() }.firstOrNull { it in handlers }
            ?: handlers.firstOrNull { isSystemApp(pm, it) && looksLikeGallery(it) }

        if (pkg != null) {
            try {
                activity.startActivity(Intent(view).setPackage(pkg))
                return
            } catch (_: Exception) {
            }
        }
        try {
            activity.startActivity(view)
        } catch (_: Exception) {
            openGalleryApp(activity)
        }
    }

    private fun looksLikeGallery(pkg: String): Boolean {
        val p = pkg.lowercase(Locale.ROOT)
        return "gallery" in p || "photos" in p || "album" in p
    }

    private fun isSystemApp(pm: PackageManager, pkg: String): Boolean = try {
        (pm.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SYSTEM) != 0
    } catch (_: Exception) {
        false
    }

    private fun openGalleryApp(activity: Activity) {
        try {
            val i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(i)
        } catch (_: Exception) {
            Toast.makeText(activity, "Aplikasi galeri tidak ditemukan", Toast.LENGTH_SHORT).show()
        }
    }
}
