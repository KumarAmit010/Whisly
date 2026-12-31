package com.example.ai.translation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.File
import java.text.Normalizer

/** The two exports share a source BPE vocabulary and use different target vocabularies. */
internal class OdiaTokenizer(context: Context) {
    private val singles = HashMap<Int, Int>()
    private val pairs: LongArray
    private val ranks: IntArray
    private val merged: IntArray

    init {
        DataInputStream(context.assets.open("indictrans/source.bin").buffered()).use { input ->
            repeat(input.readInt()) { singles[input.readInt()] = input.readInt() }
            val count = input.readInt()
            pairs = LongArray(count)
            ranks = IntArray(count)
            merged = IntArray(count)
            for (i in pairs.indices) {
                pairs[i] = input.readLong()
                ranks[i] = input.readInt()
                merged[i] = input.readInt()
            }
        }
    }

    fun encode(sentence: String, target: String): LongArray {
        // IndicTrans2 uses the shared Devanagari block for aligned Odia letters.
        val normalized = Normalizer.normalize(sentence, Normalizer.Form.NFKC)
        val text = buildString {
            for (c in normalized) when (c) {
                '\u200c', '\u200d' -> Unit
                in '୦'..'୯' -> append(c.digitToInt())
                'ୱ' -> append('व')
                in '\u0b01'..'\u0b63' -> append(c - 0x200)
                else -> append(c)
            }
        }
        val ids = mutableListOf(48L, if (target == "hi") 8L else 4L)
        for (word in text.trim().split(Regex("\\s+"))) {
            val pieces = ("▁$word").codePoints().toArray().map { singles[it] ?: 3 }.toMutableList()
            require(pieces.size <= 512)
            while (pieces.size > 1) {
                var best = -1
                var position = 0
                for (i in 0 until pieces.lastIndex) {
                    val key = (pieces[i].toLong() shl 32) or pieces[i + 1].toLong()
                    val index = pairs.binarySearch(key)
                    if (index >= 0 && (best < 0 || ranks[index] < ranks[best])) {
                        best = index
                        position = i
                    }
                }
                if (best < 0) break
                pieces[position] = merged[best]
                pieces.removeAt(position + 1)
            }
            for (piece in pieces) ids.add(if (piece < 122706) piece.toLong() else 3L)
        }
        ids.add(2L)
        require(ids.size <= 256)
        return ids.toLongArray()
    }
}

class OdiaTranslator(private val context: Context) {
    private val tokenizer by lazy { OdiaTokenizer(context) }
    private val env by lazy { OrtEnvironment.getEnvironment() }
    private val packs = OdiaPacks(context)
    private val lock = Mutex()

    suspend fun translate(sentence: String, target: String): String? = withContext(Dispatchers.Default) {
        lock.withLock {
            try {
                if (!packs.installed(target)) return@withLock null
                val folder = packs.directory(target)
                val ids = tokenizer.encode(sentence, target)
                val words = context.assets.open("indictrans/$target.vocab").bufferedReader().use { it.readLines() }
                OrtSession.SessionOptions().use { options ->
                    options.setIntraOpNumThreads(2)
                    options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                    fun session(name: String) = env.createSession(File(folder, "$name.onnx").path, options)
                    OnnxTensor.createTensor(env, arrayOf(LongArray(ids.size) { 1L })).use { mask ->
                        val encoded = session("encoder_model").use { encoder ->
                            OnnxTensor.createTensor(env, arrayOf(ids)).use { input ->
                                encoder.run(mapOf("input_ids" to input, "attention_mask" to mask))
                            }
                        }
                        encoded.use {
                            val initial = session("decoder_model").use { decoder ->
                                OnnxTensor.createTensor(env, arrayOf(longArrayOf(2))).use { start ->
                                    decoder.run(mapOf(
                                        "input_ids" to start, "encoder_hidden_states" to (encoded[0] as OnnxTensor),
                                        "encoder_attention_mask" to mask
                                    ))
                                }
                            }
                            initial.use { first ->
                                session("decoder_with_past_model").use { decoder ->
                                    generate(decoder, first, mask, words)
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("OdiaTranslator", "Translation failed for $target", e)
                null
            }
        }
    }

    private suspend fun generate(
        decoder: OrtSession, first: OrtSession.Result, mask: OnnxTensor, words: List<String>
    ): String? {
        var result = first
        val output = StringBuilder()
        try {
            repeat(128) {
                currentCoroutineContext().ensureActive()
                val scores = (result[0] as OnnxTensor).floatBuffer
                var next = 0
                for (i in 1 until scores.limit()) if (scores[i] > scores[next]) next = i
                if (next == 2) return output.toString().replace('▁', ' ').trim()
                if (next !in 4 until words.size) return null
                output.append(words[next])
                val previous = result
                OnnxTensor.createTensor(env, arrayOf(longArrayOf(next.toLong()))).use { token ->
                    val inputs = mutableMapOf("input_ids" to token, "encoder_attention_mask" to mask)
                    for (name in decoder.inputNames) {
                        if (name.startsWith("past_key_values.")) {
                            val present = name.replaceFirst("past_key_values.", "present.")
                            inputs[name] = previous.get(present).get() as OnnxTensor
                        }
                    }
                    result = decoder.run(inputs)
                }
                if (previous !== first) previous.close()
            }
            return null
        } finally {
            if (result !== first) result.close()
        }
    }
}
