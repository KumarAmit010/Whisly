package com.example

import androidx.test.platform.app.InstrumentationRegistry
import com.example.ai.stt.SherpaOnnxSttEngine
import com.example.ai.stt.SttDecode
import com.example.ai.stt.TranscriptFirewall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OdiaTranscriptionTest {
    @Test
    fun bundledRecognizerReturnsAnEditableOdiaTranscript() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bytes = instrumentation.context.assets.open("fleurs-odia.pcm").use { it.readBytes() }
        val samples = ShortArray(bytes.size / Short.SIZE_BYTES)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)

        val engine = SherpaOnnxSttEngine(instrumentation.targetContext)
        try {
            val result = engine.decode(samples, 16_000, "or-IN")
            assertTrue("Expected a transcript, got $result", result is SttDecode.Text)
            val transcript = result as SttDecode.Text
            assertTrue("Expected the spoken word for elephant", "ହାତୀ" in transcript.text)
            val review = TranscriptFirewall.evaluateForLanguage(transcript.text, "or", transcript.confidence)
            assertEquals(TranscriptFirewall.Outcome.LOW_CONFIDENCE, review.outcome)
        } finally {
            engine.unload()
        }
    }
}
