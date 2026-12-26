package com.slowfire.audioroutelab

import android.content.AttributionSource
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.os.Binder
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AOSP Android 16 hidden system API resolved in Shizuku's separate shell process.
 * RENDER only. No remote submix, playback capture, focus policy, volume controller or input.
 */
private class DynamicPolicyAccess(target:RouteTarget,uid:Int) {
    private val iface=Class.forName("android.media.IAudioService")
    private val configClass=Class.forName("android.media.audiopolicy.AudioPolicyConfig")
    private val cbClass=Class.forName("android.media.audiopolicy.IAudioPolicyCallback")
    private val mixClass=Class.forName("android.media.audiopolicy.AudioMix")
    private val reg=iface.getMethod("registerAudioPolicy",configClass,cbClass,
        Boolean::class.javaPrimitiveType,Boolean::class.javaPrimitiveType,Boolean::class.javaPrimitiveType,
        Boolean::class.javaPrimitiveType,Class.forName("android.media.projection.IMediaProjection"),AttributionSource::class.java)
    private val unreg=iface.getMethod("unregisterAudioPolicy",cbClass)
    private val preferred=iface.getMethod("getPreferredDevicesForStrategy",Int::class.javaPrimitiveType)
    private val service:Any
    private val config:Any
    // Keep the real framework callback owner alive for the whole lease; audioserver has a death link.
    private val callbackOwner:Any
    private val callback:Any
    private val attribution=AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").setPid(Process.myPid()).build()
    init {
        require(Process.myUid()==2000&&RouteSafety.validTarget(target)&&uid%100000 in 10000..19999)
        val binder=Class.forName("android.os.ServiceManager").getMethod("getService",String::class.java).invoke(null,"audio") as? IBinder
            ?:error("audio Binder unavailable")
        require(binder.interfaceDescriptor=="android.media.IAudioService")
        service=Class.forName("android.media.IAudioService\$Stub").getMethod("asInterface",IBinder::class.java).invoke(null,binder)?:error("audio service unavailable")
        val ruleCls=Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleBuilder=Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val rb=ruleBuilder.getConstructor().newInstance()
        val media=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val matchUsage=ruleCls.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
        val matchUid=ruleCls.getField("RULE_MATCH_UID").getInt(null)
        ruleBuilder.getMethod("addRule",AudioAttributes::class.java,Int::class.javaPrimitiveType).invoke(rb,media,matchUsage)
        ruleBuilder.getMethod("excludeMixRule",Int::class.javaPrimitiveType,Any::class.java).invoke(rb,matchUid,uid)
        val rule=ruleBuilder.getMethod("build").invoke(rb)
        val mbClass=Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val mb=mbClass.getConstructor(ruleCls).newInstance(rule)
        val render=mixClass.getField("ROUTE_FLAG_RENDER").getInt(null)
        require(render==1)
        mbClass.getMethod("setRouteFlags",Int::class.javaPrimitiveType).invoke(mb,render)
        // AudioMix.Builder(int,String) needs native audio_system device constant, not public TYPE_BLUETOOTH_A2DP=8.
        val a2dp=Class.forName("android.media.AudioSystem").getField("DEVICE_OUT_BLUETOOTH_A2DP").getInt(null)
        require(a2dp==0x80)
        mbClass.getMethod("setDevice",Int::class.javaPrimitiveType,String::class.java).invoke(mb,a2dp,target.address)
        val fmt=AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        mbClass.getMethod("setFormat",AudioFormat::class.java).invoke(mb,fmt)
        val mix=mbClass.getMethod("build").invoke(mb)?:error("AudioMix build null")
        require(mixClass.getMethod("getRouteFlags").invoke(mix)==1)
        val matches=mixClass.getMethod("containsMatchAttributeRuleForUsage",Int::class.javaPrimitiveType)
        require(matches.invoke(mix,AudioAttributes.USAGE_MEDIA)==true)
        require(matches.invoke(mix,AudioAttributes.USAGE_VOICE_COMMUNICATION)==false)
        require(mixClass.getMethod("getMixType").invoke(mix)==0)
        config=configClass.getConstructor(ArrayList::class.java).newInstance(arrayListOf(mix))
        // Framework-generated callback stub, no listener/focus/volume controller. The actual
        // config is supplied directly to IAudioService, avoiding a dependency on an app context.
        val pbClass=Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val pb=pbClass.getConstructor(Context::class.java).newInstance(null)
        callbackOwner=pbClass.getMethod("build").invoke(pb)?:error("AudioPolicy callback owner null")
        callback=callbackOwner.javaClass.getMethod("cb").invoke(callbackOwner)?:error("AudioPolicy callback null")
        require(cbClass.isInstance(callback))
    }
    fun noPreferred(strategy:Int):Boolean=(preferred.invoke(service,strategy) as? List<*>)?.isEmpty()==true
    fun register():String?=reg.invoke(service,config,callback,false,false,false,false,null,attribution) as? String
    fun unregister(){unreg.invoke(service,callback)}
}

/** Dedicated service owns only its own callback. Timer and hard-death fallback are independent of UI. */
class RouteExperimentUserService:IRouteExperiment.Stub(){
    private data class Plan(val target:RouteTarget,val uid:Int,val nonce:String,val prepared:Long){
        fun json()=JSONObject().put("strategy",target.strategy).put("address",target.address).put("wechatUid",uid).put("nonce",nonce)
    }
    private data class Lease(val plan:Plan,val access:DynamicPolicyAccess,val started:Long){
        @Volatile var registration:String?=null
        @Volatile var verified=false
        @Volatile var heartbeatAt=started
        @Volatile var guardChecks=0
        @Volatile var lastGuard=JSONObject()
        @Volatile var stopReason=""
        @Volatile var stopKind="fault"
        val stopping=AtomicBoolean(false)
        @Volatile var guardFuture:ScheduledFuture<*>?=null
        val samples=mutableListOf<JSONObject>()
    }
    private val timer=Executors.newSingleThreadScheduledExecutor()
    private val hardStop=Executors.newSingleThreadScheduledExecutor()
    private val sampler=Executors.newSingleThreadScheduledExecutor()
    private val guardTimer=Executors.newSingleThreadScheduledExecutor()
    private val collector=DiagnosticUserService()
    private var prepared:Plan?=null
    @Volatile private var active:Lease?=null
    private var last=JSONObject().put("status","idle").put("message","未开始动态路由试验")
    init { hardStop.scheduleWithFixedDelay({
        val a=active
        if(a!=null&&!a.stopping.get()){
            LongRuntimeRules.heartbeatStop(SystemClock.elapsedRealtime(),a.heartbeatAt)?.let{scheduleStop(a,it)}
        }
    },2,2,TimeUnit.SECONDS) }
    private fun response(status:String,message:String)=JSONObject().put("status",status).put("message",message)
    private fun reason(e:Throwable):String{
        var t=e;while(t.cause!=null&&t.cause!==t)t=t.cause!!
        return (t.javaClass.simpleName+": "+t.message.orEmpty().replace(Regex("(?i)(?:[0-9A-F]{2}:){5}[0-9A-F]{2}"),"<蓝牙地址>")).take(300)
    }
    private fun shellOnly(){require(Process.myUid()==2000){"仅支持非 Root Shell UID 2000"}}
    private fun <T> shellIdentity(f:()->T):T{shellOnly();val id=Binder.clearCallingIdentity();return try{f()}finally{Binder.restoreCallingIdentity(id)}}
    private fun dump(i:Int):String{
        val j=JSONObject(collector.collect(i))
        require(j.optString("status")=="ok"&&!j.optBoolean("stdoutTruncated")){"命令未完整成功："+Commands.fileName(i)}
        return j.optString("stdout").also{require(it.isNotBlank()){"命令内容为空"}}
    }
    private fun validate():Pair<RouteTarget,Int>{
        val audio=dump(4)
        // Normal standby only needs the audio dump; do not enumerate policy/streams unless WeChat owns communication.
        val uid=DynamicSafety.wechatUid(audio)?:error("未确认微信持有通信模式")
        val policy=dump(5)
        val target=RouteSafety.preflight(audio,policy)
        require(DynamicSafety.noMixes(audio,policy)){"现有动态混音不为空或无法核对，拒绝覆盖"}
        require(DynamicSafety.separateVoice(policy,uid)){"未确认微信活动语音独立于媒体、且位于听筒 voip_rx 输出"}
        return target to uid
    }
    private fun planOf(j:JSONObject):Plan{
        val t=RouteTarget(j.getInt("strategy"),j.getString("address"))
        val uid=j.getInt("wechatUid")
        require(RouteSafety.validTarget(t)&&uid%100000 in 10000..19999)
        val n=j.getString("nonce");UUID.fromString(n)
        return Plan(t,uid,n,0)
    }
    private fun samples(lease:Lease):JSONArray=synchronized(lease.samples){JSONArray(lease.samples.map{JSONObject(it.toString())})}
    @Synchronized override fun prepare():String=shellIdentity{
        try{
            require(active==null){"存在尚未恢复的试验"}
            prepared=null
            val (target,uid)=validate()
            val access=DynamicPolicyAccess(target,uid)
            require(access.noPreferred(target.strategy)){"MEDIA 仍有首选设备，请先恢复 0.2 或其他设置"}
            val p=Plan(target,uid,UUID.randomUUID().toString(),SystemClock.elapsedRealtime());prepared=p
            last=response("ready","已验证微信听筒、SCO 停止、唯一 A2DP、语音输出独立，且无既有活动动态混音；可开始")
                .put("plan",p.json())
            last.toString()
        }catch(e:Throwable){
            prepared=null
            val why=reason(e);val wait=SmartRules.waitCode(why)
            last=if(wait!=null)response("waiting",SmartRules.waitLabel(wait)).put("waitCode",wait).put("evidence",why)
                else response("blocked","只读检查未通过："+why)
            last.toString()
        }
    }
    @Synchronized override fun apply(nonce:String):String=shellIdentity{
        val p=prepared;prepared=null
        if(active!=null||p==null||p.nonce!=nonce||SystemClock.elapsedRealtime()-p.prepared>90_000)
            return@shellIdentity response("notApplied","准备状态无效/过期，未修改").put("nonce",nonce).toString()
        try{
            val (target,uid)=validate()
            require(target==p.target&&uid==p.uid){"微信或输出设备已变化"}
            val access=DynamicPolicyAccess(target,uid)
            require(access.noPreferred(target.strategy)){"MEDIA 首选已被其他设置改变"}
            val now=SystemClock.elapsedRealtime()
            val lease=Lease(p,access,now);active=lease
            // Register can block; the independent hard-stop timer also bounds failure
            // before a long lease has been verified.
            hardStop.schedule({if(active===lease&&!lease.verified)Process.killProcess(Process.myPid())},45,TimeUnit.SECONDS)
            for(delay in listOf(4L,10L,17L,24L))sampler.schedule({sample(lease)},delay,TimeUnit.SECONDS)
            try{
                val id=access.register()
                lease.registration=id
                if(id.isNullOrBlank())return@shellIdentity rollback(lease,"注册返回空，OEM 拒绝或无法建立混音").toString()
                val audio=dump(4);val policy=dump(5)
                if(!DynamicSafety.ownRegistered(audio,id,p.uid)||DynamicSafety.nativeMixBlock(policy)?.isNotBlank()!=true)
                    return@shellIdentity rollback(lease,"返回注册 ID，但未确认 framework 与 native 混音一致").toString()
                if(lease.stopping.get()||LongRuntimeRules.heartbeatStop(SystemClock.elapsedRealtime(),lease.heartbeatAt)!=null)
                    return@shellIdentity rollback(lease,lease.stopReason.ifBlank{"租约已失效"}).toString()
                lease.verified=true
                // Full dumps are bounded, not continuously written to disk. Only check at 12s cadence.
                lease.guardFuture=guardTimer.scheduleWithFixedDelay({guard(lease)},12,12,TimeUnit.SECONDS)
                last=response("active","动态媒体混音已注册，后台保护运行中")
                    .put("nonce",nonce).put("registered",true).put("startedElapsed",lease.started)
                last.toString()
            }catch(e:Throwable){rollback(lease,"注册结果未确认："+reason(e)).toString()}
        }catch(e:Throwable){
            val why=reason(e);val wait=SmartRules.waitCode(why)
            last=response("notApplied",if(wait!=null)SmartRules.waitLabel(wait)else "前置验证未通过："+why)
                .put("nonce",nonce).put("stopKind",if(wait!=null)"environment"else "fault")
            if(wait!=null)last.put("waitCode",wait).put("evidence",why)
            last.toString()
        }
    }
    private fun markStopping(lease:Lease,why:String,kind:String="fault"):Boolean{
        if(lease.stopping.compareAndSet(false,true)){
            lease.stopReason=why;lease.stopKind=kind
            lease.guardFuture?.cancel(false)
            // Stop even if a blocking vendor Binder or dumpsys prevents normal rollback.
            hardStop.schedule({if(active===lease)Process.killProcess(Process.myPid())},20,TimeUnit.SECONDS)
            return true
        }
        return false
    }
    private fun scheduleStop(lease:Lease,why:String,kind:String="fault"){
        if(active!==lease||!markStopping(lease,why,kind))return
        timer.execute{autoRestore(lease)}
    }
    @Synchronized private fun autoRestore(lease:Lease){
        if(active!==lease)return
        runCatching{shellIdentity{rollback(lease,lease.stopReason.ifBlank{"保护退出"})}}
    }
    override fun heartbeat(nonce:String):Boolean=shellIdentity{
        val a=active
        if(a==null||a.plan.nonce!=nonce||a.stopping.get())return@shellIdentity false
        val now=SystemClock.elapsedRealtime()
        val why=LongRuntimeRules.heartbeatStop(now,a.heartbeatAt)
        if(why!=null){scheduleStop(a,why);return@shellIdentity false}
        a.heartbeatAt=now
        true
    }
    override fun requestStop(nonce:String,reasonCode:Int)=shellIdentity{
        val a=active
        if(a!=null&&a.plan.nonce==nonce){
            val why=when(reasonCode){1->"音频模式变化";2->"蓝牙耳机断开";3->"通知权限关闭";4->"前台服务结束";else->"用户请求恢复"}
            scheduleStop(a,why,when(reasonCode){1,2->"environment";0->"off";else->"fault"})
        }
    }
    private fun guard(lease:Lease){
        if(active!==lease||!lease.verified||lease.stopping.get())return
        try{
            shellIdentity{
                val audio=dump(4);val policy=dump(5)
                if(active!==lease||lease.stopping.get())return@shellIdentity
                val media=DynamicSafety.activeUsageRoute(policy,"AUDIO_USAGE_MEDIA")
                val voice=DynamicSafety.activeUsageRoute(policy,"AUDIO_USAGE_VOICE_COMMUNICATION")
                val diag=Diagnosis.parse(audio)
                val id=lease.registration
                val mixOk=id!=null&&DynamicSafety.ownRegistered(audio,id,lease.plan.uid)&&DynamicSafety.nativeMixBlock(policy)?.isNotBlank()==true
                lease.guardChecks++
                lease.lastGuard=JSONObject().put("media",media).put("voice",voice)
                    .put("owner",diag["通信模式申请者"]).put("sco",diag["SCO 活动"])
                    .put("policySelected",RouteSafety.selectedMedia(policy)).put("mixReadback",mixOk)
                    .put("elapsedMs",SystemClock.elapsedRealtime())
                val target=RouteSafety.preflight(audio,policy)
                require(target.address==lease.plan.target.address){"A2DP 设备改变"}
                require(target.strategy==lease.plan.target.strategy){"MEDIA 策略改变"}
                require(DynamicSafety.wechatUid(audio)==lease.plan.uid){"微信通话已结束或模式申请者改变"}
                require(mixOk){"动态混音未保持或存在竞争策略"}
                LongRuntimeRules.routeStop(media,voice)?.let{scheduleStop(lease,it)}
            }
        }catch(e:Throwable){
            val why=reason(e)
            if(SmartRules.environmentalGuard(why))scheduleStop(lease,"环境变化："+why,"environment")
            else scheduleStop(lease,"保护检测未通过："+why,"fault")
        }
    }
    private fun addGuardFields(o:JSONObject,a:Lease):JSONObject=o.put("startedElapsed",a.started)
        .put("guardChecks",a.guardChecks).put("lastGuard",a.lastGuard)
        .put("stopReason",a.stopReason).put("stopKind",a.stopKind).put("samples",samples(a))
    private fun rollback(lease:Lease,why:String,kind:String="fault"):JSONObject{
        markStopping(lease,why,kind)
        last=try{
            // Never use any registration ID or arbitrary callback from the UI.
            // Only unregister the binder callback created in this process for this lease.
            lease.access.unregister()
            val audio=dump(4);val policy=dump(5)
            if(DynamicSafety.noMixes(audio,policy)){
                active=null;lease.guardFuture?.cancel(false);response("restored","已注销本次动态混音，framework 与 native 均核对无活动混音。"+why)
            }else response("restoreFailed","注销已发出，但未确认两层动态混音均为空；请保留恢复记录。"+why)
        }catch(e:Throwable){response("restoreFailed","恢复未确认："+reason(e))}
        addGuardFields(last.put("nonce",lease.plan.nonce),lease)
        return last
    }
    @Synchronized override fun restore(journal:String):String=shellIdentity{
        try{
            val p=planOf(JSONObject(journal))
            val a=active
            if(a!=null){
                if(a.plan.nonce!=p.nonce)return@shellIdentity response("conflict","另一个租约存在，拒绝修改").toString()
                return@shellIdentity rollback(a,"手动恢复","off").toString()
            }
            // A new shell process cannot use the old binder callback. Read back only;
            // Android removes the old policy on binder death. Never remove someone else's policy.
            last=if(DynamicSafety.noMixes(dump(4),dump(5))){
                if(last.optString("nonce")==p.nonce&&last.optString("status")=="restored")JSONObject(last.toString())
                else response("restored","已回读确认 framework 与 native 均无活动动态混音。")
            }else response("restoreFailed","仍有动态混音或无法核对；未删除别的策略。请重启手机后再次核对。")
            last.put("nonce",p.nonce).toString()
        }catch(e:Throwable){response("restoreFailed","恢复未确认："+reason(e)).toString()}
    }
    @Synchronized override fun status():String=shellIdentity{
        val o=JSONObject(last.toString());val a=active
        if(a!=null){addGuardFields(o,a).put("pending",true);if(a.stopping.get()&&o.optString("status")=="active")o.put("status","stopping").put("message","正在恢复："+a.stopReason)}
        else o.put("pending",false)
        o.toString()
    }
    private fun observeInternal():JSONObject{
        val start=SystemClock.elapsedRealtime();val lease=active
        val policy=dump(5);val flinger=dump(6);val audio=dump(4)
        val diag=Diagnosis.parse(audio)
        val stillInLease=lease!=null&&active===lease&&!lease.stopping.get()
        val id=lease?.registration
        return JSONObject().put("status","observed").put("policySelected",RouteSafety.selectedMedia(policy))
            .put("actualMediaTrack",RouteSafety.observedMedia(flinger))
            .put("policyActiveMedia",DynamicSafety.activeUsageRoute(policy,"AUDIO_USAGE_MEDIA"))
            .put("policyActiveVoice",DynamicSafety.activeUsageRoute(policy,"AUDIO_USAGE_VOICE_COMMUNICATION"))
            .put("sco",diag["SCO 活动"]).put("owner",diag["通信模式申请者"])
            .put("duringLease",stillInLease).put("mixReadback",id!=null&&DynamicSafety.ownRegistered(audio,id,lease.plan.uid))
            .put("elapsedMs",start)
    }
    private fun sample(lease:Lease){
        if(active!==lease||lease.stopping.get()||lease.registration==null)return
        try{val o=shellIdentity{observeInternal()};if(o.optBoolean("duringLease")){
            synchronized(lease.samples){if(lease.samples.size<4)lease.samples.add(o)}
        }}catch(e:Throwable){synchronized(lease.samples){if(active===lease&&lease.samples.size<4)lease.samples.add(response("observeFailed",reason(e)))}}
    }
    override fun observe():String=shellIdentity{try{observeInternal().toString()}catch(e:Throwable){response("observeFailed","未完成复查："+reason(e)).toString()}}
    @Synchronized override fun destroy(){
        active?.let{runCatching{shellIdentity{rollback(it,"服务结束")}}}
        if(active==null){timer.shutdownNow();hardStop.shutdownNow();sampler.shutdownNow();guardTimer.shutdownNow();Process.killProcess(Process.myPid())}
    }
}
