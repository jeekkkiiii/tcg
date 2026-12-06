package com.gcgtracker.app.persist

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * One value persisted as a UTF-8 text file. [save] writes a temp file next to [file], syncs it
 * and renames it over [file], so a crash mid-write never leaves a half-written file. [load]
 * treats a missing file as null and an unreadable or undecodable one as null with a warning.
 */
class JsonFileStore<T>(
    private val file: File,
    private val encode: (T) -> String,
    private val decode: (String) -> T,
    private val warn: (String, Throwable?) -> Unit,
) {
    private val lock = Any()

    fun load(): T? = synchronized(lock) {
        if (!file.exists()) return null
        try {
            val bytes = file.readBytes()
            val text = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            decode(text)
        } catch (e: Exception) {
            warn("ignoring unreadable ${file.name}: ${e.message}", e)
            null
        }
    }

    /** Never throws: failures are logged and the previous file stays in place. */
    fun save(value: T): Unit = synchronized(lock) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            val text = encode(value)
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            warn("could not save ${file.name}: ${e.message}", e)
            tmp.delete()
        }
    }
}
