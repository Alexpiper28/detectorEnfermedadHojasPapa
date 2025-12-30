package com.example.agrovision

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.agrovision.databinding.ActivityCameraBinding
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.InputStream
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.ln

class CameraActivity : AppCompatActivity() {
    private lateinit var viewBinding: ActivityCameraBinding
    private var imageCapture: ImageCapture? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var cameraProvider: ProcessCameraProvider? = null

    private var ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var ortSession: OrtSession? = null

    private val classes = arrayOf(
        "Bacteria", "Fungi", "Sano", "Nematodo", "Peste", "Phytopthora", "Virus"
    )
    private val energyThreshold = -4.478297f

    private var currentBitmap: Bitmap? = null
    private var lastPrediction: String = ""

    private var detectionMode: String = "photo"
    private val cameraExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        viewBinding = ActivityCameraBinding.inflate(layoutInflater)
        setContentView(viewBinding.root)

        ViewCompat.setOnApplyWindowInsetsListener(viewBinding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        detectionMode = intent.getStringExtra("detectionMode") ?: "photo"

        viewBinding.oodText.setOnClickListener { resetCamera() }

        if (allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(
                this, REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS
            )
        }

        setupUI()

        viewBinding.imageCaptureButton.setOnClickListener { takePhoto() }
        viewBinding.btnSave.setOnClickListener { savePrediction() }
        viewBinding.btnCancel.setOnClickListener { resetCamera() }

        try {
            loadModel()
        } catch (e: Exception) {
            Log.e(TAG, "Error loading model", e)
            Toast.makeText(this, "Error al cargar el modelo.", Toast.LENGTH_LONG).show()
        }
    }

    private fun setupUI() {
        // Set the initial state FIRST, so the listener isn't triggered
        if (detectionMode == "live") {
            viewBinding.toggleGroup.check(R.id.liveModeButton)
        } else {
            viewBinding.toggleGroup.check(R.id.photoModeButton)
        }

        // Set the listener SECOND
        viewBinding.toggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                detectionMode = if (checkedId == R.id.liveModeButton) "live" else "photo"
                // Re-bind use cases without re-initializing the whole camera provider
                bindCameraUseCases()
            }
        }
    }

    private fun loadModel() {
        val inputStream: InputStream = assets.open("potato_leaf_disease_model.onnx")
        val modelBytes = inputStream.readBytes()
        ortSession = ortEnv.createSession(modelBytes)
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            cameraProvider = cameraProviderFuture.get()
            bindCameraUseCases() // Bind use cases once the provider is ready
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCameraUseCases() {
        val cameraProvider = cameraProvider ?: return // If provider is not ready, exit.

        val preview = Preview.Builder().build()
            .also { it.setSurfaceProvider(viewBinding.viewFinder.surfaceProvider) }

        val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

        cameraProvider.unbindAll()

        try {
            if (detectionMode == "live") {
                viewBinding.imageCaptureButton.visibility = View.GONE
                viewBinding.resultText.visibility = View.VISIBLE

                imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { it.setAnalyzer(cameraExecutor, ::analyzeFrame) }

                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalysis)

            } else { // Photo Mode
                viewBinding.imageCaptureButton.visibility = View.VISIBLE
                viewBinding.resultText.visibility = View.GONE
                imageAnalysis = null // Make sure analysis is stopped
                imageCapture = ImageCapture.Builder().build()
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageCapture)
            }
        } catch (exc: Exception) {
            Log.e(TAG, "Use case binding failed", exc)
        }
    }

    private fun analyzeFrame(imageProxy: ImageProxy) {
        val bitmap = imageProxyToBitmap(imageProxy)
        // If bitmap conversion fails, just close the proxy and wait for the next frame.
        if (bitmap == null) {
            imageProxy.close()
            return
        }

        val inputTensor = preprocessBitmap(bitmap)
        val inputName = ortSession?.inputNames?.iterator()?.next() ?: "input"
        val results = ortSession?.run(Collections.singletonMap(inputName, inputTensor))

        @Suppress("UNCHECKED_CAST")
        val logits = (results?.get(0)?.value as Array<FloatArray>)[0]

        val energy = calculateEnergy(logits)

        runOnUiThread {
            if (energy > energyThreshold) {
                viewBinding.resultText.text = "Enfoque una hoja de papa"
            } else {
                val (predIdx, confidence) = getPrediction(logits)
                viewBinding.resultText.text = "Enfermedad: ${classes[predIdx]} (${String.format("%.1f", confidence * 100)}%)"
            }
        }

        imageProxy.close()
    }


    private fun takePhoto() {
        val imageCapture = imageCapture ?: return

        imageCapture.takePicture(
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val bitmap = imageProxyToBitmap(image)
                    image.close()
                    if(bitmap != null) {
                        processImageAfterCapture(bitmap)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "Photo capture failed: ${exception.message}", exception)
                }
            }
        )
    }

    // THIS IS THE CRITICAL FIX
    private fun imageProxyToBitmap(image: ImageProxy): Bitmap? {
        // ImageAnalysis uses YUV_420_888, which isn't directly convertible by BitmapFactory.
        // CameraX's `toBitmap()` extension handles this conversion.
        val rotatedBitmap = image.toBitmap()

        // The rotation is still needed because toBitmap() doesn't handle EXIF rotation.
        val matrix = Matrix()
        matrix.postRotate(image.imageInfo.rotationDegrees.toFloat())

        return Bitmap.createBitmap(
            rotatedBitmap,
            0,
            0,
            rotatedBitmap.width,
            rotatedBitmap.height,
            matrix,
            true
        )
    }

    private fun processImageAfterCapture(bitmap: Bitmap) {
        currentBitmap = bitmap
        cameraProvider?.unbindAll()
        viewBinding.toggleGroup.visibility = View.GONE
        viewBinding.viewFinder.visibility = View.GONE
        viewBinding.capturedImage.visibility = View.VISIBLE
        viewBinding.capturedImage.setImageBitmap(bitmap)
        viewBinding.imageCaptureButton.visibility = View.GONE

        val inputTensor = preprocessBitmap(bitmap)
        val inputName = ortSession?.inputNames?.iterator()?.next() ?: "input"
        val results = ortSession?.run(Collections.singletonMap(inputName, inputTensor))

        @Suppress("UNCHECKED_CAST")
        val logits = (results?.get(0)?.value as Array<FloatArray>)[0]

        val energy = calculateEnergy(logits)

        if (energy > energyThreshold) {
            viewBinding.oodText.visibility = View.VISIBLE
            viewBinding.resultText.visibility = View.GONE
            viewBinding.buttonContainer.visibility = View.GONE

            viewBinding.viewFinder.postDelayed({ resetCamera() }, 3000)

        } else {
            val (predIdx, confidence) = getPrediction(logits)
            lastPrediction = classes[predIdx]
            viewBinding.resultText.text = "Enfermedad: ${classes[predIdx]}\nConfianza: ${String.format("%.2f", confidence * 100)}%"
            viewBinding.resultText.visibility = View.VISIBLE
            viewBinding.buttonContainer.visibility = View.VISIBLE
            viewBinding.oodText.visibility = View.GONE
        }
    }

    private fun preprocessBitmap(bitmap: Bitmap): OnnxTensor {
        val w = bitmap.width
        val h = bitmap.height
        val short = if (w < h) w else h
        val scale = 256f / short
        val newW = Math.round(w * scale)
        val newH = Math.round(h * scale)
        val resized = Bitmap.createScaledBitmap(bitmap, newW, newH, true)

        val left = (newW - 224) / 2
        val top = (newH - 224) / 2
        val cropped = Bitmap.createBitmap(resized, left, top, 224, 224)

        val floatBuffer = FloatBuffer.allocate(1 * 3 * 224 * 224)
        floatBuffer.rewind()

        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)

        val pixels = IntArray(224 * 224)
        cropped.getPixels(pixels, 0, 224, 0, 0, 224, 224)

        for (c in 0 until 3) {
            for (i in 0 until 224 * 224) {
                val pix = pixels[i]
                val value = when (c) {
                    0 -> (pix shr 16 and 0xFF) / 255f
                    1 -> (pix shr 8 and 0xFF) / 255f
                    else -> (pix and 0xFF) / 255f
                }
                floatBuffer.put((value - mean[c]) / std[c])
            }
        }
        floatBuffer.rewind()
        return OnnxTensor.createTensor(ortEnv, floatBuffer, longArrayOf(1, 3, 224, 224))
    }

    private fun calculateEnergy(logits: FloatArray): Float {
        val maxLogit = logits.maxOrNull() ?: 0f
        var sumExp = 0f
        for (logit in logits) {
            sumExp += exp(logit - maxLogit)
        }
        return -(maxLogit + ln(sumExp))
    }

    private fun getPrediction(logits: FloatArray): Pair<Int, Float> {
        val maxLogit = logits.maxOrNull() ?: 0f
        val exps = logits.map { exp(it - maxLogit) }
        val sumExps = exps.sum()
        val probs = exps.map { it / sumExps }
        val maxIdx = probs.indices.maxByOrNull { probs[it] } ?: 0
        return Pair(maxIdx, probs[maxIdx])
    }

    private fun savePrediction() {
        val bitmap = currentBitmap ?: return
        val filename = "${lastPrediction}_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.jpg"
        
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/EnfermedadesDetectadas")
            }
        }

        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
        uri?.let {
            contentResolver.openOutputStream(it).use { outputStream ->
                if (outputStream != null) {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 100, outputStream)
                }
            }
            Toast.makeText(this, "Imagen guardada", Toast.LENGTH_SHORT).show()
        }
        resetCamera()
    }

    private fun resetCamera() {
        viewBinding.toggleGroup.visibility = View.VISIBLE
        viewBinding.viewFinder.visibility = View.VISIBLE
        viewBinding.capturedImage.visibility = View.GONE
        viewBinding.resultText.visibility = View.GONE
        viewBinding.buttonContainer.visibility = View.GONE
        viewBinding.oodText.visibility = View.GONE
        bindCameraUseCases() // Re-bind instead of full restart
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }

    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                startCamera()
            } else {
                Toast.makeText(this, "Permisos no concedidos.", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    companion object {
        private const val TAG = "AgroVision"
        private const val REQUEST_CODE_PERMISSIONS = 10
        private val REQUIRED_PERMISSIONS = mutableListOf(
            Manifest.permission.CAMERA
        ).apply {
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }
}
