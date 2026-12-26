package com.slowfire.audioroutelab

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import org.json.JSONObject
import rikka.shizuku.Shizuku

object ShizukuBridge {
    @Volatile var remote: IDiagnostic?=null
        private set
    @Volatile private var lastBind=0L
    @Volatile private var detail="等待 Shizuku 服务"
    private var installed=false
    private lateinit var args:Shizuku.UserServiceArgs
    private val connection=object:ServiceConnection {
        override fun onServiceConnected(name:ComponentName,binder:IBinder){
            remote=IDiagnostic.Stub.asInterface(binder)
            detail="Shell UserService 已连接"
            runCatching { binder.linkToDeath({remote=null;lastBind=0;detail="Shell 服务已断开"},0) }
        }
        override fun onServiceDisconnected(name:ComponentName){remote=null;lastBind=0;detail="Shell 服务已断开"}
        override fun onBindingDied(name:ComponentName){remote=null;lastBind=0;detail="Shell 服务已失效"}
        override fun onNullBinding(name:ComponentName){remote=null;lastBind=0;detail="Shell 服务绑定失败"}
    }
    private val received=Shizuku.OnBinderReceivedListener{ lastBind=0; connect() }
    private val dead=Shizuku.OnBinderDeadListener{ remote=null;lastBind=0;detail="Shizuku 已停止" }
    private val permission=Shizuku.OnRequestPermissionResultListener{ _, result ->
        if(result==PackageManager.PERMISSION_GRANTED){lastBind=0;connect()}else detail="Shizuku 授权被拒绝"
    }
    @Synchronized fun init(c:Context){
        if(installed)return
        args=Shizuku.UserServiceArgs(ComponentName(c.packageName,DiagnosticUserService::class.java.name))
            .daemon(false).processNameSuffix("diag_shell").version(1).debuggable(false)
        installed=true
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(permission)
        Shizuku.addBinderReceivedListenerSticky(received)
    }
    fun info():JSONObject{
        val alive=runCatching{Shizuku.pingBinder()}.getOrDefault(false)
        val grant=alive && runCatching{Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED}.getOrDefault(false)
        val uid=if(grant)runCatching{Shizuku.getUid()}.getOrNull() else null
        val version=if(alive)runCatching{Shizuku.getVersion()}.getOrNull() else null
        return JSONObject().put("alive",alive).put("granted",grant).put("uid",uid?:JSONObject.NULL)
            .put("version",version?:JSONObject.NULL).put("connected",remote?.asBinder()?.isBinderAlive==true).put("detail",detail)
    }
    fun request(){
        try{
            if(!Shizuku.pingBinder()){detail="请先启动 Shizuku（无线调试/ADB）";return}
            if(Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED){lastBind=0;connect();return}
            Shizuku.requestPermission(702)
        }catch(e:Exception){detail="授权错误："+e.javaClass.simpleName}
    }
    @Synchronized fun connect(){
        if(!installed)return
        try {
            if(!Shizuku.pingBinder() || Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED)return
            if(Shizuku.getUid()!=2000){detail="当前不是 ADB Shell UID 2000；请使用非 Root Shizuku";return}
            if(remote?.asBinder()?.isBinderAlive==true)return
            val n=SystemClock.elapsedRealtime()
            if(lastBind!=0L && n-lastBind<12_000)return
            lastBind=n;detail="正在连接 Shell UserService"
            Shizuku.bindUserService(args,connection)
        }catch(e:Exception){detail="连接失败："+e.javaClass.simpleName}
    }
    fun run(index:Int):JSONObject{
        val b=remote
        return try{
            if(b==null || !b.asBinder().isBinderAlive) error("Shell 服务未连接")
            JSONObject(b.collect(index)).put("source","Shizuku Shell UserService")
        }catch(e:Exception){
            JSONObject().put("command",Commands.label(index)).put("source","Shizuku Shell UserService")
                .put("status","unavailable").put("error",e.message?:e.javaClass.simpleName).put("wallStart",System.currentTimeMillis())
                .put("elapsedStart",SystemClock.elapsedRealtime())
        }
    }
}
