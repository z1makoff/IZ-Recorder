package com.izrecorder.recorder

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.izrecorder.App
import com.izrecorder.Feedback
import com.izrecorder.R
import com.izrecorder.Settings
import com.izrecorder.data.Recording
import com.izrecorder.data.RecordingRepository
import com.izrecorder.data.Section
import com.izrecorder.transcribe.Transcriber
import com.izrecorder.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

sealed interface RecState {
    data object Idle : RecState

    /** [startedAt] — по SystemClock.elapsedRealtime(), [limitMs] = 0 — без ограничения. */
    data class Recording(val id: String, val startedAt: Long, val limitMs: Long) : RecState
}

/**
 * Запись с микрофона в foreground-сервисе. Пока идёт запись, Android показывает уведомление
 * и индикатор микрофона — это обязательное требование системы.
 */
class RecorderService : Service() {

    companion object {
        const val ACTION_START = "com.izrecorder.action.START"
        const val ACTION_STOP = "com.izrecorder.action.STOP"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "RecorderService"

        /** Короткие паузы микрофона (например, голосовой помощник) не считаем проблемой. */
        private const val SILENCE_GRACE_MS = 2_000L
        /** Если остановка завершилась ошибкой, более короткие записи считаем пустыми. */
        private const val MIN_SALVAGE_MS = 2_000L
        private const val MIN_SALVAGE_BYTES = 1_024L

        private val _state = MutableStateFlow<RecState>(RecState.Idle)
        val state: StateFlow<RecState> get() = _state
        val isRecording: Boolean get() = _state.value is RecState.Recording
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var current: RecState.Recording? = null
    private var wallStart = 0L
    private val autoStop = Runnable { stopRecording() }

    /** Когда Android отключил микрофон (elapsedRealtime), 0 — микрофон работает. */
    private var silencedSince = 0L
    private var silencedTotalMs = 0L
    private var silenceReported = false
    private val reportSilence = Runnable { onMicLost() }
    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) = checkSilenced()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording()
            ACTION_STOP -> stopRecording()
            else -> if (current == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startRecording() {
        if (current != null) return
        val settings = Settings.current
        val limitMs = settings.maxDurationMin * 60_000L
        val startedAt = SystemClock.elapsedRealtime()
        try {
            startForeground(
                NOTIFICATION_ID, buildNotification(limitMs),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            fail("Android не разрешил начать запись: ${e.message}")
            return
        }

        val id = RecordingRepository.newId()
        val rec = createRecorder(id)
        if (rec == null) {
            fail("Не удалось включить микрофон. Возможно, он занят другим приложением.")
            return
        }
        recorder = rec
        wallStart = System.currentTimeMillis()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "IZRecorder:recording")
            .apply { acquire(if (limitMs > 0) limitMs + 60_000 else 24 * 60 * 60_000L) }

        current = RecState.Recording(id, startedAt, limitMs).also { _state.value = it }
        if (limitMs > 0) handler.postDelayed(autoStop, limitMs)
        Feedback.started(this)
        watch(rec)
    }

    /** Следит за тем, что запись действительно идёт: ловит сбои и отключение микрофона системой. */
    private fun watch(rec: MediaRecorder) {
        silencedSince = 0L
        silencedTotalMs = 0L
        silenceReported = false
        rec.setOnErrorListener { mr, what, extra ->
            Log.e(TAG, "recorder error what=$what extra=$extra")
            if (mr === recorder) stopRecording(failed = true)
        }
        runCatching { rec.registerAudioRecordingCallback(mainExecutor, recordingCallback) }
            .onFailure { Log.w(TAG, "cannot watch microphone state", it) }
        checkSilenced() // микрофон мог быть занят уже в момент старта
    }

    /** Во время звонка или при занятом микрофоне Android не прерывает запись, а подаёт в неё тишину. */
    private fun checkSilenced() {
        val rec = recorder ?: return
        // null бывает в момент переключения: состояние неизвестно, ждём следующего события.
        val config = runCatching { rec.activeRecordingConfiguration }.getOrNull() ?: return
        val silenced = config.isClientSilenced
        if (silenced && silencedSince == 0L) {
            silencedSince = SystemClock.elapsedRealtime()
            handler.postDelayed(reportSilence, SILENCE_GRACE_MS)
        } else if (!silenced && silencedSince != 0L) {
            closeSilence()
            if (silenceReported) {
                silenceReported = false
                Feedback.micRestored(this)
                updateNotification()
                App.notifyProblem(
                    this, "Микрофон снова работает. Без звука записалось ${silencedTotalMs / 1000} с.", "был пропуск в записи",
                )
            }
        }
    }

    private fun closeSilence() {
        handler.removeCallbacks(reportSilence)
        if (silencedSince != 0L) silencedTotalMs += SystemClock.elapsedRealtime() - silencedSince
        silencedSince = 0L
    }

    private fun onMicLost() {
        if (current == null) return
        silenceReported = true
        Feedback.error(this)
        updateNotification()
        App.notifyProblem(
            this, "Идёт звонок или микрофон занят другим приложением. Сейчас записывается тишина.", "микрофон отключён",
        )
    }

    private fun updateNotification() {
        val rec = current ?: return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(rec.limitMs))
    }

    /** Пробует Opus в OGG (файл остаётся читаемым даже при внезапной остановке), иначе AAC. */
    private fun createRecorder(id: String): MediaRecorder? {
        val dir = RecordingRepository.dir(Section.DICTAPHONE)
        val variants = listOf(
            Triple("ogg", MediaRecorder.OutputFormat.OGG, MediaRecorder.AudioEncoder.OPUS),
            Triple("m4a", MediaRecorder.OutputFormat.MPEG_4, MediaRecorder.AudioEncoder.AAC),
        )
        for ((ext, format, encoder) in variants) {
            val file = File(dir, "$id.$ext")
            val r = MediaRecorder(this)
            try {
                r.setAudioSource(MediaRecorder.AudioSource.MIC)
                r.setOutputFormat(format)
                r.setAudioEncoder(encoder)
                r.setAudioChannels(1)
                r.setAudioSamplingRate(16_000)
                r.setAudioEncodingBitRate(if (encoder == MediaRecorder.AudioEncoder.OPUS) 24_000 else 32_000)
                r.setOutputFile(file)
                r.prepare()
                r.start()
                outputFile = file
                return r
            } catch (e: Exception) {
                Log.w(TAG, "recorder $ext failed", e)
                r.release()
                file.delete()
            }
        }
        return null
    }

    /** [failed] — запись прервал сбой, а не пользователь или автостоп. */
    private fun stopRecording(failed: Boolean = false) {
        val rec = current ?: run { stopSelf(); return }
        handler.removeCallbacks(autoStop)
        closeSilence()
        val silentMs = if (silenceReported) silencedTotalMs else 0
        silenceReported = false
        val file = outputFile
        val elapsed = SystemClock.elapsedRealtime() - rec.startedAt
        var ok = !failed
        try {
            recorder?.stop()
        } catch (e: RuntimeException) {
            Log.w(TAG, "recorder stop failed", e)
            ok = false
        }
        recorder?.let { r ->
            runCatching { r.unregisterAudioRecordingCallback(recordingCallback) }
            r.release()
        }
        recorder = null
        outputFile = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        current = null
        _state.value = RecState.Idle

        // stop() падает и на пустой записи, и при сбое посреди длинной. Стираем только пустую:
        // в OGG всё записанное до сбоя остаётся читаемым.
        val size = file?.length() ?: 0L
        val keep = if (ok) size > 0 else elapsed >= MIN_SALVAGE_MS && size >= MIN_SALVAGE_BYTES
        if (keep && file != null) {
            RecordingRepository.save(
                Recording(
                    id = rec.id,
                    section = Section.DICTAPHONE,
                    audioFile = file.name,
                    createdAt = wallStart,
                    // После сбоя точную длительность определит расшифровка.
                    durationMs = probeDuration(file) ?: if (ok) elapsed else 0,
                    title = if (ok) "" else "Прерванная запись",
                )
            )
            if (ok) {
                Feedback.stopped(this)
                // Микрофон так и не вернулся до конца записи: заменяем уведомление «сейчас тишина» итогом.
                if (silentMs > 0) {
                    App.notifyProblem(this, "Микрофон был отключён, ${silentMs / 1000} с записи без звука.", "был пропуск в записи")
                }
            } else {
                Feedback.error(this)
                App.notifyProblem(this, "Произошёл сбой записи. То, что успело записаться, сохранено.", "запись прервалась")
            }
            Transcriber.enqueue(this)
        } else {
            file?.delete()
            Feedback.error(this)
            if (failed) App.notifyProblem(this, "Произошёл сбой записи, сохранить ничего не удалось.", "запись прервалась")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun probeDuration(file: File): Long? = runCatching {
        MediaMetadataRetriever().use { mmr ->
            mmr.setDataSource(file.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong()
        }
    }.getOrNull()?.takeIf { it > 0 }

    private fun fail(message: String) {
        Feedback.error(this)
        App.notifyProblem(this, message)
        recorder?.release()
        recorder = null
        current = null
        _state.value = RecState.Idle
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(limitMs: Long): Notification {
        val stop = PendingIntent.getService(
            this, 0, Intent(this, RecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = if (silenceReported) "Микрофон отключён, записывается тишина"
        else if (limitMs > 0) "Автостоп через ${limitMs / 60_000} мин" else "Без ограничения по времени"
        return NotificationCompat.Builder(this, App.CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Идёт запись")
            .setContentText(text)
            .setUsesChronometer(true)
            .setWhen(if (current != null) wallStart else System.currentTimeMillis())
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Остановить", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        // Если сервис останавливают посреди записи — сохраняем то, что успели записать.
        if (current != null) stopRecording()
        super.onDestroy()
    }
}
