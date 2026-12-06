package com.gcgtracker.app.persist

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JsonFileStoreTest {
    private val dir: File = Files.createTempDirectory("store").toFile()
    private val warnings = mutableListOf<String>()

    private fun store(name: String = "x.json") = JsonFileStore(
        file = File(dir, name),
        encode = { v: List<Int> -> v.joinToString(",", "[", "]") },
        decode = { s ->
            val body = s.trim().removePrefix("[").removeSuffix("]")
            require(s.trim().startsWith("[") && s.trim().endsWith("]")) { "not a list" }
            if (body.isBlank()) emptyList() else body.split(',').map { it.trim().toInt() }
        },
        warn = { msg, _ -> warnings += msg },
    )

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    @Test
    fun missingFileLoadsNullWithoutWarning() {
        assertNull(store().load())
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun roundTripsAndOverwrites() {
        val s = store()
        s.save(listOf(1, 2, 3))
        assertEquals(listOf(1, 2, 3), s.load())
        s.save(listOf(4))
        assertEquals(listOf(4), store().load())
        assertEquals(listOf("x.json"), dir.list()!!.toList(), "no temp file left behind")
    }

    @Test
    fun corruptFileIsTreatedAsMissing() {
        File(dir, "x.json").writeText("[1, oops")
        assertNull(store().load())
        assertEquals(1, warnings.size)
        File(dir, "x.json").writeBytes(byteArrayOf(0xC3.toByte(), 0x28))
        assertNull(store().load())
    }

    @Test
    fun failedEncodeKeepsPreviousFile() {
        val s = store()
        s.save(listOf(1))
        val bad = JsonFileStore(
            file = File(dir, "x.json"),
            encode = { _: List<Int> -> error("cannot encode") },
            decode = { listOf(it.length) },
            warn = { msg, _ -> warnings += msg },
        )
        bad.save(listOf(2))
        assertEquals(listOf(1), s.load())
        assertEquals(1, warnings.size)
        assertEquals(listOf("x.json"), dir.list()!!.toList())
    }
}
