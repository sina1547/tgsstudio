package ir.sina.tgsstudio.renderer

import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class VectorSceneGraphAdapterTest {
    @Test
    fun projectsNativeSceneWhileRetainingXmlAndTransformTracks() {
        val root = JsonParser.parse(
            """
            {
              "v":"5.7.4","fr":30,"ip":0,"op":90,"w":512,"h":512,"nm":"Adapter test",
              "layers":[{
                "ddd":0,"ind":1,"ty":3,"nm":"Nested null","ip":0,"op":90,"st":0,
                "_amXml":"<nullobj id=\"source-parent\" label=\"Nested null\"/>",
                "ks":{
                  "a":{"a":0,"k":[10,20,0]},
                  "p":{"a":1,"k":[
                    {"t":0,"s":[100,120,0],"e":[200,220,0],"o":{"x":[0.25],"y":[0.1]},"i":{"x":[0.75],"y":[1]}},
                    {"t":90,"s":[200,220,0]}
                  ]},
                  "s":{"a":0,"k":[100,100,100]},
                  "r":{"a":0,"k":15},
                  "o":{"a":0,"k":75}
                }
              }]
            }
            """.trimIndent(),
        ) as JsonObj
        val document = LottieDocument(root)

        val graph = VectorSceneGraphAdapter.fromDocument(document, 0.0)
        val node = assertNotNull(graph.find("source-parent"))

        assertEquals(VectorNodeKind.NULL, node.kind)
        assertEquals("Nested null", node.name)
        assertTrue(node.sourceXml!!.contains("nullobj"))
        assertEquals(2, node.transform.tracks["positionX"]!!.size)
        assertEquals(100.0, node.transform.tracks["positionX"]!!.first().value, 0.001)
        assertEquals("bezier", node.transform.tracks["positionX"]!!.first().interpolation)
        assertEquals(0.75, node.transform.opacity, 0.001)
        assertEquals(10.0, node.transform.pivotX, 0.001)
        assertEquals(20.0, node.transform.pivotY, 0.001)
        assertEquals(0.0, node.transform.tracks["pivotX"]!!.first().frame, 0.001)
        assertEquals(10.0, node.transform.tracks["pivotX"]!!.first().value, 0.001)
        assertEquals(15.0, node.transform.tracks["rotation"]!!.first().value, 0.001)
        assertEquals(0.75, node.transform.tracks["opacity"]!!.first().value, 0.001)
    }

    @Test
    fun staticTransformValuesAreProjectedAsEditableSingleFrameTracks() {
        val root = JsonParser.parse(
            """{"v":"5.7.4","fr":30,"ip":0,"op":60,"w":256,"h":256,
              "layers":[{"ddd":0,"ind":1,"ty":3,"nm":"Static","ip":0,"op":60,"st":0,
                "ks":{"a":{"a":0,"k":[4,8,0]},"p":{"a":0,"k":[32,48,0]},
                  "s":{"a":0,"k":[125,80,100]},"r":{"a":0,"k":-12},"o":{"a":0,"k":50}}}]}"""
        ) as JsonObj
        val node = VectorSceneGraphAdapter.fromDocument(LottieDocument(root)).root.children.single()
        assertEquals(32.0, node.transform.tracks["positionX"]!!.single().value, 0.001)
        assertEquals(48.0, node.transform.tracks["positionY"]!!.single().value, 0.001)
        assertEquals(1.25, node.transform.tracks["scaleX"]!!.single().value, 0.001)
        assertEquals(0.8, node.transform.tracks["scaleY"]!!.single().value, 0.001)
        assertEquals(-12.0, node.transform.tracks["rotation"]!!.single().value, 0.001)
        assertEquals(0.5, node.transform.tracks["opacity"]!!.single().value, 0.001)
    }

    @Test
    fun animatedBezierPathKeyframesRemainInVectorSceneGraph() {
        val root = JsonParser.parse(
            """{"v":"5.7.4","fr":30,"ip":0,"op":30,"w":256,"h":256,
              "layers":[{"ddd":0,"ind":1,"ty":4,"nm":"Animated path","ip":0,"op":30,"st":0,
                "ks":{"a":{"a":0,"k":[0,0,0]},"p":{"a":0,"k":[128,128,0]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "shapes":[
                  {"ty":"sh","nm":"Path","ks":{"a":1,"k":[
                    {"t":0,"s":[{"c":false,"v":[[0,0],[100,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}],"e":[{"c":false,"v":[[50,0],[150,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]},
                    {"t":30,"s":[{"c":false,"v":[[50,0],[150,0]],"i":[[0,0],[0,0]],"o":[[0,0],[0,0]]}]}
                  ]}},
                  {"ty":"fl","nm":"Fill","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100},"r":1}
                ]}]}"""
        ) as JsonObj
        val node = VectorSceneGraphAdapter.fromDocument(LottieDocument(root), 0.0).root.children.single()
        assertEquals(1, node.pathTracks.size)
        val track = node.pathTracks.single()
        assertEquals(listOf(0.0, 30.0), track.keyframes.map { it.frame })
        assertEquals(2, track.keyframes.size)
        assertEquals(50.0, track.keyframes.last().contours.single().segments.first().x0, 0.001)
        assertEquals("linear", track.keyframes.last().interpolation)
    }

    @Test
    fun liveTextTypographySurvivesSceneGraphProjectionAndSvgExport() {
        val root = JsonParser.parse(
            """{"v":"5.7.4","fr":30,"ip":0,"op":60,"w":512,"h":512,
              "fonts":{"list":[{"fName":"Vazirmatn-Bold","fFamily":"Vazirmatn","fStyle":"Bold"}]},
              "layers":[{"ddd":0,"ind":1,"ty":5,"nm":"Persian title","ip":0,"op":60,"st":0,
                "ks":{"a":{"a":0,"k":[0,0,0]},"p":{"a":0,"k":[256,256,0]},"s":{"a":0,"k":[100,100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
                "t":{"d":{"k":[{"s":{"t":"سلام دنیا","f":"Vazirmatn-Bold","s":36,"j":1,"lh":44,"tr":0,"fc":[0.1,0.2,0.3],"fa":0.8,"sz":[420,0]}}]}}}]}"""
        ) as JsonObj
        val graph = VectorSceneGraphAdapter.fromDocument(LottieDocument(root))
        val node = graph.root.children.single()
        assertEquals(VectorNodeKind.TEXT, node.kind)
        assertEquals("سلام دنیا", node.textContent)
        assertEquals("Vazirmatn", node.fontFamily)
        assertEquals(36.0, node.fontSize!!, 0.001)
        assertEquals(700, node.fontWeight)
        assertEquals(1, node.textAlignment)
        assertEquals(0.8, node.textColor!!.a, 0.001)
        val svg = VectorSceneSvg.toSvg(graph)
        assertTrue(svg.contains("font-family=\"Vazirmatn\""))
        assertTrue(svg.contains("font-weight=\"700\""))
        assertTrue(svg.contains("text-anchor=\"end\""))
        assertTrue(svg.contains("سلام دنیا"))
    }

    @Test
    fun svgProjectionUsesExactMatricesAndDoesNotMultiplyNestedOpacityTwice() {
        val child = VectorSceneNode(
            id = "child",
            name = "Child",
            kind = VectorNodeKind.SHAPE,
            transform = VectorTransform(opacity = 0.5, matrixOverride = Affine.translate(20.0, 30.0)),
        )
        val parent = VectorSceneNode(
            id = "parent",
            name = "Parent",
            kind = VectorNodeKind.GROUP,
            transform = VectorTransform(opacity = 0.5),
            children = listOf(child),
        )
        val graph = VectorSceneGraph(
            100, 100, 30.0, 30.0,
            VectorSceneNode("root", "Scene", VectorNodeKind.SCENE, children = listOf(parent)),
        )
        val svg = VectorSceneSvg.toSvg(graph)

        assertTrue(svg.contains("matrix(1 0 0 1 20 30)"))
        assertTrue(svg.contains("opacity=\"0.5\""))
        assertTrue(!svg.contains("opacity=\"0.25\""))
    }
}
