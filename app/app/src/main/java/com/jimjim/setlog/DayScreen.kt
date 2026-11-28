package com.jimjim.setlog

import android.graphics.BitmapFactory
import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 하루의 시간 칸: 4시부터 다음 날 3시까지 */
private val HOURS = List(24) { (it + 4) % 24 }

private fun seoulNow() = ZonedDateTime.now(ZoneId.of("Asia/Seoul"))
private fun today() = seoulNow().minusHours(4).toLocalDate().toString()
fun dayLabel(day: String): String =
    LocalDate.parse(day).format(DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN))

/** fixedDay가 null이면 오늘 */
@Composable
fun DayScreen(room: Room, fixedDay: String?, onBack: () -> Unit, onCapture: (() -> Unit)?) {
    var day by remember { mutableStateOf(fixedDay ?: today()) }
    var currentHour by remember { mutableIntStateOf(seoulNow().hour) }
    var hour by remember { mutableIntStateOf(if (fixedDay == null) currentHour else 4) }
    var members by remember { mutableStateOf<List<Member>>(emptyList()) }
    var posts by remember { mutableStateOf<List<Post>>(emptyList()) }
    var version by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { version++ }
    // 화면을 켜 둔 동안 30초마다 새 게시물 확인
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            version++
        }
    }
    LaunchedEffect(room.id, version) {
        if (fixedDay == null) {
            val newHour = seoulNow().hour
            if (newHour != currentHour) {
                if (hour == currentHour) hour = newHour
                currentHour = newHour
                day = today()
            }
        }
        try {
            members = Api.members(room.id)
            posts = Api.posts(room.id, day)
            if (fixedDay != null && posts.none { it.hour == hour }) {
                hour = HOURS.firstOrNull { h -> posts.any { it.hour == h } } ?: hour
            }
            error = null
        } catch (e: ApiException) {
            error = e.message
        }
    }

    val shown = posts.filter { it.hour == hour }.associateBy { it.publicId }
    // 방을 나간 사람의 게시물도 보관 기간 동안 보여 준다
    val people = members + shown.values.filter { p -> members.none { it.publicId == p.publicId } }
        .map { Member(it.publicId, "나간 친구", false) }

    Column(Modifier.fillMaxSize()) {
        Header(
            room.name,
            error ?: "${dayLabel(day)}, ${shown.size}/${people.size}명 올림",
            onBack,
        )
        val rail = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, HOURS.indexOf(hour) - 3))
        LazyRow(
            state = rail,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
        ) {
            itemsIndexed(HOURS) { _, h ->
                val active = h == hour
                val colors = MaterialTheme.colorScheme
                Surface(
                    onClick = { hour = h },
                    shape = RoundedCornerShape(12.dp),
                    color = if (active) colors.onSurface else colors.surfaceVariant,
                    contentColor = if (active) colors.surface else colors.onSurface,
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$h", fontFamily = PlexMono)
                        Text(
                            if (posts.any { it.hour == h }) "●" else " ",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.primary,
                        )
                    }
                }
            }
        }

        // 4명까지는 위아래로, 그보다 많으면 두 줄로 나눈다
        val columns = if (people.size > 4) 2 else 1
        Column(Modifier.weight(1f).padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            people.chunked(columns).forEach { row ->
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    row.forEach { member ->
                        key(member.publicId) {
                            val post = shown[member.publicId]
                            val modifier = Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(14.dp))
                            if (post != null) {
                                key(post.id) {
                                    PostTile(post, member.nickname, selected == null, modifier) { selected = post.id }
                                }
                            } else {
                                val mine = member.nickname == room.nickname && onCapture != null &&
                                    day == today() && hour == currentHour
                                EmptyTile(member.nickname, mine, modifier) { if (mine) onCapture() }
                            }
                        }
                    }
                }
            }
        }
        Box(Modifier.padding(bottom = 8.dp))
    }

    posts.firstOrNull { it.id == selected }?.let { post ->
        PostSheet(post, onChanged = { version++ }, onDismiss = { selected = null })
    }
}

@Composable
private fun EmptyTile(nickname: String, mine: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.background(colors.surfaceVariant)
            .then(if (mine) Modifier.border(1.5.dp, colors.primary, RoundedCornerShape(14.dp)) else Modifier)
            .clickable(enabled = mine, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (mine) "지금 이 시간을 남겨 보세요" else "$nickname · 아직 없어요",
            textAlign = TextAlign.Center,
            color = if (mine) colors.primary else colors.onSurfaceVariant,
            modifier = Modifier.padding(8.dp),
        )
    }
}

@Composable
private fun PostTile(post: Post, nickname: String, playing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.background(Color.Black)) {
        MediaView(post, playing = playing, sound = false, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().clickable(onClick = onClick))
        Label(nickname, Modifier.align(Alignment.TopStart))
        val summary = post.reactions.joinToString(" ") { "${it.emoji}${it.count}" } +
            if (post.commentCount > 0) "  댓글 ${post.commentCount}" else ""
        if (summary.isNotBlank()) Label(summary.trim(), Modifier.align(Alignment.BottomStart))
        Text(
            "%02d:00".format(post.hour),
            style = StampStyle,
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color(0x66000000)).padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun Label(text: String, modifier: Modifier) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier.padding(8.dp)
            .background(Color(0x80000000), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** 게시물의 사진 또는 반복 재생 영상 */
@Composable
fun MediaView(post: Post, playing: Boolean, sound: Boolean, modifier: Modifier, fit: Boolean = false) {
    val context = LocalContext.current.applicationContext
    var attempt by remember { mutableIntStateOf(0) }
    val file by produceState<Result<File>?>(null, post.id, attempt) {
        value = try {
            Result.success(fetchMedia(context, post))
        } catch (e: ApiException) {
            Result.failure(e)
        }
    }
    val result = file
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            result == null -> Text("불러오는 중", color = Color.White)
            result.isFailure -> Text("다시 불러오기", color = Color.White, modifier = Modifier.clickable { attempt++ }.padding(16.dp))
            post.isVideo -> VideoView(result.getOrThrow(), playing, sound, fit)
            else -> {
                val image by produceState<android.graphics.Bitmap?>(null, result) {
                    value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(result.getOrThrow().path) }
                }
                image?.let {
                    Image(
                        it.asImageBitmap(), contentDescription = "사진",
                        contentScale = if (fit) ContentScale.Fit else ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoView(file: File, playing: Boolean, sound: Boolean, fit: Boolean) {
    val context = LocalContext.current
    var failed by remember(file) { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumed = false }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed = true }
    val player = remember(file) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            repeatMode = Player.REPEAT_MODE_ONE
            // 소리 없는 타일은 다른 앱의 음악을 멈추지 않는다
            volume = if (sound) 1f else 0f
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    failed = true
                }
            })
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, playing, resumed) { player.playWhenReady = playing && resumed }

    if (failed) {
        // 동시에 재생할 수 있는 영상 수는 휴대폰마다 다르다
        Text("눌러서 재생", color = Color.White)
    } else {
        key(player) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = {
                    // TextureView를 써야 둥근 모서리와 화면 전환이 자연스럽다
                    (LayoutInflater.from(it).inflate(R.layout.player, null) as PlayerView).apply {
                        resizeMode = if (fit) AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        this.player = player
                    }
                },
                onRelease = { it.player = null },
            )
        }
    }
}
