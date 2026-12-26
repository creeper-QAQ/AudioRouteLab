package com.slowfire.audioroutelab
import android.os.Process
import android.os.SystemClock
import org.json.JSONObject
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** No generic command string is accepted over IPC; root sessions deliberately refused. */
class DiagnosticUserService : IDiagnostic.Stub() {
    override fun collect(commandIndex:Int):String {
        val start=SystemClock.elapsedRealtime()
        val base=JSONObject().put("command",Commands.label(commandIndex)).put("wallStart",System.currentTimeMillis()).put("elapsedStart",start)
        val argv=Commands.args(commandIndex)
        fun error(msg:String)=base.put("status","error").put("error",msg).put("durationMs",SystemClock.elapsedRealtime()-start).toString()
        if(argv==null) return error("命令不在白名单")
        if(Process.myUid()!=2000) return error("仅允许 ADB Shell UID 2000；当前 UID="+Process.myUid())
        val pool=Executors.newFixedThreadPool(2)
        var child:java.lang.Process?=null
        return try {
            val p=ProcessBuilder(argv).start(); child=p
            val stdout=pool.submit<Captured>{ readBounded(p.inputStream,220_000) }
            val stderr=pool.submit<Captured>{ readBounded(p.errorStream,24_000) }
            val complete=p.waitFor(12,TimeUnit.SECONDS)
            if(!complete){p.destroyForcibly();p.waitFor(1,TimeUnit.SECONDS)}
            val out=try{stdout.get(2,TimeUnit.SECONDS)}catch(e:Exception){Captured("",true)}
            val err=try{stderr.get(2,TimeUnit.SECONDS)}catch(e:Exception){Captured("",true)}
            val exit=if(complete)p.exitValue() else -1
            base.put("status",if(!complete)"timeout" else if(exit==0)"ok" else "error")
                .put("exitCode",exit).put("stdout",out.text).put("stderr",err.text)
                .put("stdoutTruncated",out.truncated).put("stderrTruncated",err.truncated)
                .put("durationMs",SystemClock.elapsedRealtime()-start).toString()
        }catch(e:Exception){error(e.javaClass.simpleName+": "+(e.message?:""))}
        finally { child?.destroyForcibly();pool.shutdownNow() }
    }
    private data class Captured(val text:String,val truncated:Boolean)
    private fun readBounded(input:InputStream,max:Int):Captured {
        var truncated=false
        val result=ByteArrayOutputStream()
        input.use { s ->
            val buf=ByteArray(8192)
            while(true){val n=s.read(buf);if(n<0)break
                val room=(max-result.size()).coerceAtLeast(0)
                if(n>room)truncated=true
                result.write(buf,0,minOf(room,n))
            }
        }
        return Captured(result.toString("UTF-8"),truncated)
    }
    override fun destroy(){Process.killProcess(Process.myPid())}
}
