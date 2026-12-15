package com.taekyeong.phonelink

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import org.json.JSONObject
import java.time.format.DateTimeFormatter
import kotlin.math.*

internal class GemsCandles(ctx:Context):View(ctx) {
    private val d=resources.displayMetrics.density
    private val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface=Typeface.DEFAULT_BOLD }
    private var rows=listOf<MarketBar>()
    private var period="일"
    private var marks=listOf<ChartMark>()
    private var levels=listOf<Pair<Double,Int>>()
    private var selected=-1
    private var count=46
    private var offset=0
    var describe:(String)->Unit={}
    private val up=0xffff6c78.toInt()
    private val down=0xff62afff.toInt()
    private val mint=0xff5de4c0.toInt()
    private val gold=0xffffc366.toInt()
    private val dim=0xffa7b6ce.toInt()
    fun bind(p:String,v:List<MarketBar>,plan:JSONObject?,events:List<ChartMark>){
        if(period!=p || rows.lastOrNull()?.at?.toLocalDate()!=v.lastOrNull()?.at?.toLocalDate()){
            offset=0;selected=-1
        }
        period=p;rows=v;marks=events
        levels=listOf("buy_low" to mint,"buy_high" to mint,"stop" to down,"target" to up).mapNotNull{(k,c)->plan.num(k)?.takeIf{it>0}?.let{it to c}}
        update()
    }
    fun move(step:Int){offset=(offset+step*count/2).coerceIn(0,max(0,rows.size-count)); selected=-1;update()}
    fun zoom(n:Int){ count=(count+n).coerceIn(18,96);move(0) }
    private val end get()=(rows.size-offset).coerceAtLeast(0)
    private val start get()=(end-count).coerceAtLeast(0)
    private fun time(i:Int)=rows[i].at.format(DateTimeFormatter.ofPattern(if(period.endsWith("분")) "MM.dd HH:mm" else "yy.MM.dd"))
    private fun event(i:Int)=marks.filter { StockFeed.bucket(it.at,period)==StockFeed.bucket(rows[i].at,period) }
    private fun update(){
        val i=selected.takeIf{it in start until end} ?: (end-1)
        describe(rows.getOrNull(i)?.let{
            time(i)+"   시 "+it.open.fmt()+"   고 "+it.high.fmt()+"   저 "+it.low.fmt()+"   종 "+it.close.fmt()+
            "\n거래량 "+it.volume?.toDouble().fmt()+"   MA5 "+StockFeed.average(rows,i,5).fmt()+"   MA20 "+StockFeed.average(rows,i,20).fmt()+
            event(i).joinToString(""){e->"\n"+e.label+(e.price?.let{p->"  "+p.krw()} ?: "")}
        } ?: "봉 데이터 없음")
        invalidate()
    }
    override fun performClick():Boolean { super.performClick();return true }
    override fun onTouchEvent(e:MotionEvent):Boolean{
        if(end<=start)return false
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE->{
                parent.requestDisallowInterceptTouchEvent(true)
                selected=start+((e.x-4*d)/max(1f,width-72*d)*(end-start)).toInt().coerceIn(0,end-start-1)
                update()
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{parent.requestDisallowInterceptTouchEvent(false);if(e.actionMasked==MotionEvent.ACTION_UP) performClick()}
        }
        return true
    }
    override fun onDraw(c:Canvas){
        super.onDraw(c)
        if(width<130*d || end<=start)return
        val a=rows.subList(start,end)
        val left=4*d;val right=width-68*d;val top=17*d;val bottom=height-65*d
        val dx=(right-left)/a.size
        fun x(i:Int)=left+(i-start+0.5f)*dx
        val prices=a.flatMap{listOf(it.low,it.high)}+levels.map{it.first}+
            (start until end).flatMap{i->listOfNotNull(StockFeed.average(rows,i,5),StockFeed.average(rows,i,20))+event(i).mapNotNull{it.price}}
        val lo=prices.min(); val hi=prices.max()
        fun y(p:Double)=if(hi==lo)(top+bottom)/2 else top+((hi-p)/(hi-lo)).toFloat()*(bottom-top)
        fun line(x:Float,y:Float,xx:Float,yy:Float,col:Int,w:Float=1f){
            ink.color=col;ink.strokeWidth=w*d;c.drawLine(x,y,xx,yy,ink)
        }
        fun text(s:String,x:Float,y:Float,col:Int){ink.color=col;ink.textSize=10*d;c.drawText(s,x,y,ink)}
        for(j in 0..4){
            val h=top+(bottom-top)*j/4
            line(left,h,right,h,0xff30435c.toInt(),.65f)
            text((hi-(hi-lo)*j/4).fmt(),right+5*d,h+3*d,dim)
        }
        if(levels.size==4){
            ink.color=0x225de4c0
            c.drawRect(left,y(levels[1].first),right,y(levels[0].first),ink)
        }
        ink.pathEffect=DashPathEffect(floatArrayOf(4*d,3*d),0f)
        levels.forEach{(p,k)->line(left,y(p),right,y(p),k)}
        ink.pathEffect=null
        val maxV=a.maxOf{it.volume ?: 0L}.coerceAtLeast(1)
        val w=max(.8f,dx*.62f)
        for(i in start until end){
            val r=rows[i];val u=x(i)
            val color=if(r.close>=r.open)up else down
            line(u,y(r.high),u,y(r.low),color,.85f)
            val y1=y(r.open);val y2=y(r.close)
            ink.color=color
            c.drawRect(u-w/2,min(y1,y2),u+w/2,max(max(y1,y2),min(y1,y2)+d),ink)
            r.volume?.let{v->
                ink.alpha=154
                c.drawRect(u-w/2,height-20*d-38*d*(v.toFloat()/maxV),u+w/2,height-20*d,ink)
            }
            if(i>start)for(n in listOf(5,20)){
                val p0=StockFeed.average(rows,i-1,n)?:continue
                val p=StockFeed.average(rows,i,n)?:continue
                line(x(i-1),y(p0),u,y(p),if(n==5)gold else 0xffbb9afd.toInt(),1.25f)
            }
            event(i).groupBy{it.label.take(2)}.values.forEachIndexed{idx,items->
                val m=items.first()
                val cy=m.price?.let{y(it)} ?: (top+idx*13*d)
                val k=when{m.label.startsWith("매수")->"B";m.label.startsWith("매도")->"S";m.label.startsWith("뉴스")->"N";else->"!"}
                ink.color=when(k){"B"->up;"S"->down;"N"->gold;else->mint}
                c.drawCircle(u,cy,6*d,ink);text(k,u-3*d,cy+3.5f*d,0xff0c1c32.toInt())
            }
        }
        if(selected in start until end)line(x(selected),top,x(selected),height-20*d,dim)
        text(time(start),left,height-4*d,dim);text(time(end-1),right-58*d,height-4*d,dim)
    }
}
