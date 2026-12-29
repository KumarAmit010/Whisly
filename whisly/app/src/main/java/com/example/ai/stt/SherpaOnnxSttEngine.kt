package com.example.ai.stt

import android.content.Context
import android.util.Log
import com.example.ai.audio.AudioProcessor
import com.example.ai.registry.CapabilityRegistry
import com.example.domain.models.PipelineErrorType
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Runs one bundled recognizer at a time. All native creation, decoding and release share a mutex. */
class SherpaOnnxSttEngine(private val context: Context) : SttDecoder {

    @Volatile
    private var recognizer: OfflineRecognizer? = null

    @Volatile
    private var recognizerLanguage: String? = null

    private val recognizerMutex = Mutex()

    override suspend fun decode(
        pcm16: ShortArray,
        sampleRateHz: Int,
        languageCode: String
    ): SttDecode {
        if (pcm16.isEmpty()) {
            return SttDecode.Failure(PipelineErrorType.SPEECH_NOT_DETECTED, "empty segment")
        }
        if (sampleRateHz != AudioProcessor.SAMPLE_RATE_HZ) {
            return SttDecode.Failure(
                PipelineErrorType.STT_FAILURE,
                "unexpected sample rate $sampleRateHz"
            )
        }

        val profile = CapabilityRegistry.stageProfile(languageCode)
        if (profile == null || !profile.sttAvailable) {
            return SttDecode.Failure(PipelineErrorType.UNSUPPORTED_SOURCE_LANGUAGE, languageCode)
        }
        val engineName = if (profile.sttModelId == CapabilityRegistry.ODIA_STT_MODEL_ID) {
            "Shruti Odia"
        } else {
            ENGINE_NAME
        }

        return withContext(Dispatchers.Default) {
            recognizerMutex.withLock {
                val current = ensureRecognizerLocked(profile)
                    ?: return@withLock SttDecode.Failure(
                        PipelineErrorType.STT_MODEL_MISSING,
                        "Could not load $engineName"
                    )

                val samples = FloatArray(pcm16.size) { index -> pcm16[index] / 32768.0f }
                val result = try {
                    val stream = current.createStream()
                    try {
                        stream.acceptWaveform(samples, AudioProcessor.SAMPLE_RATE_HZ)
                        current.decode(stream)
                        current.getResult(stream)
                    } finally {
                        runCatching { stream.release() }
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "$engineName decode failed", error)
                    return@withLock SttDecode.Failure(
                        PipelineErrorType.STT_FAILURE,
                        error.message ?: "native decode failed"
                    )
                }

                val text = result.text.trim()
                if (text.isEmpty()) {
                    SttDecode.Failure(
                        PipelineErrorType.STT_LOW_CONFIDENCE,
                        "$engineName returned empty text"
                    )
                } else {
                    Log.d(TAG, "decoded ${pcm16.size} samples, detected language=${result.lang}")
                    // Whisper's Kotlin result exposes no probability; confidence stays null rather
                    // than inventing a number.
                    SttDecode.Text(text, null, engineName)
                }
            }
        }
    }

    /** Public for tests and capability checks; no native model is loaded by this call. */
    fun supportsLanguage(languageCode: String): Boolean = isLanguageSupported(languageCode)

    suspend fun unload() = recognizerMutex.withLock { releaseLocked() }

    private fun releaseLocked() {
        recognizer?.release()
        recognizer = null
        recognizerLanguage = null
    }

    private fun ensureRecognizerLocked(profile: CapabilityRegistry.StageProfile): OfflineRecognizer? {
        val existing = recognizer
        if (existing != null && recognizerLanguage == profile.code) return existing
        releaseLocked()

        val config = if (profile.sttModelId == CapabilityRegistry.ODIA_STT_MODEL_ID) {
            OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    moonshine = OfflineMoonshineModelConfig(
                        preprocessor = "$ODIA_DIR/preprocess.onnx",
                        encoder = "$ODIA_DIR/encode.onnx",
                        uncachedDecoder = "$ODIA_DIR/uncached_decode.onnx",
                        cachedDecoder = "$ODIA_DIR/cached_decode.onnx"
                    ),
                    tokens = "$ODIA_DIR/tokens.txt",
                    numThreads = NUM_THREADS,
                    modelType = "moonshine"
                )
            )
        } else {
            OfflineRecognizerConfig(
                featConfig = FeatureConfig(
                    sampleRate = AudioProcessor.SAMPLE_RATE_HZ,
                    featureDim = WHISPER_FEATURE_DIM
                ),
                modelConfig = OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = "$ASSET_DIR/tiny-encoder.int8.onnx",
                        decoder = "$ASSET_DIR/tiny-decoder.int8.onnx",
                        language = profile.sttCode ?: return null,
                        task = "transcribe",
                        tailPaddings = WHISPER_TAIL_PADDINGS
                    ),
                    tokens = "$ASSET_DIR/tiny-tokens.txt",
                    numThreads = NUM_THREADS,
                    modelType = "whisper"
                )
            )
        }

        val created = try {
            OfflineRecognizer(assetManager = context.assets, config = config)
        } catch (error: Exception) {
            Log.e(TAG, "Could not load recognizer for ${profile.code}", error)
            return null
        }
        recognizer = created
        recognizerLanguage = profile.code
        return created
    }

    companion object {
        const val TAG = "SherpaStt"

        /** Decoder vocabulary support only; speech readiness also requires a measured tier. */
        @JvmStatic
        fun isLanguageSupported(languageCode: String): Boolean =
            CapabilityRegistry.stageProfile(languageCode)?.sttModelId == CapabilityRegistry.ODIA_STT_MODEL_ID ||
                CapabilityRegistry.whisperCode(languageCode) != null

        const val ENGINE_NAME = "sherpa-onnx Whisper Tiny INT8 multilingual"
        private const val ODIA_DIR = "shruti/or"
        const val ASSET_DIR = "whisper/tiny"
        const val WHISPER_FEATURE_DIM = 80
        const val WHISPER_TAIL_PADDINGS = 1000
        const val NUM_THREADS = 2
    }
}
