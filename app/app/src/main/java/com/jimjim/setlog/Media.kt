package com.jimjim.setlog

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.container.Mp4LocationData
import androidx.media3.effect.Presentation
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val MAX_UPLOAD_BYTES = 10L * 1024 * 1024
const val MAX_VIDEO_MS = 10_000L
private const val LONG_SIDE = 1920
private const val SHORT_SIDE = 1080
private const val VIDEO_BITRATE = 5_000_000

private fun workFile(context: Context, suffix: String) =
    File(File(context.cacheDir, "upload").apply { mkdirs() }, "${System.nanoTime()}$suffix")

private fun checkSize(file: File): File {
    if (file.length() > MAX_UPLOAD_BYTES) {
        file.delete()
        throw ApiException("file_too_large", "10MB를 넘어 업로드할 수 없어요")
    }
    return file
}

/** 긴 변 1920px 이하의 PNG로 다시 저장. 다시 인코딩하므로 위치 같은 EXIF 정보가 남지 않는다 */
suspend fun preparePhoto(context: Context, uri: Uri): File = withContext(Dispatchers.IO) {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val long = max(info.size.width, info.size.height)
        if (long > LONG_SIDE) {
            val scale = LONG_SIDE.toFloat() / long
            decoder.setTargetSize(
                max(1, (info.size.width * scale).toInt()),
                max(1, (info.size.height * scale).toInt()),
            )
        }
    }
    val file = workFile(context, ".png")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bitmap.recycle()
    checkSize(file)
}

/** 회전을 반영한 화면 기준 크기 */
private fun videoSize(context: Context, uri: Uri): Pair<Int, Int> {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        fun read(key: Int) = retriever.extractMetadata(key)?.toIntOrNull() ?: 0
        val width = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val height = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val rotation = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        return if (rotation % 180 == 0) width to height else height to width
    } finally {
        retriever.release()
    }
}

/** 처음 10초, H.264, FHD 이하, 약 5Mbps로 변환 */
@OptIn(UnstableApi::class)
suspend fun prepareVideo(context: Context, uri: Uri): File {
    val (width, height) = withContext(Dispatchers.IO) { videoSize(context, uri) }
    if (width <= 0 || height <= 0) throw ApiException("invalid_video", "영상을 읽지 못했어요")
    val scale = min(1f, min(LONG_SIDE.toFloat() / max(width, height), SHORT_SIDE.toFloat() / min(width, height)))
    fun even(value: Float) = (value / 2).roundToInt() * 2
    val effects = if (scale < 1f) {
        listOf(Presentation.createForWidthAndHeight(even(width * scale), even(height * scale), Presentation.LAYOUT_SCALE_TO_FIT))
    } else {
        emptyList()
    }
    val item = MediaItem.Builder()
        .setUri(uri)
        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(MAX_VIDEO_MS).build())
        .build()
    val edited = EditedMediaItem.Builder(item).setEffects(Effects(emptyList(), effects)).build()
    val output = workFile(context, ".mp4")

    withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                // 갤러리 영상에 들어 있는 촬영 위치 같은 정보는 빼고 저장
                .setMuxerFactory(
                    InAppMp4Muxer.Factory { entries ->
                        entries.removeAll { it is Mp4LocationData || it is MdtaMetadataEntry }
                    },
                )
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(context)
                        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(VIDEO_BITRATE).build())
                        .build(),
                )
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        continuation.resume(Unit)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        output.delete()
                        continuation.resumeWithException(ApiException("convert_failed", "이 영상은 변환하지 못했어요"))
                    }
                })
                .build()
            continuation.invokeOnCancellation {
                android.os.Handler(context.mainLooper).post { transformer.cancel() }
            }
            transformer.start(edited, output.path)
        }
    }
    return checkSize(output)
}

fun cachedMedia(context: Context, post: Post) =
    File(File(context.cacheDir, "media").apply { mkdirs() }, "${post.id}.${if (post.isVideo) "mp4" else "png"}")

suspend fun fetchMedia(context: Context, post: Post): File =
    cachedMedia(context, post).also { if (!it.exists()) Api.download(post.id, it) }

/** 보관 기간이 지난 캐시 삭제 */
fun trimCache(context: Context) {
    val limit = System.currentTimeMillis() - 8L * 86_400_000
    File(context.cacheDir, "media").listFiles()?.filter { it.lastModified() < limit }?.forEach { it.delete() }
    File(context.cacheDir, "upload").listFiles()?.forEach { it.delete() }
}

/** 하루치를 다운로드/setlog 폴더에 ZIP으로 저장. 이미 압축된 파일이라 압축 없이 묶는다 */
suspend fun saveDayZip(
    context: Context, room: Room, day: String, onProgress: (Int, Int) -> Unit,
): String {
    val posts = Api.posts(room.id, day).sortedBy { (it.hour + 20) % 24 }
    if (posts.isEmpty()) throw ApiException("empty_day", "저장할 파일이 없어요")
    val files = posts.mapIndexed { index, post ->
        onProgress(index, posts.size)
        post to fetchMedia(context, post)
    }
    val safe = { text: String -> text.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_") }
    val name = "setlog_${safe(room.name)}_$day.zip"
    withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/setlog")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw ApiException("save_failed", "파일을 만들지 못했어요")
        try {
            ZipOutputStream(resolver.openOutputStream(target)!!.buffered()).use { zip ->
                files.forEach { (post, file) ->
                    // 방을 나간 뒤 같은 표시 이름이 겹쳐도 파일 이름은 유일하게
                    val entryName = "%02d시_%s_%s.%s".format(
                        post.hour, safe(post.nickname ?: "나간친구"), post.publicId, file.extension,
                    )
                    val bytes = file.readBytes() // 파일 하나는 최대 10MB
                    zip.putNextEntry(ZipEntry(entryName).apply {
                        method = ZipEntry.STORED
                        size = bytes.size.toLong()
                        compressedSize = size
                        crc = CRC32().apply { update(bytes) }.value
                    })
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            resolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(target, null, null)
            throw ApiException("save_failed", "저장 공간을 확인해 주세요")
        }
    }
    return "다운로드/setlog/$name"
}
