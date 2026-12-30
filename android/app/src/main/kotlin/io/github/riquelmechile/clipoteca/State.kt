package io.github.riquelmechile.clipoteca

import android.net.Uri
import io.github.riquelmechile.clipoteca.core.*
import kotlinx.coroutines.flow.MutableStateFlow

enum class Source { BIBLIOTECA, VIDEO, FOTO }
data class Input(val scene: Scene, val source: Source=Source.BIBLIOTECA, val uri:Uri?=null,
                 val start:String="0", val motion:String="auto", val framing:String="cover", val search:String="")
data class Request(val inputs:List<Input>) {
    fun script():Script = Script("Paisajes de Chile","9:16",inputs.map { it.scene }).validate()
}
data class Measurement(val seconds:Map<String,Double>,val model:String,val android:String,val ramBytes:Long,
                       val thermalStart:Int?,val thermalEnd:Int?,val bytes:Long,val voice:String,
                       val lufs:Double?,val peakDb:Double?)
data class RenderState(val stage:String="", val running:Boolean=false,val progress:Float=0f,
                       val error:String?=null,val movie:Uri?=null,val measurement:Measurement?=null)
object RenderStore {
    val state=MutableStateFlow(RenderState())
    var pending:Request?=null
    val inputs=MutableStateFlow(listOf(
        Input(Scene("valparaiso","intro","Valparaíso","Valparaíso se extiende entre cerros y el mar.",query=Query(listOf("Valparaíso puerto"),listOf("Valparaiso Chile port")),prompt="Puerto"),search="Valparaíso puerto"),
        Input(Scene("atacama","fact","Atacama","El desierto de Atacama tiene paisajes de sal y roca.",query=Query(listOf("Atacama salar"),listOf("Atacama salt flats")),prompt="Desierto"),search="Atacama salar"),
        Input(Scene("paine","outro","Torres del Paine","Al sur, las Torres del Paine dominan el paisaje.",query=Query(listOf("Torres del Paine"),listOf("Patagonia mountains")),prompt="Montañas"),search="Torres del Paine")
    ))
}
