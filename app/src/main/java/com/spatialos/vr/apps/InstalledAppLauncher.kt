package com.spatialos.vr.apps

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build

data class SpatialItem(
    val title: String,
    val packageName: String = "",
    val url: String = "",
    val isWebSocial: Boolean = false,
    val forceDesktop: Boolean = false,
    val icon: Drawable? = null
)

object InstalledAppLauncher {

    fun getSocialPlatforms(): List<SpatialItem> = listOf(
        SpatialItem("YouTube", url = "https://www.youtube.com", isWebSocial = true),
        SpatialItem("TikTok", url = "https://www.tiktok.com", isWebSocial = true),
        SpatialItem("Instagram", url = "https://www.instagram.com", isWebSocial = true),
        SpatialItem("Facebook", url = "https://m.facebook.com", isWebSocial = true),
        SpatialItem("X (Twitter)", url = "https://x.com", isWebSocial = true),
        SpatialItem("WhatsApp Web", url = "https://web.whatsapp.com", isWebSocial = true, forceDesktop = true),
        SpatialItem("Telegram Web", url = "https://web.telegram.org/k/", isWebSocial = true),
        SpatialItem("Snapchat Web", url = "https://web.snapchat.com", isWebSocial = true, forceDesktop = true),
        SpatialItem("Discord Web", url = "https://discord.com/app", isWebSocial = true, forceDesktop = true),
        SpatialItem("Reddit", url = "https://www.reddit.com", isWebSocial = true),
        SpatialItem("Twitch", url = "https://www.twitch.tv", isWebSocial = true),
        SpatialItem("Pinterest", url = "https://www.pinterest.com", isWebSocial = true),
        SpatialItem("LinkedIn", url = "https://www.linkedin.com", isWebSocial = true),
        SpatialItem("3D Web Browser", url = "https://www.google.com", isWebSocial = true)
    )

    fun loadInstalledApps(context: Context): List<SpatialItem> {
        return try {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolved = pm.queryIntentActivities(intent, 0)
            resolved
                .mapNotNull { info ->
                    try {
                        val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                        if (pkg == context.packageName) return@mapNotNull null
                        val label = try {
                            info.loadLabel(pm)?.toString() ?: pkg
                        } catch (_: Throwable) {
                            pkg
                        }
                        SpatialItem(
                            title = label,
                            packageName = pkg,
                            isWebSocial = false,
                            icon = null
                        )
                    } catch (_: Throwable) {
                        null
                    }
                }
                .distinctBy { it.packageName }
                .sortedBy { it.title.lowercase() }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun launchInFreeformWindow(context: Context, packageName: String): Boolean {
        return try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val dm = context.resources.displayMetrics
                val left = (dm.widthPixels * 0.22f).toInt()
                val top = (dm.heightPixels * 0.14f).toInt()
                val right = (dm.widthPixels * 0.78f).toInt()
                val bottom = (dm.heightPixels * 0.86f).toInt()
                val options = ActivityOptions.makeBasic().setLaunchBounds(Rect(left, top, right, bottom))
                context.startActivity(launchIntent, options.toBundle())
            } else {
                context.startActivity(launchIntent)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }
}
