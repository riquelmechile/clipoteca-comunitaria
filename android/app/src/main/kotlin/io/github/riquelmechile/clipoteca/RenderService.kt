package io.github.riquelmechile.clipoteca

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*

class RenderService:Service(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var job:Job?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action=="cancel"){job?.cancel();return START_NOT_STICKY}
        if(job?.isActive==true)return START_NOT_STICKY
        val request=RenderStore.pending
        RenderStore.pending=null
        if(request==null){stopSelf();return START_NOT_STICKY}
        val manager=requireNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel("render","Render Clipoteca",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val cancel=PendingIntent.getService(this,1,Intent(this,RenderService::class.java).setAction("cancel"),PendingIntent.FLAG_IMMUTABLE)
        fun notification(label:String,progress:Float)=NotificationCompat.Builder(this,"render")
            .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Clipoteca A1").setContentText(label)
            .setContentIntent(open).setOngoing(true).setProgress(100,(100*progress).toInt(),false)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel,"Cancelar",cancel).build()
        val n=notification("Iniciando",0f)
        if(Build.VERSION.SDK_INT>=35)startForeground(1,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
        else if(Build.VERSION.SDK_INT>=29)startForeground(1,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(1,n)
        RenderStore.state.value=RenderState("Iniciando",true)
        job=scope.launch{
            try {
                val progress: (String, Float) -> Unit = { label, p ->
                    RenderStore.state.value = RenderState(label, true, p)
                    manager.notify(1, notification(label, p))
                }
                if (request.benchmark) {
                    val result = benchmarkVoice(this@RenderService, progress)
                    RenderStore.state.value = RenderState("Resultado", false, 1f, benchmark = result)
                } else {
                    val (uri, measurement) = Renderer(this@RenderService, progress).run(request)
                    RenderStore.state.value = RenderState("Resultado", false, 1f, movie = uri, measurement = measurement)
                }
            } catch(e:CancellationException){RenderStore.state.value=RenderState("Cancelado")}
            catch(e:Exception){RenderStore.state.value=RenderState("Falló",error="No se completó el render: "+e.javaClass.simpleName+(if(e is IllegalArgumentException) ": "+e.message.orEmpty().take(240) else ""))}
            finally{stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}
        }
        return START_NOT_STICKY
    }
    override fun onDestroy(){scope.cancel();super.onDestroy()}
}
