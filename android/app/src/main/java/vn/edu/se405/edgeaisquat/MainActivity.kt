package vn.edu.se405.edgeaisquat

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import vn.edu.se405.edgeaisquat.camera.CameraAdapter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme { Surface(modifier = Modifier.fillMaxSize()) { CameraScreen(this) } }
        }
    }
}

@Composable
private fun CameraScreen(activity: ComponentActivity) {
    val context = LocalContext.current
    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(hasPermission()) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var frameSummary by remember { mutableStateOf("Đang chờ frame camera…") }
    var error by remember { mutableStateOf<String?>(null) }
    // Opt-in diagnostic only. At most one sampled image is displayed, never saved.
    var diagnosticVisible by rememberSaveable { mutableStateOf(false) }
    val diagnosticEnabled = remember { AtomicBoolean(diagnosticVisible) }
    val diagnosticGeneration = remember { AtomicLong(0) }
    var analyzerImage by remember { mutableStateOf<ImageBitmap?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }

    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = hasPermission()
                frameSummary = "Đang chờ frame camera…"
            } else if (event == Lifecycle.Event.ON_STOP) {
                frameSummary = "Camera tạm dừng khi ứng dụng ở nền."
                analyzerImage = null
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(previewView, granted) {
        val view = previewView
        if (view == null || !granted) {
            onDispose { }
        } else {
            val lastUpdate = AtomicLong(0)
            val updatePending = AtomicBoolean(false)
            val active = AtomicBoolean(true)
            var receivedCount = 0L // Written only by CameraX's single analyzer executor.
            lateinit var adapter: CameraAdapter
            adapter = CameraAdapter(context, activity, view, onFrame = { frame ->
                receivedCount++
                val now = SystemClock.elapsedRealtime()
                val previous = lastUpdate.get()
                if (now - previous >= 1000 && updatePending.compareAndSet(false, true)) {
                    lastUpdate.set(now)
                    val summary = "Frame #$receivedCount: ${frame.width} × ${frame.height}; đã xoay ${frame.rotationDegrees}°"
                    val epoch = frame.lifecycleEpoch
                    val generation = diagnosticGeneration.get()
                    try {
                        // Bitmap receives the already oriented, app-owned ARGB pixels.
                        // Never hold ImageProxy or queue samples for asynchronous work.
                        val sample = if (diagnosticEnabled.get()) {
                            Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888).asImageBitmap()
                        } else null
                        activity.runOnUiThread {
                            try {
                                if (active.get() && adapter.isCurrent(epoch)) {
                                    frameSummary = summary
                                    if (sample != null && diagnosticEnabled.get() && diagnosticGeneration.get() == generation) {
                                        analyzerImage = sample
                                    }
                                }
                            } finally {
                                updatePending.set(false)
                            }
                        }
                    } catch (error: Exception) {
                        updatePending.set(false)
                        throw error
                    }
                }
            }, onError = { error = it })
            error = null
            adapter.start()
            onDispose { active.set(false); analyzerImage = null; adapter.close() }
        }
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Edge AI Squat", style = MaterialTheme.typography.headlineMedium)
        if (!granted) {
            Text("Cấp quyền camera để xem hình và nhận frame trên thiết bị.")
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("Cấp quyền camera") }
            Button(onClick = {
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
            }) { Text("Mở cài đặt ứng dụng") }
        } else {
            Button(onClick = {
                diagnosticGeneration.incrementAndGet()
                diagnosticVisible = !diagnosticVisible
                diagnosticEnabled.set(diagnosticVisible)
                if (!diagnosticVisible) analyzerImage = null
            }) { Text(if (diagnosticVisible) "Ẩn ảnh analyzer" else "So sánh ảnh analyzer") }
            if (diagnosticVisible) {
                Text("Ảnh analyzer cập nhật khoảng mỗi giây, chỉ xem trong bộ nhớ; không lưu ảnh.")
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    if (diagnosticVisible) Text("Preview")
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(if (diagnosticVisible) 200.dp else 420.dp).clipToBounds(),
                        factory = {
                            PreviewView(it).apply {
                                // TextureView participates in Compose clipping and z-order.
                                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                scaleType = PreviewView.ScaleType.FIT_CENTER
                            }.also { view -> previewView = view }
                        },
                    )
                }
                if (diagnosticVisible) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Analyzer đã xoay")
                        val sample = analyzerImage
                        if (sample != null) {
                            Image(
                                bitmap = sample,
                                contentDescription = "Ảnh analyzer đã xoay",
                                modifier = Modifier.fillMaxWidth().height(200.dp).clipToBounds(),
                                contentScale = ContentScale.Fit,
                            )
                        } else Text("Đang chờ ảnh analyzer…")
                    }
                }
            }
            Text(frameSummary)
            Text("Chưa phân tích tư thế hay động tác.", style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
