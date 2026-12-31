package com.example.ai.translation

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class OdiaPacks(private val context: Context) {
    companion object {
        fun supports(source: String, target: String) = source == "or" && target in setOf("en", "hi")
        private val lock = Mutex()
        private val client by lazy {
            OkHttpClient.Builder().readTimeout(90, TimeUnit.SECONDS).followSslRedirects(false).build()
        }
    }

    private fun manifest(target: String): JSONObject {
        require(supports("or", target))
        return context.assets.open("indictrans/$target.json").bufferedReader().use { JSONObject(it.readText()) }
    }

    fun directory(target: String): File {
        val revision = manifest(target).getString("revision")
        return File(context.noBackupFilesDir, "indictrans/$target/$revision")
    }

    fun installed(target: String): Boolean {
        val dir = directory(target)
        if (!File(dir, "ready").isFile) return false
        val entries = manifest(target).getJSONArray("files")
        return (0 until entries.length()).all {
            val entry = entries.getJSONObject(it)
            File(dir, entry.getString("name")).length() == entry.getLong("size")
        }
    }

    suspend fun download(target: String, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            val config = manifest(target)
            val dir = directory(target)
            if (installed(target)) return@withLock
            if (!dir.mkdirs() && !dir.isDirectory) throw IOException("Cannot create model folder")
            val files = config.getJSONArray("files")
            val total = (0 until files.length()).sumOf { files.getJSONObject(it).getLong("size") }
            var done = 0L
            var lastPercent = -1
            for (i in 0 until files.length()) {
                val spec = files.getJSONObject(i)
                val name = spec.getString("name")
                val size = spec.getLong("size")
                val file = File(dir, name)
                // Only fully checked files are renamed into place. Reuse them on retry.
                if (file.length() != size) {
                    val url = "https://huggingface.co/${config.getString("repo")}/resolve/${config.getString("revision")}/$name"
                    val pending = File(dir, "$name.part")
                    try {
                        val hash = MessageDigest.getInstance("SHA-256")
                        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                            if (!response.isSuccessful) throw IOException("Download failed (HTTP ${response.code})")
                            val input = response.body?.byteStream() ?: throw IOException("Empty response")
                            pending.outputStream().buffered().use { out ->
                                val buffer = ByteArray(65536)
                                var count = 0L
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    count += n
                                    if (count > size) throw IOException("Model size mismatch")
                                    hash.update(buffer, 0, n)
                                    out.write(buffer, 0, n)
                                    val percent = ((done + count) * 100 / total).toInt()
                                    if (percent != lastPercent) {
                                        progress(percent)
                                        lastPercent = percent
                                    }
                                }
                            }
                        }
                        val digest = hash.digest().joinToString("") { "%02x".format(it) }
                        if (pending.length() != size || digest != spec.getString("sha256")) {
                            throw IOException("Model verification failed")
                        }
                        if (!pending.renameTo(file)) throw IOException("Cannot save model")
                    } finally {
                        pending.delete()
                    }
                }
                done += size
            }
            File(dir, "ready").writeText("verified")
        }
    }
}
