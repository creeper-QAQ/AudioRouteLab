package com.slowfire.audioroutelab
import android.content.Context
import android.media.*
import android.os.*
import org.json.JSONArray
import org.json.JSONObject

class AudioObserver(context:Context, private val onChange:()->Unit){
    private val audio=context.getSystemService(AudioManager::class.java)
    private val handler=Handler(Looper.getMainLooper())
    private val devices=object:AudioDeviceCallback(){
        override fun onAudioDevicesAdded(addedDevices:Array<out AudioDeviceInfo>){onChange()}
        override fun onAudioDevicesRemoved(removedDevices:Array<out AudioDeviceInfo>){onChange()}
    }
    private val playback=object:AudioManager.AudioPlaybackCallback(){
        override fun onPlaybackConfigChanged(configs:MutableList<AudioPlaybackConfiguration>){onChange()}
    }
    private val recording=object:AudioManager.AudioRecordingCallback(){
        override fun onRecordingConfigChanged(configs:MutableList<AudioRecordingConfiguration>){onChange()}
    }
    private val commListener=AudioManager.OnCommunicationDeviceChangedListener{onChange()}
    fun start(){
        runCatching{audio.registerAudioDeviceCallback(devices,handler)}
        runCatching{audio.registerAudioPlaybackCallback(playback,handler)}
        runCatching{audio.registerAudioRecordingCallback(recording,handler)}
        runCatching{audio.addOnCommunicationDeviceChangedListener({handler.post(it)},commListener)}
    }
    fun stop(){
        runCatching{audio.unregisterAudioDeviceCallback(devices)}
        runCatching{audio.unregisterAudioPlaybackCallback(playback)}
        runCatching{audio.unregisterAudioRecordingCallback(recording)}
        runCatching{audio.removeOnCommunicationDeviceChangedListener(commListener)}
    }
    companion object {
        fun deviceType(type:Int):String=when(type){
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE->"手机听筒"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER->"手机扬声器"
            AudioDeviceInfo.TYPE_BUILTIN_MIC->"手机麦克风"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP->"蓝牙 A2DP"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO->"蓝牙 SCO/HFP"
            AudioDeviceInfo.TYPE_BLE_HEADSET->"BLE 耳机"
            AudioDeviceInfo.TYPE_BLE_SPEAKER->"BLE 扬声器"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES->"有线耳机"
            AudioDeviceInfo.TYPE_WIRED_HEADSET->"有线耳麦"
            AudioDeviceInfo.TYPE_USB_HEADSET->"USB 耳麦"
            AudioDeviceInfo.TYPE_USB_DEVICE->"USB 音频"
            AudioDeviceInfo.TYPE_HEARING_AID->"助听器"
            else->"类型 "+type
        }
        fun modeName(m:Int)=when(m){
            AudioManager.MODE_NORMAL->"NORMAL"
            AudioManager.MODE_RINGTONE->"RINGTONE"
            AudioManager.MODE_IN_CALL->"IN_CALL"
            AudioManager.MODE_IN_COMMUNICATION->"IN_COMMUNICATION"
            4->"CALL_SCREENING";5->"CALL_REDIRECT";6->"COMMUNICATION_REDIRECT"
            else->"mode "+m
        }
    }
    fun snapshot():JSONObject{
        val o=JSONObject().put("source","Android AudioManager 公开 API（第三方应用信息可能匿名/不可见）")
            .put("wallTime",System.currentTimeMillis()).put("elapsedMs",SystemClock.elapsedRealtime())
        fun field(key:String,f:()->Any?){try{o.put(key,f()?:JSONObject.NULL)}catch(e:Exception){o.put(key,JSONObject.NULL);o.put(key+"_error",e.javaClass.simpleName)}}
        fun device(d:AudioDeviceInfo?)=d?.let{JSONObject().put("type",it.type).put("label",deviceType(it.type)).put("id",it.id)
            .put("supportedRates",JSONArray(it.sampleRates.toList())).put("supportedChannels",JSONArray(it.channelCounts.toList()))}
        field("mode"){modeName(audio.mode)}
        field("communicationDevice"){device(audio.communicationDevice)}
        field("availableCommunicationDevices"){JSONArray(audio.availableCommunicationDevices.mapNotNull{device(it)})}
        field("outputs"){JSONArray(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull{device(it)})}
        field("inputs"){JSONArray(audio.getDevices(AudioManager.GET_DEVICES_INPUTS).mapNotNull{device(it)})}
        field("playbacks"){JSONArray(audio.activePlaybackConfigurations.map{p->
            JSONObject().put("usage",p.audioAttributes.usage).put("contentType",p.audioAttributes.contentType)
                .put("device",device(p.audioDeviceInfo)?:JSONObject.NULL)
        })}
        field("recordings"){JSONArray(audio.activeRecordingConfigurations.map { r ->
            val format=r.format
            JSONObject().put("source",r.audioSource).put("silenced",r.isClientSilenced)
                .put("device",device(r.audioDevice)?:JSONObject.NULL)
                .put("recordingMetadataRate",format.sampleRate).put("recordingMetadataChannels",format.channelCount)
        })}
        val playbackInfo=o.optJSONArray("playbacks")
        val routes=(0 until (playbackInfo?.length()?:0)).mapNotNull{playbackInfo?.optJSONObject(it)}
            .filter{it.optInt("usage")==AudioAttributes.USAGE_MEDIA}
        val labels=routes.mapNotNull{it.optJSONObject("device")?.optString("label")}.distinct()
        o.put("mediaActualRoute",if(routes.isNotEmpty()&&routes.all{it.optJSONObject("device")!=null}&&labels.size==1)labels[0] else "未知")
        o.put("mediaRouteCaveat","仅公开 API 活跃媒体配置可见设备；并非确认指定应用路由；不可见/多路时未知。")
        return o
    }
}
