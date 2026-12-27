package com.example.memorycalendar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun EditMemory(photo: MemoryPhoto, onClose: () -> Unit, onSave: (MemoryPhoto) -> Unit) {
    var title by rememberSaveable(photo.source) { mutableStateOf(photo.title) }
    var place by rememberSaveable(photo.source) { mutableStateOf(photo.place) }
    var story by rememberSaveable(photo.source) { mutableStateOf(photo.story) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("编辑回忆") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it.take(40) }, label = { Text("标题") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(place, { place = it.take(36) }, label = { Text("地点") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(story, { story = it.take(180) }, label = { Text("故事") },
                    modifier = Modifier.fillMaxWidth(), maxLines = 4)
            }
        },
        confirmButton = {
            TextButton({ onSave(photo.copy(title = title.trim(), place = place.trim(), story = story.trim())) }) {
                Text("保存")
            }
        },
        dismissButton = { TextButton(onClose) { Text("取消") } },
    )
}
