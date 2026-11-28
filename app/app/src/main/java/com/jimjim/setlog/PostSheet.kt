package com.jimjim.setlog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val EMOJI = listOf("❤️", "😂", "👀", "🔥")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostSheet(post: Post, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val (action, busy) = rememberAction()
    var comments by remember { mutableStateOf<List<Comment>>(emptyList()) }
    var text by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(post.id) { action { comments = Api.comments(post.id) } }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 16.dp).imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${post.nickname ?: "나간 친구"}의 ${post.hour}시", fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (post.mine) TextButton(onClick = { confirmDelete = true }) { Text("삭제") }
            }
            MediaView(post, playing = true, sound = true, fit = true, modifier = Modifier.fillMaxWidth().height(280.dp).background(Color.Black))
            Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EMOJI.forEach { emoji ->
                    val reaction = post.reactions.firstOrNull { it.emoji == emoji }
                    FilterChip(
                        selected = reaction?.mine == true,
                        enabled = !busy,
                        label = { Text(if (reaction == null) emoji else "$emoji ${reaction.count}") },
                        onClick = {
                            action {
                                Api.react(post.id, emoji, reaction?.mine != true)
                                onChanged()
                            }
                        },
                    )
                }
            }
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                items(comments, key = { it.id }) { comment ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(
                                comment.nickname ?: "나간 친구", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(comment.text)
                        }
                        if (comment.mine) {
                            TextButton(onClick = {
                                action {
                                    Api.deleteComment(comment.id)
                                    comments = Api.comments(post.id)
                                    onChanged()
                                }
                            }) { Text("삭제") }
                        }
                    }
                }
            }
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(300) }, placeholder = { Text("댓글 남기기") },
                    modifier = Modifier.weight(1f).padding(end = 8.dp), maxLines = 3,
                )
                Button(
                    enabled = !busy && text.isNotBlank(),
                    onClick = {
                        action {
                            Api.addComment(post.id, text.trim())
                            text = ""
                            comments = Api.comments(post.id)
                            onChanged()
                        }
                    },
                ) { Text("등록") }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog("게시물 삭제", "댓글과 반응도 함께 삭제돼요.", "삭제", { confirmDelete = false }) {
            action {
                Api.deletePost(post.id)
                onChanged()
                onDismiss()
            }
        }
    }
}
