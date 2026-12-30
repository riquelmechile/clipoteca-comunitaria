package io.github.riquelmechile.clipoteca.core
import kotlin.math.*

data class Word(val text: String, val start: Double, val end: Double)
data class Cut(val scene: Scene, val start: Double, val length: Double, val voiceStart: Double, val words: List<Word>)
object Timeline {
    fun length(duration: Double, type: String, beat: Double): Double {
        require(duration.isFinite() && duration >= 0 && beat.isFinite() && beat > 0)
        val extra = if (type == "outro") 1.2 else 0.6
        val min = if (type == "outro") 3.5 else 4 * beat
        return round(max(ceil((duration+extra)/beat-1e-9),ceil(min/beat-1e-9))*beat*1e6)/1e6
    }
    fun build(script: Script, durations: List<Double>): List<Cut> = buildFor(script, durations, 60.0)

    fun buildApp(script: Script, durations: List<Double>): List<Cut> = buildFor(script, durations, AppVideo.MAX_SECONDS)

    private fun buildFor(script: Script, durations: List<Double>, limit: Double): List<Cut> {
        require(durations.size == script.scenes.size)
        var start = 0.0
        val cuts = script.scenes.zip(durations).map { (scene,duration) ->
            val len = length(duration,scene.type,60.0/script.music.bpm)
            val words = (scene.caption ?: scene.say).trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            val spans = words.mapIndexed { i,w -> Word(w,0.3+duration*i/words.size,0.3+duration*(i+1)/words.size) }
            Cut(scene,start,len,start+0.3,spans).also { start += len }
        }
        require(start <= limit + 1e-6) { "Guion supera ${limit.toInt()} s" }
        return cuts
    }
}
data class Transform(val scale: Double, val x: Double, val y: Double)
object Motion {
    val modes = listOf("auto","zoom_in","zoom_out","pan_left","pan_right")
    fun at(mode: String, t: Double, seconds: Double): Transform {
        require(mode in modes && seconds.isFinite() && seconds > 0 && t.isFinite())
        val p = (t/seconds).coerceIn(0.0,1.0)
        val z = when(mode) { "auto","zoom_in" -> 1+0.42*p; "zoom_out" -> 1+0.42*(1-p); else -> 1.42 }
        val position = when(mode) { "pan_left" -> 0.25+0.5*(1-p); "pan_right" -> 0.25+0.5*p; else -> 0.5 }
        return Transform(z,(0.5-position)*(z-1)*2,0.0)
    }
    fun framing(w: Int,h: Int,targetW: Int,targetH: Int,mode: String): Double {
        require(minOf(w,h,targetW,targetH)>0 && mode in listOf("cover","contain"))
        val x=targetW.toDouble()/w; val y=targetH.toDouble()/h
        return if(mode=="cover") max(x,y) else 0.78*min(x,y)
    }
}
class Timings(private val clock: () -> Long = System::nanoTime) {
    private val started = clock()
    private val values = linkedMapOf<String,Double>()
    fun begin() = clock()
    fun end(stage: String, from: Long) { values[stage] = (values[stage] ?: 0.0)+(clock()-from)/1e9 }
    fun snapshot(): Map<String,Double> = values.toMap()+("total" to (clock()-started)/1e9)
}
