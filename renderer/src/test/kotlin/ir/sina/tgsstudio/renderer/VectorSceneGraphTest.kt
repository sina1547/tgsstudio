package ir.sina.tgsstudio.renderer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class VectorSceneGraphTest {
    @Test
    fun graphRetainsHierarchySourceTextAndAnimationTracks() {
        val child = VectorSceneNode(
            id = "text-1",
            name = "Persian title",
            kind = VectorNodeKind.TEXT,
            sourceXml = "<text id=\"text-1\"><content>سلام</content></text>",
            textContent = "سلام",
            fontFamily = "Noto Naskh Arabic",
            transform = VectorTransform(
                positionX = 120.0,
                tracks = mapOf("positionX" to listOf(
                    VectorKeyframe(0.0, 120.0),
                    VectorKeyframe(24.0, 240.0, "bezier"),
                )),
            ),
        )
        val root = VectorSceneNode("root", "Scene", VectorNodeKind.SCENE, children = listOf(
            VectorSceneNode("group-1", "Group", VectorNodeKind.GROUP, children = listOf(child)),
        ))
        val graph = VectorSceneGraph(512, 512, 30.0, 90.0, root)

        assertNotNull(graph.find("text-1"))
        assertEquals(3, root.descendants().count())
        assertEquals(2, graph.find("text-1")!!.transform.tracks["positionX"]!!.size)
        assertTrue(graph.find("text-1")!!.sourceXml!!.contains("سلام"))
    }

    @Test
    fun pivotTransformAndSvgProjectionPreserveNestedGeometry() {
        val path = VectorPath(
            listOf(Shapes.rect(0.0, 0.0, 80.0, 40.0, 8.0)),
            VectorStyle(fill = Rgba(1.0, 0.0, 0.0, 0.75), fillRule = "evenodd"),
        )
        val graph = VectorSceneGraph(
            200, 100, 30.0, 60.0,
            VectorSceneNode("root", "Scene", VectorNodeKind.SCENE, children = listOf(
                VectorSceneNode(
                    "shape-1", "Box", VectorNodeKind.SHAPE,
                    VectorTransform(positionX = 100.0, positionY = 50.0, pivotX = 10.0, pivotY = 5.0),
                    paths = listOf(path),
                ),
            )),
        )

        val svg = VectorSceneSvg.toSvg(graph)
        assertTrue(svg.startsWith("<svg"))
        assertTrue(svg.contains("viewBox=\"0 0 200 100\""))
        assertTrue(svg.contains("fill-rule=\"evenodd\""))
        assertTrue(svg.contains("stroke=\"none\""))
        assertTrue(svg.contains("data-node-id=\"shape-1\""))
        val matrix = graph.find("shape-1")!!.transform.matrix()
        assertEquals(90.0, matrix.e, 0.001)
        assertEquals(45.0, matrix.f, 0.001)
    }

    @Test
    fun svgProjectionAppliesAdditiveAndSubtractMaskGeometry() {
        val outer = Shapes.rect(0.0, 0.0, 80.0, 80.0, 0.0)
        val cutout = Shapes.ellipse(0.0, 0.0, 24.0, 24.0)
        val node = VectorSceneNode(
            id = "masked", name = "Masked shape", kind = VectorNodeKind.SHAPE,
            paths = listOf(VectorPath(listOf(outer), VectorStyle(fill = Rgba(1.0, 0.0, 0.0, 1.0)))),
            masks = listOf(
                VectorMaskGeometry(listOf(outer), inverted = false, mode = "a"),
                VectorMaskGeometry(listOf(cutout), inverted = false, mode = "s"),
            ),
        )
        val graph = VectorSceneGraph(100, 100, 30.0, 30.0, VectorSceneNode("root", "Scene", VectorNodeKind.SCENE, children = listOf(node)))
        val svg = VectorSceneSvg.toSvg(graph)
        assertTrue(svg.contains("<clipPath"))
        assertTrue(svg.contains("clip-path=\"url(#am-clip-"))
        assertTrue(svg.contains("<mask"))
        assertTrue(svg.contains("mask=\"url(#am-mask-"))
        assertTrue(svg.contains("fill=\"black\""))
    }
    @Test
    fun svgEscapesTextAndNodeIdentifiers() {
        val graph = VectorSceneGraph(
            64, 64, 24.0, 24.0,
            VectorSceneNode("root", "Scene", VectorNodeKind.SCENE, children = listOf(
                VectorSceneNode("a&b", "Text", VectorNodeKind.TEXT, textContent = "<سلام & دنیا>"),
            )),
        )
        val svg = VectorSceneSvg.toSvg(graph)
        assertTrue(svg.contains("data-node-id=\"a&amp;b\""))
        assertTrue(svg.contains("&lt;سلام &amp; دنیا&gt;"))
    }
}
