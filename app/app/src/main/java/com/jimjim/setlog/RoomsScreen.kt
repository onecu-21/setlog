package com.jimjim.setlog

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

private enum class Dialog { NONE, CREATE, JOIN }

@Composable
fun RoomsScreen(
    publicId: String,
    inviteCode: String?,
    onInviteHandled: () -> Unit,
    captureRequested: Boolean,
    onOpen: (Room) -> Unit,
) {
    val context = LocalContext.current
    val (action, busy) = rememberAction()
    var rooms by remember { mutableStateOf<List<Room>?>(null) }
    var dialog by remember { mutableStateOf(Dialog.NONE) }
    var invitePreview by remember { mutableStateOf<String?>(null) }

    fun refresh() = action {
        val loaded = Api.rooms()
        rooms = loaded
        // 알림을 눌렀고 방이 하나면 바로 촬영으로
        if (captureRequested && inviteCode == null && loaded.size == 1) onOpen(loaded[0])
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        Reminder.schedule(context)
    }
    LaunchedEffect(Unit) {
        Reminder.schedule(context)
        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(inviteCode) {
        invitePreview = null
        if (inviteCode != null) {
            try {
                val (name, count) = Api.invite(inviteCode)
                invitePreview = "'$name' 방에 참여할까요? 지금 ${count}명이 있어요."
            } catch (e: ApiException) {
                toast(context, e.message!!)
                onInviteHandled()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Header("내 방", "@$publicId")
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(rooms.orEmpty(), key = { it.id }) { room ->
                Card(onClick = { onOpen(room) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(room.name, fontWeight = FontWeight.Bold)
                        Text(
                            "${room.memberCount}명, 이번 시간에 ${room.postedNow}명이 올렸어요",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (rooms?.isEmpty() == true) {
                item { Text("아직 방이 없어요. 새로 만들거나 초대 코드로 참여해 보세요.", Modifier.padding(vertical = 24.dp)) }
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { dialog = Dialog.JOIN }, modifier = Modifier.fillMaxWidth()) { Text("초대 코드로 참여하기") }
            Button(onClick = { dialog = Dialog.CREATE }, modifier = Modifier.fillMaxWidth()) { Text("새 방 만들기") }
            TextButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    action {
                        Api.logout()
                        Reminder.schedule(context)
                        Api.onSignedOut()
                    }
                },
            ) { Text("로그아웃") }
        }
    }

    val preview = invitePreview
    if (inviteCode != null && preview != null) {
        InputDialog(
            "방 초대", listOf("이 방에서 쓸 닉네임" to ""), "참여하기", message = preview, busy = busy,
            onDismiss = onInviteHandled,
        ) { (nickname) ->
            action {
                val room = Api.joinRoom(inviteCode, nickname)
                onInviteHandled()
                onOpen(room)
            }
        }
    } else if (dialog == Dialog.CREATE) {
        InputDialog(
            "새 방 만들기", listOf("방 이름" to "", "이 방에서 쓸 닉네임" to ""), "만들기", busy = busy,
            onDismiss = { dialog = Dialog.NONE },
        ) { (name, nickname) -> action { onOpen(Api.createRoom(name, nickname)) } }
    } else if (dialog == Dialog.JOIN) {
        InputDialog(
            "초대 코드로 참여", listOf("초대 코드 또는 링크" to "", "이 방에서 쓸 닉네임" to ""), "참여하기", busy = busy,
            onDismiss = { dialog = Dialog.NONE },
        ) { (input, nickname) ->
            action {
                val invite = parseInvite(input) ?: throw ApiException("invite_not_found", "초대 코드나 링크를 확인해 주세요")
                onOpen(Api.joinRoom(invite, nickname))
            }
        }
    }
}
