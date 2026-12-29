package com.snapbutton.app

import android.app.*
import android.content.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.MediaActionSound
import android.media.MediaPlayer
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.view.*
import android.widget.*
import android.speech.tts.TextToSpeech
import java.text.SimpleDateFormat
import java.util.*

class CaptureService : Service() {
    private var videoButton: ImageView? = null
    private var recorder: android.media.MediaRecorder? = null
    private var videoFile: java.io.File? = null
    private var startingVideo = false
    private var prompt: View? = null
    private lateinit var wm: WindowManager
    private lateinit var eye: ImageView
    private lateinit var buttonContainer: FrameLayout
    private var designSymbol: TextView? = null
    private var chooser: View? = null
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null
    private val handler = Handler(Looper.getMainLooper())
    private val cameraSound = MediaActionSound()
    private var tts: TextToSpeech? = null
    private var activePlayer: MediaPlayer? = null
    private var longPressTriggered = false
    private val prefs by lazy { getSharedPreferences("snap_button", MODE_PRIVATE) }
    private val selectedDesign get() = prefs.getInt("design", -1).coerceIn(-1, 8)
    private val choiceBitmaps = mutableMapOf<Int, Bitmap>()

    private data class ButtonDesign(val title: String, val preview: String)
    private val designs = listOf(
        ButtonDesign("Water Pistol", "Pew pew, splash!"),
        ButtonDesign("Rocket", "Three, two, one, blast off!"),
        ButtonDesign("Robot", "Beep boop."),
        ButtonDesign("Cheeky Dog", "Woof!"),
        ButtonDesign("Duck", "Quack!"),
        ButtonDesign("Football", "Goal!"),
        ButtonDesign("Eye", "Ouch!"),
        ButtonDesign("UFO", "Alien beeps."),
        ButtonDesign("My Photo (silent)", "")
    )

    private val changeHold = Runnable {
        longPressTriggered = true
        stopButtonSound()
        showDesignBoard()
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("snap", "Snap Button", NotificationManager.IMPORTANCE_LOW))
    }

    private var useMicrophone = false

    private fun startSession() {
        val notification = Notification.Builder(this, "snap")
            .setContentTitle("Snap Button is active")
            .setContentText("Tap to capture. Hold for 2.5 seconds to change the button.")
            .setSmallIcon(android.R.drawable.ic_menu_camera).build()
        if (Build.VERSION.SDK_INT >= 29) {
            val mic = useMicrophone && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val types = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                (if (mic && Build.VERSION.SDK_INT >= 30) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            startForeground(11, notification, types)
        } else startForeground(11, notification)
        cameraSound.load(MediaActionSound.SHUTTER_CLICK)
        registerCustomPhotoReceiver()
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts
                engine?.language = Locale.UK
                engine?.setPitch(1.08f)
                engine?.setSpeechRate(1.75f)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (projection == null) {
            val code = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
            val data = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra("captureData", Intent::class.java)
            else @Suppress("DEPRECATION") intent?.getParcelableExtra("captureData")
            if (data != null && code == Activity.RESULT_OK) {
                useMicrophone = intent?.getBooleanExtra("useMicrophone", false) == true
                try {
                    startSession()
                    projection = (getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(code, data)
                    checkNotNull(projection).registerCallback(object : MediaProjection.Callback() {
                        override fun onStop() {
                            if (current?.get() === this@CaptureService) offerRestartAfterLock()
                            stopSelf()
                        }
                    }, handler)
                    // Projection may grant temporary overlay access on Android 11+.
                    if (!android.provider.Settings.canDrawOverlays(this)) {
                        session.value = Session.OVERLAY_REQUIRED
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    createCaptureDisplay()
                    (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(12)
                    showEye()
                    current = java.lang.ref.WeakReference(this)
                    session.value = Session.ACTIVE
                } catch (e: RuntimeException) {
                    session.value = if (android.provider.Settings.canDrawOverlays(this)) Session.IDLE else Session.OVERLAY_REQUIRED
                    Toast.makeText(this, "Screen capture unavailable. Please restart Snap Button.", Toast.LENGTH_LONG).show()
                    stopSelf()
                }
            } else stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun offerRestartAfterLock() {
        if (!prefs.getBoolean("resumeAfterLock", false)) return
        if ((getSystemService(POWER_SERVICE) as PowerManager).isInteractive &&
            !(getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val restart = PendingIntent.getActivity(this, 12,
            Intent(this, ResumeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(this, "snap")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Snap Button stopped at screen lock")
            .setContentText("Tap to approve capture again or dismiss to leave it off.")
            .setAutoCancel(true).setContentIntent(restart).build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(12, notification)
    }

    private fun createCaptureDisplay() {
        val m = resources.displayMetrics
        reader = ImageReader.newInstance(m.widthPixels, m.heightPixels, PixelFormat.RGBA_8888, 3)
        reader?.setOnImageAvailableListener({ source ->
            if (!snapPending) runCatching { source.acquireLatestImage()?.close() }
        }, handler)
        virtualDisplay = projection?.createVirtualDisplay(
            "SnapButton", m.widthPixels, m.heightPixels, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, handler
        )
    }

    private fun showEye() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buttonContainer = FrameLayout(this).apply {
            background = circleBackground(0xFF0B1422.toInt())
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
        }
        eye = ImageView(this).apply {
            setImageResource(R.drawable.file_0000000005608210b369af43ca73cd02)
            contentDescription = "Floating screenshot button"
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF0B1422.toInt())
            }
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
        }
        val inset = (2.5f * resources.displayMetrics.density).toInt()
        buttonContainer.addView(eye, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(inset, inset, inset, inset)
        })
        designSymbol = TextView(this).apply {
            textSize = 24f
            gravity = Gravity.CENTER
            visibility = View.GONE
            elevation = 4f
            contentDescription = "Selected snap button design"
        }
        buttonContainer.addView(designSymbol, FrameLayout.LayoutParams(-1, -1))
        applyDesign(selectedDesign)
        buttonContainer.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    longPressTriggered = false
                    playButtonSound(selectedDesign, false)
                    handler.postDelayed(changeHold, 2500)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(changeHold)
                    if (!longPressTriggered) takeSnap()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(changeHold)
                    true
                }
                else -> true
            }
        }
        val size = (40 * resources.displayMetrics.density).toInt()
        val p = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.END; x = 0; y = 0 }
        wm.addView(buttonContainer, p)
        videoButton = ImageView(this).apply {
            val source = BitmapFactory.decodeResource(resources, R.drawable.recording_gold)
            val side = minOf(source.width, source.height)
            val crop = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
            setImageBitmap(Bitmap.createScaledBitmap(crop, 240, 240, true))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.BLACK) }
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            contentDescription = "Start screen recording"
            setOnClickListener { startVideo() }
        }
        wm.addView(videoButton, WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.START })
    }

    private fun applyDesign(index: Int) {
        if (index < 0) {
            eye.setImageResource(R.drawable.file_0000000005608210b369af43ca73cd02)
            eye.scaleType = ImageView.ScaleType.FIT_CENTER
        } else if (index == 6) {
            eye.setImageResource(R.drawable.snap_eye)
            eye.scaleType = ImageView.ScaleType.FIT_CENTER
        } else {
            eye.setImageBitmap(choiceBitmap(index))
            eye.scaleType = if (index == 8) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
        }
        eye.visibility = View.VISIBLE
        designSymbol?.visibility = View.GONE
        buttonContainer.background = circleBackground(0xFF0B1422.toInt())
        buttonContainer.clipToOutline = true
        buttonContainer.outlineProvider = ViewOutlineProvider.BACKGROUND
    }

    private fun circularPreview(index: Int, sizeDp: Int): FrameLayout {
        val frame = FrameLayout(this).apply {
            background = circleBackground(0xFF0B1422.toInt())
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
        }
        val inset = (2f * resources.displayMetrics.density).toInt()
        val image = ImageView(this).apply {
            if (index == 6) setImageResource(R.drawable.snap_eye) else setImageBitmap(choiceBitmap(index))
            scaleType = if (index == 8) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF0B1422.toInt())
            }
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            contentDescription = designs[index].title
        }
        frame.addView(image, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(inset, inset, inset, inset)
        })
        val size = (sizeDp * resources.displayMetrics.density).toInt()
        frame.layoutParams = LinearLayout.LayoutParams(size, size)
        return frame
    }

    private fun choiceBitmap(index: Int): Bitmap = choiceBitmaps.getOrPut(index) {
        when (index) {
            7 -> BitmapFactory.decodeResource(resources, R.drawable.ufo_icon)
            8 -> customPhotoBitmap() ?: BitmapFactory.decodeResource(resources, R.drawable.screenshot_icon)
            else -> {
                val sheet = BitmapFactory.decodeResource(resources, R.drawable.button_choices)
                val column = index % 4
                val row = index / 4
                // Use the measured centres of the eight circles in the supplied 4x2 image sheet.
                val centerX = floatArrayOf(0.136f, 0.372f, 0.617f, 0.841f)[column] * sheet.width
                val centerY = if (row == 0) 0.296f * sheet.height else 0.700f * sheet.height
                val size = (sheet.width * 0.232f).toInt().coerceAtMost(sheet.height / 2)
                val left = (centerX - size / 2).toInt().coerceIn(0, sheet.width - size)
                val top = (centerY - size / 2).toInt().coerceIn(0, sheet.height - size)
                val crop = Bitmap.createBitmap(sheet, left, top, size, size)
                sheet.recycle()
                crop
            }
        }
    }

    private fun circleBackground(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke((1.5f * resources.displayMetrics.density).toInt(), 0xFFFFC94A.toInt())
    }

    private fun showDesignBoard() {
        if (chooser != null) return
        val gold = 0xFFFFC94A.toInt()
        val navy = 0xFF0B1422.toInt()
        fun premiumButton(label: String, action: () -> Unit) = Button(this).apply {
            text = label
            textSize = 10f
            minWidth = 0
            setTextColor(navy)
            backgroundTintList = android.content.res.ColorStateList.valueOf(gold)
            setPadding(8, 2, 8, 2)
            setOnClickListener { action() }
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 14, 16, 12)
            background = GradientDrawable().apply {
                setColor(navy)
                cornerRadius = 18f * resources.displayMetrics.density
                setStroke((2 * resources.displayMetrics.density).toInt(), gold)
            }
        }
        panel.addView(TextView(this).apply {
            text = "CHOOSE YOUR SNAP BUTTON"
            textSize = 19f
            setTextColor(gold)
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 8)
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        panel.addView(TextView(this).apply {
            text = "Preview a sound, then choose the button you want."
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 10)
        })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        designs.forEachIndexed { index, design ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(6, 5, 6, 5)
                background = GradientDrawable().apply {
                    setColor(0xFF111F31.toInt())
                    cornerRadius = 12f * resources.displayMetrics.density
                }
            }
            row.addView(circularPreview(index, 44), LinearLayout.LayoutParams(
                (44 * resources.displayMetrics.density).toInt(),
                (44 * resources.displayMetrics.density).toInt()
            ))
            row.addView(TextView(this).apply {
                text = design.title
                textSize = 13f
                setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(8, 0, 4, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val testButton = premiumButton("TEST") { }
            testButton.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { playButtonSound(index, true); true }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { stopButtonSound(); true }
                    else -> true
                }
            }
            row.addView(testButton)
            val useButton = premiumButton(if (index == selectedDesign) "USING" else "USE") {
                prefs.edit().putInt("design", index).apply()
                applyDesign(index)
                closeDesignBoard()
                Toast.makeText(this@CaptureService, "${design.title} selected", Toast.LENGTH_SHORT).show()
            }
            useButton.isEnabled = index != selectedDesign
            row.addView(useButton)
            val rowParams = LinearLayout.LayoutParams(-1, -2)
            rowParams.bottomMargin = (5 * resources.displayMetrics.density).toInt()
            list.addView(row, rowParams)
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(list) }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 0)
        }
        footer.addView(premiumButton("MY PHOTO") { openCustomPhotoPicker() })
        footer.addView(premiumButton("REMOVE BUTTON") {
            closeDesignBoard()
            showRemoveConfirmation()
        })
        footer.addView(premiumButton("CLOSE") { closeDesignBoard() })
        panel.addView(footer)
        val width = (390 * resources.displayMetrics.density).toInt()
            .coerceAtMost(resources.displayMetrics.widthPixels - 24)
        val height = (resources.displayMetrics.heightPixels - (64 * resources.displayMetrics.density).toInt())
            .coerceAtMost((640 * resources.displayMetrics.density).toInt())
        val params = WindowManager.LayoutParams(
            width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER }
        chooser = panel
        wm.addView(panel, params)
    }

    private fun closeDesignBoard() {
        stopButtonSound()
        chooser?.let { runCatching { wm.removeView(it) } }
        chooser = null
        longPressTriggered = false
    }

    private val soundTimeout = Runnable { stopButtonSound() }

    private fun stopButtonSound() {
        handler.removeCallbacks(soundTimeout)
        tts?.stop()
        activePlayer?.let { player ->
            runCatching { player.setOnCompletionListener(null); player.stop() }
            runCatching { player.release() }
        }
        activePlayer = null
    }

    private fun playButtonSound(index: Int, preview: Boolean) {
        stopButtonSound()
        if (index == 8) {
            // The custom-photo button is silent apart from one immediate camera click.
            cameraSound.play(MediaActionSound.SHUTTER_CLICK)
            return
        }
        val resourceName = when (index) {
            0 -> "water_gun_voice"
            1 -> "rocket_whoosh"
            2 -> "robot_voice"
            3 -> "dog_bark"
            4 -> "duck_quack"
            5 -> "football_crowd"
            7 -> "ufo_passage"
            else -> null
        }
        if (resourceName != null) {
            val soundId = resources.getIdentifier(resourceName, "raw", packageName)
            if (soundId != 0) {
                MediaPlayer.create(this, soundId)?.let { player ->
                    player.isLooping = false
                    activePlayer = player
                    player.setOnCompletionListener {
                        if (activePlayer === it) activePlayer = null
                        it.release()
                    }
                    player.setPlaybackParams(player.playbackParams.setSpeed(1.75f))
                    player.start()
                    handler.postDelayed(soundTimeout, if (preview) 3000L else 1800L)
                    return
                }
            }
        }
        val phrase = if (index < 0) "Ouch!" else designs[index].preview
        tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, if (preview) "sound_preview" else "button_sound")
    }

    private fun playUploadedCatSound() {
        val id = resources.getIdentifier("uploaded_cat_sound", "raw", packageName)
        if (id == 0) {
            tts?.speak("Meow!", TextToSpeech.QUEUE_FLUSH, null, "cat_sound_preview")
            return
        }
        MediaPlayer.create(this, id)?.let { player ->
            player.setOnCompletionListener { it.release() }
            player.start()
        }
    }

    private fun showRemoveConfirmation() {
        if (prompt != null) return
        hideControls()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 28, 40, 24)
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 16f * resources.displayMetrics.density }
        }
        box.addView(TextView(this).apply {
            text = "Remove Snap Button?"
            textSize = 20f
            setTextColor(Color.BLACK)
            setPadding(0, 0, 0, 10)
        })
        box.addView(Button(this).apply {
            text = "Keep"
            setOnClickListener {
                runCatching { wm.removeView(box) }
                prompt = null
                restoreControls()
            }
        })
        box.addView(Button(this).apply {
            text = "Remove"
            setOnClickListener { stopSelf() }
        })
        val params = WindowManager.LayoutParams(
            (280 * resources.displayMetrics.density).toInt(), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER }
        try {
            wm.addView(box, params)
            prompt = box
        } catch (_: RuntimeException) {
            stopSelf()
        }
    }

    private fun hideControls() {
        handler.removeCallbacks(changeHold)
        buttonContainer.visibility = View.INVISIBLE
        videoButton?.visibility = View.INVISIBLE
    }

    private fun startVideo() {
        if (recorder != null || snapPending || startingVideo || chooser != null || prompt != null) return
        startingVideo = true
        hideControls()
        // Allow the compositor to remove both windows before attaching the encoder.
        handler.postDelayed({
            if (startingVideo) {
                startingVideo = false
                try {
                    beginRecording()
                } catch (_: Exception) {
                    Toast.makeText(this, "Unable to start video", Toast.LENGTH_SHORT).show()
                }
                if (recorder == null) restoreControls()
            }
        }, 300L)
    }

    private fun beginRecording() {
        val display = virtualDisplay ?: run {
            Toast.makeText(this, "Open Snap Button and enable screen capture first", Toast.LENGTH_LONG).show()
            return
        }
        val m = resources.displayMetrics
        val scale = minOf(1.0, 1280.0 / maxOf(m.widthPixels, m.heightPixels))
        val width = ((m.widthPixels * scale).toInt() / 16 * 16).coerceAtLeast(16)
        val height = ((m.heightPixels * scale).toInt() / 16 * 16).coerceAtLeast(16)
        val file = java.io.File.createTempFile("snap_video_", ".mp4", cacheDir)
        val r = if (Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(this) else @Suppress("DEPRECATION") android.media.MediaRecorder()
        try {
            val mic = useMicrophone && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (mic) r.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
            r.setVideoSource(android.media.MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            if (mic) {
                r.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
                r.setAudioSamplingRate(44100)
                r.setAudioEncodingBitRate(128000)
            }
            r.setVideoEncoder(android.media.MediaRecorder.VideoEncoder.H264)
            r.setVideoSize(width, height)
            r.setVideoFrameRate(30)
            r.setVideoEncodingBitRate(6000000)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            display.surface = r.surface
            display.resize(width, height, m.densityDpi)
            recorder = r
            videoFile = file

        } catch (e: Exception) {
            runCatching { display.surface = null; display.resize(m.widthPixels, m.heightPixels, m.densityDpi); display.surface = reader?.surface }
            runCatching { r.release() }
            file.delete()
            android.util.Log.e("SnapVideo", "Recording start failed", e)
            Toast.makeText(this, "Recording failed: " + (e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
        }
    }

    private fun stopVideo() {
        val r = recorder ?: return
        recorder = null
        val valid = runCatching { r.stop() }.isSuccess
        runCatching {
            val m = resources.displayMetrics
            virtualDisplay?.surface = null
            virtualDisplay?.resize(m.widthPixels, m.heightPixels, m.densityDpi)
            virtualDisplay?.surface = reader?.surface
        }
        runCatching { r.release() }
        val file = videoFile
        videoFile = null
        if (file != null && valid) {
            var uri: Uri? = null
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "Snap_" + System.currentTimeMillis() + ".mp4")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Snapshot")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val destination = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw java.io.IOException("Cannot create video")
                uri = destination
                val out = contentResolver.openOutputStream(destination) ?: throw java.io.IOException("Cannot open video")
                out.use { stream -> file.inputStream().use { it.copyTo(stream) } }
                contentResolver.update(destination, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                Toast.makeText(this, "Video saved", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                uri?.let { runCatching { contentResolver.delete(it, null, null) } }
                Toast.makeText(this, "Video save failed", Toast.LENGTH_SHORT).show()
            }
        }
        if (!valid) Toast.makeText(this, "Recording too short or encoder failed", Toast.LENGTH_LONG).show()
        file?.delete()
    }

    private var snapPending = false

    // Fold and rotation can change the screen size without ending consent.
    // Reuse the authorised display and never swap out an active recorder.
    private fun matchScreenSize(): Boolean {
        val old = reader ?: return false
        val display = virtualDisplay ?: return false
        val m = resources.displayMetrics
        if (old.width == m.widthPixels && old.height == m.heightPixels) return true
        val next = runCatching {
            ImageReader.newInstance(m.widthPixels, m.heightPixels, PixelFormat.RGBA_8888, 3)
        }.getOrNull() ?: return false
        return try {
            next.setOnImageAvailableListener({ source ->
                if (!snapPending) runCatching { source.acquireLatestImage()?.close() }
            }, handler)
            display.resize(m.widthPixels, m.heightPixels, m.densityDpi)
            display.surface = next.surface
            reader = next
            old.close()
            true
        } catch (_: RuntimeException) {
            next.close()
            false
        }
    }

    private fun takeSnap() {
        if (recorder != null) {
            Toast.makeText(this, "Stop recording before taking a screenshot", Toast.LENGTH_SHORT).show()
            return
        }
        if (snapPending || startingVideo || chooser != null || prompt != null) return
        if (!matchScreenSize()) {
            Toast.makeText(this, "Screen size changed. Try again.", Toast.LENGTH_SHORT).show()
            return
        }
        val r = reader ?: return
        snapPending = true
        runCatching { r.acquireLatestImage()?.close() }
        hideControls()
        // Discard queued frames from before the controls disappeared.
        handler.postDelayed({
            runCatching { r.acquireLatestImage()?.close() }
            val display = virtualDisplay
            runCatching {
                display?.surface = null
                display?.surface = r.surface
            }
            handler.postDelayed({ captureNewest(0) }, 80)
        }, 160)
    }

    private fun restoreControls() {
        if (startingVideo || recorder != null || prompt != null) return
        buttonContainer.visibility = View.VISIBLE
        videoButton?.visibility = View.VISIBLE
    }

    private fun captureNewest(attempt: Int) {
        val image = reader?.acquireLatestImage()
        if (image == null) {
            if (attempt < 10) handler.postDelayed({ captureNewest(attempt + 1) }, 50)
            else { snapPending = false; restoreControls(); Toast.makeText(this, "Try again", Toast.LENGTH_SHORT).show() }
            return
        }
        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val pixel = plane.pixelStride
        val row = plane.rowStride
        val raw = Bitmap.createBitmap(width + (row - pixel * width) / pixel, height, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(plane.buffer)
        image.close()
        val bmp = Bitmap.createBitmap(raw, 0, 0, width, height)
        if (raw !== bmp) raw.recycle()
        snapPending = false
        restoreControls()
        save(bmp)
    }

    private fun save(bitmap: Bitmap) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Snap_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.UK).format(Date()) + ".png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Screenshots")
        }
        values.put(MediaStore.Images.Media.IS_PENDING, 1)
        var pending: Uri? = null
        try {
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw java.io.IOException("Cannot create screenshot")
            pending = uri
            val out = contentResolver.openOutputStream(uri) ?: throw java.io.IOException("Cannot open screenshot")
            out.use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            check(contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }, null, null) == 1)
            pending = null
            if (selectedDesign != 8) runCatching { cameraSound.play(MediaActionSound.SHUTTER_CLICK) }
            Toast.makeText(this, "Screenshot saved", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            pending?.let { runCatching { contentResolver.delete(it, null, null) } }
            Toast.makeText(this, "Screenshot could not be saved", Toast.LENGTH_LONG).show()
        } finally {
            bitmap.recycle()
        }
    }

    private fun openCustomPhotoPicker() {
        closeDesignBoard()
        startActivity(Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("chooseCustomPhoto", true)
        })
    }

    private fun customPhotoBitmap(): Bitmap? {
        val value = prefs.getString("custom_photo_uri", null) ?: return null
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        }.getOrNull()
        var sample = 1
        while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return runCatching {
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }

    private fun registerCustomPhotoReceiver() {
        val filter = IntentFilter(ACTION_CUSTOM_PHOTO_UPDATED)
        androidx.core.content.ContextCompat.registerReceiver(this, customPhotoChangedReceiver, filter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        photoReceiverRegistered = true
    }

    private val customPhotoChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            choiceBitmaps.remove(8)?.recycle()
            if (selectedDesign == 8 && ::eye.isInitialized) applyDesign(8)
        }
    }

    private var photoReceiverRegistered = false

    enum class Session { IDLE, ACTIVE, OVERLAY_REQUIRED }

    companion object {
        private var current: java.lang.ref.WeakReference<CaptureService>? = null

        // Called on the main thread by the launcher and Quick Settings tile.
        fun finishVideoIfRunning(): Boolean {
            val service = current?.get() ?: return false
            if (service.startingVideo) {
                service.startingVideo = false
                service.restoreControls()
                return true
            }
            if (service.recorder == null) return false
            service.stopVideo()
            service.restoreControls()
            return true
        }

        val session = androidx.lifecycle.MutableLiveData(Session.IDLE)
        const val ACTION_CUSTOM_PHOTO_UPDATED = "com.snapbutton.app.CUSTOM_PHOTO_UPDATED"
    }

    override fun onDestroy() {
        current = null
        prompt?.let { runCatching { wm.removeView(it) } }
        prompt = null
        if (session.value == Session.ACTIVE) session.value = Session.IDLE
        handler.removeCallbacksAndMessages(null)
        stopVideo()
        videoButton?.let { runCatching { wm.removeView(it) } }
        if (photoReceiverRegistered) runCatching { unregisterReceiver(customPhotoChangedReceiver) }
        closeDesignBoard()
        if (::buttonContainer.isInitialized) runCatching { wm.removeView(buttonContainer) }
        virtualDisplay?.release()
        reader?.close()
        projection?.stop()
        cameraSound.release()
        stopButtonSound()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
