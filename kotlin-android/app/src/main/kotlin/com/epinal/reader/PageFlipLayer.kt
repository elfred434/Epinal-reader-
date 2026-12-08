package com.epinal.reader

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.webkit.WebView
import android.widget.FrameLayout
import com.epinal.core.FoldPoint
import com.epinal.core.PageFold
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A transient screenshot of the outgoing page; it is never written to disk. */
class PageFlipLayer(context:Context,private val web:WebView):FrameLayout(context) {
    private var animation:ValueAnimator?=null
    private var overlay:FoldView?=null
    private var busy=false
    private var ticket=0
    init {addView(web,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT))}
    fun turn(forward:Boolean,fromTop:Boolean,pageColor:Int,navigate:()->Unit) {
        if(busy) return
        if(width<=0 || height<=0 || (Build.VERSION.SDK_INT>=26 && !ValueAnimator.areAnimatorsEnabled())) {navigate();return}
        busy=true;val current=++ticket
        val image=try {
            val scale=min(1f,1200f/max(width,height))
            Bitmap.createBitmap(max(1,(width*scale).toInt()),max(1,(height*scale).toInt()),Bitmap.Config.ARGB_8888).also {
                val canvas=Canvas(it);canvas.scale(scale,scale);web.draw(canvas)
            }
        } catch(_:Exception) {null} catch(_:OutOfMemoryError) {null}
        if(image==null) {busy=false;navigate();return}
        val view=FoldView(context,image,forward,fromTop,pageColor)
        overlay=view;addView(view,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT))
        try {navigate()} catch(e:Exception) {removeView(view);overlay=null;busy=false;throw e}
        postDelayed({
            if(ticket!=current || !isAttachedToWindow) return@postDelayed
            animation=ValueAnimator.ofFloat(0f,1f).apply {
                duration=900;interpolator=AccelerateDecelerateInterpolator()
                addUpdateListener {view.progress=it.animatedValue as Float;view.invalidate()}
                addListener(object:AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation:Animator) {
                        if(ticket==current) {removeView(view);overlay=null;this@PageFlipLayer.animation=null;busy=false}
                    }
                });start()
            }
        },180)
    }
    override fun onDetachedFromWindow() {
        ticket++;animation?.cancel();animation=null;overlay?.let {removeView(it)};overlay=null;busy=false
        super.onDetachedFromWindow()
    }
    private class FoldView(context:Context,val bitmap:Bitmap,val forward:Boolean,val fromTop:Boolean,val pageColor:Int):View(context) {
        var progress=0f
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        init {isClickable=false;importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
        private fun path(points:List<FoldPoint>):Path=Path().apply {
            if(points.isNotEmpty()) {moveTo(points[0].x,points[0].y);points.drop(1).forEach {lineTo(it.x,it.y)};close()}
        }
        override fun onDraw(canvas:Canvas) {
            if(width<=0 || height<=0 || progress>=1f) return
            val w=width.toFloat();val h=height.toFloat();val fold=PageFold.calculate(w,h,progress,forward,fromTop)
            val rect=RectF(0f,0f,w,h)
            canvas.save();canvas.clipRect(rect);canvas.save();canvas.clipPath(path(fold.fixed))
            paint.shader=null;paint.color=pageColor;canvas.drawRect(rect,paint)
            paint.color=Color.WHITE;canvas.drawBitmap(bitmap,Rect(0,0,bitmap.width,bitmap.height),rect,paint);canvas.restore()
            if(progress>.0001f && fold.reflected.isNotEmpty()) {
                val shadow=min(w*.12f,48f)*sin(Math.PI.toFloat()*progress)
                if(shadow>.01f) {
                    paint.shader=LinearGradient(fold.crease.x,fold.crease.y,fold.crease.x+fold.normal.x*shadow,fold.crease.y+fold.normal.y*shadow,0x3b000000,Color.TRANSPARENT,Shader.TileMode.CLAMP)
                    canvas.save();canvas.clipPath(path(fold.revealed));canvas.drawRect(rect,paint);canvas.restore();paint.shader=null
                }
                val back=path(fold.reflected);paint.color=pageColor;canvas.drawPath(back,paint)
                val depth=max(1f,min(w*.35f,120f));val dark=androidx.core.graphics.ColorUtils.calculateLuminance(pageColor)<.2
                paint.color=Color.WHITE;paint.shader=LinearGradient(fold.crease.x-fold.normal.x*depth,fold.crease.y-fold.normal.y*depth,fold.crease.x,fold.crease.y,
                    intArrayOf(Color.TRANSPARENT,if(dark) 0x0fffffff else 0x0f000000,if(dark) 0x1f000000 else 0x3d000000),floatArrayOf(0f,.65f,1f),Shader.TileMode.CLAMP)
                canvas.drawPath(back,paint);paint.shader=null
            }
            canvas.restore()
        }
    }
}
