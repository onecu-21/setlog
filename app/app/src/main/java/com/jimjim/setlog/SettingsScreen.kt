package com.jimjim.setlog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class Ask { NONE, NICKNAME, REISSUE, LEAVE }

@Composable
fun SettingsScreen(room: Room, onRoomChanged: (Room) -> Unit, onLeft: () -> Unit) {
    val context = LocalContext.current
    val (action, busy) = rememberAction()
    var members by remember { mutableStateOf<List<Member>>(emptyList()) }
    var interval by remember { mutableIntStateOf(Reminder.interval(context)) }
    var ask by remember { mutableStateOf(Ask.NONE) }
    val link = "https://${BuildConfig.SERVER_HOST}/i/${room.inviteToken}"
    LaunchedEffect(room.id, room.nickname) { action { members = Api.members(room.id) } }

    Column(Modifier.fillMaxSize()) {
        Header("방 설정", room.name)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("초대 코드", style = MaterialTheme.typography.labelMedium)
            Text(room.inviteCode, fontFamily = PlexMono, fontSize = 30.sp)
            Button(modifier = Modifier.fillMaxWidth(), onClick = {
                val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "'${room.name}' 방에 초대할게\n$link")
                context.startActivity(Intent.createChooser(share, "초대 링크 보내기"))
            }) { Text("초대 링크 보내기") }
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("초대 링크", link))
                toast(context, "초대 링크를 복사했어요")
            }) { Text("초대 링크 복사") }
            if (room.isOwner) TextButton(onClick = { ask = Ask.REISSUE }) { Text("초대 코드 새로 발급") }

            Text("촬영 알림 (모든 방 공통)", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to "매시간", 3 to "3시간마다", 0 to "끔").forEach { (value, label) ->
                    FilterChip(selected = interval == value, label = { Text(label) }, onClick = {
                        interval = value
                        Reminder.setInterval(context, value)
                    })
                }
            }

            Text("멤버 ${members.size}명", fontWeight = FontWeight.Bold)
            members.forEach { Text("${it.nickname}  @${it.publicId}${if (it.isOwner) "  방장" else ""}") }
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { ask = Ask.NICKNAME }) {
                Text("내 닉네임 바꾸기 (${room.nickname})")
            }
            TextButton(onClick = { ask = Ask.LEAVE }) { Text("방 나가기", color = MaterialTheme.colorScheme.error) }
        }
    }

    val close = { ask = Ask.NONE }
    when (ask) {
        Ask.NICKNAME -> InputDialog(
            "닉네임 바꾸기", listOf("이 방에서 쓸 닉네임" to room.nickname), "바꾸기", busy = busy, onDismiss = close,
        ) { (nickname) ->
            action {
                onRoomChanged(Api.updateMe(room.id, nickname = nickname))
                close()
            }
        }
        Ask.REISSUE -> ConfirmDialog("초대 코드 새로 발급", "이전 코드와 링크는 사용할 수 없게 돼요.", "발급", close) {
            action {
                val (code, token) = Api.reissueInvite(room.id)
                onRoomChanged(room.copy(inviteCode = code, inviteToken = token))
            }
        }
        Ask.LEAVE -> ConfirmDialog("방 나가기", "마지막 사람이 나가면 방과 게시물이 모두 삭제돼요.", "나가기", close) {
            action {
                Api.leave(room.id)
                onLeft()
            }
        }
        Ask.NONE -> Unit
    }
}
