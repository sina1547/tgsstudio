package ir.sina.tgsstudio.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.util.Base64
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonParser
import ir.sina.tgsstudio.renderer.SceneBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class TextVectorizationInstrumentedTest {
    @Test
    fun persianAndMixedDirectionTextProduceNativeClosedContours() {
        val persian = TextRaster.vectorOutlines("سلام دنیا", sizePx = 96f, wrapWidth = 640, alignment = 1)
        assertNotNull("Persian glyph outlines should be extracted from the Android font engine", persian)
        assertTrue(persian!!.contours.isNotEmpty())
        assertTrue(persian.contours.all { it.closed })

        val mixed = TextRaster.vectorOutlines("سلام 123 ABC", sizePx = 72f, wrapWidth = 720, alignment = 1)
        assertNotNull("Mixed Persian/Latin/digit shaping should produce vector contours", mixed)
        assertTrue(mixed!!.contours.isNotEmpty())
    }

    @Test
    fun glyphCountersRemainSeparateClosedContours() {
        val result = TextRaster.vectorOutlines("O", sizePx = 128f)
        assertNotNull(result)
        assertTrue("The O glyph must retain both its outer contour and inner counter", result!!.contours.size >= 2)
        assertTrue(result.contours.all { it.closed })
    }

    @Test
    fun missingExplicitFontDoesNotSilentlySubstituteAnotherTypeface() {
        assertNull(TextRaster.vectorOutlines("A", sizePx = 64f, fontPath = "/missing/tgsstudio-test-font.ttf"))
    }

    @Test
    fun invalidContentUriReturnsAnAssetDiagnosticWithoutCrashing() = runBlocking {
        val root = JsonParser.parse(
            """{"v":"5.5.2","fr":30,"ip":0,"op":30,"w":2,"h":1,
                "assets":[{"id":"missing-image","w":2,"h":1,"sinaImagePath":"content://tgsstudio.invalid/missing.png"}],
                "layers":[{"ind":1,"ty":2,"nm":"Missing image","refId":"missing-image",
                    "ks":{"o":{"a":0,"k":100},"r":{"a":0,"k":0},"p":{"a":0,"k":[0,0,0]},
                         "a":{"a":0,"k":[0,0,0]},"s":{"a":0,"k":[100,100,100]}},
                    "ip":0,"op":30,"st":0,"sw":2,"sh":1}]}"""
        ) as JsonObj
        val document = LottieDocument(root)
        val errors = preloadSceneImages(
            SceneBuilder(document).build(0.0),
            InstrumentationRegistry.getInstrumentation().targetContext.contentResolver,
        )
        assertTrue("An inaccessible content URI should be reported", errors.any { it.contains("external image") })
    }

    @Test
    fun embeddedPngAlphaSurvivesNativeSceneDrawing() {
        val source = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888)
        source.setPixel(0, 0, AndroidColor.TRANSPARENT)
        source.setPixel(1, 0, AndroidColor.RED)
        val output = ByteArrayOutputStream()
        assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, output))
        source.recycle()
        val payload = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        val root = JsonParser.parse(
            """{"v":"5.5.2","fr":30,"ip":0,"op":30,"w":2,"h":1,
                "assets":[{"id":"png_alpha","w":2,"h":1,"u":"","p":"data:image/png;base64,$payload","e":1}],
                "layers":[{"ind":1,"ty":2,"nm":"PNG alpha","refId":"png_alpha",
                    "ks":{"o":{"a":0,"k":100},"r":{"a":0,"k":0},"p":{"a":0,"k":[0,0,0]},
                         "a":{"a":0,"k":[0,0,0]},"s":{"a":0,"k":[100,100,100]}},
                    "ip":0,"op":30,"st":0,"sw":2,"sh":1}]}"""
        ) as JsonObj
        val scene = SceneBuilder(LottieDocument(root)).build(0.0)
        val target = ImageBitmap(2, 1)
        CanvasDrawScope().draw(
            Density(1f),
            LayoutDirection.Ltr,
            Canvas(target),
            Size(2f, 1f),
        ) {
            drawScene(scene)
        }
        val rendered = target.asAndroidBitmap()
        assertEquals(0, rendered.getPixel(0, 0) ushr 24)
        assertEquals(AndroidColor.RED, rendered.getPixel(1, 0))
        rendered.recycle()
    }
}
