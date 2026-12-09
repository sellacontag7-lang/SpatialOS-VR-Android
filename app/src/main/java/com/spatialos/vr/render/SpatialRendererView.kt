package com.spatialos.vr.render

import android.content.Context
import android.graphics.*
import android.view.View
import com.spatialos.vr.tracking.HandState

enum class DisplayMode {
    CAMERA_PASSTHROUGH,
    VIRTUAL_ENV,
    BLACK_SCREEN
}

enum class EnvTheme(val titleAr: String, val titleEn: String) {
    ROOM("غرفة افتراضية", "Virtual Room"),
    HOME("منزل عصري", "Modern Home"),
    OFFICE("مكتب عمل", "Executive Office"),
    SPACE("الفضاء العميق", "Deep Space"),
    NATURE("عالم طبيعي", "Nature Valley"),
    FOREST("جبال وغابات", "Mountains & Forest"),
    BEACH("شاطئ البحر", "Sunset Beach"),
    CYBER_CITY("مدينة مستقبلية", "Futuristic City"),
    CUSTOM_360("صورة من الهاتف 360°", "Custom 360° Photo")
}

class SpatialRendererView(context: Context) : View(context) {

    var displayMode: DisplayMode = DisplayMode.VIRTUAL_ENV
    var envTheme: EnvTheme = EnvTheme.SPACE
    var customBackground: Bitmap? = null
    var showBackground: Boolean = true
    var brightness: Float = 1.0f
    var cinemaDimActive: Boolean = false

    var vrSplitScreen: Boolean = false
    var ipdOffsetPx: Float = 0f
    var fovScale: Float = 1.0f

    var showCenterDot: Boolean = true
    var showLaserPointer: Boolean = true
    var showHandSkeleton: Boolean = true

    var headYaw: Float = 0f
    var headPitch: Float = 0f
    var handState: HandState = HandState()

    var targetFps: Int = 60
    var currentFps: Int = 60
        private set

    private var frameCount = 0
    private var lastFpsTime = System.currentTimeMillis()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        strokeWidth = 6f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val jointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D500F9")
        style = Paint.Style.FILL
    }
    private val pinchHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#76FF03")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val laserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 4f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.FILL
    }
    private val dotRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val handConnections = listOf(
        0 to 1, 1 to 2, 2 to 3, 3 to 4,
        0 to 5, 5 to 6, 6 to 7, 7 to 8,
        5 to 9, 9 to 10, 10 to 11, 11 to 12,
        9 to 13, 13 to 14, 14 to 15, 15 to 16,
        13 to 17, 17 to 18, 18 to 19, 19 to 20,
        0 to 17
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        try {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            if (!showBackground || displayMode == DisplayMode.BLACK_SCREEN) {
                canvas.drawColor(Color.BLACK)
            } else if (displayMode == DisplayMode.VIRTUAL_ENV) {
                drawVirtualEnvironment(canvas, w, h)
            }

            if (cinemaDimActive) {
                canvas.drawColor(Color.argb(185, 2, 4, 12))
            } else if (brightness < 0.99f) {
                val dimAlpha = ((1f - brightness.coerceIn(0.1f, 1f)) * 220).toInt()
                canvas.drawColor(Color.argb(dimAlpha, 0, 0, 0))
            }

            if (vrSplitScreen) {
                val splitPaint = Paint().apply {
                    color = Color.BLACK
                    strokeWidth = 10f
                }
                canvas.drawLine(w * 0.5f, 0f, w * 0.5f, h, splitPaint)
                drawEyeOverlay(canvas, 0f, w * 0.5f, h, -ipdOffsetPx * 0.5f)
                drawEyeOverlay(canvas, w * 0.5f, w, h, ipdOffsetPx * 0.5f)
            } else {
                drawEyeOverlay(canvas, 0f, w, h, 0f)
            }

            updateFps()
            postInvalidateDelayed((1000L / targetFps.coerceIn(20, 60)))
        } catch (_: Throwable) {
        }
    }

    private fun drawEyeOverlay(canvas: Canvas, left: Float, right: Float, h: Float, ipdShift: Float) {
        val eyeW = right - left
        val cx = left + eyeW * 0.5f + ipdShift
        val cy = h * 0.5f

        if (handState.detected && handState.landmarks.size >= 21) {
            val pts = handState.landmarks
            val hx = left + handState.cursorNorm.x * eyeW + ipdShift
            val hy = handState.cursorNorm.y * h

            if (showLaserPointer) {
                val wrist = pts[0]
                val wx = left + wrist.x * eyeW + ipdShift
                val wy = wrist.y * h
                laserPaint.shader = LinearGradient(
                    wx, wy, hx, hy,
                    Color.argb(40, 0, 229, 255),
                    if (handState.isPinching) Color.parseColor("#76FF03") else Color.parseColor("#00E5FF"),
                    Shader.TileMode.CLAMP
                )
                canvas.drawLine(wx, wy + 40f, hx, hy, laserPaint)
                laserPaint.shader = null
            }

            if (showHandSkeleton) {
                for ((a, b) in handConnections) {
                    val p1 = pts[a]
                    val p2 = pts[b]
                    canvas.drawLine(
                        left + p1.x * eyeW + ipdShift, p1.y * h,
                        left + p2.x * eyeW + ipdShift, p2.y * h,
                        bonePaint
                    )
                }
                for (pt in pts) {
                    canvas.drawCircle(left + pt.x * eyeW + ipdShift, pt.y * h, 7f, jointPaint)
                }
                val haloRadius = if (handState.isPinching) 24f else 15f
                pinchHaloPaint.color = when {
                    handState.isPinching -> Color.parseColor("#76FF03")
                    handState.isTwoFingerZoom -> Color.parseColor("#FFEA00")
                    else -> Color.parseColor("#00E5FF")
                }
                canvas.drawCircle(hx, hy, haloRadius, pinchHaloPaint)
            }
        }

        if (showCenterDot) {
            val dotX = if (handState.detected) left + handState.cursorNorm.x * eyeW + ipdShift else cx
            val dotY = if (handState.detected) handState.cursorNorm.y * h else cy
            canvas.drawCircle(dotX, dotY, 6f, dotPaint)
            canvas.drawCircle(dotX, dotY, 15f, dotRingPaint)
        }
    }

    private fun drawVirtualEnvironment(canvas: Canvas, w: Float, h: Float) {
        val custom = customBackground
        if (envTheme == EnvTheme.CUSTOM_360 && custom != null && !custom.isRecycled) {
            val shiftX = ((-headYaw / 180f) * w * 0.55f)
            val shiftY = ((headPitch / 90f) * h * 0.35f)
            val dst = RectF(-w * 0.4f + shiftX, -h * 0.25f + shiftY, w * 1.4f + shiftX, h * 1.25f + shiftY)
            canvas.drawBitmap(custom, null, dst, bgPaint)
            return
        }

        val (topColor, midColor, floorColor, gridColor) = when (envTheme) {
            EnvTheme.ROOM -> Quad(0xFF101828.toInt(), 0xFF1E293B.toInt(), 0xFF0F172A.toInt(), 0x5538BDF8)
            EnvTheme.HOME -> Quad(0xFF2C1E16.toInt(), 0xFF4A3525.toInt(), 0xFF1F1610.toInt(), 0x55FBBF24)
            EnvTheme.OFFICE -> Quad(0xFF0F172A.toInt(), 0xFF334155.toInt(), 0xFF1E293B.toInt(), 0x5594A3B8)
            EnvTheme.SPACE -> Quad(0xFF02040A.toInt(), 0xFF090D1E.toInt(), 0xFF050814.toInt(), 0x6600E5FF)
            EnvTheme.NATURE -> Quad(0xFF0EA5E9.toInt(), 0xFF7DD3FC.toInt(), 0xFF15803D.toInt(), 0x44BBF7D0)
            EnvTheme.FOREST -> Quad(0xFF064E3B.toInt(), 0xFF047857.toInt(), 0xFF022C22.toInt(), 0x5534D399)
            EnvTheme.BEACH -> Quad(0xFFF97316.toInt(), 0xFFFDBA74.toInt(), 0xFF0284C7.toInt(), 0x55FEF08A)
            EnvTheme.CYBER_CITY -> Quad(0xFF1E0536.toInt(), 0xFF3B0764.toInt(), 0xFF090214.toInt(), 0x77E879F9)
            EnvTheme.CUSTOM_360 -> Quad(0xFF050814.toInt(), 0xFF0F172A.toInt(), 0xFF050814.toInt(), 0x6600E5FF)
        }

        val horizonY = (h * 0.52f + (headPitch / 90f) * h * 0.45f).coerceIn(h * 0.1f, h * 0.9f)

        bgPaint.shader = LinearGradient(0f, 0f, 0f, horizonY, topColor, midColor, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, horizonY, bgPaint)

        bgPaint.shader = LinearGradient(0f, horizonY, 0f, h, midColor, floorColor, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, horizonY, w, h, bgPaint)
        bgPaint.shader = null

        if (envTheme == EnvTheme.SPACE || envTheme == EnvTheme.CYBER_CITY) {
            val starPaint = Paint().apply { color = Color.WHITE }
            val offsetX = (-headYaw * 4f) % w
            for (i in 0 until 45) {
                val sx = ((i * 197 + offsetX + w * 2) % w)
                val sy = ((i * 89) % (horizonY.coerceAtLeast(10f)))
                val r = if (i % 4 == 0) 3f else 1.6f
                canvas.drawCircle(sx, sy, r, starPaint)
            }
        }

        gridPaint.color = gridColor
        val yawShift = ((-headYaw % 30f) / 30f) * (w / 8f)
        val vanishX = w * 0.5f + yawShift
        for (i in -8..8) {
            val bottomX = vanishX + i * (w / 5f)
            canvas.drawLine(vanishX, horizonY, bottomX, h, gridPaint)
        }
        val floorH = (h - horizonY).coerceAtLeast(1f)
        for (row in 1..6) {
            val t = (row / 6f)
            val y = horizonY + floorH * (t * t)
            canvas.drawLine(0f, y, w, y, gridPaint)
        }

        if (envTheme == EnvTheme.CYBER_CITY || envTheme == EnvTheme.OFFICE) {
            val bPaint = Paint().apply { color = Color.argb(90, 15, 23, 42) }
            val bShift = (-headYaw * 5f)
            for (b in -4..10) {
                val bx = b * (w / 7f) + (bShift % (w / 7f))
                val bh = 60f + ((b * 37).and(0x7F))
                canvas.drawRect(bx, horizonY - bh, bx + (w / 9f), horizonY, bPaint)
            }
        }
    }

    private fun updateFps() {
        frameCount++
        val now = System.currentTimeMillis()
        if (now - lastFpsTime >= 1000L) {
            currentFps = frameCount
            frameCount = 0
            lastFpsTime = now
        }
    }

    private data class Quad(val a: Int, val b: Int, val c: Int, val d: Int)
}
