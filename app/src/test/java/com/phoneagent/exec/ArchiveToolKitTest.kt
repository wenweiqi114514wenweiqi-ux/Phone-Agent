package com.phoneagent.exec

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ArchiveToolKitTest {

    @Test
    fun zipTarGzAndSevenZRoundTrip() {
        val dir = File(System.getProperty("java.io.tmpdir"), "phoneagent-archive-test-${System.nanoTime()}")
        try {
            dir.mkdirs()
            val input = File(dir, "a.txt").apply { writeText("hello archive") }
            listOf("zip", "tar.gz", "7z").forEach { fmt ->
                val dest = File(dir, "sample.${fmt.replace("tar.gz", "tar.gz")}")
                val created = ArchiveToolKit.create(input.absolutePath, dest.absolutePath, fmt)
                assertTrue("$fmt create: ${created.error}", created.ok)

                val listed = ArchiveToolKit.list(dest.absolutePath)
                assertTrue("$fmt list: ${listed.error}", listed.ok && listed.output.contains("a.txt"))

                val out = File(dir, "out-$fmt").apply { mkdirs() }
                val extracted = ArchiveToolKit.extract(dest.absolutePath, out.absolutePath)
                assertTrue("$fmt extract: ${extracted.error}", extracted.ok)
                val copy = File(out, "a.txt")
                assertTrue("$fmt content", copy.exists() && copy.readText() == "hello archive")
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
