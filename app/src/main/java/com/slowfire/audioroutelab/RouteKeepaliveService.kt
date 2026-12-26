package com.slowfire.audioroutelab

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.*

/** Only the user's switch starts this visible, non-sticky service. No time limit or restart. */
class RouteKeepaliveService:Service(){
    companion object{
        const val CHANNEL="route_smart"
        const val STOP="com.slowfire.audioroutelab.smart.STOP_ROUTE"
        @Volatile var running=false
            private set
    }
    private val handler=Handler(Looper.getMainLooper())
    private val nm by lazy{getSystemService(NotificationManager::class.java)}
    private val audio by lazy{getSystemService(AudioManager::class.java)}
    private var startElapsed=0L
    private var observers=false
    private var finished=false
    private var lastNotification=""
    override fun onBind(intent:Intent?):IBinder?=null
    private fun notification(detail:String):Notification{
        val open=PendingIntent.getActivity(this,501,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,502,Intent(this,RouteKeepaliveService::class.java).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("AudioRoute · 蓝牙分流").setContentText(detail)
            .setStyle(Notification.BigTextStyle().bigText(detail)).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null,"关闭并恢复",stop).build()).build()
    }
    private fun postForeground(detail:String){
        if(Build.VERSION.SDK_INT>=34)startForeground(119,notification(detail),ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(119,notification(detail))
    }
    private val modeListener=AudioManager.OnModeChangedListener{mode->
        if(running){if(RouteBridge.activeLease&&mode!=AudioManager.MODE_IN_COMMUNICATION)RouteBridge.suspendLease(1)else RouteBridge.hintChanged()}
    }
    private val deviceCallback=object:AudioDeviceCallback(){
        override fun onAudioDevicesRemoved(removedDevices:Array<out AudioDeviceInfo>){
            if(running&&RouteBridge.activeLease&&removedDevices.any{it.type==AudioDeviceInfo.TYPE_BLUETOOTH_A2DP&&it.isSink})RouteBridge.suspendLease(2)
            else RouteBridge.hintChanged()
        }
        override fun onAudioDevicesAdded(addedDevices:Array<out AudioDeviceInfo>){if(running)RouteBridge.hintChanged()}
    }
    private val commListener=AudioManager.OnCommunicationDeviceChangedListener{device->
        if(running){
            if(RouteBridge.activeLease&&device!=null&&device.type!=AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)RouteBridge.suspendLease(1)
            else RouteBridge.hintChanged()
        }
    }
    private fun registerObservers(){
        runCatching{audio.registerAudioDeviceCallback(deviceCallback,handler)}
        runCatching{audio.addOnModeChangedListener(mainExecutor,modeListener)}
        runCatching{audio.addOnCommunicationDeviceChangedListener(mainExecutor,commListener)}
        observers=true
    }
    private fun finishService(){
        finished=true;running=false;stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()
    }
    private val refresh=object:Runnable{override fun run(){
        if(!running)return
        if(!nm.areNotificationsEnabled()||nm.getNotificationChannel(CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE)
            RouteBridge.requestStop(3)
        if(RouteBridge.desiredOn&&!RouteBridge.paused&&!RouteBridge.hasJournal){
            // Public mode is just a hint. Even when it reports normal, low-rate shell
            // preflight fallback proves actual WeChat ownership before any write.
            val likely=runCatching{audio.mode==AudioManager.MODE_IN_COMMUNICATION}.getOrDefault(true)
            if(!RouteBridge.connected&&SystemClock.elapsedRealtime()-startElapsed>25_000)RouteBridge.startFailed("连接分流服务超时，请重新打开开关")
            else RouteBridge.probe(likely)
        }
        RouteBridge.keepaliveTick()
        val detail=RouteBridge.notificationText()
        if(detail!=lastNotification){runCatching{nm.notify(119,notification(detail))};lastNotification=detail}
        if(!RouteBridge.desiredOn&&!RouteBridge.hasJournal&&!RouteBridge.busy){finishService();return}
        handler.postDelayed(this,2000)
    }}
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        Engine.init(this);RouteBridge.init(this)
        if(intent?.action==STOP){
            RouteBridge.requestStop(0)
            if(!running){RouteBridge.recover();stopSelf()}
            return START_NOT_STICKY
        }
        if(running)return START_NOT_STICKY
        if(!RouteBridge.desiredOn||RouteBridge.hasJournal){stopSelf();return START_NOT_STICKY}
        nm.createNotificationChannel(NotificationChannel(CHANNEL,"智能分流待命",NotificationManager.IMPORTANCE_LOW))
        if(!nm.areNotificationsEnabled()||nm.getNotificationChannel(CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE){
            RouteBridge.startFailed("请打开蓝牙分流通知权限，再开启开关");stopSelf();return START_NOT_STICKY
        }
        try{postForeground("智能待命 · 可关闭退出")}catch(e:Exception){RouteBridge.startFailed("前台服务启动失败："+e.javaClass.simpleName);stopSelf();return START_NOT_STICKY}
        running=true;finished=false;startElapsed=SystemClock.elapsedRealtime()
        registerObservers()
        RouteBridge.connect()
        handler.post(refresh)
        return START_NOT_STICKY
    }
    override fun onDestroy(){
        handler.removeCallbacks(refresh)
        if(observers){runCatching{audio.unregisterAudioDeviceCallback(deviceCallback)};runCatching{audio.removeOnModeChangedListener(modeListener)};runCatching{audio.removeOnCommunicationDeviceChangedListener(commListener)}}
        running=false
        if(!finished&&(RouteBridge.desiredOn||RouteBridge.hasJournal))RouteBridge.requestStop(4)
        super.onDestroy()
    }
}
