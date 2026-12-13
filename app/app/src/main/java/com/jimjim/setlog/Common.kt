package com.jimjim.setlog

import android.widget.Toast
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

val PlexSans = FontFamily(
    Font(R.font.plex_kr_regular, FontWeight.Normal),
    Font(R.font.plex_kr_medium, FontWeight.Medium),
    Font(R.font.plex_kr_bold, FontWeight.Bold),
)
val PlexMono = FontFamily(Font(R.font.plex_mono_medium, FontWeight.Medium))
val Stamp = Color(0xFFFFD43B)
val StampStyle = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Medium, fontSize = 20.sp, color = Stamp)

private val Light = lightColorScheme(
    primary = Color(0xFF3552E0), onPrimary = Color.White,
    secondaryContainer = Color(0xFFE2E7FF), onSecondaryContainer = Color(0xFF14161C),
    background = Color.White, onBackground = Color(0xFF14161C),
    surface = Color.White, onSurface = Color(0xFF14161C),
    surfaceVariant = Color(0xFFF0F2F7), onSurfaceVariant = Color(0xFF626979),
    surfaceContainer = Color(0xFFF0F2F7), surfaceContainerLow = Color.White,
    surfaceContainerHigh = Color(0xFFF0F2F7), outline = Color(0xFFC3C8D6),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF8398FF), onPrimary = Color(0xFF0A0B0F),
    secondaryContainer = Color(0xFF2A3257), onSecondaryContainer = Color(0xFFEEF0F6),
    background = Color(0xFF14161C), onBackground = Color(0xFFEEF0F6),
    surface = Color(0xFF14161C), onSurface = Color(0xFFEEF0F6),
    surfaceVariant = Color(0xFF1E212B), onSurfaceVariant = Color(0xFF969DB0),
    surfaceContainer = Color(0xFF1E212B), surfaceContainerLow = Color(0xFF1A1D25),
    surfaceContainerHigh = Color(0xFF1E212B), outline = Color(0xFF3B4051),
)

private fun plexTypography(): Typography {
    val t = Typography()
    fun TextStyle.plex() = copy(fontFamily = PlexSans)
    return Typography(
        t.displayLarge.plex(), t.displayMedium.plex(), t.displaySmall.plex(),
        t.headlineLarge.plex(), t.headlineMedium.plex(), t.headlineSmall.plex(),
        t.titleLarge.plex(), t.titleMedium.plex(), t.titleSmall.plex(),
        t.bodyLarge.plex(), t.bodyMedium.plex(), t.bodySmall.plex(),
        t.labelLarge.plex(), t.labelMedium.plex(), t.labelSmall.plex(),
    )
}

@Composable
fun SetlogTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = plexTypography(),
        content = content,
    )
}

/** 운영자가 발급하는 24자 계정 복구 코드 */
fun isRecoveryCode(value: String) = value.matches(Regex("[A-HJ-NP-Z2-9]{24}"))

/** 붙여 넣은 링크나 코드에서 초대 값을 꺼낸다. 형식이 아니면 null */
fun parseInvite(input: String?): String? {
    val text = input?.trim().orEmpty()
    // 공유 문구를 통째로 붙여 넣어도 링크 부분을 찾는다
    val value = Regex("/i/([A-Za-z0-9_-]+)").find(text)?.groupValues?.get(1) ?: text
    return when {
        value.matches(Regex("[A-Za-z0-9_-]{64}")) -> value
        value.matches(Regex("[A-Za-z0-9]{8}")) -> value.uppercase()
        isRecoveryCode(value.uppercase()) -> value.uppercase()
        else -> null
    }
}

/** 서버 작업을 실행하고, 실패하면 안내를 띄운다. busy 동안에는 같은 버튼을 막는다 */
class Action(private val launch: (suspend () -> Unit) -> Unit) {
    operator fun invoke(block: suspend () -> Unit) = launch(block)
}

@Composable
fun rememberAction(): Pair<Action, Boolean> {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val running = remember { mutableStateListOf<Unit>() }
    val action = remember {
        Action { block ->
            scope.launch {
                running.add(Unit)
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(context, errorText(e))
                } finally {
                    running.removeLastOrNull()
                }
            }
        }
    }
    return action to running.isNotEmpty()
}

fun errorText(e: Exception) = if (e is ApiException) e.message!! else "문제가 생겼어요. 다시 시도해 주세요"

fun toast(context: android.content.Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

@Composable
fun Header(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) TextButton(onClick = onBack) { Text("‹ 뒤로") }
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 입력칸 여러 개를 받는 대화상자 */
@Composable
fun InputDialog(
    title: String,
    fields: List<Pair<String, String>>,
    confirm: String,
    message: String? = null,
    busy: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    var values by remember { mutableStateOf(fields.map { it.second }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (message != null) Text(message)
                fields.forEachIndexed { index, (label, _) ->
                    OutlinedTextField(
                        value = values[index],
                        onValueChange = { text -> values = values.toMutableList().also { it[index] = text } },
                        label = { Text(label) },
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = {
            Button(enabled = !busy && values.all { it.isNotBlank() }, onClick = { onConfirm(values.map { it.trim() }) }) {
                Text(confirm)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
fun ConfirmDialog(title: String, message: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { Button(onClick = { onDismiss(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}
