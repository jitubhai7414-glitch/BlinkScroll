package com.jitubhai.blinkscroll

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private var bothEyesClosedStart = 0L
    private var rightEyeClosedStart = 0L
    private var leftEyeClosedStart = 0L
    private var pauseTriggered = false
    private val cameraExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 100, 64, 64)
        }

        val title = TextView(this).apply {
            text = "BlinkScroll Setup"
            textSize = 24f
        }

        val info = TextView(this).apply {
            text = "\n• दोनों आँखें या दाईं आँख (~1 सेकंड) = अगली रील\n• दोनों आँखें (3 सेकंड) = वीडियो पॉज़ + वाइब्रेशन\n• बाईं आँख (~1 सेकंड) = पिछली रील\n"
            textSize = 16f
        }

        val btnPermission = Button(this).apply {
            text = "1. कैमरा परमिशन दें"
            setOnClickListener {
                ActivityCompat.requestPermissions(
                    this@MainActivity,
                    arrayOf(Manifest.permission.CAMERA),
                    101
                )
            }
        }

        val btnAccessibility = Button(this).apply {
            text = "2. Accessibility सर्विस चालू करें"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val btnStart = Button(this).apply {
            text = "3. ट्रैकिंग शुरू करें"
            setOnClickListener {
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED
                ) {
                    startCamera()
                    Toast.makeText(this@MainActivity, "BlinkScroll चालू है! अब Instagram खोलें।", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this@MainActivity, "पहले कैमरा परमिशन दें", Toast.LENGTH_SHORT).show()
                }
            }
        }

        layout.addView(title)
        layout.addView(info)
        layout.addView(btnPermission)
        layout.addView(btnAccessibility)
        layout.addView(btnStart)
        setContentView(layout)
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            val options = FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .build()

            val detector = FaceDetection.getClient(options)

            imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                processImage(imageProxy, detector)
            }

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    imageAnalysis
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    private fun processImage(imageProxy: ImageProxy, detector: com.google.mlkit.vision.face.FaceDetector) {
        val mediaImage = imageProxy.image ?: run {
            imageProxy.close()
            return
        }
        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

        detector.process(image)
            .addOnSuccessListener { faces ->
                val face = faces.firstOrNull() ?: return@addOnSuccessListener
                val leftOpen = face.leftEyeOpenProbability ?: 1f
                val rightOpen = face.rightEyeOpenProbability ?: 1f
                val now = System.currentTimeMillis()

                val leftClosed = leftOpen < 0.3f
                val rightClosed = rightOpen < 0.3f

                if (leftClosed && rightClosed) {
                    if (bothEyesClosedStart == 0L) bothEyesClosedStart = now
                    val duration = now - bothEyesClosedStart
                    if (duration >= 3000 && !pauseTriggered) {
                        pauseTriggered = true
                        vibrate()
                        BlinkAccessibilityService.instance?.tapCenter()
                    }
                } else {
                    if (bothEyesClosedStart != 0L) {
                        val duration = now - bothEyesClosedStart
                        if (duration in 700..2500) {
                            BlinkAccessibilityService.instance?.swipeUp()
                        }
                        bothEyesClosedStart = 0L
                        pauseTriggered = false
                    }
                }

                if (rightClosed && !leftClosed) {
                    if (rightEyeClosedStart == 0L) rightEyeClosedStart = now
                } else {
                    if (rightEyeClosedStart != 0L) {
                        val duration = now - rightEyeClosedStart
                        if (duration in 500..2000) {
                            BlinkAccessibilityService.instance?.swipeUp()
                        }
                        rightEyeClosedStart = 0L
                    }
                }

                if (leftClosed && !rightClosed) {
                    if (leftEyeClosedStart == 0L) leftEyeClosedStart = now
                } else {
                    if (leftEyeClosedStart != 0L) {
                        val duration = now - leftEyeClosedStart
                        if (duration in 500..2000) {
                            BlinkAccessibilityService.instance?.swipeDown()
                        }
                        leftEyeClosedStart = 0L
                    }
                }
            }
            .addOnCompleteListener {
                imageProxy.close()
            }
    }

    private fun vibrate() {
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(150, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(150)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}
