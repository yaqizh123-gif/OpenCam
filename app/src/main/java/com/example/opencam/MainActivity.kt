package com.example.opencam

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaActionSound
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Date
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private enum class Mode { PHOTO, VIDEO }
    private enum class FlashMode { OFF, AUTO, ON }
    private class SheetItem(val symbol: String, val label: String, val active: Boolean, val onClick: () -> Unit)

    // ------------------------------------------------------------- konstanta
    private val yellow = 0xFFFFD60A.toInt()
    private val matchP = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrapP = ViewGroup.LayoutParams.WRAP_CONTENT
    private val lowLightLuma = 70 // di bawah ini dianggap gelap (untuk flash Auto)

    // ----------------------------------------------------------------- util
    private val handler = Handler(Looper.getMainLooper())
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val sound = MediaActionSound()
    private lateinit var liveRecorder: LiveRecorder

    // --------------------------------------------------------------- kamera
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    // ---------------------------------------------------------------- state
    private var mode = Mode.PHOTO
    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var aspect169 = false
    private var flashMode = FlashMode.AUTO
    private var liveOn = true
    private var extMode = ExtensionMode.NONE
    private var timerSec = 0
    private var gridOn = false
    private var levelOn = false
    private var filterIdx = 0
    private var rotation = Surface.ROTATION_0
    private var busy = false
    private var countdownRunnable: Runnable? = null
    private var audioGranted = false
    private val liveUnsupported = mutableSetOf<Int>()
    private var hasBack = false
    private var hasFront = false
    private var availNight = false
    private var availBokeh = false
    private var availHdr = false
    private var expSupported = false
    private var expLower = 0
    private var expStep = 1f
    private var zoomStops: List<Float> = emptyList()
    private val zoomChips = ArrayList<TextView>()
    private var lastUri: Uri? = null
    private var lastMime = "image/jpeg"

    // ------------------------------------------------------------------- UI
    private lateinit var root: FrameLayout
    private lateinit var previewFrame: FrameLayout
    private lateinit var previewView: PreviewView
    private lateinit var gridOverlay: GridOverlay
    private lateinit var levelOverlay: LevelOverlay
    private lateinit var vignetteOverlay: VignetteOverlay
    private lateinit var focusRing: View
    private lateinit var flashOverlay: View
    private lateinit var countdownText: TextView
    private lateinit var statusPill: TextView
    private lateinit var zoomRow: LinearLayout
    private lateinit var filterStrip: HorizontalScrollView
    private lateinit var filterRow: LinearLayout
    private lateinit var exposureBar: LinearLayout
    private lateinit var exposureSeek: SeekBar
    private lateinit var exposureLabel: TextView
    private lateinit var topBar: LinearLayout
    private lateinit var btnTopFlash: TextView
    private lateinit var btnTopLive: TextView
    private lateinit var btnTopExt: TextView
    private lateinit var btnTopTimer: TextView
    private lateinit var btnTopRatio: TextView
    private lateinit var btnTopGrid: TextView
    private lateinit var btnTopFilter: TextView
    private lateinit var shutter: ShutterView
    private lateinit var thumb: ImageView
    private lateinit var btnFlip: TextView
    private lateinit var btnMore: TextView
    private lateinit var btnFilter: TextView
    private lateinit var modeVideo: TextView
    private lateinit var modePhoto: TextView
    private lateinit var bottomBar: LinearLayout
    private lateinit var sheet: LinearLayout
    private lateinit var sheetRows: LinearLayout

    // ------------------------------------------------------------ permission
    private val cameraPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else toast("Izin kamera diperlukan untuk memakai aplikasi ini")
        }
    private val audioPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            audioGranted = granted
        }

    private val orientationListener by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                val r = when (o) {
                    in 45..134 -> Surface.ROTATION_270
                    in 135..224 -> Surface.ROTATION_180
                    in 225..314 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                if (r != rotation) {
                    rotation = r
                    imageCapture?.targetRotation = r
                    imageAnalysis?.targetRotation = r
                    videoCapture?.targetRotation = r
                }
            }
        }
    }

    // ===================================================================
    // Lifecycle
    // ===================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        liveRecorder = LiveRecorder(cacheDir)
        onBackPressedDispatcher.addCallback(this, backCallback)
        sound.load(MediaActionSound.SHUTTER_CLICK)
        sound.load(MediaActionSound.START_VIDEO_RECORDING)
        sound.load(MediaActionSound.STOP_VIDEO_RECORDING)
        audioGranted = granted(Manifest.permission.RECORD_AUDIO)

        buildUi()
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            WindowInsetsCompat.CONSUMED
        }

        restoreLastThumb()
        if (granted(Manifest.permission.CAMERA)) startCamera()
        else cameraPermLauncher.launch(Manifest.permission.CAMERA)
    }

    override fun onResume() {
        super.onResume()
        orientationListener.enable()
        if (levelOn) levelOverlay.start()
    }

    override fun onPause() {
        orientationListener.disable()
        levelOverlay.stop()
        if (recording != null) recording?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        sound.release()
        handler.removeCallbacksAndMessages(null)
        cameraExecutor.shutdown()
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private val backCallback = object : androidx.activity.OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (sheet.visibility == View.VISIBLE) {
                hideSheetAnimated()
            } else {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        }
    }

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ===================================================================
    // Kamera
    // ===================================================================

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            cameraProvider = provider
            hasBack = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
            hasFront = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
            lensFacing = if (hasBack) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT
            btnFlip.visibility = if (hasBack && hasFront) View.VISIBLE else View.GONE

            val ef = ExtensionsManager.getInstanceAsync(this, provider)
            ef.addListener({
                extensionsManager = try { ef.get() } catch (e: Exception) { null }
                bindCamera()
            }, mainExecutor)
        }, mainExecutor)
    }

    private fun refreshExtAvailability() {
        val em = extensionsManager
        val base = CameraSelector.Builder().requireLensFacing(lensFacing).build()
        fun avail(m: Int) = try { em?.isExtensionAvailable(base, m) == true } catch (e: Exception) { false }
        availNight = avail(ExtensionMode.NIGHT)
        availBokeh = avail(ExtensionMode.BOKEH)
        availHdr = avail(ExtensionMode.HDR)
        if ((extMode == ExtensionMode.NIGHT && !availNight) ||
            (extMode == ExtensionMode.BOKEH && !availBokeh) ||
            (extMode == ExtensionMode.HDR && !availHdr)
        ) extMode = ExtensionMode.NONE
    }

    private fun liveAvailable() =
        mode == Mode.PHOTO && extMode == ExtensionMode.NONE && lensFacing !in liveUnsupported

    private fun liveActive() = liveAvailable() && liveOn && imageAnalysis != null

    private fun flashAvailable() =
        lensFacing == CameraSelector.LENS_FACING_FRONT || camera?.cameraInfo?.hasFlashUnit() == true

    private fun bindCamera() {
        val provider = cameraProvider ?: return
        recording?.stop()
        recording = null
        camera?.cameraInfo?.zoomState?.removeObservers(this)
        provider.unbindAll()
        refreshExtAvailability()

        val base = CameraSelector.Builder().requireLensFacing(lensFacing).build()
        val useExt = mode == Mode.PHOTO && extMode != ExtensionMode.NONE && extensionsManager != null
        val selector = if (useExt) extensionsManager!!.getExtensionEnabledCameraSelector(base, extMode) else base

        val aspectStrategy = if (aspect169) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        val rs = ResolutionSelector.Builder().setAspectRatioStrategy(aspectStrategy).build()

        val preview = Preview.Builder()
            .setResolutionSelector(rs)
            .setTargetRotation(rotation)
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }

        val cases = ArrayList<UseCase>()
        cases.add(preview)
        imageCapture = null
        imageAnalysis = null
        videoCapture = null
        var analysis: ImageAnalysis? = null

        if (mode == Mode.PHOTO) {
            val ic = ImageCapture.Builder()
                .setResolutionSelector(rs)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                .setTargetRotation(rotation)
                .build()
            if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
                ic.screenFlash = previewView.screenFlash
            }
            cases.add(ic)
            imageCapture = ic
            if (liveOn && !useExt && lensFacing !in liveUnsupported) {
                analysis = buildAnalysis(aspectStrategy)
                cases.add(analysis)
            }
        } else {
            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))
                )
                .build()
            val vc = VideoCapture.withOutput(recorder)
            vc.targetRotation = rotation
            cases.add(vc)
            videoCapture = vc
        }

        var cam = tryBind(provider, selector, cases)
        if (cam == null && analysis != null) {
            // HP ini tidak bisa kombinasi Preview + Foto + Analysis -> Live Photo disembunyikan
            cases.remove(analysis)
            liveUnsupported.add(lensFacing)
            analysis = null
            cam = tryBind(provider, selector, cases)
        }
        if (cam == null) {
            toast("Kamera tidak bisa dibuka")
            return
        }
        camera = cam
        imageAnalysis = analysis

        applyFilterPreview()
        setupExposure()
        buildZoomChips()
        cam.cameraInfo.zoomState.observe(this) { zs -> highlightZoom(zs.zoomRatio) }
        updateAllUi()
    }

    private fun tryBind(p: ProcessCameraProvider, s: CameraSelector, cases: List<UseCase>): Camera? =
        try {
            p.unbindAll()
            p.bindToLifecycle(this, s, *cases.toTypedArray())
        } catch (e: Exception) {
            null
        }

    private fun buildAnalysis(aspect: AspectRatioStrategy): ImageAnalysis {
        val rs = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspect)
            .setResolutionStrategy(
                ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
            )
            .build()
        return ImageAnalysis.Builder()
            .setResolutionSelector(rs)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .setTargetRotation(rotation)
            .build()
            .also { it.setAnalyzer(cameraExecutor, liveRecorder) }
    }

    private fun torch(on: Boolean) {
        try { camera?.cameraControl?.enableTorch(on) } catch (_: Exception) {}
    }

    // ===================================================================
    // Ambil foto
    // ===================================================================

    private fun onShutter() {
        if (mode == Mode.VIDEO) {
            toggleRecording()
            return
        }
        if (countdownRunnable != null) { // tekan lagi = batalkan timer
            cancelCountdown()
            return
        }
        if (busy) return
        busy = true
        if (timerSec > 0) startCountdown(timerSec) { doCapture() } else doCapture()
    }

    private fun startCountdown(sec: Int, then: () -> Unit) {
        var left = sec
        countdownText.visibility = View.VISIBLE
        val r = object : Runnable {
            override fun run() {
                if (left > 0) {
                    countdownText.text = left.toString()
                    left--
                    handler.postDelayed(this, 1000)
                } else {
                    countdownText.visibility = View.GONE
                    countdownRunnable = null
                    then()
                }
            }
        }
        countdownRunnable = r
        handler.post(r)
    }

    private fun cancelCountdown() {
        countdownRunnable?.let { handler.removeCallbacks(it) }
        countdownRunnable = null
        countdownText.visibility = View.GONE
        busy = false
    }

    /** Apakah flash perlu menyala untuk jepretan ini? null = serahkan ke CameraX (mode Auto tanpa data cahaya). */
    private fun wantFlash(): Boolean? = when (flashMode) {
        FlashMode.OFF -> false
        FlashMode.ON -> true
        FlashMode.AUTO -> if (imageAnalysis != null) liveRecorder.lastLuma < lowLightLuma else null
    }

    private fun doCapture() {
        val ic = imageCapture ?: run { busy = false; return }
        val want = wantFlash()
        val front = lensFacing == CameraSelector.LENS_FACING_FRONT
        val hasTorch = camera?.cameraInfo?.hasFlashUnit() == true

        when {
            front -> {
                // Layar jadi lampu (screen flash) — dikelola CameraX, tersinkron dengan jepretan
                ic.flashMode = when (want) {
                    true -> ImageCapture.FLASH_MODE_ON
                    false -> ImageCapture.FLASH_MODE_OFF
                    null -> ImageCapture.FLASH_MODE_AUTO
                }
                captureNow(ic, useTorch = false)
            }
            want == true && hasTorch -> {
                // "Flash menyatu dengan jepretan": lampu menyala stabil sebelum, selama, dan
                // sesudah rana (termasuk 1,5 detik Live Photo), bukan sekali kilat.
                ic.flashMode = ImageCapture.FLASH_MODE_OFF
                liveRecorder.clear()
                torch(true)
                handler.postDelayed({ captureNow(ic, useTorch = true) }, 450)
            }
            want == null && hasTorch -> {
                ic.flashMode = ImageCapture.FLASH_MODE_AUTO
                captureNow(ic, useTorch = false)
            }
            else -> {
                ic.flashMode = ImageCapture.FLASH_MODE_OFF
                captureNow(ic, useTorch = false)
            }
        }
    }

    private fun captureNow(ic: ImageCapture, useTorch: Boolean) {
        sound.play(MediaActionSound.SHUTTER_CLICK)
        flashOverlay.alpha = 0.55f
        flashOverlay.animate().alpha(0f).setDuration(200).start()

        val filter = Filters.all[filterIdx]
        val wantLive = liveActive()
        val clipFuture = CompletableFuture<LiveRecorder.Clip?>()
        var stillDone = false
        var liveDone = !wantLive

        fun maybeTorchOff() {
            if (useTorch && stillDone && liveDone) torch(false)
        }

        if (wantLive) {
            val started = liveRecorder.beginPost(
                1500,
                { runOnUiThread { liveDone = true; maybeTorchOff() } },
                { clip -> clipFuture.complete(clip) }
            )
            if (!started) {
                clipFuture.complete(null)
                liveDone = true
            }
        } else {
            clipFuture.complete(null)
        }

        val tmp = File.createTempFile("cap", ".jpg", cacheDir)
        ic.takePicture(
            ImageCapture.OutputFileOptions.Builder(tmp).build(),
            mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    busy = false
                    stillDone = true
                    maybeTorchOff()
                    processAndSave(tmp, filter, clipFuture)
                }

                override fun onError(e: ImageCaptureException) {
                    busy = false
                    stillDone = true
                    liveDone = true
                    if (useTorch) torch(false)
                    tmp.delete()
                    toast("Gagal mengambil foto: ${e.message}")
                }
            }
        )
    }

    private fun processAndSave(tmp: File, filter: CamFilter, clipFuture: CompletableFuture<LiveRecorder.Clip?>) {
        ioExecutor.execute {
            try {
                var bytes = tmp.readBytes()
                tmp.delete()
                if (!filter.isOriginal) bytes = Filters.applyToJpeg(bytes, filter) ?: bytes

                val clip = try { clipFuture.get(10, TimeUnit.SECONDS) } catch (e: Exception) { null }
                if (clip != null) bytes = MotionPhoto.pack(bytes, clip.mp4, clip.stillOffsetUs)

                val name = "OPENCAM_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val uri = MediaSaver.saveJpeg(this, bytes, name)
                onSaved(uri, "image/jpeg")
            } catch (e: Exception) {
                runOnUiThread { toast("Gagal menyimpan: ${e.message}") }
            }
        }
    }

    private fun onSaved(uri: Uri, mime: String) {
        lastUri = uri
        lastMime = mime
        getSharedPreferences("opencam", MODE_PRIVATE).edit()
            .putString("last_uri", uri.toString()).putString("last_mime", mime).apply()
        loadThumb(uri)
    }

    // ===================================================================
    // Video
    // ===================================================================

    @SuppressLint("MissingPermission")
    private fun toggleRecording() {
        val active = recording
        if (active != null) {
            active.stop()
            return
        }
        val vc = videoCapture ?: return
        val name = "OPENCAM_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Camera")
        }
        val opts = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(cv).build()
        var pending = vc.output.prepareRecording(this, opts)
        if (audioGranted) pending = pending.withAudioEnabled()

        val torchWanted = flashMode == FlashMode.ON && camera?.cameraInfo?.hasFlashUnit() == true
        if (torchWanted) torch(true)
        sound.play(MediaActionSound.START_VIDEO_RECORDING)

        recording = pending.start(mainExecutor) { ev ->
            when (ev) {
                is VideoRecordEvent.Status -> {
                    val s = ev.recordingStats.recordedDurationNanos / 1_000_000_000L
                    statusPill.text = String.format(Locale.US, "● %02d:%02d", s / 60, s % 60)
                }
                is VideoRecordEvent.Finalize -> {
                    recording = null
                    shutter.recording = false
                    if (torchWanted) torch(false)
                    sound.play(MediaActionSound.STOP_VIDEO_RECORDING)
                    updateStatusPill()
                    if (!ev.hasError()) onSaved(ev.outputResults.outputUri, "video/mp4")
                    else toast("Rekaman gagal (kode ${ev.error})")
                }
                else -> {}
            }
        }
        shutter.recording = true
        statusPill.visibility = View.VISIBLE
        statusPill.setTextColor(Color.WHITE)
        statusPill.setBackgroundColor(0xFFFF3B30.toInt())
        statusPill.text = "● 00:00"
    }

    // ===================================================================
    // Thumbnail & galeri
    // ===================================================================

    private fun restoreLastThumb() {
        val prefs = getSharedPreferences("opencam", MODE_PRIVATE)
        val s = prefs.getString("last_uri", null) ?: return
        lastUri = Uri.parse(s)
        lastMime = prefs.getString("last_mime", "image/jpeg") ?: "image/jpeg"
        lastUri?.let { loadThumb(it) }
    }

    private fun loadThumb(uri: Uri) {
        ioExecutor.execute {
            val bmp = try {
                contentResolver.loadThumbnail(uri, Size(220, 220), null)
            } catch (e: Exception) {
                null
            }
            runOnUiThread { if (bmp != null) thumb.setImageBitmap(bmp) }
        }
    }

    // ===================================================================
    // Fokus, zoom, pinch
    // ===================================================================

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val cam = camera ?: return true
                val zs = cam.cameraInfo.zoomState.value ?: return true
                val r = (zs.zoomRatio * d.scaleFactor).coerceIn(zs.minZoomRatio, zs.maxZoomRatio)
                cam.cameraControl.setZoomRatio(r)
                return true
            }
        })
        previewView.setOnTouchListener { v, ev ->
            scale.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP && !scale.isInProgress &&
                ev.pointerCount == 1 && ev.eventTime - ev.downTime < 300
            ) {
                v.performClick()
                if (sheet.visibility == View.VISIBLE) hideSheetAnimated()
                else focusAt(ev.x, ev.y)
            }
            true
        }
    }

    private fun focusAt(x: Float, y: Float) {
        val cam = camera ?: return
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(3, TimeUnit.SECONDS).build()
        if (!cam.cameraInfo.isFocusMeteringSupported(action)) return // HP tidak mendukung -> abaikan
        cam.cameraControl.startFocusAndMetering(action)

        val size = dp(72)
        focusRing.x = x - size / 2f
        focusRing.y = y - size / 2f
        focusRing.animate().cancel()
        focusRing.visibility = View.VISIBLE
        focusRing.alpha = 1f
        focusRing.scaleX = 1.4f
        focusRing.scaleY = 1.4f
        focusRing.animate().scaleX(1f).scaleY(1f).setDuration(200).withEndAction {
            focusRing.animate().alpha(0f).setStartDelay(900).setDuration(250)
                .withEndAction { focusRing.visibility = View.INVISIBLE }.start()
        }.start()
    }

    private fun buildZoomChips() {
        zoomRow.removeAllViews()
        zoomChips.clear()
        val zs = camera?.cameraInfo?.zoomState?.value
        if (zs == null) { zoomRow.visibility = View.GONE; return }
        val min = zs.minZoomRatio
        val max = zs.maxZoomRatio
        val stops = ArrayList<Float>()
        if (min < 0.95f) stops.add((Math.round(min * 10f) / 10f))   // lensa ultra-wide (0.5x) hanya jika ada
        stops.add(1f)
        if (max >= 1.95f) stops.add(2f)
        if (max >= 4.9f) stops.add(5f)
        zoomStops = stops
        if (stops.size < 2) { zoomRow.visibility = View.GONE; return }
        zoomRow.visibility = View.VISIBLE
        stops.forEach { z ->
            val label = if (z < 1f) String.format(Locale.US, "%.1f", z).trimStart('0') else "${z.toInt()}×"
            val tv = TextView(this).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = glassCircle()
                setOnClickListener { camera?.cameraControl?.setZoomRatio(z.coerceIn(min, max)) }
            }
            val lp = LinearLayout.LayoutParams(dp(40), dp(40)).apply { setMargins(dp(5), 0, dp(5), 0) }
            zoomRow.addView(tv, lp)
            zoomChips.add(tv)
        }
        highlightZoom(zs.zoomRatio)
    }

    private fun highlightZoom(current: Float) {
        if (zoomStops.isEmpty()) return
        var best = 0
        zoomStops.forEachIndexed { i, z -> if (abs(z - current) < abs(zoomStops[best] - current)) best = i }
        zoomChips.forEachIndexed { i, tv ->
            val sel = i == best && abs(zoomStops[i] - current) < 0.25f
            tv.setTextColor(if (sel) yellow else Color.WHITE)
        }
    }

    private fun setupExposure() {
        val st = camera?.cameraInfo?.exposureState
        expSupported = st?.isExposureCompensationSupported == true
        if (st != null && expSupported) {
            val r = st.exposureCompensationRange
            expLower = r.lower
            expStep = st.exposureCompensationStep.toFloat()
            exposureSeek.max = r.upper - r.lower
            exposureSeek.progress = -r.lower
            exposureLabel.text = "0.0 EV"
        } else {
            exposureBar.visibility = View.GONE
        }
    }

    // ===================================================================
    // Filter
    // ===================================================================

    private fun applyFilterPreview() {
        val f = Filters.all[filterIdx]
        val paint = Filters.previewPaint(f)
        if (paint == null) previewView.setLayerType(View.LAYER_TYPE_NONE, null)
        else previewView.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
        vignetteOverlay.strength = f.vignette
        btnFilter.setTextColor(if (f.isOriginal) Color.WHITE else yellow)
    }

    private fun selectFilter(i: Int) {
        filterIdx = i
        applyFilterPreview()
        refreshFilterChips()
    }

    private fun refreshFilterChips() {
        for (i in 0 until filterRow.childCount) {
            val tv = filterRow.getChildAt(i) as TextView
            val sel = i == filterIdx
            tv.setTextColor(if (sel) Color.BLACK else Color.WHITE)
            tv.background = if (sel) pill(yellow) else glassSurface(18, 150)
        }
    }

    // ===================================================================
    // Pembaruan UI
    // ===================================================================

    private fun updateAllUi() {
        updateTopBar()
        updateStatusPill()
        btnFilter.visibility = if (mode == Mode.PHOTO) View.VISIBLE else View.INVISIBLE
        if (sheet.visibility == View.VISIBLE) rebuildSheet()
    }

    private fun flashSymbol(): String = when (flashMode) {
        FlashMode.OFF -> "⚡✕"
        FlashMode.AUTO -> "⚡A"
        FlashMode.ON -> "⚡"
    }

    private fun updateTopBar() {
        btnTopFlash.visibility = if (flashAvailable()) View.VISIBLE else View.GONE
        btnTopFlash.text = "${flashSymbol()}\nFlash"
        btnTopFlash.setTextColor(if (flashMode == FlashMode.ON) yellow else Color.WHITE)

        val showLive = liveAvailable()
        btnTopLive.visibility = if (showLive) View.VISIBLE else View.GONE
        btnTopLive.setTextColor(if (liveOn) yellow else Color.WHITE)
        btnTopLive.text = "${if (liveOn) "◉" else "◌"}\nLive"

        btnTopExt.visibility = if (extMode != ExtensionMode.NONE && mode == Mode.PHOTO) View.VISIBLE else View.GONE
        btnTopExt.text = when (extMode) {
            ExtensionMode.NIGHT -> "☾\nMalam"
            ExtensionMode.BOKEH -> "◔\nPotret"
            ExtensionMode.HDR -> "HDR\nMode"
            else -> "☼\nMode"
        }
        btnTopExt.setTextColor(yellow)
        btnTopTimer.text = "⏱\n${if (timerSec == 0) "Mati" else "${timerSec}s"}"
        btnTopTimer.setTextColor(if (timerSec > 0) yellow else Color.WHITE)
        btnTopRatio.text = "▭\n${if (aspect169) "16:9" else "4:3"}"
        btnTopGrid.text = "▦\nGrid"
        btnTopGrid.setTextColor(if (gridOn) yellow else Color.WHITE)
        btnTopFilter.text = "◉\nFilter"
        btnTopFilter.setTextColor(if (filterIdx > 0) yellow else Color.WHITE)
    }

    private fun updateStatusPill() {
        if (recording != null) return
        if (liveActive()) {
            statusPill.visibility = View.VISIBLE
            statusPill.text = "◉ LIVE"
            statusPill.setTextColor(Color.BLACK)
            statusPill.setBackgroundColor(yellow)
        } else {
            statusPill.visibility = View.GONE
        }
    }

    private fun setMode(m: Mode) {
        if (mode == m || recording != null) return
        mode = m
        if (m == Mode.VIDEO) {
            extMode = ExtensionMode.NONE
            if (flashMode == FlashMode.AUTO) flashMode = FlashMode.OFF
            if (!audioGranted) audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
        shutter.video = m == Mode.VIDEO
        modePhoto.setTextColor(if (m == Mode.PHOTO) yellow else Color.WHITE)
        modeVideo.setTextColor(if (m == Mode.VIDEO) yellow else Color.WHITE)
        filterStrip.visibility = View.GONE
        bindCamera()
    }

    private fun cycleFlash() {
        val order = if (mode == Mode.PHOTO) listOf(FlashMode.AUTO, FlashMode.ON, FlashMode.OFF)
        else listOf(FlashMode.OFF, FlashMode.ON)
        flashMode = order[(order.indexOf(flashMode) + 1) % order.size]
        updateTopBar()
    }

    private fun toggleLive() {
        liveOn = !liveOn
        bindCamera()
    }

    private fun toggleExt(m: Int) {
        extMode = if (extMode == m) ExtensionMode.NONE else m
        bindCamera()
    }

    private fun switchLens() {
        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT
        else CameraSelector.LENS_FACING_BACK
        bindCamera()
    }

    private fun toggleSheet() {
        if (sheet.visibility == View.VISIBLE) hideSheetAnimated() else showSheetAnimated()
    }

    private fun rebuildSheet() {
        sheetRows.removeAllViews()
        val items = ArrayList<SheetItem>()

        if (flashAvailable()) {
            val s = when (flashMode) { FlashMode.OFF -> "OFF"; FlashMode.AUTO -> "AUTO"; FlashMode.ON -> "ON" }
            items.add(SheetItem("⚡", "FLASH · $s", flashMode != FlashMode.OFF) { cycleFlash(); rebuildSheet() })
        }
        if (liveAvailable()) {
            items.add(SheetItem("◉", "LIVE · " + if (liveOn) "ON" else "OFF", liveOn) { toggleLive() })
        }
        if (mode == Mode.PHOTO) {
            items.add(SheetItem("⏱", "TIMER · " + if (timerSec == 0) "OFF" else "${timerSec}S", timerSec > 0) {
                timerSec = when (timerSec) { 0 -> 3; 3 -> 10; else -> 0 }
                rebuildSheet()
            })
        }
        if (expSupported) {
            items.add(SheetItem("±", "EXPOSURE", exposureBar.visibility == View.VISIBLE) {
                exposureBar.visibility = if (exposureBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                filterStrip.visibility = View.GONE
                hideSheetAnimated()
            })
        }
        if (mode == Mode.PHOTO) {
            items.add(SheetItem("◐", "STYLES", filterIdx != 0) {
                filterStrip.visibility = if (filterStrip.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                if (filterStrip.visibility == View.VISIBLE) {
                    filterStrip.alpha = 0f
                    filterStrip.translationY = dp(10).toFloat()
                    filterStrip.animate().alpha(1f).translationY(0f).setDuration(180).start()
                }
                exposureBar.visibility = View.GONE
                hideSheetAnimated()
            })
            items.add(SheetItem(if (aspect169) "16:9" else "4:3", "ASPECT", false) {
                aspect169 = !aspect169
                layoutPreview()
                bindCamera()
            })
            if (availNight) items.add(SheetItem("☾", "NIGHT MODE", extMode == ExtensionMode.NIGHT) { toggleExt(ExtensionMode.NIGHT) })
            if (availBokeh) items.add(SheetItem("◔", "PORTRAIT", extMode == ExtensionMode.BOKEH) { toggleExt(ExtensionMode.BOKEH) })
            if (availHdr) items.add(SheetItem("HDR", "HDR", extMode == ExtensionMode.HDR) { toggleExt(ExtensionMode.HDR) })
        }
        items.add(SheetItem("#", "GRID", gridOn) {
            gridOn = !gridOn
            gridOverlay.visibility = if (gridOn) View.VISIBLE else View.GONE
            rebuildSheet()
        })
        if (levelOverlay.isAvailable) {
            items.add(SheetItem("⊖", "LEVEL", levelOn) {
                levelOn = !levelOn
                levelOverlay.visibility = if (levelOn) View.VISIBLE else View.GONE
                if (levelOn) levelOverlay.start() else levelOverlay.stop()
                rebuildSheet()
            })
        }

        items.chunked(3).forEach { chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { row.addView(sheetCell(it), LinearLayout.LayoutParams(0, wrapP, 1f)) }
            repeat(3 - chunk.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
            sheetRows.addView(row, LinearLayout.LayoutParams(matchP, wrapP))
        }
    }

    private fun sheetCell(item: SheetItem): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
            setOnClickListener { item.onClick() }
            pressFeedback(this)
        }
        val b = TextView(this).apply {
            text = item.symbol
            gravity = Gravity.CENTER
            textSize = if (item.symbol.length > 2) 14f else 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (item.active) Color.BLACK else Color.WHITE)
            background = if (item.active) circle(yellow) else glassCircle()
        }
        val l = TextView(this).apply {
            text = item.label
            textSize = 11f
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, dp(6), 0, 0)
        }
        cell.addView(b, LinearLayout.LayoutParams(dp(60), dp(60)))
        cell.addView(l, LinearLayout.LayoutParams(wrapP, wrapP))
        return cell
    }

    // ===================================================================
    // Membangun UI (tanpa XML)
    // ===================================================================

    private fun circle(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    private fun pill(color: Int) = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(color) }

    // Liquid Glass-inspired native surfaces. Android does not expose the same
    // backdrop-filter blur as the HTML reference, so this uses layered translucency,
    // fine highlights and elevation while keeping the CameraX preview untouched.
    private fun glassSurface(radius: Int = 26, alpha: Int = 164) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(
            Color.argb((alpha + 46).coerceAtMost(235), 112, 124, 143),
            Color.argb((alpha + 12).coerceAtMost(220), 48, 56, 69),
            Color.argb(alpha, 12, 16, 23)
        )
    ).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), 0x88FFFFFF.toInt())
    }

    private fun glassCircle() = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x665F6B7D, 0x44313A49)
    ).apply {
        shape = GradientDrawable.OVAL
        setStroke(dp(1), 0x77FFFFFF.toInt())
    }

    private fun pressFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
            }
            false
        }
    }

    private fun showSheetAnimated() {
        rebuildSheet()
        sheet.visibility = View.VISIBLE
        sheet.translationY = dp(360).toFloat()
        sheet.alpha = 0.75f
        sheet.animate().translationY(0f).alpha(1f).setDuration(280)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun hideSheetAnimated() {
        if (!::sheet.isInitialized || sheet.visibility != View.VISIBLE) return
        sheet.animate().translationY(dp(360).toFloat()).alpha(0.65f).setDuration(190)
            .withEndAction {
                sheet.visibility = View.GONE
                sheet.translationY = 0f
                sheet.alpha = 1f
            }.start()
    }

    private fun iconButton(text: String, textSp: Float = 20f): TextView = TextView(this).apply {
        this.text = text
        textSize = textSp
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
    }

    private fun layoutPreview() {
        val w = resources.displayMetrics.widthPixels
        val ratio = if (aspect169) 16f / 9f else 4f / 3f
        val lp = FrameLayout.LayoutParams(w, (w * ratio).toInt(), Gravity.TOP)
        lp.topMargin = if (aspect169) 0 else dp(56)
        previewFrame.layoutParams = lp
    }

    private fun cell(child: View, sizeDp: Int): FrameLayout = FrameLayout(this).apply {
        addView(child, FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER))
    }

    @SuppressLint("SetTextI18n")
    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); clipChildren = false; clipToPadding = false }

        // ---- area pratinjau
        previewFrame = FrameLayout(this)
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        previewFrame.addView(previewView, FrameLayout.LayoutParams(matchP, matchP))
        vignetteOverlay = VignetteOverlay(this)
        gridOverlay = GridOverlay(this).apply { visibility = View.GONE }
        levelOverlay = LevelOverlay(this).apply { visibility = View.GONE }
        previewFrame.addView(vignetteOverlay, FrameLayout.LayoutParams(matchP, matchP))
        previewFrame.addView(gridOverlay, FrameLayout.LayoutParams(matchP, matchP))
        previewFrame.addView(levelOverlay, FrameLayout.LayoutParams(matchP, matchP))

        focusRing = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), yellow)
                setColor(Color.TRANSPARENT)
            }
            visibility = View.INVISIBLE
        }
        previewFrame.addView(focusRing, FrameLayout.LayoutParams(dp(72), dp(72)))

        statusPill = TextView(this).apply {
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = glassSurface(18, 190)
            elevation = dp(8).toFloat()
            visibility = View.GONE
        }
        previewFrame.addView(
            statusPill,
            FrameLayout.LayoutParams(wrapP, wrapP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(10) }
        )

        countdownText = TextView(this).apply {
            textSize = 96f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setShadowLayer(12f, 0f, 0f, Color.BLACK)
            visibility = View.GONE
        }
        previewFrame.addView(countdownText, FrameLayout.LayoutParams(matchP, matchP))

        // zoom
        zoomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }

        // filter strip
        filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), 0) }
        filterStrip = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(filterRow)
        }
        Filters.all.forEachIndexed { i, f ->
            val tv = TextView(this).apply {
                text = f.label
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener { selectFilter(i) }
            }
            filterRow.addView(tv, LinearLayout.LayoutParams(wrapP, wrapP).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        refreshFilterChips()

        // exposure bar
        exposureLabel = TextView(this).apply {
            text = "0.0 EV"
            textSize = 12f
            setTextColor(yellow)
            gravity = Gravity.CENTER
        }
        exposureSeek = SeekBar(this)
        exposureSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val idx = progress + expLower
                camera?.cameraControl?.setExposureCompensationIndex(idx)
                exposureLabel.text = String.format(Locale.US, "%+.1f EV", idx * expStep)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        exposureBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glassSurface(20, 190)
            setPadding(dp(16), dp(4), dp(16), dp(4))
            visibility = View.GONE
            addView(exposureSeek, LinearLayout.LayoutParams(0, wrapP, 1f))
            addView(exposureLabel, LinearLayout.LayoutParams(dp(70), wrapP))
        }

        flashOverlay = View(this).apply { setBackgroundColor(Color.WHITE); alpha = 0f }
        previewFrame.addView(flashOverlay, FrameLayout.LayoutParams(matchP, matchP))

        layoutPreview()
        root.addView(previewFrame)
        // Floating adjustment trays sit above the bottom glass control dock.
        root.addView(filterStrip, FrameLayout.LayoutParams(matchP, wrapP, Gravity.BOTTOM).apply {
            leftMargin = dp(10); rightMargin = dp(10); bottomMargin = dp(202)
        })
        root.addView(exposureBar, FrameLayout.LayoutParams(matchP, wrapP, Gravity.BOTTOM).apply {
            leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(202)
        })
        setupGestures()

        // ---- bar atas
        btnTopFlash = iconButton("⚡A").apply { setOnClickListener { cycleFlash() } }
        btnTopLive = iconButton("◉").apply { setOnClickListener { toggleLive() } }
        btnTopExt = iconButton("☾\nMode").apply { setOnClickListener { toggleExt(extMode) } }
        btnTopTimer = iconButton("⏱\nMati", 15f).apply {
            setOnClickListener { timerSec = when (timerSec) { 0 -> 3; 3 -> 10; else -> 0 }; updateTopBar() }
        }
        btnTopRatio = iconButton("▭\n4:3", 15f).apply {
            setOnClickListener { aspect169 = !aspect169; layoutPreview(); bindCamera(); updateTopBar() }
        }
        btnTopGrid = iconButton("▦\nGrid", 15f).apply {
            setOnClickListener { gridOn = !gridOn; gridOverlay.visibility = if (gridOn) View.VISIBLE else View.GONE; updateTopBar() }
        }
        btnTopFilter = iconButton("◉\nFilter", 15f).apply {
            setOnClickListener {
                filterStrip.visibility = if (filterStrip.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                exposureBar.visibility = View.GONE
            }
        }
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glassSurface(30, 142)
            setPadding(dp(7), dp(3), dp(7), dp(3))
            elevation = dp(14).toFloat()
        }
        for (b in listOf(btnTopFlash, btnTopLive, btnTopTimer, btnTopRatio, btnTopGrid, btnTopFilter, btnTopExt)) {
            b.background = glassCircle()
            b.textSize = 10f
            b.gravity = Gravity.CENTER
            b.setLineSpacing(0f, 0.92f)
            b.setPadding(dp(2), 0, dp(2), 0)
            pressFeedback(b)
            topBar.addView(b, LinearLayout.LayoutParams(dp(47), dp(52)).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        val topScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(topBar, ViewGroup.LayoutParams(wrapP, dp(60)))
        }
        root.addView(topScroll, FrameLayout.LayoutParams(matchP, dp(64), Gravity.TOP).apply {
            leftMargin = dp(8); rightMargin = dp(8); topMargin = dp(8)
        })

        // ---- bar bawah
        btnFilter = iconButton("◐", 22f).apply {
            background = glassCircle()
            pressFeedback(this)
            setOnClickListener {
                filterStrip.visibility = if (filterStrip.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                exposureBar.visibility = View.GONE
            }
        }
        shutter = ShutterView(this).apply { setOnClickListener { onShutter() }; pressFeedback(this) }
        btnMore = iconButton("⋯", 24f).apply {
            background = glassCircle()
            setOnClickListener { toggleSheet() }
            pressFeedback(this)
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(cell(btnFilter, 46), LinearLayout.LayoutParams(0, matchP, 1f))
            addView(shutter, LinearLayout.LayoutParams(dp(78), dp(78)))
            addView(cell(btnMore, 46), LinearLayout.LayoutParams(0, matchP, 1f))
        }

        thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = circle(0xFF222222.toInt())
            clipToOutline = true
            setOnClickListener { GalleryLauncher.open(this@MainActivity, lastUri, lastMime) }
        }
        modeVideo = TextView(this).apply {
            text = "VIDEO"
            setTextColor(Color.WHITE)
            letterSpacing = 0.1f
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { setMode(Mode.VIDEO) }
        }
        modePhoto = TextView(this).apply {
            text = "PHOTO"
            setTextColor(yellow)
            letterSpacing = 0.1f
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { setMode(Mode.PHOTO) }
        }
        btnFlip = iconButton("⟲", 22f).apply {
            background = glassCircle()
            setOnClickListener { switchLens() }
            pressFeedback(this)
        }
        val modes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = glassSurface(24, 112)
            setPadding(dp(5), dp(2), dp(5), dp(2))
            addView(modeVideo)
            addView(modePhoto)
        }
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(cell(thumb, 48), LinearLayout.LayoutParams(0, matchP, 1f))
            addView(modes, LinearLayout.LayoutParams(wrapP, wrapP))
            addView(cell(btnFlip, 46), LinearLayout.LayoutParams(0, matchP, 1f))
        }
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassSurface(34, 178)
            elevation = dp(22).toFloat()
            setPadding(dp(10), dp(7), dp(10), dp(9))
            addView(zoomRow, LinearLayout.LayoutParams(matchP, dp(36)))
            addView(modeRow, LinearLayout.LayoutParams(matchP, dp(56)))
            addView(controls, LinearLayout.LayoutParams(matchP, dp(82)))
        }
        root.addView(bottomBar, FrameLayout.LayoutParams(matchP, wrapP, Gravity.BOTTOM).apply { setMargins(dp(10), 0, dp(10), dp(10)) })

        // ---- sheet pengaturan (tarik-naik ala kamera iPhone)
        sheetRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val handle = View(this).apply { background = pill(0x88FFFFFF.toInt()) }
        sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(10), dp(16), dp(16))
            background = GradientDrawable().apply {
                colors = intArrayOf(0xF52D3542.toInt(), 0xF5101218.toInt())
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                val r = dp(30).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(1), 0x66FFFFFF)
            }
            isClickable = true
            visibility = View.GONE
            addView(handle, LinearLayout.LayoutParams(dp(40), dp(4)).apply { bottomMargin = dp(10) })
            addView(sheetRows, LinearLayout.LayoutParams(matchP, wrapP))
            setOnClickListener { }
        }
        sheet.elevation = dp(28).toFloat()
        root.addView(sheet, FrameLayout.LayoutParams(matchP, wrapP, Gravity.BOTTOM))

        shutter.video = false
    }
}
