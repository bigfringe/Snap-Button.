package com.snapbutton.app

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.app.*
import android.content.*
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity

class ResumeActivity : MainActivity()

open class MainActivity : AppCompatActivity() {
    private val requestCapture = 7001
    private val requestCustomPhoto = 7002

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val gold = Color.rgb(229, 193, 112)
        val ink = Color.rgb(17, 19, 21)
        window.statusBarColor = ink
        window.navigationBarColor = ink
        fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
        fun surface(start: Int, end: Int) = GradientDrawable(
            GradientDrawable.Orientation.TL_BR, intArrayOf(start, end)
        ).apply {
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), Color.rgb(150, 122, 74))
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(28), dp(22), dp(28))
            background = surface(Color.rgb(42, 44, 47), ink)
        }
        val brand = ImageView(this).apply {
            contentDescription = "Think Atlas"
            scaleType = ImageView.ScaleType.FIT_CENTER
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                val source = android.graphics.ImageDecoder.createSource(resources, R.raw.think_atlas)
                val logo = android.graphics.ImageDecoder.decodeDrawable(source)
                setImageDrawable(logo)
                (logo as? android.graphics.drawable.AnimatedImageDrawable)?.start()
            } else {
                setImageBitmap(android.graphics.BitmapFactory.decodeResource(resources, R.raw.think_atlas))
            }
        }
        layout.addView(brand, LinearLayout.LayoutParams(-1, dp(84)))
        layout.addView(TextView(this).apply {
            text = "Snap Button"
            textSize = 34f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.rgb(250, 246, 236))
            setPadding(0, dp(12), 0, dp(8))
        })
        layout.addView(TextView(this).apply {
            text = "Tap Start and approve screen capture. Tap the floating button for a screenshot or the video button to record. Reopen Snap Button to stop and save video. Captures may include private details and are saved on this device."
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(218, 215, 207))
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, 0, 0, dp(16))
        })
        fun action(label: String, primary: Boolean, onTap: () -> Unit) {
            val fill = if (primary) surface(Color.rgb(251, 225, 164), gold)
                else surface(Color.rgb(43, 45, 47), ink)
            layout.addView(Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 16f
                minHeight = dp(52)
                setTextColor(if (primary) ink else gold)
                backgroundTintList = null
                background = RippleDrawable(ColorStateList.valueOf(0x33888888), fill, null)
                setOnClickListener { onTap() }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        microphone = CheckBox(this).apply {
            text = "Include microphone audio in screen recordings"
            setTextColor(Color.WHITE)
            id = android.R.id.checkbox
        }
        action("Start Snap Button", true) { begin() }
        val start = layout.getChildAt(layout.childCount - 1)
        action("Stop Snap Button", true) { stopService(Intent(this, CaptureService::class.java)) }
        val stop = layout.getChildAt(layout.childCount - 1)
        layout.addView(microphone)
        val prefs = getSharedPreferences("snap_button", MODE_PRIVATE)
        val notifications = (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
        notifications.cancel(12)
        resumeOption = CheckBox(this).apply {
            text = "Show a restart shortcut after screen lock"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("resumeAfterLock", false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("resumeAfterLock", checked).apply()
                if (!checked) notifications.cancel(12)
                else if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7005)
                } else if (!notifications.areNotificationsEnabled()) {
                    isChecked = false
                    Toast.makeText(context, "Enable notifications for the restart shortcut.", Toast.LENGTH_LONG).show()
                }
            }
        }
        layout.addView(resumeOption)
        layout.addView(TextView(this).apply {
            text = "Unlock and tap the notification to approve capture again. Dismiss it to leave Snap Button off."
            setTextColor(Color.LTGRAY)
        })
        awaitingStart = state?.getBoolean("awaitingStart") == true
        CaptureService.session.observe(this) { status ->
            val active = status == CaptureService.Session.ACTIVE
            start.visibility = if (active) android.view.View.GONE else android.view.View.VISIBLE
            stop.visibility = if (active) android.view.View.VISIBLE else android.view.View.GONE
            microphone.isEnabled = !active
            if (awaitingStart) {
                awaitingStart = false
                if (active) moveTaskToBack(true)
                else if (status == CaptureService.Session.OVERLAY_REQUIRED) explainOverlay()
            }
        }
        action("Choose a button photo", false) { chooseCustomPhoto() }
        val frame = FrameLayout(this).apply {
            setPadding(dp(20), dp(24), dp(20), dp(24))
            addView(layout, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        }
        frame.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val target = minOf(dp(500), right - left - frame.paddingLeft - frame.paddingRight)
            if (target > 0 && layout.layoutParams.width != target) {
                layout.layoutParams = layout.layoutParams.apply { width = target }
            }
        }
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(ink)
            addView(frame)
        })
        if (this is ResumeActivity && state == null) begin()
        else if (state == null && CaptureService.session.value != CaptureService.Session.ACTIVE && !intent.getBooleanExtra("chooseCustomPhoto", false)) showCameraIntro()
        if (intent.getBooleanExtra("chooseCustomPhoto", false)) chooseCustomPhoto()
    }

    override fun onStart() {
        super.onStart()
        CaptureService.finishVideoIfRunning()
    }

    private fun showCameraIntro() {
        val frame = findViewById<FrameLayout>(android.R.id.content)
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            contentDescription = "Dancing camera. Tap to skip."
        }
        val video = VideoView(this)
        overlay.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        frame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        var finished = false
        fun finishIntro() {
            if (finished) return
            finished = true
            video.stopPlayback()
            overlay.animate().alpha(0f).setDuration(450).withEndAction {
                frame.removeView(overlay)
                val preferences = getSharedPreferences("snap_button", MODE_PRIVATE)
                if (lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED &&
                    !preferences.getBoolean("initialCaptureOffered", false)) {
                    preferences.edit().putBoolean("initialCaptureOffered", true).apply()
                    begin()
                }
            }.start()
        }
        video.setOnPreparedListener { player ->
            player.isLooping = false
            if (!finished) {
                player.setVolume(1f, 1f)
                video.start()
            }
        }
        video.setOnCompletionListener { finishIntro() }
        video.setOnErrorListener { _, _, _ -> finishIntro(); true }
        video.setVideoURI(Uri.parse("android.resource://$packageName/${R.raw.camera_intro}"))
        overlay.addView(Button(this).apply {
            text = "Skip"
            setOnClickListener { finishIntro() }
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END))
        overlay.setOnClickListener { finishIntro() }
        overlay.postDelayed({ finishIntro() }, 15000)
    }

    private fun chooseCustomPhoto() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, requestCustomPhoto)
    }

    private lateinit var resumeOption: CheckBox
    private lateinit var microphone: CheckBox
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7005 && grantResults.firstOrNull() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            resumeOption.isChecked = false
            Toast.makeText(this, "Restart shortcut off. Notifications are required.", Toast.LENGTH_LONG).show()
        }
        if (requestCode == 7003) {
            if (grantResults.firstOrNull() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                microphone.isChecked = false
                Toast.makeText(this, "Microphone off. Videos will be silent.", Toast.LENGTH_LONG).show()
            }
            begin()
        }
    }

    private var awaitingStart = false

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("awaitingStart", awaitingStart)
        super.onSaveInstanceState(outState)
    }

    private fun explainOverlay() {
        AlertDialog.Builder(this)
            .setTitle("Allow the floating button")
            .setMessage("Your phone needs one extra step. In Settings, select Snap Button, allow display over other apps, then go back to continue.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open settings") { _, _ ->
                try {
                    startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), 7004)
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(this, "Open Settings and search for Display over other apps.", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun begin() {
        if (awaitingStart || CaptureService.session.value == CaptureService.Session.ACTIVE) return
        val step = nextStep(android.os.Build.VERSION.SDK_INT, Settings.canDrawOverlays(this),
            CaptureService.session.value == CaptureService.Session.OVERLAY_REQUIRED,
            microphone.isChecked, checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
        when (step) {
            SetupStep.OVERLAY -> return explainOverlay()
            SetupStep.MICROPHONE -> return requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 7003)
            SetupStep.CAPTURE -> Unit
        }
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), requestCapture)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 7004) {
            if (Settings.canDrawOverlays(this)) begin()
            else Toast.makeText(this, "Floating button is off. Tap Start to try again.", Toast.LENGTH_LONG).show()
            return
        }
        if (requestCode == requestCustomPhoto && resultCode == RESULT_OK && data?.data != null) {
            val photo = data.data!!
            runCatching {
                contentResolver.takePersistableUriPermission(photo, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            getSharedPreferences("snap_button", MODE_PRIVATE).edit()
                .putString("custom_photo_uri", photo.toString())
                .putInt("design", 8)
                .apply()
            sendBroadcast(Intent(CaptureService.ACTION_CUSTOM_PHOTO_UPDATED).setPackage(packageName))
            Toast.makeText(this, "Your photo is now the Snap Button. Hold the button for 2.5 seconds to choose another.", Toast.LENGTH_LONG).show()
            moveTaskToBack(true)
        }
        if (requestCode == requestCapture && resultCode == RESULT_OK && data != null) {
            awaitingStart = true
            startForegroundService(Intent(this, CaptureService::class.java)
                .putExtra("useMicrophone", microphone.isChecked)
                .putExtra("resultCode", resultCode)
                .putExtra("captureData", data))
        } else if (requestCode == requestCapture) {
            Toast.makeText(this, "Capture cancelled. Tap Start when you're ready.", Toast.LENGTH_SHORT).show()
        }
    }
}