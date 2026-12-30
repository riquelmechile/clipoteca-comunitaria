package io.github.riquelmechile.clipoteca

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import io.github.riquelmechile.clipoteca.core.Motion
import kotlinx.serialization.json.*
import java.io.File
import java.util.Locale

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{MaterialTheme{Surface(Modifier.fillMaxSize()){App()}}}}
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(){
    val context=LocalContext.current
    val state by RenderStore.state.collectAsState()
    val inputs by RenderStore.inputs.collectAsState()
    var tab by remember { mutableStateOf("Guion") }
    var notice by remember { mutableStateOf<String?>(null) }
    val notification=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){}
    LaunchedEffect(state.running,state.movie){ if(state.running)tab="Render" else if(state.movie!=null)tab="Resultado" }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp)){
        Text("Clipoteca · A1",style=MaterialTheme.typography.headlineSmall)
        Text("Prototipo local · voz de silencio",style=MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        ScrollableTabRow(selectedTabIndex=listOf("Guion","Render","Resultado","Acerca de").indexOf(tab)){
            for(name in listOf("Guion","Render","Resultado","Acerca de"))Tab(selected=tab==name,onClick={tab=name},text={Text(name)})
        }
        Spacer(Modifier.height(12.dp))
        when(tab){
            "Guion"->Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                BoxWithConstraints(Modifier.fillMaxWidth()){
                    if(maxWidth>=720.dp)Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        inputs.forEachIndexed{i,input->Box(Modifier.weight(1f)){SceneEditor(i,input,!state.running){next->
                            RenderStore.inputs.value=RenderStore.inputs.value.toMutableList().also{it[i]=next}
                        }}}
                    } else Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                        inputs.forEachIndexed{i,input->SceneEditor(i,input,!state.running){next->
                            RenderStore.inputs.value=RenderStore.inputs.value.toMutableList().also{it[i]=next}
                        }}
                    }
                }
                Button(enabled=!state.running,onClick={
                    try {
                        val req=Request(inputs.toList())
                        req.script()
                        require(inputs.all{it.source==Source.BIBLIOTECA && it.search.isNotBlank() || it.source!=Source.BIBLIOTECA && it.uri!=null}){"Completa las fuentes"}
                        RenderStore.pending=req
                        RenderStore.state.value=RenderState("Iniciando",true)
                        ContextCompat.startForegroundService(context,Intent(context,RenderService::class.java))
                        tab="Render"
                        if(Build.VERSION.SDK_INT>=33 && ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                            notification.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }catch(e:Exception){RenderStore.pending=null;RenderStore.state.value=RenderState("Sin iniciar");notice=e.message ?: "No se pudo iniciar"}
                },modifier=Modifier.fillMaxWidth()){Text("Renderizar")}
                OutlinedButton(enabled=!state.running,onClick={
                    notice="Medición de voz no disponible: falta un artefacto Android sherpa-onnx 2.0.4 verificado. No se presentan cifras ficticias para F1, 8/5 pasos o 2/4 hilos."
                }){Text("Medir voz")}
            }
            "Render"->Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text(state.stage.ifBlank{"Sin render activo"},style=MaterialTheme.typography.titleLarge)
                LinearProgressIndicator(progress={state.progress},modifier=Modifier.fillMaxWidth())
                Text((state.progress*100).toInt().toString()+" % (etapas)")
                state.error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                Button(enabled=state.running,onClick={context.startService(Intent(context,RenderService::class.java).setAction("cancel"))}){Text("Cancelar")}
            }
            "Resultado"->Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                if(state.movie==null)Text("Sin resultado todavía")
                state.movie?.let{VideoPlayer(it)}
                state.measurement?.let{m->
                    Text("Medición",style=MaterialTheme.typography.titleLarge)
                    Text(m.model+" · Android "+m.android)
                    Text("RAM: "+format(m.ramBytes/1073741824.0)+" GiB")
                    Text("Estado térmico: "+(m.thermalStart?.toString()?:"N/D")+" → "+(m.thermalEnd?.toString()?:"N/D"))
                    Text("MP4: "+format(m.bytes/1048576.0)+" MiB")
                    Text("Motor: "+m.voice)
                    Text("LUFS: "+(m.lufs?.let{format(it)}?:"N/D (silencio)")+" · dBTP: "+(m.peakDb?.let{format(it)}?:"N/D"))
                    m.seconds.forEach{(label,value)->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(label);Text(format(value)+" s")}
                        HorizontalDivider()
                    }
                    Button(onClick={try{share(context,m)}catch(e:Exception){notice="No se pudo compartir la medición"}}){Text("Compartir medición")}
                }
            }
            "Acerca de"->Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("Clipoteca Comunitaria · MIT",style=MaterialTheme.typography.titleLarge)
                Text("Kotlin, AndroidX Compose Material 3 y Media3: Apache-2.0. El prototipo no utiliza FFmpeg ni bibliotecas TTS nativas.")
                Text("Supertonic 3 int8: OpenRAIL-M. Modelo previsto, no incluido ni descargado por esta variante. El uso está sujeto a las restricciones de su licencia; no se considera una licencia MIT ni Apache.")
                Text("Licencia y restricciones completas del modelo: https://github.com/supertone-inc/supertonic/blob/main/LICENSE")
                Text("Los medios personales permanecen en el teléfono. Solo la búsqueda y descarga de la biblioteca usa internet; no se aportan clips ni se envían guiones completos. Sin analítica.")
            }
        }
    }
    notice?.let{AlertDialog(onDismissRequest={notice=null},confirmButton={TextButton(onClick={notice=null}){Text("Cerrar")}},text={Text(it)})}
}
@Composable
private fun SceneEditor(index:Int,input:Input,enabled:Boolean,update:(Input)->Unit){
    val context=LocalContext.current
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()){uri->
        if(uri!=null){
            runCatching{context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}
            update(input.copy(uri=uri))
        }
    }
    Card(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Escena "+(index+1),style=MaterialTheme.typography.titleMedium)
            OutlinedTextField(value=input.scene.title,onValueChange={update(input.copy(scene=input.scene.copy(title=it.take(60))))},label={Text("Título opcional")},enabled=enabled,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(value=input.scene.say,onValueChange={update(input.copy(scene=input.scene.copy(say=it.take(400))))},label={Text("Narración")},enabled=enabled,modifier=Modifier.fillMaxWidth())
            Choice("Fuente",Source.entries.map{it.name},input.source.name,enabled){update(input.copy(source=Source.valueOf(it),uri=null))}
            if(input.source==Source.BIBLIOTECA)OutlinedTextField(value=input.search,onValueChange={update(input.copy(search=it.take(200)))},label={Text("Buscar clip")},enabled=enabled,modifier=Modifier.fillMaxWidth())
            else {
                OutlinedButton(enabled=enabled,onClick={
                    picker.launch(PickVisualMediaRequest(if(input.source==Source.FOTO)ActivityResultContracts.PickVisualMedia.ImageOnly else ActivityResultContracts.PickVisualMedia.VideoOnly))
                }){Text(if(input.uri==null)"Seleccionar medio" else "Cambiar medio seleccionado")}
                if(input.source==Source.VIDEO)OutlinedTextField(value=input.start,onValueChange={update(input.copy(start=it))},label={Text("Segundo inicial")},enabled=enabled,modifier=Modifier.fillMaxWidth())
                else {
                    Choice("Movimiento",Motion.modes,input.motion,enabled){update(input.copy(motion=it))}
                    Choice("Encuadre",listOf("cover","contain"),input.framing,enabled){update(input.copy(framing=it))}
                }
            }
        }
    }
}
@Composable
private fun Choice(label:String,values:List<String>,value:String,enabled:Boolean,onSelect:(String)->Unit){
    var open by remember{mutableStateOf(false)}
    Box{
        OutlinedButton(enabled=enabled,onClick={open=true}){Text(label+": "+value)}
        DropdownMenu(expanded=open,onDismissRequest={open=false}){values.forEach{v->DropdownMenuItem(text={Text(v)},onClick={open=false;onSelect(v)})}}
    }
}
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoPlayer(uri:Uri){
    val context=LocalContext.current
    val player=remember(uri){ExoPlayer.Builder(context).build().apply{setMediaItem(MediaItem.fromUri(uri));prepare()}}
    DisposableEffect(player){onDispose{player.release()}}
    AndroidView(factory={PlayerView(it).apply{this.player=player}},update={it.player=player},modifier=Modifier.fillMaxWidth().height(360.dp))
}
private fun format(value:Double)=String.format(Locale.ROOT,"%.3f",value)
private fun share(context:Context,m:Measurement){
    val data=buildJsonObject{
        put("stage_seconds",buildJsonObject{m.seconds.forEach{(key,v)->put(key,v)}})
        put("device_model",m.model);put("android",m.android);put("ram_bytes",m.ramBytes)
        put("thermal_start",m.thermalStart?.let{JsonPrimitive(it)}?:JsonNull);put("thermal_end",m.thermalEnd?.let{JsonPrimitive(it)}?:JsonNull)
        put("mp4_bytes",m.bytes);put("voice",m.voice)
        put("lufs",m.lufs?.let{JsonPrimitive(it)}?:JsonNull);put("peak_db",m.peakDb?.let{JsonPrimitive(it)}?:JsonNull)
    }
    val dir=File(context.cacheDir,"measurements").apply{mkdirs()}
    val file=File(dir,"timings.json").apply{writeText(data.toString())}
    val uri=FileProvider.getUriForFile(context,context.packageName+".files",file)
    val send=Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM,uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply{clipData=ClipData.newRawUri("timings.json",uri)}
    context.startActivity(Intent.createChooser(send,"Compartir medición"))
}
