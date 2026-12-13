package com.jimjim.setlog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

@Composable
private fun CenterColumn(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
fun LoginScreen(linkInvite: String?, onSignedIn: (String?) -> Unit) {
    val (action, busy) = rememberAction()
    var notice by remember { mutableStateOf<String?>(null) }
    var askInvite by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }

    fun start(manual: Boolean) {
        notice = null
        action {
            val entered = parseInvite(typed)
            try {
                Api.login(entered ?: linkInvite)
                // 복구 코드는 방 초대가 아니다
                onSignedIn(entered?.takeUnless(::isRecoveryCode))
            } catch (e: ApiException) {
                if (e.code == "invite_required" || e.code == "invalid_recovery_code") askInvite = true
                // 인원 제한 안내처럼 긴 문구는 화면에 남긴다. 처음 자동 확인에서는 초대 안내를 생략
                if (manual || e.code != "invite_required") notice = e.message
            }
        }
    }
    // 이미 가입한 기기는 바로 들어간다
    LaunchedEffect(Unit) { start(manual = false) }

    CenterColumn {
        Text("15:00", fontFamily = PlexMono, fontSize = 60.sp, color = MaterialTheme.colorScheme.primary)
        Text("지금 뭐 해?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("친구들과 하루를 한 시간씩 남겨요", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (linkInvite != null) Text("초대 링크를 확인했어요", color = MaterialTheme.colorScheme.primary)
        if (askInvite) {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                label = { Text("초대 코드, 링크 또는 복구 코드") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = { start(manual = true) }) {
            Text(if (busy) "확인하는 중" else "이 휴대폰으로 시작하기")
        }
        notice?.let { Text(it, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.error) }
        Text(
            "계정은 이 휴대폰에 묶여요. 앱을 지우면 운영자에게 복구 코드를 받아야 해요.",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun LoadingMe(onLoaded: (String) -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        try {
            onLoaded(Api.me() ?: "")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 기기 키 오류도 앱을 종료하지 않고 안내
            error = errorText(e)
        }
    }
    CenterColumn {
        val message = error
        if (message == null) {
            CircularProgressIndicator()
        } else {
            Text(message)
            Button(onClick = { attempt++ }) { Text("다시 시도") }
        }
    }
}

@Composable
fun PublicIdScreen(onDone: (String) -> Unit) {
    val (action, busy) = rememberAction()
    var id by remember { mutableStateOf("") }
    CenterColumn {
        Text("표시 ID 정하기", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(
            "친구에게 보이는 ID예요. 30일에 한 번 바꿀 수 있어요.",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = id,
            onValueChange = { id = it.lowercase().filter { c -> c in 'a'..'z' || c in '0'..'9' || c == '_' }.take(20) },
            label = { Text("영문 소문자, 숫자, _ (4~20자)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            enabled = !busy && id.length >= 4,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                action {
                    Api.setPublicId(id)
                    onDone(id)
                }
            },
        ) { Text("이 ID 사용하기") }
    }
}
