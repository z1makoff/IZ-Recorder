package com.izrecorder.data

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Формат резервной копии: ZIP, где для каждой записи лежат `<раздел>/<id>.json` и сразу за ним
 * аудиофайл `<раздел>/<id>.<расширение>`.
 */
object BackupArchive {
    private const val MARKER = "izrecorder-backup.txt"
    private val ID = Regex("[A-Za-z0-9_-]{1,64}")

    /** @return сколько записей попало в копию. */
    fun write(out: OutputStream, recordings: List<Recording>, audioFile: (Recording) -> File): Int {
        var n = 0
        ZipOutputStream(out.buffered()).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED) // аудио уже сжато
            zip.putNextEntry(ZipEntry(MARKER))
            zip.write("IZ Recorder backup v1\n".toByteArray())
            zip.closeEntry()
            for (r in recordings) {
                zip.putNextEntry(ZipEntry("${r.section.dir}/${r.id}.json"))
                zip.write(r.toJson().toString().toByteArray())
                zip.closeEntry()
                val audio = audioFile(r)
                if (audio.exists()) {
                    zip.putNextEntry(ZipEntry("${r.section.dir}/${r.audioFile}"))
                    audio.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                n++
            }
        }
        return n
    }

    /**
     * Читает копию. Записи, для которых [exists] вернул true, пропускаются. [save] вызывается, только
     * когда аудио записи полностью лежит на месте, поэтому обрыв посреди чтения ничего не портит.
     * @return сколько записей добавлено.
     */
    fun read(input: InputStream, exists: (String) -> Boolean, dir: (Section) -> File, save: (Recording) -> Unit): Int {
        var n = 0
        var valid = false
        val waiting = LinkedHashMap<String, Recording>() // путь аудио в архиве → запись
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == MARKER) {
                    valid = true
                    continue
                }
                if (!valid) break
                val audioOf = waiting.remove(entry.name)
                if (audioOf != null) {
                    val dst = File(dir(audioOf.section), audioOf.audioFile)
                    val tmp = File(dst.path + ".tmp")
                    try {
                        tmp.outputStream().use { zip.copyTo(it) }
                        if (!tmp.renameTo(dst)) throw IOException("Не удалось записать ${dst.name}")
                    } finally {
                        tmp.delete()
                    }
                    save(audioOf)
                    n++
                } else if (entry.name.endsWith(".json")) {
                    val r = Recording.fromJson(JSONObject(zip.readBytes().toString(Charsets.UTF_8)))
                    if (isSafe(r) && entry.name == "${r.section.dir}/${r.id}.json" && !exists(r.id)) {
                        waiting["${r.section.dir}/${r.audioFile}"] = r
                    }
                }
            }
        }
        if (!valid) throw IOException("Это не резервная копия IZ Recorder")
        // Записи, у которых аудио не было уже при создании копии: сохраняем хотя бы текст.
        waiting.values.forEach { save(it); n++ }
        return n
    }

    /** Имена берутся из чужого файла, поэтому не должны выводить за пределы папки записей. */
    private fun isSafe(r: Recording): Boolean =
        ID.matches(r.id) && r.audioFile.startsWith("${r.id}.") &&
            r.audioFile.none { it == '/' || it == '\\' || it == '\u0000' } &&
            !r.audioFile.endsWith(".json") && !r.audioFile.endsWith(".tmp")
}
