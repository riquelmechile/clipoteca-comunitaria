package io.github.riquelmechile.clipoteca.core
import java.io.File
import kotlin.math.*
import kotlin.test.*

class CoreTest {
    @Test fun examples() {
        for(name in listOf("guion-minimo.json","chile-vertical.json")) {
            val script=Script.parse(File(System.getProperty("examples"),name).readText())
            assertTrue(script.scenes.size>=3)
            assertEquals("es",script.language)
        }
    }
    @Test fun timeline() {
        assertEquals(2.0,Timeline.length(0.4,"intro",0.5))
        assertEquals(3.5,Timeline.length(1.0,"outro",0.5))
        assertEquals(4.5,Timeline.length(3.2,"outro",0.5))
        val script=Script.parse(File(System.getProperty("examples"),"chile-vertical.json").readText())
        val cuts=Timeline.build(script,List(3){1.0})
        assertEquals(0.3,cuts.first().voiceStart,1e-9)
        assertEquals(cuts.first().length,cuts[1].start,1e-9)
        assertEquals(1.3,cuts.first().words.last().end,1e-9)
    }
    @Test fun motion() {
        assertEquals(1.0,Motion.at("auto",0.0,4.0).scale)
        assertEquals(1.42,Motion.at("zoom_in",4.0,4.0).scale,1e-9)
        assertEquals(1.0,Motion.at("zoom_out",4.0,4.0).scale)
        assertTrue(Motion.at("pan_left",0.0,4.0).x<Motion.at("pan_left",4.0,4.0).x)
        assertEquals(2.0,Motion.framing(540,960,1080,1920,"cover"))
        assertEquals(1.56,Motion.framing(540,960,1080,1920,"contain"),1e-9)
    }
    @Test fun lufs() {
        val pcm=Pcm(FloatArray(48000*2){ (0.1*sin(2*PI*1000*it/48000)).toFloat() },48000)
        assertEquals(-23.0,Loudness.integrated(pcm),0.3)
        val normalized=Loudness.normalize(pcm)
        assertEquals(-14.0,Loudness.integrated(normalized),0.05)
        assertTrue(Loudness.peak(normalized.samples)<=10.0.pow(-1.0/20)+1e-5)
        assertEquals(Double.NEGATIVE_INFINITY,Loudness.integrated(Pcm(FloatArray(48000),48000)))
    }
}
