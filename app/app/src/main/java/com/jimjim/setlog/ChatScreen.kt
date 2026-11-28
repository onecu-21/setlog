package com.jimjim.setlog

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFormat = DateTimeFormatter.ofPattern("M/d HH:mm").withZone(ZoneId.of("Asia/Seoul"))

@Composable
fun ChatScreen(room: Room) {
    val (action, busy) = rememberAction()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var messages by remember { mutableStateOf<List<Message>>(emptyList()) }
    var socket by remember { mutableStateOf<WebSocket?>(null) }
    var myId by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var hasOlder by remember { mutableStateOf(false) }
    val list = rememberLazyListState()

    fun merge(new: List<Message>) {
        messages = (messages + new).distinctBy { it.id }.sortedBy { it.id }
    }

    // 화면이 보이는 동안만 연결하고, 끊기면 다시 연결
    LaunchedEffect(room.id) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val main = Handler(Looper.getMainLooper())
            while (true) {
                val closed = CompletableDeferred<Unit>()
                var current: WebSocket? = null
                try {
                    myId = Api.publicId()
                    current = Api.chat(room.id, object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            main.post { socket = webSocket }
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val data = runCatching { JSONObject(text).optJSONObject("message") }.getOrNull() ?: return
                            main.post { merge(listOf(message(data))) }
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(1000, null)
                            closed.complete(Unit)
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            closed.complete(Unit)
                        }
                    })
                    // 연결이 끊긴 사이의 메시지까지 받아 온다
                    val recent = Api.messages(room.id)
                    if (messages.isEmpty()) hasOlder = recent.size == 50
                    merge(recent)
                    closed.await()
                } catch (e: ApiException) {
                    // 잠시 뒤 다시 시도
                } finally {
                    current?.close(1000, null)
                    socket = null
                }
                delay(3_000)
            }
        }
    }
    val lastId = messages.lastOrNull()?.id
    LaunchedEffect(lastId) { if (messages.isNotEmpty()) list.scrollToItem(messages.lastIndex + 1) }

    Column(Modifier.fillMaxSize()) {
        Header("채팅", if (socket == null) "연결하는 중" else "${room.name}, 30일 보관")
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                if (hasOlder) {
                    TextButton(enabled = !busy, onClick = {
                        action {
                            val older = Api.messages(room.id, messages.first().id)
                            hasOlder = older.size == 50
                            merge(older)
                        }
                    }) { Text("이전 대화 보기") }
                }
            }
            items(messages, key = { it.id }) { item ->
                val mine = item.publicId == myId
                val colors = MaterialTheme.colorScheme
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                    Text(
                        "${item.nickname ?: "나간 친구"}  ${timeFormat.format(Instant.ofEpochSecond(item.createdAt))}",
                        style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                    )
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (mine) colors.primary else colors.surfaceVariant,
                        contentColor = if (mine) colors.onPrimary else colors.onSurface,
                        modifier = Modifier.widthIn(max = 280.dp),
                    ) { Text(item.text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
                }
            }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text, onValueChange = { text = it.take(1000) }, placeholder = { Text("메시지 보내기") },
                modifier = Modifier.weight(1f).padding(end = 8.dp), maxLines = 4,
            )
            Button(
                enabled = socket != null && text.isNotBlank(),
                onClick = {
                    if (socket?.send(JSONObject().put("text", text.trim()).toString()) == true) text = ""
                },
            ) { Text("보내기") }
        }
    }
}
