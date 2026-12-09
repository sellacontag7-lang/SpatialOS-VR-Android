package com.spatialos.vr.tracking

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.io.File
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.hypot

data class HandState(
    val detected: Boolean = false,
    val landmarks: List<PointF> = emptyList(),
    val cursorNorm: PointF = PointF(0.5f, 0.5f),
    val isPinching: Boolean = false,
    val pinchJustStarted: Boolean = false,
    val isTwoFingerZoom: Boolean = false,
    val fingerSpread: Float = 0f,
    val extendedFingers: Int = 0,
    val gestureLabel: String = "NONE"
)

class HandTrackerEngine(private val context: Context) {

    var cameraEnabled: Boolean = false
    var handTrackingEnabled: Boolean = true
    var useFrontCamera: Boolean = true

    @Volatile
    var currentHandState: HandState = HandState()
        private set

    var onStatusUpdate: ((String) -> Unit)? = null

    private var handLandmarker: HandLandmarker? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val modelExecutor = Executors.newSingleThreadExecutor()
    private var wasPinching = false
    private var isModelLoading = false

    fun initModelAsync() {
        if (handLandmarker != null || isModelLoading) return
        isModelLoading = true
        modelExecutor.execute {
            try {
                val modelFile = ensureModelFile()
                val baseOptions = BaseOptions.builder()
                    .setModelAssetPath(modelFile.absolutePath)
                    .build()
                val options = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setNumHands(1)
                    .setMinHandDetectionConfidence(0.5f)
                    .setMinHandPresenceConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .setRunningMode(RunningMode.VIDEO)
                    .build()
                handLandmarker = HandLandmarker.createFromOptions(context, options)
                onStatusUpdate?.invoke("Hand AI Ready")
            } catch (e: Throwable) {
                onStatusUpdate?.invoke("Hand AI Offline: ${e.message}")
            } finally {
                isModelLoading = false
            }
        }
    }

    private fun ensureModelFile(): File {
        val outFile = File(context.filesDir, "hand_landmarker.task")
        if (outFile.exists() && outFile.length() > 100_000L) return outFile

        try {
            context.assets.open("hand_landmarker.task").use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
            if (outFile.exists() && outFile.length() > 100_000L) return outFile
        } catch (_: Throwable) {
        }

        val url = URL("https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task")
        url.openStream().use { input ->
            outFile.outputStream().use { output -> input.copyTo(output) }
        }
        return outFile
    }

    fun startCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        if (!cameraEnabled) return
        initModelAsync()

        try {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                try {
                    val provider = future.get()
                    cameraProvider = provider
                    provider.unbindAll()

                    val selector = if (useFrontCamera) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }

                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }

                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build()

                    analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        processFrame(imageProxy)
                    }

                    provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                } catch (e: Throwable) {
                    onStatusUpdate?.invoke("Camera Unavailable: ${e.message}")
                }
            }, ContextCompat.getMainExecutor(context))
        } catch (e: Throwable) {
            onStatusUpdate?.invoke("Camera Init Error: ${e.message}")
        }
    }

    fun stopCamera() {
        try {
            cameraProvider?.unbindAll()
        } catch (_: Throwable) {
        }
        currentHandState = HandState()
        wasPinching = false
    }

    private fun processFrame(imageProxy: ImageProxy) {
        try {
            if (!cameraEnabled || !handTrackingEnabled) {
                currentHandState = HandState()
                wasPinching = false
                return
            }
            val landmarker = handLandmarker ?: return

            val bitmap = Bitmap.createBitmap(
                imageProxy.width,
                imageProxy.height,
                Bitmap.Config.ARGB_8888
            )
            bitmap.copyPixelsFromBuffer(imageProxy.planes[0].buffer)

            val mpImage = BitmapImageBuilder(bitmap).build()
            val ts = System.currentTimeMillis()
            val result = landmarker.detectForVideo(mpImage, ts)

            val hands = result.landmarks()
            if (hands.isNotEmpty()) {
                val raw = hands[0]
                val pts = raw.map { lm ->
                    val nx = if (useFrontCamera) (1f - lm.x()) else lm.x()
                    val ny = lm.y()
                    PointF(nx.coerceIn(0f, 1f), ny.coerceIn(0f, 1f))
                }

                val thumbTip = pts[4]
                val indexTip = pts[8]
                val middleTip = pts[12]

                val pinchDist = hypot(
                    (thumbTip.x - indexTip.x).toDouble(),
                    (thumbTip.y - indexTip.y).toDouble()
                ).toFloat()

                val indexMiddleDist = hypot(
                    (indexTip.x - middleTip.x).toDouble(),
                    (indexTip.y - middleTip.y).toDouble()
                ).toFloat()

                val isPinch = pinchDist < 0.058f
                val justStarted = isPinch && !wasPinching
                wasPinching = isPinch

                var fingers = 0
                val indexUp = pts[8].y < pts[6].y
                val middleUp = pts[12].y < pts[10].y
                val ringUp = pts[16].y < pts[14].y
                val pinkyUp = pts[20].y < pts[18].y
                if (indexUp) fingers++
                if (middleUp) fingers++
                if (ringUp) fingers++
                if (pinkyUp) fingers++
                if (hypot((pts[4].x - pts[2].x).toDouble(), (pts[4].y - pts[2].y).toDouble()) > 0.06) fingers++

                val twoFingerZoom = !isPinch && indexUp && middleUp && !ringUp && !pinkyUp

                val gesture = when {
                    isPinch -> "PINCH_DRAG"
                    twoFingerZoom -> "2F_ZOOM"
                    fingers >= 4 -> "OPEN_PALM"
                    fingers == 0 -> "FIST_LOCK"
                    else -> "POINT"
                }

                val cursorX = (thumbTip.x + indexTip.x) * 0.5f
                val cursorY = (thumbTip.y + indexTip.y) * 0.5f

                currentHandState = HandState(
                    detected = true,
                    landmarks = pts,
                    cursorNorm = PointF(cursorX, cursorY),
                    isPinching = isPinch,
                    pinchJustStarted = justStarted,
                    isTwoFingerZoom = twoFingerZoom,
                    fingerSpread = indexMiddleDist,
                    extendedFingers = fingers,
                    gestureLabel = gesture
                )
            } else {
                wasPinching = false
                currentHandState = HandState()
            }
        } catch (_: Throwable) {
        } finally {
            try {
                imageProxy.close()
            } catch (_: Throwable) {
            }
        }
    }

    fun shutdown() {
        stopCamera()
        try {
            handLandmarker?.close()
            analysisExecutor.shutdown()
            modelExecutor.shutdown()
        } catch (_: Throwable) {
        }
    }
}
