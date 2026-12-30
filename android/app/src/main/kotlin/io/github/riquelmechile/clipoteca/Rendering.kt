package io.github.riquelmechile.clipoteca

import android.app.ActivityManager
import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.*
import androidx.media3.transformer.*
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.*
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.*

@androidx.annotation.OptIn(UnstableApi::class)
private class SceneOverlay(private val cut:Cut):CanvasOverlay(true) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{typeface=Typeface.create("sans-serif",Typeface.BOLD);textAlign=Paint.Align.CENTER}
    override fun onDraw(canvas:Canvas,presentationTimeUs:Long) {
        canvas.drawColor(Color.TRANSPARENT,PorterDuff.Mode.CLEAR)
        val w=canvas.width.toFloat();val h=canvas.height.toFloat()
        val t=presentationTimeUs/1e6
        fun line(text:String,y:Float,initial:Float,color:Int) {
            if(text.isBlank())return
            paint.textSize=initial
            paint.textSize=min(initial,initial*(w*.80f/paint.measureText(text).coerceAtLeast(1f)))
            val half=paint.measureText(text)/2
            paint.color=Color.argb(190,11,23,49)
            canvas.drawRoundRect(w/2-half-16,y-paint.textSize-8,w/2+half+16,y+16,16f,16f,paint)
            paint.color=color;canvas.drawText(text,w/2,y,paint)
        }
        line(cut.scene.title,h*.24f,w*.07f,Color.WHITE)
        val index=cut.words.indexOfFirst { t>=it.start && t<it.end }
        if(index>=0) {
            val words=cut.words.subList(index/3*3,min(cut.words.size,index/3*3+3))
            paint.textSize=w*.052f
            val text=words.joinToString(" "){it.text}
            paint.textSize=min(paint.textSize,paint.textSize*(w*.78f/paint.measureText(text).coerceAtLeast(1f)))
            val full=paint.measureText(text);val y=h*.86f
            paint.color=Color.argb(210,11,23,49)
            canvas.drawRoundRect(w/2-full/2-18,y-paint.textSize-12,w/2+full/2+18,y+18,20f,20f,paint)
            var x=w/2-full/2
            for(word in words) {
                val width=paint.measureText(word.text)
                paint.color=if(word===cut.words[index])Color.rgb(255,216,71) else Color.WHITE
                canvas.drawText(word.text,x+width/2,y,paint)
                x+=width+paint.measureText(" ")
            }
        }
    }
}
@androidx.annotation.OptIn(UnstableApi::class)
internal class Renderer(private val context:Context,private val stage:(String,Float)->Unit) {
    private val clock=Timings()
    private val power=requireNotNull(context.getSystemService(PowerManager::class.java))
    private fun thermal():Int?=if(Build.VERSION.SDK_INT>=29)power.currentThermalStatus else null
    suspend fun run(req:Request):Pair<Uri,Measurement> {
        val dir=File(context.cacheDir,"render-"+UUID.randomUUID()).apply{mkdirs()}
        val initial=thermal()
        try {
            val script=req.script()
            val model = VoiceModel(context)
            val timings = mutableListOf<VoiceTiming>()
            val loadStart = clock.begin()
            val voice: MotorVoz = if (req.allowSilence && !model.ready()) {
                SilenceVoice()
            } else {
                val paths = model.ensure { label, progress -> stage(label, 0.02f + progress * 0.13f) }
                stage("Cargando modelo de voz", 0.15f)
                withContext(Dispatchers.Default) { SupertonicVoice(paths, 4) }
            }
            clock.end("carga_modelo_voz", loadStart)
            val voiceLabel = voice.label
            stage("Voz: $voiceLabel", 0.16f)
            val voiceStart = clock.begin()
            val lines = try {
                withContext(Dispatchers.Default) {
                    script.scenes.map { scene ->
                        currentCoroutineContext().ensureActive()
                        val begin = System.nanoTime()
                        val pcm = voice.synthesize(scene.say, script.language, script.voice.voice, script.voice.speed, 8, 4)
                        val elapsed = (System.nanoTime() - begin) / 1e9
                        if (voice is SupertonicVoice) {
                            timings += VoiceTiming(scene.id, elapsed, pcm.seconds, elapsed / pcm.seconds, 8, 4)
                        }
                        pcm
                    }
                }
            } finally {
                withContext(NonCancellable + Dispatchers.Default) { (voice as? SupertonicVoice)?.close() }
            }
            clock.end("voz", voiceStart)
            val cuts = Timeline.build(script, lines.map { it.seconds })
            val paths = resolveMedia(req, cuts, dir)
            val total=cuts.sumOf{it.length}
            stage("Preparar clips",.30f)
            val prep=clock.begin()
            val video=mutableListOf<EditedMediaItem>()
            for((i,cut) in cuts.withIndex()){
                val input=req.inputs[i];val path=paths[i]
                val image=input.source==Source.FOTO
                val start=if(input.source==Source.VIDEO)requireNotNull(input.start.toDoubleOrNull()){"Segundo inválido"} else 0.0
                require(start.isFinite() && start>=0 && start<=120)
                val media=MediaItem.Builder().setUri(Uri.fromFile(path))
                val ms=(cut.length*1000).roundToLong()
                if(image)media.setImageDurationMs(ms)
                else {
                    val begin=(start*1000).roundToLong()
                    val available=withContext(Dispatchers.IO){durationMs(path)}
                    require(available>=begin+ms){"Clip "+(i+1)+" demasiado corto; elige otro medio"}
                    media.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(begin).setEndPositionMs(begin+ms).build())
                }
                val effects = mutableListOf<Effect>()
                if(image)effects+=object:MatrixTransformation{
                    override fun getMatrix(presentationTimeUs:Long):Matrix {
                        val tr=Motion.at(input.motion,presentationTimeUs/1e6,cut.length)
                        return Matrix().apply{setScale(tr.scale.toFloat(),tr.scale.toFloat());postTranslate(tr.x.toFloat(),tr.y.toFloat())}
                    }
                }
                effects += Presentation.createForWidthAndHeight(
                    1080, 1920, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                )
                val edited=EditedMediaItem.Builder(media.build()).setRemoveAudio(true).setFrameRate(30)
                    .setEffects(Effects(emptyList(),effects))
                if(image)edited.setDurationUs(ms*1000)
                // Normalize geometry and trim to an intermediate silent video; overlay only in final pass.
                val intermediate=File(dir,"prepared-"+i+".mp4")
                export(Composition.Builder(listOf(EditedMediaItemSequence.withVideoFrom(listOf(edited.build())))).build(),intermediate)
                val overlay=OverlayEffect(listOf(SceneOverlay(cut)))
                video+=EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(intermediate))).setRemoveAudio(true).setFrameRate(30)
                    .setEffects(Effects(emptyList(),listOf(overlay))).build()
                stage("Preparado "+(i+1)+"/3",.30f+.23f*(i+1)/cuts.size)
            }
            clock.end("preparacion",prep)
            stage("Mezcla PCM",.56f)
            val mixStart=clock.begin()
            val mixed=withContext(Dispatchers.Default){
                val rate=48000
                val out=FloatArray((total*rate).roundToInt())
                for((i,line) in lines.withIndex()) {
                    val start=(cuts[i].voiceStart*rate).roundToInt()
                    val count=(line.seconds*rate).roundToInt()
                    for(j in 0 until count) {
                        if(j%4096==0)currentCoroutineContext().ensureActive()
                        val src=j.toDouble()*line.rate/rate
                        val l=src.toInt().coerceIn(0,line.samples.lastIndex)
                        val r=min(l+1,line.samples.lastIndex)
                        if(start+j<out.size)out[start+j]+=(line.samples[l]+(line.samples[r]-line.samples[l])*(src-l)).toFloat()
                    }
                }
                Loudness.normalize(Pcm(out,rate))
            }
            val wav=File(dir,"voice.wav")
            withContext(Dispatchers.IO){writeWav(wav,mixed)}
            val level=withContext(Dispatchers.Default){Loudness.integrated(mixed).takeIf{it.isFinite()}}
            val peak=withContext(Dispatchers.Default){if(mixed.samples.all{it==0f}) null else Loudness.peak(mixed.samples).takeIf{it>0}?.let{20*log10(it)}}
            clock.end("mezcla",mixStart)
            stage("Codificación AAC",.63f)
            val ac=clock.begin()
            val audio=File(dir,"voice.mp4")
            val audioItem=EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(wav))).setRemoveVideo(true).build()
            export(Composition.Builder(listOf(EditedMediaItemSequence.withAudioFrom(listOf(audioItem)))).build(),audio)
            clock.end("codificacion_audio",ac)
            stage("Composición H.264 y AAC",.73f)
            val enc=clock.begin()
            val finalAudio=EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(audio))).setRemoveVideo(true).build()
            val composition=Composition.Builder(listOf(EditedMediaItemSequence.withVideoFrom(video),EditedMediaItemSequence.withAudioFrom(listOf(finalAudio)))).setTransmuxAudio(true).build()
            val output=File(dir,"result.mp4")
            export(composition,output)
            clock.end("composicion_video",enc)
            stage("Guardar",.98f)
            val save=clock.begin()
            val uri=withContext(Dispatchers.IO){saveMovie(output)}
            clock.end("guardar",save)
            val ram=ActivityManager.MemoryInfo().also{requireNotNull(context.getSystemService(ActivityManager::class.java)).getMemoryInfo(it)}
            val seconds=clock.snapshot().toMutableMap()
            listOf("descarga_clips","lectura_local").forEach { seconds.putIfAbsent(it,0.0) }
            return uri to Measurement(seconds,Build.MODEL,Build.VERSION.RELEASE,ram.totalMem,initial,thermal(),output.length(), voiceLabel, level, peak, timings)
        } finally { withContext(NonCancellable+Dispatchers.IO){dir.deleteRecursively()} }
    }

    private suspend fun resolveMedia(req: Request, cuts: List<Cut>, dir: File): List<File> {
        val used = mutableSetOf<String>()
        val library = Library(context)
        return req.inputs.mapIndexed { index, input ->
            stage("Medio ${index + 1}/${req.inputs.size}", 0.20f + 0.10f * index / req.inputs.size)
            val start = clock.begin()
            val path = if (input.source == Source.BIBLIOTECA) {
                library.resolve(
                    queriesFor(input), (cuts[index].length * 1000).roundToLong(),
                    used, input.scene.title.ifBlank { input.scene.id }, dir
                )
            } else {
                OwnMedia(context, input, dir).resolve(input.search)
            }
            clock.end(if (input.source == Source.BIBLIOTECA) "descarga_clips" else "lectura_local", start)
            File(path)
        }
    }

    private suspend fun export(composition:Composition,dest:File)=withContext(Dispatchers.Main.immediate){
        suspendCancellableCoroutine<Unit>{ cont->
            val transformer=Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object:Transformer.Listener{
                    override fun onCompleted(composition:Composition,exportResult:ExportResult){if(cont.isActive)cont.resume(Unit)}
                    override fun onError(composition:Composition,exportResult:ExportResult,exportException:ExportException){if(cont.isActive)cont.resumeWithException(exportException)}
                }).build()
            cont.invokeOnCancellation{Handler(Looper.getMainLooper()).post{transformer.cancel()}}
            if(cont.isActive)try{transformer.start(composition,dest.path)}catch(e:Exception){if(cont.isActive)cont.resumeWithException(e)}
        }
    }
    private suspend fun writeWav(file:File,pcm:Pcm){
        val bytes=pcm.samples.size*2
        val header=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36+bytes).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(pcm.rate).putInt(pcm.rate*2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(bytes)
        file.outputStream().buffered().use{out->
            out.write(header.array());val buf=ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
            pcm.samples.forEachIndexed{i,s->
                if(i%4096==0)currentCoroutineContext().ensureActive()
                buf.putShort((s.coerceIn(-1f,1f)*32767).roundToInt().toShort())
                if(!buf.hasRemaining()){out.write(buf.array());buf.clear()}
            };out.write(buf.array(),0,buf.position())
        }
    }
    private suspend fun saveMovie(output:File):Uri{
        val name="Clipoteca-"+UUID.randomUUID()+".mp4"
        if(Build.VERSION.SDK_INT<29){
            val dir=File(context.filesDir,"movies").apply{mkdirs()}
            val file=File(dir,name)
            try{output.inputStream().use{i->file.outputStream().use{o->copy(i,o)}}}
            catch(e:Exception){file.delete();throw e}
            return FileProvider.getUriForFile(context,context.packageName+".files",file)
        }
        val resolver=context.contentResolver
        val values=ContentValues().apply{
            put(MediaStore.Video.Media.DISPLAY_NAME,name);put(MediaStore.Video.Media.MIME_TYPE,"video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/Clipoteca");put(MediaStore.Video.Media.IS_PENDING,1)
        }
        val uri=requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,values))
        try {
            resolver.openOutputStream(uri)?.use{o->output.inputStream().use{i->copy(i,o)}} ?: error("No se pudo guardar")
            currentCoroutineContext().ensureActive()
            check(resolver.update(uri,ContentValues().apply{put(MediaStore.Video.Media.IS_PENDING,0)},null,null)==1)
            return uri
        } catch(e:Exception){resolver.delete(uri,null,null);throw e}
    }
    private suspend fun copy(i:InputStream,o:OutputStream){
        val buf=ByteArray(65536)
        while(true){currentCoroutineContext().ensureActive();val n=i.read(buf);if(n<0)break;o.write(buf,0,n)}
    }
}
