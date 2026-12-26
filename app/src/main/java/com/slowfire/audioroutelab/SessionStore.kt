package com.slowfire.audioroutelab
import android.content.Context
import android.os.Build
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Bounded local-only switch history. No A-F session controls. */
class SessionStore(private val context:Context){
    private val base=File(context.filesDir,"sessions").apply{mkdirs()}
    private val prefs=context.getSharedPreferences("session",Context.MODE_PRIVATE)
    @Volatile var dir:File?=prefs.getString("last",null)?.let{File(base,it)}?.takeIf{it.isDirectory}
        private set
    @Synchronized fun ensure():File{
        dir?.let{return it}
        val f=File(base,"session-"+System.currentTimeMillis()+"-"+UUID.randomUUID().toString().take(6)).apply{mkdirs()}
        dir=f;prefs.edit().putString("last",f.name).commit()
        atomic(File(f,"manifest.json"),JSONObject().put("schema",2).put("session",f.name).put("created",System.currentTimeMillis()))
        atomic(File(f,"environment.json"),JSONObject().put("manufacturer",Build.MANUFACTURER).put("model",Build.MODEL)
            .put("device",Build.DEVICE).put("android",Build.VERSION.RELEASE).put("api",Build.VERSION.SDK_INT)
            .put("build",Build.DISPLAY).put("appVersion",BuildConfig.VERSION_NAME).put("shizuku",ShizukuBridge.info()))
        return f
    }
    @Synchronized fun append(event:JSONObject){
        event.put("wallTime",System.currentTimeMillis()).put("elapsedMs",SystemClock.elapsedRealtime())
        val f=File(ensure(),"timeline.jsonl")
        if(f.length()>=1_000_000){
            val old=File(f.parentFile,"timeline.previous.jsonl")
            old.delete()
            if(!f.renameTo(old))f.writeText("")
        }
        f.appendText(event.toString()+"\n")
    }
    @Synchronized fun captureDir(label:String):File{
        require(label.matches(Regex("[A-Za-z0-9_-]+")))
        val parent=File(ensure(),"snapshots").apply{mkdirs()}
        val target=File(parent,label).apply{mkdirs()}
        parent.listFiles()?.filter{it.isDirectory&&it!=target}?.sortedByDescending{it.lastModified()}?.drop(5)?.forEach{it.deleteRecursively()}
        return target
    }
    companion object{
        fun read(f:File)=runCatching{JSONObject(f.readText())}.getOrDefault(JSONObject())
        @Synchronized fun atomic(f:File,x:JSONObject){
            f.parentFile?.mkdirs();val tmp=File(f.parentFile,f.name+".tmp");tmp.writeText(x.toString(2))
            if(!tmp.renameTo(f)){f.writeText(tmp.readText());tmp.delete()}
        }
    }
    private fun safeStatus(o:JSONObject)=JSONObject().apply{
        listOf("command","source","wallStart","elapsedStart","durationMs","exitCode","status","stdoutTruncated","stderrTruncated").forEach{if(o.has(it))put(it,o.get(it))}
        if(o.has("error"))put("error","命令不可用或执行失败，详细错误可选原始日志")
        put("evidence",Diagnosis.safeExcerpt(o.optString("stdout"))).put("stdoutOmitted",true)
    }
    @Synchronized fun reportText():String{
        val root=dir?:return "# 尚无诊断记录"
        val events=File(root,"timeline.jsonl").takeIf{it.exists()}?.readLines()?.takeLast(80).orEmpty()
        return buildString{
            append("# AudioRoute Lab 开关运行记录\n\n")
            append("仅观测证据。动态混音注册成功不等于物理输出已改变；未知不能解释为正常。\n\n")
            for(line in events){
                val o=runCatching{JSONObject(line)}.getOrNull()?:continue
                val r=o.optJSONObject("result")
                append("- ").append(o.optString("event")).append(" · ").append(o.optLong("wallTime"))
                if(r!=null){
                    append(" · ").append(r.optString("status")).append(" ").append(r.optString("message"))
                    r.optJSONObject("lastGuard")?.let{append(" · media=").append(it.optString("media")).append(" voice=").append(it.optString("voice")).append(" owner=").append(it.optString("owner"))}
                    if(r.has("actualMediaTrack"))append(" · actual=").append(r.optString("actualMediaTrack"))
                    if(r.has("stopReason"))append(" · stop=").append(r.optString("stopReason"))
                }else append(" · ").append(o.optString("status")).append(" ").append(o.optString("id"))
                append("\n")
            }
            append("\n完整结构化事件见 timeline.jsonl，最多保留当前和上一段历史；最多保留 6 个详细快照。\n")
        }
    }
    @Synchronized fun export(output:OutputStream,raw:Boolean){
        val root=ensure()
        ZipOutputStream(output).use{zip->
            fun put(path:String,text:String){zip.putNextEntry(ZipEntry(path));zip.write(text.toByteArray(Charsets.UTF_8));zip.closeEntry()}
            put("manifest.json",read(File(root,"manifest.json")).put("rawLogsIncluded",raw).toString(2))
            put("environment.json",File(root,"environment.json").takeIf{it.exists()}?.readText()?:"{}")
            put("timeline.jsonl",File(root,"timeline.jsonl").takeIf{it.exists()}?.readText()?:"")
            File(root,"timeline.previous.jsonl").takeIf{it.exists()}?.let{put(it.name,it.readText())}
            File(root,"snapshots").listFiles()?.filter{it.isDirectory}?.sortedBy{it.name}?.forEach{snap->
                snap.listFiles()?.filter{it.isFile&&it.extension=="json"&&!it.name.endsWith(".tmp")}?.forEach{f->
                    val data=read(f);put("snapshots/${snap.name}/${f.name}",if(raw||f.name=="summary.json")data.toString(2)else safeStatus(data).toString(2))
                }
            }
            put("report.md",reportText())
            put("PRIVACY.txt",if(raw)"用户主动选择原始日志，可能含蓝牙地址、第三方应用标识和活动记录；请勿公开分享。" else "默认只导出受控元数据、结构化状态和命令证据，不含原始 stdout/stderr；请在分享前检查。")
        }
    }
}
