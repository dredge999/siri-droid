package com.siridroid.models

import java.io.File

/** Uncompressed cap for the small English VOSK model archive (~40 MB compressed). */
internal const val MODEL_ZIP_MAX_BYTES = 250L * 1024L * 1024L

/**
 * Resolves a zip entry under [destDir], dropping the archive's top-level folder.
 * Returns null when the entry could write outside [destDir].
 */
internal fun safeZipOutput(destDir: File, entryName: String): File? {
    if (entryName.isEmpty() || entryName.contains("..") || entryName.contains('\\') || entryName.startsWith("/")) {
        return null
    }
    val stripped = entryName.substringAfter('/')
    if (stripped.isEmpty() ||
        stripped.startsWith("/") ||
        stripped.contains("..") ||
        stripped.contains('\\') ||
        stripped.contains(':')
    ) {
        return null
    }
    val root = destDir.canonicalFile
    val canon = File(root, stripped).canonicalFile
    val prefix = root.path + File.separator
    if (canon.path != root.path && !canon.path.startsWith(prefix)) return null
    return canon
}
