package com.jimjim.setlog

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

private val PERMISSIONS = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

@SuppressLint("MissingPermission")
@Composable
fun CaptureScreen(room: Room, onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    var cameraAllowed by remember { mutableStateOf(granted(Manifest.permission.CAMERA)) }
    var front by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var recordedMs by remember { mutableLongStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        cameraAllowed = granted(Manifest.permission.CAMERA)
    }
    LaunchedEffect(Unit) { if (!PERMISSIONS.all(::granted)) permissions.launch(PERMISSIONS) }

    /** 변환한 뒤 올리고 성공하면 닫는다 */
    fun upload(type: String, source: Uri, original: File? = null) {
        status = "변환하는 중"
        error = null
        scope.launch {
            var prepared: File? = null
            try {
                val file = if (type == "video/mp4") prepareVideo(context, source) else preparePhoto(context, source)
                prepared = file
                status = "올리는 중"
                Api.upload(room.id, file, type)
                toast(context, "올렸어요")
                onClose()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = errorText(e)
            } finally {
                prepared?.delete()
                original?.delete()
                status = null
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val type = context.contentResolver.getType(uri).orEmpty()
            upload(if (type.startsWith("video/")) "video/mp4" else "image/png", uri)
        }
    }

    val recorder = remember {
        Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)))
            .setTargetVideoEncodingBitRate(8_000_000) // 올리기 전에 5Mbps로 다시 변환
            .build()
    }
    val capture = remember { VideoCapture.withOutput(recorder) }
    val preview = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }

    DisposableEffect(cameraAllowed, front) {
        var provider: ProcessCameraProvider? = null
        var disposed = false
        if (cameraAllowed) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                if (disposed) return@addListener
                try {
                    val cameras = future.get()
                    provider = cameras
                    val view = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
                    cameras.unbindAll()
                    cameras.bindToLifecycle(
                        lifecycle,
                        if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA,
                        view, capture,
                    )
                } catch (e: Exception) {
                    error = "카메라를 열지 못했어요"
                }
            }, ContextCompat.getMainExecutor(context))
        }
        onDispose {
            disposed = true
            provider?.unbindAll()
        }
    }

    /** 화면을 벗어날 때의 녹화는 올리지 않는다 */
    val discard = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) {
        discard[0] = false
        onDispose {
            discard[0] = true
            recording?.stop()
        }
    }

    fun toggle() {
        recording?.let {
            it.stop()
            return
        }
        error = null
        recordedMs = 0
        val file = File(context.cacheDir, "record-${System.nanoTime()}.mp4")
        val options = FileOutputOptions.Builder(file).setDurationLimitMillis(MAX_VIDEO_MS).build()
        var pending = recorder.prepareRecording(context, options)
        if (granted(Manifest.permission.RECORD_AUDIO)) pending = pending.withAudioEnabled()
        recording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            recordedMs = event.recordingStats.recordedDurationNanos / 1_000_000
            if (event is VideoRecordEvent.Finalize) {
                recording = null
                val usable = !event.hasError() || event.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED
                when {
                    discard[0] -> file.delete()
                    usable && recordedMs >= 500 -> upload("video/mp4", Uri.fromFile(file), file)
                    else -> {
                        file.delete()
                        error = if (usable) "조금 더 길게 찍어 주세요" else "녹화하지 못했어요"
                    }
                }
            }
        }
    }

    // 변환과 업로드 중에는 뒤로 가기로 끊기지 않게
    BackHandler { if (status == null) onClose() }

    Column(Modifier.fillMaxSize()) {
        Header("지금 남기기", "최대 10초, ${room.name}", if (status == null) onClose else null)
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)
                .clip(RoundedCornerShape(22.dp)).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (cameraAllowed) {
                AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
            } else {
                Button(onClick = { permissions.launch(PERMISSIONS) }) { Text("카메라 권한 허용하기") }
            }
            status?.let {
                Column(
                    Modifier.fillMaxSize().background(Color(0xAA000000)),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text(it, color = Color.White, modifier = Modifier.padding(12.dp))
                }
            }
            Text(
                "00:%02d".format(recordedMs / 1000), style = StampStyle,
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
        LinearProgressIndicator(
            progress = { (recordedMs.toFloat() / MAX_VIDEO_MS).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        )
        error?.let { Text(it, Modifier.align(Alignment.CenterHorizontally)) }
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                enabled = status == null && recording == null,
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
            ) { Text("갤러리") }
            Button(
                enabled = status == null && cameraAllowed,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE5484D), contentColor = Color.White),
                onClick = ::toggle,
            ) { Text(if (recording == null) "촬영" else "끝내기") }
            TextButton(enabled = status == null && recording == null, onClick = { front = !front }) { Text("카메라 전환") }
        }
        Text(
            "갤러리 영상은 처음 10초만, 올리는 파일은 10MB까지예요",
            Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
        )
    }
}
