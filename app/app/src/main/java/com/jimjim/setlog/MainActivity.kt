package com.jimjim.setlog

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    /** 초대 링크로 들어온 코드 */
    private var inviteCode by mutableStateOf<String?>(null)
    /** 촬영 알림을 눌렀는지 */
    private var captureRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Api.init(applicationContext)
        trimCache(applicationContext)
        enableEdgeToEdge()
        if (savedInstanceState == null) read(intent)
        setContent {
            SetlogTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) {
                        App(
                            inviteCode = inviteCode,
                            onInvite = { inviteCode = it },
                            onInviteHandled = { inviteCode = null },
                            captureRequested = captureRequested,
                            onCaptureHandled = { captureRequested = false },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        read(intent)
    }

    private fun read(intent: Intent) {
        val data = intent.data
        if (intent.action == Intent.ACTION_VIEW && data?.host == BuildConfig.SERVER_HOST) {
            inviteCode = parseInvite(data.toString())
        }
        if (intent.action == Reminder.ACTION_CAPTURE) captureRequested = true
    }
}

@Composable
private fun App(
    inviteCode: String?,
    onInvite: (String) -> Unit,
    onInviteHandled: () -> Unit,
    captureRequested: Boolean,
    onCaptureHandled: () -> Unit,
) {
    var signedIn by remember { mutableStateOf(Api.token != null) }
    /** null: 아직 모름, "": 표시 ID를 정해야 함 */
    var publicId by remember { mutableStateOf<String?>(null) }
    var room by remember { mutableStateOf<Room?>(null) }

    LaunchedEffect(Unit) {
        Api.onSignedOut = {
            signedIn = false
            publicId = null
            room = null
        }
    }

    if (!signedIn) {
        LoginScreen(inviteCode, onSignedIn = { typed ->
            // 가입할 때 입력한 초대는 바로 방 참여로 이어진다
            typed?.let(onInvite)
            signedIn = true
        })
        return
    }
    if (publicId == null) {
        LoadingMe(onLoaded = { publicId = it })
        return
    }
    if (publicId == "") {
        PublicIdScreen(onDone = { publicId = it })
        return
    }

    val current = room
    if (current == null) {
        RoomsScreen(
            publicId = publicId!!,
            inviteCode = inviteCode,
            onInviteHandled = onInviteHandled,
            captureRequested = captureRequested,
            onOpen = { room = it },
        )
    } else {
        // 새 초대 링크가 오면 방 목록으로 돌아가 참여 창을 띄운다
        LaunchedEffect(inviteCode) { if (inviteCode != null) room = null }
        BackHandler { room = null }
        RoomScreen(
            room = current,
            captureRequested = captureRequested,
            onCaptureHandled = onCaptureHandled,
            onRoomChanged = { room = it },
            onClose = { room = null },
        )
    }
}
