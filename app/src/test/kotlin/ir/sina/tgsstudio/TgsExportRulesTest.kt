package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import org.junit.Assert.assertTrue
import org.junit.Test

class TgsExportRulesTest {
    @Test fun drawingProgressBecomesTrimPathAndExports() {
        val project = """<scene width="512" height="512" fps="60" totalTime="3000"><shape id="1" label="q" startTime="0" endTime="3000" fillType="color" s=".rect"><transform><location value="256,256,0"/></transform><fillColor value="#FFFF0000"/><property name="size" type="vec2" value="100,100"/><effect id="com.alightcreative.effects.drawingprogress"><property name="start" type="float" value="0"/><property name="end" type="float"><kf t="0" v="0"/><kf t="1" v="1"/></property></effect></shape></scene>"""
        val json = TgsCodec.toJson(TgsCodec.read(TgsMotionInterop.fromTgsMotionProject(project.toByteArray()).tgsBytes))
        assertTrue(json.contains("\"ty\":\"tm\""))
        assertTrue(json.contains("100"))
    }
}
