package com.jimjim.setlog

import android.content.Context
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/** 취소하면 null */
private suspend fun googleIdToken(activity: Context): String? {
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build())
        .build()
    val credential = try {
        CredentialManager.create(activity).getCredential(activity, request).credential
    } catch (e: GetCredentialCancellationException) {
        return null
    } catch (e: GetCredentialException) {
        throw ApiException("google_failed", "Google 로그인을 시작하지 못했어요 (${e.type.substringAfterLast('.')})")
    }
    if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        throw ApiException("google_failed", "Google 계정 정보를 받지 못했어요")
    }
    return GoogleIdTokenCredential.createFrom(credential.data).idToken
}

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
    val activity = LocalContext.current
    val (action, busy) = rememberAction()
    var notice by remember { mutableStateOf<String?>(null) }
    var askInvite by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    CenterColumn {
        Text("15:00", fontFamily = PlexMono, fontSize = 60.sp, color = MaterialTheme.colorScheme.primary)
        Text("지금 뭐 해?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("친구들과 하루를 한 시간씩 남겨요", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (linkInvite != null && !askInvite) {
            Text("초대 링크를 확인했어요", color = MaterialTheme.colorScheme.primary)
        } else if (askInvite) {
            // 링크의 초대가 만료됐으면 새 값을 입력할 수 있다
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                label = { Text("초대 코드 또는 링크") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Button(
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                notice = null
                action {
                    val token = googleIdToken(activity) ?: return@action
                    try {
                        val entered = parseInvite(typed)
                        Api.login(token, entered ?: linkInvite)
                        onSignedIn(entered)
                    } catch (e: ApiException) {
                        if (e.code == "invite_required") askInvite = true
                        // 인원 제한 안내처럼 긴 문구는 화면에 남긴다
                        notice = e.message
                    }
                }
            },
        ) { Text(if (busy) "로그인하는 중" else "Google로 계속하기") }
        notice?.let { Text(it, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
fun LoadingMe(onLoaded: (String) -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        try {
            onLoaded(Api.publicId() ?: "")
        } catch (e: ApiException) {
            error = e.message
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
        TextButton(onClick = { action { Api.logout(); Api.onSignedOut() } }) { Text("로그아웃") }
    }
}
