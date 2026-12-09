package com.spatialos.vr.spatial

import org.json.JSONObject

data class SpatialWindow(
    val id: String,
    val title: String,
    val url: String,
    val isDesktopMode: Boolean = false,
    val isLocalVideo: Boolean = false,
    var worldX: Float = 0f,
    var worldY: Float = 0f,
    var worldZ: Float = 1.6f,
    var prevX: Float = 0f,
    var prevY: Float = 0f,
    var prevZ: Float = 1.6f,
    var prevScale: Float = 1.0f,
    var baseWidthDp: Int = 340,
    var baseHeightDp: Int = 230,
    var userScale: Float = 1.0f,
    var pinned: Boolean = false,
    var cinemaMode: Boolean = false
) {
    fun saveCurrentAsPrevious() {
        prevX = worldX
        prevY = worldY
        prevZ = worldZ
        prevScale = userScale
    }

    fun restorePrevious() {
        worldX = prevX
        worldY = prevY
        worldZ = prevZ
        userScale = prevScale
        cinemaMode = false
    }

    fun effectiveScale(globalVrScale: Float): Float {
        if (cinemaMode) return 1.52f
        val clampedZ = worldZ.coerceIn(0.45f, 5.0f)
        val depthFactor = 1.6f / clampedZ
        return (userScale * globalVrScale * depthFactor).coerceIn(0.32f, 2.6f)
    }

    fun effectiveAlpha(): Float {
        if (cinemaMode) return 1.0f
        return when {
            worldZ <= 3.2f -> 1.0f
            worldZ >= 4.8f -> 0.0f
            else -> 1.0f - ((worldZ - 3.2f) / 1.6f)
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("url", url)
        put("isDesktopMode", isDesktopMode)
        put("isLocalVideo", isLocalVideo)
        put("worldX", worldX.toDouble())
        put("worldY", worldY.toDouble())
        put("worldZ", worldZ.toDouble())
        put("baseWidthDp", baseWidthDp)
        put("baseHeightDp", baseHeightDp)
        put("userScale", userScale.toDouble())
        put("pinned", pinned)
        put("cinemaMode", cinemaMode)
    }

    companion object {
        fun fromJson(obj: JSONObject): SpatialWindow = SpatialWindow(
            id = obj.optString("id", System.currentTimeMillis().toString()),
            title = obj.optString("title", "Window"),
            url = obj.optString("url", "https://www.google.com"),
            isDesktopMode = obj.optBoolean("isDesktopMode", false),
            isLocalVideo = obj.optBoolean("isLocalVideo", false),
            worldX = obj.optDouble("worldX", 0.0).toFloat(),
            worldY = obj.optDouble("worldY", 0.0).toFloat(),
            worldZ = obj.optDouble("worldZ", 1.6).toFloat(),
            baseWidthDp = obj.optInt("baseWidthDp", 340),
            baseHeightDp = obj.optInt("baseHeightDp", 230),
            userScale = obj.optDouble("userScale", 1.0).toFloat(),
            pinned = obj.optBoolean("pinned", false),
            cinemaMode = obj.optBoolean("cinemaMode", false)
        )
    }
}
