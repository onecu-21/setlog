package com.jimjim.setlog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun PastDaysScreen(room: Room, onOpen: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val (action, busy) = rememberAction()
    var days by remember { mutableStateOf<List<DayInfo>?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(room.id) { action { days = Api.days(room.id).filter { it.finished } } }

    Column(Modifier.fillMaxSize()) {
        Header("지난 하루", progress ?: "하루가 끝나고 7일 동안 보관해요")
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(days.orEmpty(), key = { it.day }) { info ->
                Card(onClick = { onOpen(info.day) }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(dayLabel(info.day), fontWeight = FontWeight.Bold)
                            Text(
                                "${info.count}개, ${info.daysLeft}일 안에 삭제",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            enabled = !busy,
                            onClick = {
                                action {
                                    try {
                                        val path = saveDayZip(context, room, info.day) { done, total ->
                                            progress = "받는 중 $done/$total"
                                        }
                                        toast(context, "$path 에 저장했어요")
                                    } finally {
                                        progress = null
                                    }
                                }
                            },
                        ) { Text("ZIP 저장") }
                    }
                }
            }
            if (days?.isEmpty() == true) item { Text("아직 끝난 하루가 없어요. 새벽 4시가 지나면 여기에 보여요.") }
        }
    }
}
