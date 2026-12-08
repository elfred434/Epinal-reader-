package com.epinal.core

import org.junit.Test
import kotlin.math.abs
import kotlin.test.*

class PageFoldTest {
    private fun area(points:List<FoldPoint>):Float {
        if(points.size<3) return 0f
        return abs(points.indices.sumOf {i -> val a=points[i];val b=points[(i+1)%points.size];(a.x*b.y-b.x*a.y).toDouble()}.toFloat())/2f
    }
    @Test fun clippingPartitionsThePageAndMirrorGeometryIsSymmetric() {
        for(top in listOf(false,true)) for(t in listOf(0f,.1f,.25f,.5f,.9f,1f)) {
            val a=PageFold.calculate(400f,600f,t,true,top);val b=PageFold.calculate(400f,600f,t,false,top)
            assertTrue(abs(area(a.fixed)+area(a.revealed)-240000f)<1f)
            assertTrue(abs(area(a.fixed)-area(b.fixed))<1f)
            assertTrue(abs(area(a.reflected)-area(a.revealed))<1f)
            assertTrue(a.normal.x.isFinite() && a.normal.y.isFinite())
        }
        assertTrue(area(PageFold.calculate(400f,600f,0f,true,false).fixed)>239999f)
        assertTrue(area(PageFold.calculate(400f,600f,1f,true,false).fixed)<1f)
        assertFailsWith<IllegalArgumentException> {PageFold.calculate(0f,1f,0f,true,false)}
    }
}
