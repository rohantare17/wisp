package io.github.rohantare17.wisp

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** JNI bridge to whisper.cpp (built from source in CI, see app/src/main/cpp). */
object WhisperNative {
    val loaded: Boolean = try {
        System.loadLibrary("wispvoice"); true
    } catch (e: Throwable) { false }

    @JvmStatic external fun init(path: String): Long
    @JvmStatic external fun free(ctx: Long)
    @JvmStatic external fun transcribe(ctx: Long, audio: FloatArray, prompt: String?, lang: String, threads: Int): String?
}

/**
 * Free, offline speech recognition with OpenAI's open Whisper model (multilingual "base", 8-bit).
 * Understands English sentences with Dutch place names. No account, no key; audio never leaves the phone.
 */
object Whisper {
    private const val MODEL_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q8_0.bin"
    const val SIZE_MB = 82

    private fun file(c: Context) = File(c.filesDir, "whisper-base-q8_0.bin")

    fun available() = WhisperNative.loaded
    fun hasModel(c: Context) = available() && file(c).let { it.exists() && it.length() > 50_000_000 }

    @Volatile private var ctx = 0L

    fun download(c: Context, progress: (Int) -> Unit): Boolean {
        val target = file(c)
        val part = File(c.filesDir, target.name + ".part")
        return try {
            var url = URL(MODEL_URL)
            var conn: HttpURLConnection
            var hops = 0
            while (true) {
                conn = url.openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 20_000
                conn.readTimeout = 60_000
                conn.setRequestProperty("Accept-Encoding", "identity")
                val code = conn.responseCode
                if (code in 300..399 && hops < 6) {
                    url = URL(url, conn.getHeaderField("Location")); conn.disconnect(); hops++; continue
                }
                if (code != 200) { conn.disconnect(); return false }
                break
            }
            val total = conn.contentLengthLong
            var done = 0L
            var lastPct = -1
            conn.inputStream.use { inp ->
                part.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; progress(pct) }
                        }
                    }
                }
            }
            if (total > 0 && done != total) { part.delete(); return false }
            part.renameTo(target)
        } catch (e: Exception) {
            part.delete(); false
        }
    }

    @Synchronized
    fun remove(c: Context) {
        if (ctx != 0L) { WhisperNative.free(ctx); ctx = 0L }
        file(c).delete()
    }

    @Synchronized
    private fun context(c: Context): Long {
        if (ctx == 0L && hasModel(c)) ctx = WhisperNative.init(file(c).absolutePath)
        return ctx
    }

    /** Load the model ahead of time so the first voice search is quick. */
    fun warm(c: Context) { try { context(c) } catch (_: Throwable) {} }

    /** 16 kHz mono samples in -1..1. Returns cleaned text, or null. */
    @Synchronized
    fun transcribe(c: Context, samples: FloatArray, vocabulary: String): String? {
        val h = context(c)
        if (h == 0L) return null
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val raw = try { WhisperNative.transcribe(h, samples, vocabulary, "auto", threads) } catch (e: Throwable) { null } ?: return null
        return raw
            .replace(Regex("""\[[^\]]*]|\([^)]*\)|\*[^*]*\*"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trimEnd('.', '!', '?', ',')
            .ifBlank { null }
    }
}
