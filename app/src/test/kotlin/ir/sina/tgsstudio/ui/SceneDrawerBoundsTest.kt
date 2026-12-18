package ir.sina.tgsstudio.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SceneDrawerBoundsTest {
    @Test fun offscreenLayersUseTheActualViewportInsteadOfOversizedFixedBounds() {
        assertEquals(
            androidx.compose.ui.geometry.Rect(0f, 0f, 1080f, 2400f),
            offscreenLayerBounds(0, 0, 1080, 2400),
        )
    }

    @Test fun emptyCanvasClipDoesNotCreateAnInvalidOffscreenLayer() {
        assertNull(offscreenLayerBounds(10, 10, 10, 2400))
        assertNull(offscreenLayerBounds(0, 20, 1080, 20))
    }
}
