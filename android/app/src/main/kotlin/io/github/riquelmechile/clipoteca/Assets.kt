package io.github.riquelmechile.clipoteca

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal const val BASE = "https://clipoteca-worker.clipoteca.workers.dev"
internal const val MODEL_SHA = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427"
internal const val MODEL_SIZE = 128774318L
internal const val MODEL_URL = "https://github.com/riquelmechile/clipoteca-comunitaria/releases/download/models-v1/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2"
private const val VIDEO_LIMIT=100L*1024*1024
private const val PHOTO_LIMIT=10L*1024*1024

internal fun hash(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it)}
private suspend fun copyBounded(input:InputStream,output:OutputStream,limit:Long) {
    val buf=ByteArray(65536);var total=0L
    while(true) {
        currentCoroutineContext().ensureActive()
        val n=input.read(buf); if(n<0)break
        total+=n;require(total<=limit){"Archivo excede límite"}
        output.write(buf,0,n)
    }
}
private suspend fun request(url:String,body:String?=null,consume:suspend (InputStream)->Unit) {
    require(URL(url).protocol=="https")
    var address=url
    repeat(6) {
        currentCoroutineContext().ensureActive()
        val connection=(URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout=5000;readTimeout=1000;instanceFollowRedirects=false
            if(body!=null){requestMethod="POST";doOutput=true;setRequestProperty("Content-Type","application/json")}
        }
        try {
            if(body!=null)connection.outputStream.use { it.write(body.toByteArray()) }
            val status=connection.responseCode
            if(status in 300..399 && body==null) {
                address=URL(URL(address),connection.getHeaderField("Location") ?: error("Redirección inválida")).toString()
                require(URL(address).protocol=="https")
            } else {
                require(status==200){"Biblioteca HTTP "+status}
                connection.inputStream.use { consume(it) };return
            }
        } finally { connection.disconnect() }
    }
    error("Demasiadas redirecciones")
}
class Library(private val context:Context):FuenteClips {
    override val capabilities=Capabilities(true,false,false)
    override suspend fun resolve(query:String):String=withContext(Dispatchers.IO) {
        require(query.length in 1..200)
        val body=buildJsonObject {
            put("query",query)
            putJsonObject("filters"){put("aspect_ratio","9:16");put("limit",5);put("import_if_missing",false)}
        }.toString()
        val response=ByteArrayOutputStream()
        request(BASE+"/v1/search",body){copyBounded(it,response,1024*1024)}
        val clips=Json.parseToJsonElement(response.toString("UTF-8")).jsonObject.getValue("clips").jsonArray
        val url=clips.firstNotNullOfOrNull { it.jsonObject["storage"]?.jsonObject?.get("asset_url")?.jsonPrimitive?.contentOrNull }
            ?: error("No hay clips. Elige otro término o medio propio.")
        val dir=File(context.cacheDir,"clips").apply{mkdirs()}
        val target=File(dir,hash(url)+".mp4")
        if(!target.isFile || target.length()==0L || target.length()>VIDEO_LIMIT) {
            val part=File.createTempFile("clip-",".part",dir)
            try { request(url){input->part.outputStream().use{copyBounded(input,it,VIDEO_LIMIT)}}
                require(part.length()>0 && part.renameTo(target)){"No se pudo guardar clip"}
            } finally { part.delete() }
        }
        target.setLastModified(System.currentTimeMillis())
        val candidates=dir.listFiles()?.filter { it.extension=="mp4" }?.sortedByDescending{it.lastModified()}.orEmpty()
        var total=0L;for(f in candidates){total+=f.length();if(total>300L*1024*1024 && f!=target)f.delete()}
        target.absolutePath
    }
}
class OwnMedia(private val context:Context,private val input:Input,private val dir:File):FuenteClips {
    override val capabilities=Capabilities(false,false,false)
    override suspend fun resolve(query:String):String=withContext(Dispatchers.IO) {
        val uri=requireNotNull(input.uri){"Selecciona medio propio"}
        val raw=File.createTempFile("own-",".bin",dir)
        try {
            context.contentResolver.openInputStream(uri)?.use { i->raw.outputStream().use { copyBounded(i,it,if(input.source==Source.FOTO)PHOTO_LIMIT else VIDEO_LIMIT) } }
                ?: error("No se pudo leer medio")
            if(input.source!=Source.FOTO) { val video=File(dir,raw.name+".mp4");require(raw.renameTo(video));video.absolutePath }
            else cleanPhoto(raw,dir,input.framing).absolutePath
        } finally { raw.delete() }
    }
}
private fun cleanPhoto(raw:File,dir:File,framing:String):File {
    val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    BitmapFactory.decodeFile(raw.path,opts)
    require(opts.outWidth>0 && opts.outHeight>0 && opts.outWidth.toLong()*opts.outHeight<=24_000_000 && minOf(opts.outWidth,opts.outHeight)>=360){"Foto fuera de límites"}
    require(opts.outMimeType in listOf("image/jpeg","image/png","image/webp")){"Usa JPEG, PNG o WebP"}
    val photo=BitmapFactory.decodeFile(raw.path) ?: error("Foto ilegible")
    val exif=ExifInterface(raw)
    val matrix=Matrix().apply { if(exif.isFlipped)postScale(-1f,1f);postRotate(exif.rotationDegrees.toFloat()) }
    val rotated=Bitmap.createBitmap(photo,0,0,photo.width,photo.height,matrix,true)
    val out=Bitmap.createBitmap(1080,1920,Bitmap.Config.ARGB_8888)
    try {
        val canvas=Canvas(out);canvas.drawColor(Color.rgb(11,23,49))
        val scale=Motion.framing(rotated.width,rotated.height,1080,1920,framing).toFloat()
        val w=rotated.width*scale;val h=rotated.height*scale
        canvas.drawBitmap(rotated,null,RectF((1080-w)/2,(1920-h)/2,(1080+w)/2,(1920+h)/2),Paint(Paint.FILTER_BITMAP_FLAG))
        return File.createTempFile("photo-",".png",dir).also { file->file.outputStream().use { check(out.compress(Bitmap.CompressFormat.PNG,100,it)) } }
    } finally { out.recycle(); if(rotated!==photo)rotated.recycle();photo.recycle() }
}
internal fun durationMs(file:File):Long {
    val retriever=MediaMetadataRetriever()
    return try { retriever.setDataSource(file.path);retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: error("Duración ilegible") }
    finally { retriever.release() }
}
