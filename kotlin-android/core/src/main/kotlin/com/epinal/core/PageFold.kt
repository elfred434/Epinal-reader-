package com.epinal.core

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

data class FoldPoint(val x:Float,val y:Float) {
    operator fun plus(other:FoldPoint)=FoldPoint(x+other.x,y+other.y)
    operator fun minus(other:FoldPoint)=FoldPoint(x-other.x,y-other.y)
    operator fun times(value:Float)=FoldPoint(x*value,y*value)
    fun dot(other:FoldPoint)=x*other.x+y*other.y
}
data class PageFold(val crease:FoldPoint,val normal:FoldPoint,val fixed:List<FoldPoint>,val revealed:List<FoldPoint>,val reflected:List<FoldPoint>) {
    companion object {
        /** Same perpendicular-bisector construction as Flutter's PageCornerPainter. */
        fun calculate(width:Float,height:Float,progress:Float,forward:Boolean,fromTop:Boolean):PageFold {
            require(width>0 && height>0 && width.isFinite() && height.isFinite() && progress.isFinite())
            val t=progress.coerceIn(0f,1f)
            val start=FoldPoint(if(forward) width else 0f,if(fromTop) 0f else height)
            val lift=height*.20f*sin(PI.toFloat()*t)
            val destination=FoldPoint(if(forward) width-2*width*t else 2*width*t,if(fromTop) lift else height-lift)
            val displacement=start-destination;val length=hypot(displacement.x,displacement.y)
            val normal=if(length<.00001f) FoldPoint(if(forward) 1f else -1f,0f) else displacement*(1f/length)
            val crease=(start+destination)*.5f
            val rectangle=listOf(FoldPoint(0f,0f),FoldPoint(width,0f),FoldPoint(width,height),FoldPoint(0f,height))
            fun distance(p:FoldPoint)=(p-crease).dot(normal)
            fun clip(fixed:Boolean):List<FoldPoint> {
                val result=mutableListOf<FoldPoint>()
                for(i in rectangle.indices) {
                    val a=rectangle[i];val b=rectangle[(i+1)%rectangle.size];val da=distance(a);val db=distance(b)
                    val insideA=if(fixed) da<=0 else da>=0;val insideB=if(fixed) db<=0 else db>=0
                    if(insideA) result.add(a)
                    if(insideA!=insideB) result.add(a+(b-a)*(da/(da-db)))
                }
                return result
            }
            val fixed=clip(true);val revealed=clip(false)
            return PageFold(crease,normal,fixed,revealed,revealed.map {it-normal*(2*distance(it))})
        }
    }
}
