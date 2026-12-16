package com.taekyeong.phonelink

import android.app.*
import android.content.*
import android.os.IBinder
import android.widget.Toast
import android.content.pm.PackageManager
import java.time.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal object DeskAlerts {
    val options=listOf("체결 · 추가 매수 · 매도","보유 긴급위험","가동 중단 · 연결 · 승인 만료","07:50","08:00","09:00","12:00","15:30","20:00","20:30")
    fun choose(a:Activity){
        if(!GemsRelay.configured(a)){Toast.makeText(a,"오라클 중계 연결이 필요해요.",Toast.LENGTH_LONG).show();return}
        val p=a.getSharedPreferences("gems_alerts",0)
        val values=BooleanArray(options.size){ p.getBoolean("alarm"+it,it<3) }
        AlertDialog.Builder(a).setTitle("운용 알림  ·  한국 시각").setMultiChoiceItems(options.toTypedArray(),values){_,i,on->values[i]=on}
            .setNeutralButton("감시 중지"){_,_->a.stopService(Intent(a,GemsAlertService::class.java))}
            .setNegativeButton("닫기",null).setPositiveButton("감시 시작"){_,_->
                if(android.os.Build.VERSION.SDK_INT>=33 && a.checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED){
                    a.requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"),517)
                    Toast.makeText(a,"권한 허용 뒤 감시 시작을 다시 눌러 주세요.",Toast.LENGTH_LONG).show()
                }else if(values.any{it}){
                    val e=p.edit();values.forEachIndexed{i,b->e.putBoolean("alarm"+i,b)};e.apply()
                    a.startForegroundService(Intent(a,GemsAlertService::class.java))
                }
            }.show()
    }
    fun events(d:GemsDeskData,now:LocalDateTime):Map<String,Pair<Int,String>>{
        val result=linkedMapOf<String,Pair<Int,String>>()
        if(!d.fresh)return mapOf("stale" to (2 to "PC 연결 또는 갱신 확인 필요"))
        val seen=mutableMapOf<String,Int>()
        for(f in d.executions){
            val key=listOf("fill",""+f.str("symbol"),f.str("filled_at"),f.str("side"),f.str("venue"),f.str("quantity"),f.str("price")).joinToString("_")
            val n=(seen[key]?:0)+1;seen[key]=n
            result["$key-$n"]=0 to (f.str("symbol")+" "+f.str("side")+" "+f.num("quantity").fmt()+"주 체결 · "+f.num("price").krw())
        }
        d.news.filter{v->v.str("classification")=="긴급위험" && v.str("symbol").isNotBlank() && d.positions.any{it.str("symbol")==v.str("symbol")}}.forEach{n->
            result["urgent-"+n.str("published_at")+n.str("title").hashCode()]=1 to (n.str("symbol")+" · "+n.str("title"))
        }
        val until=d.status.str("end").kst()
        if(until!=null && Duration.between(now,until).toMinutes() in 0..60)result["expiry-"+until]=2 to "운영 승인 종료까지 1시간 이내"
        for(k in listOf("blockers","ai_note"))if(d.status.str(k).isNotBlank())result[k+d.status.str(k).hashCode()]=2 to d.status.str(k)
        if(d.status.str("runner")=="FULL_STOP")result["stop"]=2 to "PC 긴급정지 상태"
        // v4.9.0 — PC 가 올린 운영 이벤트(`system.system.alerts`). 같은 상태는 같은 키라 한 번만 알린다.
        for(alert in d.alerts){
            val key="ops-"+alert.event+"-"+alert.time
            result[key]=(when(alert.group){0->0;2->2;else->1}) to alert.event
        }
        return result
    }
}

class GemsAlertService:Service(){
    private val worker=Executors.newSingleThreadScheduledExecutor()
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val pref by lazy {getSharedPreferences("gems_alerts",0)}
    private var active=false
    private var failures=0
    private var initialized=false
    private val seen=linkedSetOf<String>()
    private fun notice(body:String,service:Boolean=false):Notification{
        val builder=Notification.Builder(this,if(service)"gems_watch" else "gems_events")
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim).setContentTitle("GEMS 운용 알림")
            .setContentText(body).setStyle(Notification.BigTextStyle().bigText(body)).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(service).setAutoCancel(!service)
            .setContentIntent(PendingIntent.getActivity(this,73,Intent(this,MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE))
        if(service)builder.addAction(Notification.Action.Builder(null,"감시 중지",PendingIntent.getService(this,74,
            Intent(this,GemsAlertService::class.java).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE)).build())
        return builder.build()
    }
    override fun onCreate(){
        super.onCreate()
        manager.createNotificationChannel(NotificationChannel("gems_watch","GEMS 감시 중",NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel("gems_events","GEMS 운용 변화",NotificationManager.IMPORTANCE_DEFAULT))
        startForeground(785,notice("오라클 현황을 30초 간격으로 확인합니다.",true))
        worker.scheduleWithFixedDelay({runCatching{poll()}},0,30,TimeUnit.SECONDS)
    }
    private fun poll(){
        fun enabled(i:Int)=pref.getBoolean("alarm"+i,false)
        val relay=runCatching{GemsRelay.fetch(this).takeIf{it.ok}?.relay}.getOrNull()
        val d=GemsDeskData(relay)
        if(!d.fresh){
            failures++
            if(failures==2 && enabled(2))manager.notify(786,notice("PC·중계 갱신 확인 필요 · 연속 두 번 최신 자료 미수신"))
            return
        }
        failures=0;manager.cancel(786)
        val now=LocalDateTime.now(seoul)
        val events=DeskAlerts.events(d,now).toMutableMap()
        if(active && d.status.str("runner")!="ACTIVE")events["halt"]=2 to d.state
        active=d.status.str("runner")=="ACTIVE"
        // 첫 확인에서 지나간 운영 이벤트를 한꺼번에 울리지 않는다 — 기록만 보고 다음 신규분부터 알린다.
        if(!initialized)events.keys.filter{it.startsWith("ops-")}.forEach{seen.add(it)}
        for((key,pair) in events){
            if(seen.add(key) && enabled(pair.first) && (initialized || pair.first!=0))
                manager.notify(("event"+key).hashCode(),notice(pair.second))
        }
        if(active)seen.remove("halt")
        while(seen.size>1500)seen.remove(seen.first())
        initialized=true
        DeskAlerts.options.forEachIndexed{i,label->
            if(i>=3 && enabled(i)){
                val delay=Duration.between(now.toLocalDate().atTime(LocalTime.parse(label)),now).seconds
                val key="sent"+i
                val day=now.toLocalDate().toString()
                if(delay in 0..119 && pref.getString(key,"")!=day){
                    manager.notify(800+i,notice(label+"   "+d.state+" · 장중 "+d.live.size+" · 종가 "+d.close.size+" · 보유 "+d.positions.size+" · 실현 "+d.perf?.optJSONObject("summary").num("net_realized").krw()+"\n"+d.why()))
                    pref.edit().putString(key,day).apply()
                }
            }
        }
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action=="STOP")stopSelf()
        return START_NOT_STICKY
    }
    override fun onDestroy(){worker.shutdownNow();super.onDestroy()}
    override fun onBind(intent:Intent?):IBinder?=null
}
