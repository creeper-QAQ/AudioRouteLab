package com.slowfire.audioroutelab
import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Local diagnostic snapshots; no separate monitoring UI or A-F workflow. */
object Engine {
    private lateinit var observer:AudioObserver
    lateinit var store:SessionStore;private set
    private val executor=Executors.newSingleThreadExecutor()
    private val busyFlag=AtomicBoolean(false)
    val busy get()=busyFlag.get()
    @Volatile var progress="诊断仅保存在本机";private set
    @Volatile private var lastFault=0L
    private var initialized=false
    @Synchronized fun init(context:Context){
        if(initialized)return
        val c=context.applicationContext
        ShizukuBridge.init(c);store=SessionStore(c)
        observer=AudioObserver(c){}
        initialized=true
    }
    fun autoFault(label:String){
        val now=SystemClock.elapsedRealtime()
        if(now-lastFault<60_000&&lastFault!=0L)return
        if(ShizukuBridge.info().optBoolean("granted")&&capture(label))lastFault=now
    }
    fun capture(label:String="manual_fault"):Boolean{
        if(!busyFlag.compareAndSet(false,true))return false
        val name=label.replace(Regex("[^A-Za-z0-9_]"),"_").take(40)+"-"+System.currentTimeMillis()
        progress="正在采集诊断"
        executor.execute{
            try{
                val summary=JSONObject().put("status","采集中").put("api",observer.snapshot()).put("shizuku",ShizukuBridge.info())
                val folder=store.captureDir(name)
                SessionStore.atomic(File(folder,"summary.json"),summary)
                store.append(JSONObject().put("event","snapshot_start").put("id",name))
                ShizukuBridge.connect()
                // Wait briefly for diagnostic-only binder; do not retry a failing shell command.
                for(i in 0 until 10){if(ShizukuBridge.remote!=null)break;Thread.sleep(200)}
                val raw=StringBuilder();val statuses=mutableListOf<String>()
                // Only fixed, relevant audio state/permission commands; no microphone capture.
                for(i in listOf(4,5,6,7,3,0)){
                    progress="诊断 · "+Commands.fileName(i)
                    val res=ShizukuBridge.run(i)
                    SessionStore.atomic(File(folder,Commands.fileName(i)+".json"),res)
                    statuses.add(Commands.fileName(i)+":"+res.optString("status","unknown"))
                    if(res.optString("status")=="ok")raw.append("\n").append(res.optString("stdout"))
                }
                summary.put("status",if(statuses.all{it.endsWith(":ok")})"采集完成" else "部分采集/不可用")
                    .put("parsed",JSONObject(Diagnosis.parse(raw.toString())))
                    .put("commandStatus",statuses.joinToString("; ")).put("finished",System.currentTimeMillis())
                SessionStore.atomic(File(folder,"summary.json"),summary)
                store.append(JSONObject().put("event","snapshot_finish").put("id",name).put("status",summary.optString("status")))
                progress="最新诊断："+summary.optString("status")
            }catch(e:Exception){
                progress="诊断采集失败："+e.javaClass.simpleName
                runCatching{store.append(JSONObject().put("event","snapshot_error").put("message",progress))}
            }finally{busyFlag.set(false)}
        }
        return true
    }
}
