package ir.sina.tgsstudio.export

import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.renderer.Affine
import ir.sina.tgsstudio.renderer.Matte
import ir.sina.tgsstudio.renderer.Scene
import ir.sina.tgsstudio.renderer.SceneLayer
import ir.sina.tgsstudio.renderer.SceneMask
import kotlin.test.Test
import kotlin.test.assertTrue

class SceneSvgMaskTest {
    @Test fun unsupportedMaskAndTrackMatteSemanticsAreExplicitInSvgMetadata() {
        val source = SceneLayer(
            LayerRef(null, 0), "matte source", Affine.IDENTITY, 1.0,
            emptyList(), emptyList(), emptyList(), null,
        )
        val target = SceneLayer(
            LayerRef(null, 1), "masked target", Affine.IDENTITY, 1.0,
            emptyList(), emptyList(),
            listOf(SceneMask(emptyList(), inverted = true, mode = "s", opacity = 0.5)),
            Matte(inverted = false, layer = source, luma = true),
        )
        val svg = SceneSvg.toSvg(Scene(128, 128, listOf(target), setOf("mask opacity", "mask feather")))
        assertTrue(svg.contains("<metadata>"))
        assertTrue(svg.contains("masked target"))
        assertTrue(svg.contains("SVG export omitted masks"))
        assertTrue(svg.contains("Track Matte is not represented in SVG output"))
        assertTrue(svg.contains("mask opacity"))
    }
}
