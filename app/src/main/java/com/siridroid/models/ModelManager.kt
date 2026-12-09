package com.siridroid.models

import android.content.Context
import com.siridroid.core.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

object ModelManager {

    private const val MODEL_NAME = "vosk-model-small-en-us-0.15"
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"

    data class DownloadState(
        val downloading: Boolean = false,
        val progress: Float = 0f,
        val message: String = "",
    )

    private val _state = MutableStateFlow(DownloadState())
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    fun modelDir(context: Context = App.context): File =
        File(context.filesDir, "models/$MODEL_NAME")

    fun isInstalled(context: Context = App.context): Boolean {
        val dir = modelDir(context)
        return File(dir, "am").exists() && File(dir, "conf").exists()
    }

    suspend fun ensureInstalled(context: Context = App.context) {
        if (isInstalled(context)) return
        downloadAndExtract(context)
    }

    suspend fun downloadAndExtract(context: Context = App.context) {
        // Network + unzip must not touch the main thread.
        withContext(Dispatchers.IO) {
            _state.value = DownloadState(downloading = true, progress = 0f, message = "Downloading model…")
            val client = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(300, TimeUnit.SECONDS)
                .addNetworkInterceptor { chain ->
                    val request = chain.request()
                    if (request.url.scheme != "https") {
                        throw IOException("Refusing a non-https model download.")
                    }
                    chain.proceed(request)
                }
                .build()
            val tmp = File(context.cacheDir, "$MODEL_NAME.zip")

            try {
                val req = Request.Builder().url(MODEL_URL).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("Download failed (HTTP ${resp.code})")
                    val total = resp.body?.contentLength() ?: 0L
                    val out = tmp.outputStream().buffered()
                    resp.body!!.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var read: Int
                        var done = 0L
                        while (input.read(buf).also { read = it } != -1) {
                            out.write(buf, 0, read)
                            done += read
                            if (done > MODEL_ZIP_MAX_BYTES) {
                                throw IOException("Model download is larger than expected.")
                            }
                            if (total > 0) {
                                _state.value = DownloadState(
                                    downloading = true,
                                    progress = done.toFloat() / total,
                                    message = "Downloading model… ${(done / 1024 / 1024)} MB",
                                )
                            }
                        }
                    }
                    out.close()
                }

                _state.value = DownloadState(downloading = true, progress = 1f, message = "Extracting model…")
                val dest = modelDir(context)
                try {
                    extractZip(tmp, dest)
                } catch (extractError: Exception) {
                    dest.deleteRecursively()
                    throw extractError
                }
                tmp.delete()
                _state.value = DownloadState(
                    downloading = false,
                    progress = 1f,
                    message = if (isInstalled(context)) "Model installed" else "Extraction finished, but the model looks incomplete",
                )
            } catch (e: Exception) {
                tmp.delete()
                _state.value = DownloadState(downloading = false, progress = 0f, message = "Failed: ${e.message}")
                throw e
            }
        }
    }

    /** Strips the zip's top-level folder so files land directly in [dest]. */
    private fun extractZip(zip: File, dest: File) {
        dest.mkdirs()
        var written = 0L
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val out = safeZipOutput(dest, entry.name)
                        ?: throw IOException("Refusing unsafe model archive entry.")
                    out.parentFile?.mkdirs()
                    out.outputStream().buffered().use { os ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = zis.read(buf)
                            if (n < 0) break
                            written += n
                            if (written > MODEL_ZIP_MAX_BYTES) {
                                throw IOException("Model archive is larger than expected.")
                            }
                            os.write(buf, 0, n)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }
}