package com.siridroid.models

import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelZipTest {
    @Test
    fun rejectsPathsThatEscapeTheModelDirectory() {
        val dest = File("build/tmp/zip-test").apply { mkdirs() }
        assertNull(safeZipOutput(dest, "../evil"))
        assertNull(safeZipOutput(dest, "vosk/../../evil"))
        assertNull(safeZipOutput(dest, "/etc/passwd"))
        assertNull(safeZipOutput(dest, "foo\\bar"))
        assertNull(safeZipOutput(dest, "foo/bar:stream"))
    }

    @Test
    fun keepsEntriesInsideTheModelDirectory() {
        val dest = File("build/tmp/zip-test-ok").apply { mkdirs() }
        val out = safeZipOutput(dest, "vosk-model-small-en-us-0.15/am/final.mdl")
        assertNotNull(out)
        assertTrue(out!!.canonicalPath.startsWith(dest.canonicalPath + File.separator))
        assertTrue(out.path.endsWith("am${File.separator}final.mdl") || out.path.endsWith("am/final.mdl"))
    }
}
