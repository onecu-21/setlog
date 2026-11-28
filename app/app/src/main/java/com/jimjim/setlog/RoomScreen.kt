package com.jimjim.setlog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private enum class Tab(val label: String) { TODAY("오늘"), CHAT("채팅"), PAST("지난 하루"), SETTINGS("방 설정") }

@Composable
fun RoomScreen(
    room: Room,
    captureRequested: Boolean,
    onCaptureHandled: () -> Unit,
    onRoomChanged: (Room) -> Unit,
    onClose: () -> Unit,
) {
    var tab by remember { mutableStateOf(Tab.TODAY) }
    var capturing by remember { mutableStateOf(false) }
    /** 지난 하루를 열었을 때의 날짜 */
    var pastDay by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(captureRequested) {
        if (captureRequested) {
            capturing = true
            onCaptureHandled()
        }
    }

    if (capturing) {
        CaptureScreen(room, onClose = {
            capturing = false
            pastDay = null
            tab = Tab.TODAY
        })
        return
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f)) {
            val opened = pastDay
            when {
                tab == Tab.TODAY -> DayScreen(room, fixedDay = null, onBack = onClose, onCapture = { capturing = true })
                tab == Tab.CHAT -> ChatScreen(room)
                tab == Tab.SETTINGS -> SettingsScreen(room, onRoomChanged, onClose)
                opened != null -> {
                    BackHandler { pastDay = null }
                    DayScreen(room, fixedDay = opened, onBack = { pastDay = null }, onCapture = null)
                }
                else -> PastDaysScreen(room, onOpen = { pastDay = it })
            }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Tab.entries.forEach { item ->
                if (item == Tab.PAST) Button(onClick = { capturing = true }) { Text("찍기") }
                TextButton(
                    modifier = Modifier.weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp),
                    onClick = {
                        tab = item
                        pastDay = null
                    },
                ) {
                    Text(
                        item.label,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (tab == item) FontWeight.Bold else FontWeight.Normal,
                        color = if (tab == item) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
