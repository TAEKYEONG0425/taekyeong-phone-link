package com.taekyeong.phonelink

import android.app.Activity
import android.app.AlertDialog
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.Toast
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject

internal object GemsPrivate {
    fun endpoint(raw:String):String {
        val base=raw.trim().trimEnd('/')
        require(Regex("https://[a-zA-Z0-9-]+[.][a-zA-Z0-9-]+[.]ts[.]net(:[0-9]{1,5})?").matches(base))
        return base+"/api/v1/swing"
    }
    fun connect(base:String,path:String,token:String):HttpsURLConnection {
        require(token.isNotBlank() && token.all{it.code in 33..126})
        return (URL(endpoint(base)+path).openConnection() as HttpsURLConnection).apply{
            useCaches=false;instanceFollowRedirects=false;connectTimeout=4500;readTimeout=8500
            setRequestProperty("Authorization","Bearer "+token)
        }
    }
    fun send(base:String,key:String,payload:JSONObject?=null):JSONObject{
        val c=connect(base,"/controls",key)
        try{
            if(payload!=null){
                c.doOutput=true;c.requestMethod="POST"
                c.setRequestProperty("Content-Type","application/json")
                val bytes=payload.toString().toByteArray()
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use{it.write(bytes)}
            }
            require(c.responseCode==200)
            return JSONObject(c.inputStream.bufferedReader().use{it.readText()})
        } finally{ c.disconnect() }
    }
}
internal class GemsRemote(val ctx:Activity) {
    private fun message(s:String){ Toast.makeText(ctx,s,Toast.LENGTH_LONG).show() }
    fun start(){
        val base=GemsApi.base(ctx)
        if(runCatching{GemsPrivate.endpoint(base)}.isFailure){message("설정에서 PC Tailscale HTTPS 주소를 확인하세요.");return}
        val entry=EditText(ctx).apply{ inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD;hint="PC 전용 제어 토큰";isSingleLine=true;importantForAutofill=android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS }
        val dlg=AlertDialog.Builder(ctx).setTitle("PC 리모컨").setMessage(base+"\n이 창에서만 사용하고 저장하지 않아요. 제어할 때마다 휴대폰 인증이 필요해요.").setView(entry)
            .setNegativeButton("닫기",null).setPositiveButton("제어 상태 조회"){_,_->
                val key=entry.text.toString().trim();entry.text.clear()
                if(!Regex("[A-Za-z0-9_-]{32,128}").matches(key) || key==GemsApi.token(ctx) || key==GemsRelay.token(ctx))message("읽기와 구분된 전용 제어 토큰을 사용하세요.")
                else load(base,key)
            }.create()
        dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE);dlg.show()
    }
    private fun load(base:String,key:String){
        Bg.start("gems-control-status"){
            val state=runCatching{ GemsPrivate.send(base,key) }.getOrNull()
            ctx.runOnUiThread{
                if(ctx.isDestroyed || ctx.isFinishing)return@runOnUiThread
                if(state==null || state.str("challenge").isBlank()){message("제어 상태 미수신 · PC 서비스, 전용 토큰과 Tailscale을 확인하세요.");return@runOnUiThread}
                val actions=mutableListOf<Pair<String,JSONObject>>()
                fun op(label:String,action:String,v:Any=JSONObject.NULL){
                    actions+=label to JSONObject().put("challenge",state.str("challenge")).put("action",action).put("value",v)
                }
                op("긴급정지 · 주문 전송 차단","FULL_STOP")
                op("자동매매 중지 · 실행기 종료 요청","STOP")
                op("검색기 전체 끄기 · 신규 진입 중지","PAUSE_BUY")
                fun choices(field:String,action:String,items:List<String>,names:List<String>){
                    val set=state.optJSONArray(field) ?: return
                    val enabled=(0 until set.length()).map{set.optString(it)}
                    items.forEachIndexed{i,k->op(names[i]+if(k in enabled)" 끄기" else " 켜기",action,JSONObject().put("key",k).put("on",k !in enabled))}
                }
                choices("enabled","FILTER",routes,routes.indices.map{""+(it+1)+"호 검색기"})
                choices("reviewers","REVIEWER",listOf("taekong","gold","muse"),listOf("태콩 참여","금콩 참여","뮤즈 참여"))
                for(o in state.list("pending"))op("미체결 매수 취소 · "+o.str("exchange")+" "+o.str("code")+" "+o.num("quantity").fmt()+"주 @ "+o.num("price").krw(),"CANCEL_BUY",o)
                AlertDialog.Builder(ctx).setTitle("PC에 요청할 동작 선택").setItems(actions.map{it.first}.toTypedArray()){_,i->
                    val (title,body)=actions[i]
                    val explanation=when(body.str("action")){
                        "CANCEL_BUY"->"해당 매수 잔량 전부를 취소 요청합니다. 실제 취소 여부는 원장에서 확인하세요."
                        "STOP","FULL_STOP"->"보유 종목과 미체결 주문은 그대로 남습니다. 자동 보호 매도도 정지할 수 있습니다."
                        "REVIEWER"->"다음 분석부터 참여 설정이 바뀌며 외부 AI 호출 비용이 발생할 수 있습니다."
                        else->"기존 보유 종목을 매도하지 않습니다. 실거래 가동 중이면 이후 진입 판단에 반영됩니다."
                    }
                    AlertDialog.Builder(ctx).setTitle(title).setMessage(explanation+"\n"+base).setNegativeButton("취소",null)
                        .setPositiveButton("본인 인증 후 요청"){_,_->confirm(base,title,key,body)}.show()
                }.setNegativeButton("닫기",null).show()
            }
        }
    }
    private fun confirm(base:String,title:String,key:String,body:JSONObject){
        val mask=BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if(ctx.getSystemService(BiometricManager::class.java).canAuthenticate(mask)!=BiometricManager.BIOMETRIC_SUCCESS){
            message("화면 잠금 또는 생체 인증이 필요합니다.");return
        }
        BiometricPrompt.Builder(ctx).setTitle(title).setAllowedAuthenticators(mask).build().authenticate(CancellationSignal(),ctx.mainExecutor,object:BiometricPrompt.AuthenticationCallback(){
            override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){
                if(ctx.isDestroyed || ctx.isFinishing || base!=GemsApi.base(ctx))return
                Bg.start("gems-control-once"){
                    val v=runCatching{GemsPrivate.send(base,key,body)}.getOrNull()
                    ctx.runOnUiThread{message(when(v.str("status")){
                        "SAVED"->"PC 설정 저장 확인"
                        "QUEUED"->"매수 취소 요청 대기 · 원장에서 결과를 확인하세요."
                        "OFF","STOPPING","FULL_STOP"->v.str("message")
                        else->"처리 결과 미확인 · 반복 요청 전에 PC 상태를 확인하세요."
                    })}
                }
            }
        })
    }
}
