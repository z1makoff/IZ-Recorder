package com.izrecorder.data

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import android.widget.Toast
import com.izrecorder.transcribe.Transcriber
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

sealed interface BackupState {
    data object Idle : BackupState
    data class Running(val text: String) : BackupState
    data class Finished(val text: String, val ok: Boolean) : BackupState
}

/** Выгрузка аудио и резервная копия всех записей в файл, который выбрал пользователь. */
object Backup {
    private const val TAG = "Backup"
    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> get() = _state

    fun suggestedName(): String =
        "IZ Recorder ${SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.US).format(Date())}.zip"

    fun export(context: Context, uri: Uri) = run("Сохраняю копию…", "Не удалось сохранить копию") {
        val app = context.applicationContext
        try {
            val out = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("файл недоступен")
            val n = BackupArchive.write(out, RecordingRepository.all.value, RecordingRepository::audioFile)
            "Копия сохранена, записей: $n"
        } catch (e: Exception) {
            discard(app, uri)
            throw e
        }
    }

    fun restore(context: Context, uri: Uri) = run("Восстанавливаю записи…", "Восстановлено не всё") {
        val app = context.applicationContext
        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("файл недоступен")
        try {
            val n = BackupArchive.read(
                input,
                exists = { RecordingRepository.get(it) != null },
                dir = RecordingRepository::dir,
                save = RecordingRepository::save,
            )
            if (n > 0) "Восстановлено записей: $n" else "Новых записей в копии нет"
        } finally {
            Transcriber.enqueue(app) // среди восстановленных могли быть нерасшифрованные
        }
    }

    fun saveAudio(context: Context, r: Recording, uri: Uri) {
        val app = context.applicationContext
        thread {
            val ok = try {
                val out = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("файл недоступен")
                out.use { o -> RecordingRepository.audioFile(r).inputStream().use { it.copyTo(o) } }
                true
            } catch (e: Exception) {
                Log.e(TAG, "audio export failed", e)
                discard(app, uri)
                false
            }
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(app, if (ok) "Аудио сохранено" else "Не удалось сохранить аудио", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Убирает недописанный файл, чтобы его не приняли за целый. */
    private fun discard(context: Context, uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }

    private fun run(progress: String, failure: String, block: () -> String) {
        if (_state.value is BackupState.Running) return
        _state.value = BackupState.Running(progress)
        thread {
            _state.value = try {
                BackupState.Finished(block(), ok = true)
            } catch (e: Exception) {
                Log.e(TAG, failure, e)
                BackupState.Finished("$failure: ${e.message}", ok = false)
            }
        }
    }
}
