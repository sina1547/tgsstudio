package ir.sina.tgsstudio.renderer

import ir.sina.tgsstudio.document.LayerRef
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneContentTest {
    @Test
    fun emptySceneIsNotDrawable() {
        assertFalse(Scene(512, 512, emptyList(), emptySet()).hasDrawableContent())
    }

    @Test
    fun nestedPrecompositionImageCountsAsDrawableContent() {
        val image = SceneLayer(
            ref = LayerRef(null, 0),
            name = "embedded image",
            matrix = Affine.IDENTITY,
            opacity = 1.0,
            items = emptyList(),
            children = emptyList(),
            masks = emptyList(),
            matte = null,
            imageData = "data:image/png;base64,AA==",
            imageWidth = 1,
            imageHeight = 1,
        )
        val precomp = SceneLayer(
            ref = LayerRef(null, 1),
            name = "imported TGS precomp",
            matrix = Affine.IDENTITY,
            opacity = 1.0,
            items = emptyList(),
            children = listOf(image),
            masks = emptyList(),
            matte = null,
        )

        assertTrue(Scene(512, 512, listOf(precomp), emptySet()).hasDrawableContent())
    }
}
