package com.example.testingbiometric

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.location.Address
import android.location.Geocoder
import android.media.Image
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.example.testingbiometric.Biometric.BiometricAuthenticator
import com.example.testingbiometric.Location.LocationRepository
import com.example.testingbiometric.Location.LocationService
import com.example.testingbiometric.screen.PinLockScreen
import com.example.testingbiometric.ui.theme.TestingBiometricTheme
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.integration.android.IntentIntegrator
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import java.util.EnumMap
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : FragmentActivity() {
    private lateinit var biometricAuthenticator: BiometricAuthenticator
    private val qrCodeWidthPixels = 500
    private val requestPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val fineGranted = result[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
            val coarseGranted = result[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
            if (fineGranted || coarseGranted) {
                startLocationService()
                startCollectingLocation()
            } else {
                Log.e("MainActivity", "Location permission denied")
            }
        }
    private var lat by mutableStateOf(0.0)
    private var long by mutableStateOf(0.0)
    private var scan by  mutableStateOf(false)

    var scannedResult by mutableStateOf<String?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        biometricAuthenticator = BiometricAuthenticator(this)
        val fragmentActivity = this
        super.onCreate(savedInstanceState)
        setContent {
            TestingBiometricTheme {
                var inputData by remember { mutableStateOf("") }

                val qrCodeBitmap = generateQRCode(inputData)

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .systemBarsPadding()
                        .padding(16.dp)
                ) {
                    OutlinedTextField(
                        value = inputData,
                        onValueChange = { inputData = it },
                        label = { Text("Enter Data to generate QR code") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if(!inputData.isEmpty()){
                    // --- QR Code Display ---
                        qrCodeBitmap?.let { bitmap ->
                            androidx.compose.foundation.Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = "QR Code",
                                modifier = Modifier
                                    .size(200.dp)
                                    .padding(16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))

                    // --- Location Service Controls ---
                    Button(onClick = { checkPermissionsAndStart() }) {
                        Text("Start Location Service")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = { stopLocationService() }) {
                        Text("Stop Location Service")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = "Current Location: ${lat} , ${long}")
                    val geocoder = Geocoder(this@MainActivity, Locale.getDefault())
                    val addresses = geocoder.getFromLocation(lat, long, 1)
                    if (!addresses.isNullOrEmpty()) {
                        val address: Address = addresses[0]
                        address.getAddressLine(0) // Full address line
                        Text(text = "Address: $address")
                    } else {
                        "Address not found"
                    }
                    // --- QR Scanner ---
                    Button(
                        onClick = { scan = true },
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        Text("Scan QR Code")
                    }
                    Button(
                        onClick = { openGallery() },
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        Text("Pick QR from Gallery")
                    }

                    scannedResult?.let {
                        Text(
                            text = "QR Result: $it",
                            modifier = Modifier.padding(top = 16.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(24.dp))

//                    // --- Biometric Authentication ---
                    BiometricScreen(
                        biometricAuthenticator = biometricAuthenticator,
                        fragmentActivity = fragmentActivity
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // --- Extra Content (Your App) ---
//                    MyApp()
                }

                // Separate scanner overlay
                if (scan) {
                    QrScannerScreen()
                }
            }

        }
    }
    fun scanFromImageUri(context: Context, uri: Uri, onResult: (String?) -> Unit) {
        val inputImage = InputImage.fromFilePath(context, uri)
        val barcodeScanner: BarcodeScanner = BarcodeScanning.getClient()
        barcodeScanner.process(inputImage)
            .addOnSuccessListener { barcodes ->
                if (barcodes.isNotEmpty()) {
                    onResult(barcodes.first().rawValue)
                } else {
                    onResult(null)
                    scannedResult = "Cannot Recognized please scan again"
                }
            }
            .addOnFailureListener {
                onResult(null)
                scannedResult = "Cannot Recognized please scan again"
            }
    }

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let {
                scanFromImageUri(this, it) { result ->
                    scannedResult = result
                }
            }
        }
    private fun openGallery() {
        // "image/*" means all image types (jpeg, png, etc.)
        pickImageLauncher.launch("image/*")

    }

    private fun generateQRCode(data: String): Bitmap? {
        val bitMatrix: BitMatrix = try {
            val hints = EnumMap<EncodeHintType, Any>(EncodeHintType::class.java)
            hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
            MultiFormatWriter().encode(
                data,
                BarcodeFormat.QR_CODE,
                qrCodeWidthPixels,
                qrCodeWidthPixels,
                hints
            )
        } catch (e: Exception) {
            e.printStackTrace()
            return null
        }

        val qrCodeWidth = bitMatrix.width
        val qrCodeHeight = bitMatrix.height
        val pixels = IntArray(qrCodeWidth * qrCodeHeight)

        for (y in 0 until qrCodeHeight) {
            val offset = y * qrCodeWidth
            for (x in 0 until qrCodeWidth) {
                pixels[offset + x] = if (bitMatrix[x, y]) {
                    resources.getColor(R.color.black, theme)
                } else {
                    resources.getColor(R.color.white, theme)
                }
            }
        }

        val qrBitmap = Bitmap.createBitmap(qrCodeWidth, qrCodeHeight, Bitmap.Config.RGB_565)
        qrBitmap.setPixels(pixels, 0, qrCodeWidth, 0, 0, qrCodeWidth, qrCodeHeight)

        // Try to add logo safely
        val logoBitmap = BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)
        val scaledLogoBitmap = logoBitmap?.let {
            Bitmap.createScaledBitmap(it, qrCodeWidth / 4, qrCodeHeight / 4, false)
        }

        return if (scaledLogoBitmap != null) {
            combineBitmaps(qrBitmap, scaledLogoBitmap)
        } else {
            qrBitmap
        }
    }

    private fun combineBitmaps(backgroundBitmap: Bitmap, overlayBitmap: Bitmap): Bitmap {
        val combinedBitmap = Bitmap.createBitmap(backgroundBitmap.width, backgroundBitmap.height,
            backgroundBitmap.config!!
        )
        val canvas = Canvas(combinedBitmap)
        canvas.drawBitmap(backgroundBitmap, 0f, 0f, null)
        val left = (backgroundBitmap.width - overlayBitmap.width) / 2
        val top = (backgroundBitmap.height - overlayBitmap.height) / 2
        canvas.drawBitmap(overlayBitmap, left.toFloat(), top.toFloat(), null)
        return combinedBitmap
    }

    private fun checkPermissionsAndStart() {
        val fineGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val coarseGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (fineGranted || coarseGranted) {
            startLocationService()
            startCollectingLocation()
        } else {
            requestPermissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    private fun startLocationService() {
        val intent = Intent(applicationContext, LocationService::class.java).apply {
            action = LocationService.ACTION_START
        }
        ContextCompat.startForegroundService(applicationContext, intent)
    }

    private fun stopLocationService() {
        val intent = Intent(applicationContext, LocationService::class.java).apply {
            action = LocationService.ACTION_STOP
        }
        startService(intent)
    }
    private fun startCollectingLocation() {
        // Collect location only after permission granted
        lifecycleScope.launchWhenStarted {
            LocationRepository.locationFlow
                .catch { e -> Log.e("MainActivity", "Flow error: ${e.message}") }
                .collectLatest { loc ->
                    loc?.let { (lat, long) ->
                        this@MainActivity.lat = lat
                        this@MainActivity.long = long
                    }
                }
        }
    }
    @Composable
    fun MyApp() {
        PinLockScreen(
            correctPin = "1234",
            onPinCorrect = { /* Navigate to home screen */ },
            onPinIncorrect = { /* Show error snackbar/toast */ }
        )
    }

    @Composable
    fun BiometricScreen(
        biometricAuthenticator: BiometricAuthenticator,
        fragmentActivity: FragmentActivity
    ) {
        var message by remember { mutableStateOf("Tap Authenticate") }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(text = message)


            Button(
                onClick = {
                    biometricAuthenticator.promptBiometricAuth(
                        title = "Biometric Authentication",
                        subTitle = "Authenticate to continue",
                        negativeButtonText = "Cancel",
                        fragmentActivity = fragmentActivity,
                        onSuccess = {
                            message = "Authentication successful ✅"
                        },
                        onFailed = {
                            message = "Authentication failed ❌"
                        },
                        onError = { _, errorMessage ->
                            message = "Error: $errorMessage"
                        }
                    )
                }
            ) {
                Text("Authenticate")
            }
        }
    }


    @Composable
    fun QrScannerScreen() {
        val context = LocalContext.current
        var hasCameraPermission by remember {
            mutableStateOf(
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            )
        }

        val launcher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            hasCameraPermission = isGranted
            if (!isGranted) {
                Toast.makeText(context, "Camera permission is required.", Toast.LENGTH_LONG).show()
            }
        }

        LaunchedEffect(key1 = Unit) {
            if (!hasCameraPermission) {
                launcher.launch(Manifest.permission.CAMERA)
            }
        }

        if (hasCameraPermission) {
            CameraPreview()
        } else {
            // You could show a message here asking for permission
        }
    }

    @Composable
    fun CameraPreview() {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    this.scaleType = PreviewView.ScaleType.FILL_CENTER
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = { previewView ->
                startCamera(context, lifecycleOwner, previewView, cameraExecutor) { qrCodeValue ->
                    Toast.makeText(context, "QR Code: $qrCodeValue", Toast.LENGTH_LONG).show()
                    scan = false;
                }
            }
        )
        // Clean up the executor when the composable leaves the screen
        DisposableEffect(key1 = Unit) {
            onDispose {
                cameraExecutor.shutdown()
            }
        }
    }
    // The core camera and analyzer logic
    private fun startCamera(
        context: Context,
        lifecycleOwner: androidx.lifecycle.LifecycleOwner,
        previewView: PreviewView,
        cameraExecutor: ExecutorService,
        onQrCodeScanned: (String) -> Unit
    ) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val barcodeScanner = BarcodeScanning.getClient()

            val imageAnalyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor, BarcodeAnalyzer(barcodeScanner) { qrCodeValue ->
                        // Callback to the composable when a QR code is found
                        onQrCodeScanned(qrCodeValue)
                        cameraProvider.unbindAll() // Stop the camera after a successful scan
                    })
                }

            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(lifecycleOwner, cameraSelector, preview, imageAnalyzer)
            } catch (exc: Exception) {
                Log.e("QrScanner", "Camera bind failed", exc)
            }
        }, ContextCompat.getMainExecutor(context))
    }
    class BarcodeAnalyzer(
        private val barcodeScanner: BarcodeScanner,
        private val onBarcodeScanned: (String) -> Unit
    ) : ImageAnalysis.Analyzer {

        @androidx.camera.core.ExperimentalGetImage
        override fun analyze(imageProxy: ImageProxy) {
            val mediaImage: Image? = imageProxy.image
            if (mediaImage != null) {
                val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

                barcodeScanner.process(inputImage)
                    .addOnSuccessListener { barcodes ->
                        if (barcodes.isNotEmpty()) {
                            val rawValue = barcodes.first().rawValue
                            if (rawValue != null) {
                                onBarcodeScanned(rawValue)
                            }
                        }
                    }
                    .addOnFailureListener { }
                    .addOnCompleteListener {
                        imageProxy.close()
                    }
            }
        }
    }
}