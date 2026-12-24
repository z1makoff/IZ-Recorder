package com.izrecorder.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.izrecorder.WhisperModel
import com.izrecorder.transcribe.ModelManager

/** Кнопка загрузки модели. В мобильной сети сначала спрашивает, качать сейчас или дождаться Wi‑Fi. */
@Composable
fun DownloadModelButton(model: WhisperModel, label: String, onChanged: () -> Unit) {
    val context = LocalContext.current
    var ask by remember { mutableStateOf(false) }
    fun download(allowMetered: Boolean) {
        ask = false
        ModelManager.ensureDownload(context, model, allowMetered)
        onChanged()
    }
    Button(onClick = { if (ModelManager.isMetered(context)) ask = true else download(allowMetered = false) }) { Text(label) }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Скачать без Wi‑Fi?") },
        text = { Text("Модель занимает ${model.sizeMb} МБ. Сейчас нет Wi‑Fi, и загрузка пойдёт через мобильную сеть.") },
        confirmButton = { TextButton(onClick = { download(allowMetered = true) }) { Text("Скачать сейчас") } },
        dismissButton = { TextButton(onClick = { download(allowMetered = false) }) { Text("Дождаться Wi‑Fi") } },
    )
}
