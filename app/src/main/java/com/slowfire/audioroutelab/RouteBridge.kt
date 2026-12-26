package com.slowfire.audioroutelab

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** The user's switch is the sole enable intent. A surviving journal is for recovery only. */
object RouteBridge {
    private lateinit var ctx:Context
    private lateinit var args:Shizuku.UserServiceArgs
    private val worker=Executors.newSingleThreadExecutor()
    private val observationWorker=Executors.newSingleThreadExecutor()
    private val heartbeatWorker=Executors.newSingleThreadExecutor()
    private val stopWorker=Executors.newSingleThreadExecutor()
    private val heartbeatBusy=AtomicBoolean(false)
    private val stopSending=AtomicBoolean(false)
    private val observing=AtomicBoolean(false)
    private val locked=AtomicBoolean(false)
    val busy get()=locked.get()
    private var initialized=false
    @Volatile var desiredOn=false
        private set
    @Volatile var paused=false
        private set
    @Volatile private var nextProbeAt=0L
    @Volatile private var lastProbeAt=0L
    @Volatile private var cooldownUntil=0L
    @Volatile private var waitKey=""
    @Volatile private var requestedStop=false
    @Volatile private var requestedReason=0
    @Volatile private var remote:IRouteExperiment?=null
    @Volatile private var bindTime=0L
    @Volatile private var result=JSONObject().put("status","idle").put("message","已关闭")
    @Volatile private var observed=JSONObject()
    @Volatile private var lastHeartbeatSent=0L
    @Volatile private var stopSentAt=0L
    @Volatile private var lastStatusPoll=0L
    @Volatile private var lastFailure=""
    @Volatile private var lastHealth=0L
    @Volatile private var lastHealthKey=""
    @Volatile private var wanted=false
    private val prefs get()=ctx.getSharedPreferences("route_recovery_smart_v1",Context.MODE_PRIVATE)
    private fun journal():String?=if(initialized)prefs.getString("pending",null)else null
    val hasJournal get()=journal()!=null
    val connected get()=remote?.asBinder()?.isBinderAlive==true
    val activeLease get()=hasJournal&&result.optString("status")=="active"&&desiredOn&&!paused&&!requestedStop
    fun shortStatus():String{
        val s=result
        val state=s.optString("status")
        if(hasJournal&&(!desiredOn||requestedStop||paused)){
            return if(state in listOf("restoreFailed","disconnected","recoveryNeeded","error"))
                "恢复尚未确认，请重连核对" else "正在恢复系统路由"
        }
        if(desiredOn&&paused)return "已开启 · 保护暂停"
        return when(state){
            "active"->"分流已开启"
            "waiting","idle","restored","notApplied"->if(desiredOn)"已开启 · 待命" else "已关闭"
            "starting","connecting","checking","applying"->"正在准备"
            "blocked","error"->if(desiredOn)"已开启 · 保护暂停" else "未开启"
            "stopping","restoring"->"正在恢复"
            else->if(desiredOn)"正在开启" else "已关闭"
        }
    }
    fun detailStatus():String{
        val s=result
        if(activeLease){
            val latest=s.optJSONObject("lastGuard")?.optString("media")?:observed.optString("actualMediaTrack","未知")
            return if(latest=="蓝牙 A2DP")"媒体：蓝牙 A2DP · 微信：手机听筒" else "动态分流已注册，等待媒体播放验证"
        }
        if(hasJournal&&requestedStop&&s.optString("status") in listOf("active","stopping","restoring"))return if(desiredOn)"正在恢复；核对清除后继续待命或保护暂停"else "正在恢复；确认清除后退出"
        if(desiredOn&&paused&&!hasJournal)return ("保护暂停："+s.optString("message","检查未通过")+"；关闭再打开开关可重新检查").take(280)
        if(desiredOn&&!hasJournal&&s.optString("status")=="restored")return "上次分流已恢复；等待下一次符合条件的微信通话"
        return s.optString("message","已关闭").take(280)
    }
    fun notificationText():String=shortStatus()+" · "+detailStatus().take(100)
    fun display():String{
        val s=result
        return buildString{
            append(shortStatus()).append("\n").append(detailStatus())
            if(hasJournal)append("\n恢复记录未核销；关闭开关后必须确认恢复。")
            if(s.has("guardChecks"))append("\n健康检查：${s.optInt("guardChecks")} 次")
            s.optJSONObject("lastGuard")?.takeIf{it.length()>0}?.let{append("\n最近检查：媒体 ${it.optString("media","未知")} · 通话 ${it.optString("voice","未知")} · SCO ${it.optString("sco","未知")}")}
            if(s.optString("stopReason").isNotBlank())append("\n退出原因：${s.optString("stopReason")}")
            s.optJSONArray("samples")?.let{a->for(i in 0 until a.length()){val o=a.optJSONObject(i)?:continue
                append("\n采样 ${i+1}：实际媒体 ${o.optString("actualMediaTrack","未知")} / 通话 ${o.optString("policyActiveVoice","未知")}")}}
            if(observed.optString("status")=="observed"){
                append("\n最近 AudioFlinger：${observed.optString("actualMediaTrack","未知")}")
                append("\n策略流：媒体 ${observed.optString("policyActiveMedia","未知")} · 通话 ${observed.optString("policyActiveVoice","未知")}")
            }
        }
    }
    @Synchronized fun beginEnable():Boolean{
        if(hasJournal||busy||desiredOn||RouteKeepaliveService.running)return false
        desiredOn=true;paused=false;nextProbeAt=0;lastProbeAt=0;cooldownUntil=0;waitKey="";requestedStop=false;requestedReason=0;stopSentAt=0;lastHeartbeatSent=0;lastFailure="";lastHealth=0;lastHealthKey=""
        observed=JSONObject()
        update("starting","准备启动分流")
        logResult("switch_on",result)
        return true
    }
    private fun disconnected(message:String){
        val hadWork=hasJournal||desiredOn
        remote=null;bindTime=0
        if(hadWork){
            if(desiredOn)paused=true
            requestedStop=true;update("disconnected",message);logResult("route_disconnected",result)
        }
    }
    private val connection=object:ServiceConnection{
        override fun onServiceConnected(name:ComponentName,binder:IBinder){
            remote=IRouteExperiment.Stub.asInterface(binder);bindTime=0
            runCatching{binder.linkToDeath({disconnected("分流服务断开，正在尝试核对恢复")},0)}
            if(hasJournal){if(desiredOn)paused=true;recover(true)}
            else if(desiredOn)update("connecting","已连接，正在自动检查")
        }
        override fun onServiceDisconnected(name:ComponentName)=disconnected("分流服务断开，需核对恢复")
        override fun onBindingDied(name:ComponentName)=onServiceDisconnected(name)
        override fun onNullBinding(name:ComponentName)=disconnected("分流服务绑定失败")
    }
    private val onReceived=Shizuku.OnBinderReceivedListener{if(hasJournal||wanted)connect()}
    private val onDead=Shizuku.OnBinderDeadListener{disconnected("Shizuku 已停止，请重启 Shizuku 后核对恢复")}
    @Synchronized fun init(context:Context){
        if(initialized)return
        ctx=context.applicationContext
        args=Shizuku.UserServiceArgs(ComponentName(ctx.packageName,RouteExperimentUserService::class.java.name))
            .daemon(true).tag("media-smart-v1").processNameSuffix("route_smart").version(1).debuggable(false)
        initialized=true
        Shizuku.addBinderReceivedListenerSticky(onReceived);Shizuku.addBinderDeadListener(onDead)
        if(hasJournal){desiredOn=false;requestedStop=true;wanted=true;update("recoveryNeeded","上次分流未确认恢复，正在核对");connect()}
    }
    private fun update(status:String,message:String){result=JSONObject().put("status",status).put("message",message)}
    fun startFailed(message:String){
        desiredOn=false
        if(hasJournal){requestStop(4);return}
        update("blocked",message);logResult("route_start_blocked",result)
    }
    @Synchronized fun connect(){
        wanted=true
        if(connected)return
        try{
            if(!Shizuku.pingBinder()||Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED){
                if(hasJournal)update("disconnected","请先启动 Shizuku 并授权，才能核对恢复")
                else if(desiredOn&&RouteKeepaliveService.running){paused=true;update("blocked","Shizuku 已停止，待重新打开开关");logResult("route_service_unavailable",result)}
                else if(desiredOn)startFailed("请先启动 Shizuku 并授予权限")
                return
            }
            if(Shizuku.getUid()!=2000){if(hasJournal)update("recoveryNeeded","仅支持 Shell UID 2000");else startFailed("仅支持非 Root Shell UID 2000");return}
            val now=SystemClock.elapsedRealtime();if(bindTime!=0L&&now-bindTime<12_000)return
            bindTime=now
            if(desiredOn)update("connecting","正在连接分流服务")
            Shizuku.bindUserService(args,connection)
        }catch(e:Exception){if(hasJournal)update("recoveryNeeded","连接失败："+e.javaClass.simpleName)else startFailed("连接失败："+e.javaClass.simpleName)}
    }
    private fun logResult(event:String,o:JSONObject){
        runCatching{
            val safe=JSONObject()
            for(k in listOf("status","message","policySelected","actualMediaTrack","sco","owner","registered","waitCode","evidence","stopKind","policyActiveMedia","policyActiveVoice","duringLease","mixReadback","elapsedMs","samples","startedElapsed","guardChecks","lastGuard","stopReason"))if(o.has(k))safe.put(k,o.get(k))
            Engine.store.append(JSONObject().put("event",event).put("result",safe))
        }
    }
    private fun fault(label:String,o:JSONObject){
        logResult(label,o)
        Engine.autoFault(label)
    }
    private fun submit(block:()->Unit):Boolean{
        if(!locked.compareAndSet(false,true))return false
        worker.execute{
            try{block()}catch(e:Exception){
                if(desiredOn)paused=true
                update("error","操作未确认："+e.javaClass.simpleName+"。有恢复记录时必须恢复。")
                fault("route_error",result)
                if(hasJournal){requestedStop=true;requestedReason=4;sendStop()}
            }finally{locked.set(false)}
        }
        return true
    }
    /** Device/mode events accelerate the next read-only probe, but never bypass cooldown. */
    fun hintChanged(){
        if(desiredOn&&!paused&&!hasJournal){
            val now=SystemClock.elapsedRealtime()
            nextProbeAt=minOf(nextProbeAt,maxOf(now+500,lastProbeAt+3000,cooldownUntil))
        }
    }
    fun probe(callLikely:Boolean){
        val now=SystemClock.elapsedRealtime()
        if(!SmartRules.canProbe(desiredOn,RouteKeepaliveService.running,hasJournal,paused,now,maxOf(nextProbeAt,cooldownUntil))||busy)return
        if(!connected){connect();return}
        if(!callLikely&&result.optString("status") in listOf("starting","connecting","restored","idle")){
            update("waiting",SmartRules.waitLabel("call"))
        }
        lastProbeAt=now;nextProbeAt=now+SmartRules.retryMillis(callLikely)
        enable()
    }
    private fun waitFor(pre:JSONObject){
        result=pre
        val key=pre.optString("waitCode")+":"+pre.optString("message")
        if(key!=waitKey){waitKey=key;logResult("route_waiting",pre)}
    }
    private fun pauseForFault(r:JSONObject,event:String){
        if(desiredOn)paused=true
        result=r
        fault(event,r)
        if(hasJournal){requestedStop=true;requestedReason=4;sendStop()}
    }
    /** One explicit ON arms repeated safe probes; each registration still needs a fresh successful preflight. */
    private fun enable():Boolean{
        if(!connected||busy||paused||!LongRuntimeRules.canRegister(desiredOn,RouteKeepaliveService.running,hasJournal))return false
        return submit{
            if(!desiredOn||paused||requestedStop||!RouteKeepaliveService.running)return@submit
            val b=remote?:error("service disconnected")
            val pre=JSONObject(b.prepare())
            if(pre.optString("status")=="waiting"){
                if(desiredOn)waitFor(pre)
                return@submit
            }
            logResult("route_preflight",pre)
            val p=pre.optJSONObject("plan")
            if(pre.optString("status")!="ready"||p==null){
                pauseForFault(pre,"route_preflight_blocked");return@submit
            }
            if(!LongRuntimeRules.canRegister(desiredOn,RouteKeepaliveService.running,hasJournal)||requestedStop||paused){
                update("notApplied","开启已取消，未修改");logResult("route_cancelled",result);return@submit
            }
            if(!prefs.edit().putString("pending",p.toString()).commit()){
                update("blocked","无法保存恢复记录，未修改");pauseForFault(result,"route_journal_error");return@submit
            }
            update("applying","条件已满足，正在注册动态混音")
            if(!desiredOn||requestedStop||paused||!RouteKeepaliveService.running){
                clearJournal(false);update("notApplied","开启已取消，未修改");logResult("route_cancelled",result);return@submit
            }
            val r=JSONObject(b.apply(p.getString("nonce")));result=r
            logResult("route_apply",r)
            when(r.optString("status")){
                "active"->{
                    if(!desiredOn||requestedStop||paused||!RouteKeepaliveService.running){requestedStop=true;sendStop()}else{waitKey="";observe()}
                }
                "notApplied"->{
                    val match=r.optString("nonce")==p.optString("nonce")
                    if(match){
                        val env=r.optString("stopKind")=="environment"
                        clearJournal(desiredOn)
                        if(env&&desiredOn&&!paused){
                            cooldownUntil=SystemClock.elapsedRealtime()+3000
                            waitFor(JSONObject().put("status","waiting").put("waitCode",r.optString("waitCode")).put("message",r.optString("message")).put("evidence",r.optString("evidence")))
                        }else pauseForFault(r,"route_apply_unavailable")
                    }else pauseForFault(r,"route_apply_uncertain")
                }
                "restored"->{
                    if(r.optString("nonce")==p.optString("nonce"))finishRestore(r)
                    else pauseForFault(r,"route_apply_uncertain")
                }
                else->pauseForFault(r,"route_apply_uncertain")
            }
        }
    }
    fun keepaliveTick(){
        if(!RouteKeepaliveService.running)return
        val j=journal()?.let{runCatching{JSONObject(it)}.getOrNull()}
        if(j!=null&&connected){
            val now=SystemClock.elapsedRealtime()
            if(!desiredOn||paused||requestedStop){
                if(!busy&&now-stopSentAt>=3500)sendStop()
                tick();return
            }
            if(now-lastHeartbeatSent>=5000&&heartbeatBusy.compareAndSet(false,true)){
                lastHeartbeatSent=now
                heartbeatWorker.execute{
                    try{if(RouteKeepaliveService.running&&desiredOn&&!paused&&!requestedStop)remote?.heartbeat(j.getString("nonce"))}
                    catch(_:Exception){}finally{heartbeatBusy.set(false)}
                }
            }
        }
        tick()
    }
    fun requestStop(reasonCode:Int=0){
        val changed=desiredOn
        desiredOn=false;paused=false;requestedStop=true;requestedReason=reasonCode
        if(changed)logResult("switch_off",JSONObject().put("status","stopping").put("message",when(reasonCode){1->"通话模式变化";2->"耳机断开";3->"通知关闭";4->"前台服务停止";else->"用户关闭开关"}))
        if(!hasJournal&&!busy)update("idle","已关闭")
        sendStop()
        if(hasJournal&&!busy&&!connected)connect()
    }
    private fun sendStop(){
        val j=journal()?.let{runCatching{JSONObject(it)}.getOrNull()}?:return
        if(!connected||!stopSending.compareAndSet(false,true))return
        stopSentAt=SystemClock.elapsedRealtime()
        stopWorker.execute{try{remote?.requestStop(j.getString("nonce"),requestedReason)}catch(_:Exception){}finally{stopSending.set(false)}}
    }
    /** Normal environmental change keeps the user's ON intent, but stops the current lease. */
    fun suspendLease(reasonCode:Int){
        if(!hasJournal){hintChanged();return}
        if(!desiredOn||paused)return
        requestedStop=true;requestedReason=reasonCode
        logResult("route_suspend",JSONObject().put("status","stopping").put("message",if(reasonCode==2)"蓝牙设备变化"else "通信模式/设备变化"))
        sendStop()
    }
    private fun clearJournal(keepOn:Boolean){
        // Never assign true here: a concurrent user OFF must never be resurrected.
        prefs.edit().remove("pending").commit()
        if(!keepOn)desiredOn=false
        requestedStop=false;requestedReason=0
    }
    private fun finishRestore(r:JSONObject){
        val keep=desiredOn
        val rearm=SmartRules.rearm(keep,true,r.optString("stopKind"),paused)
        clearJournal(keep)
        if(desiredOn&&!rearm){paused=true;Engine.autoFault("route_protection")}
        if(rearm&&desiredOn){cooldownUntil=SystemClock.elapsedRealtime()+3000;nextProbeAt=cooldownUntil;waitKey="";lastHealth=0;lastHealthKey="";observed=JSONObject()}
        result=r
        logResult("route_restore_confirmed",r)
    }
    fun recover(preserveIntent:Boolean=false){
        if(!preserveIntent){desiredOn=false;paused=false}
        else if(desiredOn)paused=true
        requestedStop=true;requestedReason=0
        val j=journal()?:return
        if(busy){sendStop();return}
        if(!connected){connect();return}
        submit{
            update("restoring","正在注销动态媒体混音或核对回收")
            val r=JSONObject(remote?.restore(j)?:error("service disconnected"));result=r
            if(r.optString("status")=="restored"&&r.optString("nonce")==JSONObject(j).optString("nonce"))finishRestore(r)
            else pauseForFault(r,"route_restore_unconfirmed")
            logResult("route_restore",r)
        }
    }
    fun observe(){
        if(!connected||!observing.compareAndSet(false,true))return
        observationWorker.execute{
            try{val r=JSONObject(remote?.observe()?:error("service disconnected"));observed=r;logResult("route_observe",r)}
            catch(e:Exception){observed=JSONObject().put("message","复查未完成："+e.javaClass.simpleName);logResult("route_observe_failed",observed)}
            finally{observing.set(false)}
        }
    }
    fun tick(){
        if(hasJournal&&!connected&&!busy){connect();return}
        if(!hasJournal||!connected||busy)return
        val now=SystemClock.elapsedRealtime()
        if(now-lastStatusPoll<3500)return
        lastStatusPoll=now
        if(result.optString("status")=="recoveryNeeded"){recover(true);return}
        submit{
            val r=JSONObject(remote?.status()?:error("service disconnected"))
            val pending=journal()?.let{JSONObject(it)}
            if(r.optString("nonce")==pending?.optString("nonce")){
                result=r
                when(r.optString("status")){
                    "restored"->{
                        finishRestore(r);logResult("route_auto_restore",r)
                        if(!desiredOn||paused)observe()
                    }
                    "restoreFailed"->{if(desiredOn)paused=true;requestedStop=true;if(lastFailure!=r.optString("message")){lastFailure=r.optString("message");fault("route_restore_unconfirmed",r)}}
                    "stopping"->requestedStop=true
                    "active"->{
                        val info=r.optJSONObject("lastGuard")
                        val key=info?.optString("media")+"|"+info?.optString("voice")
                        if(now-lastHealth>=60_000||(key!=lastHealthKey&&now-lastHealth>=10_000)){
                            lastHealth=now;lastHealthKey=key;logResult("route_health",r)
                        }
                    }
                }
            }else if(r.optString("status")=="idle"){
                if(desiredOn)paused=true;requestedStop=true;update("recoveryNeeded","Shell 已重启，核对上次混音是否恢复")
            }
        }
    }
}
