package com.slowfire.audioroutelab

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.widget.*
import rikka.shizuku.Shizuku

/** One switch, status, and optional fault diagnostics. */
class MainActivity:Activity(){
    private val bg=Color.rgb(244,248,247)
    private val ink=Color.rgb(22,45,45)
    private val teal=Color.rgb(8,127,120)
    private val soft=Color.rgb(101,119,117)
    private lateinit var power:Switch
    private lateinit var state:TextView
    private lateinit var detail:TextView
    private lateinit var diagnostic:Button
    private var rendering=false
    private var awaitingShizuku=false
    private var awaitingNotification=false
    private var startingService=false
    private var rawExport=false
    private val handler=Handler(Looper.getMainLooper())
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    private fun round(c:Int,r:Int)=GradientDrawable().apply{setColor(c);cornerRadius=dp(r).toFloat()}
    private fun label(s:String,size:Float,color:Int=ink,bold:Boolean=false)=TextView(this).apply{
        text=s;textSize=size;setTextColor(color);setLineSpacing(dp(3).toFloat(),1f)
        if(bold)setTypeface(null,Typeface.BOLD)
    }
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    private val shizPermission=Shizuku.OnRequestPermissionResultListener{code,result->
        if(code==702)handler.post{
            awaitingShizuku=false
            if(!RouteBridge.desiredOn)return@post
            if(result==PackageManager.PERMISSION_GRANTED)advanceEnable()else RouteBridge.startFailed("Shizuku 授权被拒绝，未修改路由")
            render()
        }
    }
    private val refresh=object:Runnable{override fun run(){render();handler.postDelayed(this,1000)}}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState);Engine.init(this);RouteBridge.init(this)
        awaitingShizuku=savedInstanceState?.getBoolean("awaitShiz")?:false
        awaitingNotification=savedInstanceState?.getBoolean("awaitNotif")?:false
        rawExport=savedInstanceState?.getBoolean("raw")?:false
        Shizuku.addRequestPermissionResultListener(shizPermission)
        val scroll=ScrollView(this).apply{isFillViewport=true;setBackgroundColor(bg)}
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(24),dp(24),dp(24),dp(24))}
        setContentView(scroll);scroll.addView(root)
        scroll.setOnApplyWindowInsetsListener{v,i->val b=i.getInsets(WindowInsets.Type.systemBars());v.setPadding(b.left,b.top,b.right,b.bottom);i}
        root.addView(label("AudioRoute",28f,ink,true))
        root.addView(label("蓝牙高音质分流",15f,soft))
        root.addView(Space(this),LinearLayout.LayoutParams(1,dp(36)))
        val card=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=round(Color.WHITE,24);setPadding(dp(20),dp(22),dp(20),dp(22))}
        root.addView(card,LinearLayout.LayoutParams(-1,-2))
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        row.addView(label("媒体分流",22f,ink,true),LinearLayout.LayoutParams(0,-2,1f))
        power=Switch(this).apply{showText=false;contentDescription="媒体分流开关";minHeight=dp(52);setPadding(dp(4),0,0,0)}
        row.addView(power,LinearLayout.LayoutParams(-2,-2));card.addView(row)
        state=label("已关闭",20f,soft,true);card.addView(state,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(22)})
        detail=label("打开后保持智能待命。",14f,soft)
        card.addView(detail,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8)})
        val helper=label("平时不干预。微信通话切手机听筒后自动分流，通话结束或耳机断开后自动恢复并继续待命。关闭开关才退出。",13f,soft)
        root.addView(helper,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(18)})
        root.addView(Space(this),LinearLayout.LayoutParams(1,0,1f))
        diagnostic=Button(this).apply{text="诊断记录";isAllCaps=false;textSize=14f;setTextColor(teal);background=round(Color.rgb(230,241,238),12);setOnClickListener{diagnosticDialog()}}
        root.addView(diagnostic,LinearLayout.LayoutParams(-1,dp(46)).apply{topMargin=dp(20)})
        power.setOnCheckedChangeListener{_,checked->
            if(!rendering){
                if(checked){
                    if(RouteBridge.hasJournal){RouteBridge.recover();toast("先确认上次恢复，再重新开启")}
                    else if(RouteBridge.beginEnable()){awaitingShizuku=false;awaitingNotification=false;startingService=false;advanceEnable()}
                }else{
                    awaitingShizuku=false;awaitingNotification=false;startingService=false
                    RouteBridge.requestStop(0)
                }
                render()
            }
        }
        render()
    }
    private fun advanceEnable(){
        if(!RouteBridge.desiredOn||RouteKeepaliveService.running||RouteBridge.hasJournal||startingService)return
        val s=ShizukuBridge.info()
        if(!s.optBoolean("alive")){RouteBridge.startFailed("请先启动 Shizuku，再开启开关。");return}
        if(!s.optBoolean("granted")){
            if(!awaitingShizuku){
                awaitingShizuku=true
                ShizukuBridge.request()
            }
            return
        }
        if(s.optInt("uid",-1)!=2000){RouteBridge.startFailed("仅支持非 Root Shizuku（Shell UID 2000）");return}
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            if(!awaitingNotification){awaitingNotification=true;requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),82)}
            return
        }
        if(!getSystemService(NotificationManager::class.java).areNotificationsEnabled()){
            RouteBridge.startFailed("允许通知后再开启，通知栏可随时恢复");return
        }
        try{startingService=true;startForegroundService(Intent(this,RouteKeepaliveService::class.java))}
        catch(e:Exception){startingService=false;RouteBridge.startFailed("前台服务启动失败："+e.javaClass.simpleName)}
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==82){
            awaitingNotification=false
            if(RouteBridge.desiredOn){
                if(grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED)advanceEnable()
                else RouteBridge.startFailed("通知权限未授予，未修改路由")
            }
            render()
        }
    }
    override fun onSaveInstanceState(outState:Bundle){
        outState.putBoolean("awaitShiz",awaitingShizuku);outState.putBoolean("awaitNotif",awaitingNotification);outState.putBoolean("raw",rawExport);super.onSaveInstanceState(outState)
    }
    override fun onResume(){super.onResume();handler.removeCallbacks(refresh);handler.post(refresh)
        if(RouteBridge.desiredOn&&!RouteKeepaliveService.running&&!RouteBridge.hasJournal)advanceEnable()}
    override fun onPause(){handler.removeCallbacks(refresh);super.onPause()}
    override fun onDestroy(){Shizuku.removeRequestPermissionResultListener(shizPermission);super.onDestroy()}
    private fun render(){
        RouteBridge.tick()
        if(!RouteBridge.desiredOn||RouteKeepaliveService.running)startingService=false
        // Switch reflects requested state. Pending restoration is reported explicitly, never as a successful off.
        rendering=true;power.isChecked=RouteBridge.desiredOn
        power.isEnabled=RouteBridge.desiredOn||(!RouteBridge.busy&&!RouteKeepaliveService.running)
        // If previous cleanup is unconfirmed, toggling invokes a recovery check, not another registration.
        if(RouteBridge.hasJournal&&!RouteBridge.desiredOn&&!RouteBridge.busy)power.isEnabled=true
        rendering=false
        state.text=RouteBridge.shortStatus()
        state.setTextColor(if(RouteBridge.activeLease||RouteBridge.desiredOn&&!RouteBridge.paused)teal else if(RouteBridge.paused||RouteBridge.hasJournal&&!RouteBridge.desiredOn)Color.rgb(176,87,30)else soft)
        detail.text=RouteBridge.detailStatus()
        if(awaitingShizuku&&RouteBridge.desiredOn)detail.text="请允许 Shizuku 授权"
        if(awaitingNotification&&RouteBridge.desiredOn)detail.text="请允许通知，才能使用后台分流"
    }
    private fun diagnosticDialog(){
        val view=ScrollView(this);val t=label(RouteBridge.display()+"\n\n"+Engine.progress,14f,ink)
        t.setPadding(dp(20),dp(12),dp(20),dp(12));view.addView(t)
        AlertDialog.Builder(this).setTitle("诊断记录").setView(view)
            .setPositiveButton("记录当前故障"){_,_->if(Engine.capture())toast("正在本机保存故障快照，稍后导出")else toast("已有诊断正在采集")}
            .setNeutralButton("导出 ZIP"){_,_->exportDialog()}
            .setNegativeButton("关闭",null).show()
    }
    private fun exportDialog(){
        if(Engine.busy){toast("请等待诊断采集完成");return}
        AlertDialog.Builder(this).setTitle("导出诊断").setItems(arrayOf("脱敏记录（推荐）","包含原始日志")){
            _,which->if(which==0)chooseExport(false)else AlertDialog.Builder(this)
                .setTitle("确认包含原始日志").setMessage("可能包含蓝牙地址、第三方应用标识和活动信息。仅保存到你选择的位置，应用不上传。")
                .setPositiveButton("确认"){_,_->chooseExport(true)}.setNegativeButton("取消",null).show()
        }.setNegativeButton("取消",null).show()
    }
    private fun chooseExport(raw:Boolean){
        rawExport=raw
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
            .putExtra(Intent.EXTRA_TITLE,"AudioRouteLab_"+System.currentTimeMillis()+if(raw)"_raw.zip"else "_safe.zip"),81)
    }
    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        val uri=data?.data
        if(requestCode==81&&resultCode==RESULT_OK&&uri!=null){
            val raw=rawExport
            if(Engine.busy){toast("诊断正在采集，请稍后导出");return}
            Thread{
                val r=runCatching{contentResolver.openOutputStream(uri)?.use{Engine.store.export(it,raw)}?:error("无法打开文件")}
                runOnUiThread{toast(if(r.isSuccess)"ZIP 已导出" else "导出失败："+r.exceptionOrNull()?.javaClass?.simpleName)}
            }.start()
        }
    }
}
