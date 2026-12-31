package com.example

import androidx.test.platform.app.InstrumentationRegistry
import com.example.ai.translation.OdiaPacks
import com.example.ai.translation.OdiaTranslator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class OdiaTranslationTest {
    @Test
    fun installedPacksTranslateOdia() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val translator = OdiaTranslator(context)
        val packs = OdiaPacks(context)
        assumeTrue(packs.installed("en") && packs.installed("hi"))
        val english = translator.translate("ମୋ ନାମ ଅମିତ ।", "en").orEmpty()
        val hindi = translator.translate("ମୋ ନାମ ଅମିତ ।", "hi").orEmpty()
        assertTrue("English = $english, Hindi = $hindi", english.contains("name", true) && hindi.contains("नाम"))
    }
}
