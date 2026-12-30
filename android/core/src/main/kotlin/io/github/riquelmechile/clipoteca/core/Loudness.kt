package io.github.riquelmechile.clipoteca.core
import kotlin.math.*

/** Mono BS.1770 K-weighted gated integration. True peak is a 4x windowed-sinc estimate. */
object Loudness {
    private class Biquad(val b0:Double,val b1:Double,val b2:Double,val a1:Double,val a2:Double) {
        var x1=0.0; var x2=0.0; var y1=0.0; var y2=0.0
        fun step(x:Double):Double {
            val y=b0*x+b1*x1+b2*x2-a1*y1-a2*y2
            x2=x1;x1=x;y2=y1;y1=y;return y
        }
    }
    private fun shelf(rate:Int):Biquad {
        val k=tan(PI*1681.974450955533/rate);val q=0.7071752369554196
        val vh=10.0.pow(3.999843853973347/20); val vb=vh.pow(0.4996667741545416)
        val a=1+k/q+k*k
        return Biquad((vh+vb*k/q+k*k)/a,2*(k*k-vh)/a,(vh-vb*k/q+k*k)/a,2*(k*k-1)/a,(1-k/q+k*k)/a)
    }
    private fun highpass(rate:Int):Biquad {
        val k=tan(PI*38.13547087602444/rate); val q=0.5003270373238773; val a=1+k/q+k*k
        return Biquad(1.0,-2.0,1.0,2*(k*k-1)/a,(1-k/q+k*k)/a)
    }
    private fun lu(power:Double)=if(power>0) -0.691+10*log10(power) else Double.NEGATIVE_INFINITY
    fun integrated(pcm:Pcm):Double {
        require(pcm.rate>=8000 && pcm.samples.all { it.isFinite() })
        val block=(pcm.rate*0.4).roundToInt();val hop=(pcm.rate*0.1).roundToInt()
        if(pcm.samples.size<block) return Double.NEGATIVE_INFINITY
        val s=shelf(pcm.rate);val h=highpass(pcm.rate)
        val sums=DoubleArray(pcm.samples.size+1)
        pcm.samples.forEachIndexed { i,x -> val y=h.step(s.step(x.toDouble()));sums[i+1]=sums[i]+y*y }
        val powers=(0..pcm.samples.size-block step hop).map { (sums[it+block]-sums[it])/block }.filter { lu(it)>=-70 }
        if(powers.isEmpty()) return Double.NEGATIVE_INFINITY
        val gate=lu(powers.average())-10
        return lu(powers.filter { lu(it)>=gate }.average())
    }
    private val kernels=(1..3).map { phase -> DoubleArray(24) { i ->
        val x=i-11-phase/4.0
        val sinc=if(x==0.0)1.0 else sin(PI*x)/(PI*x)
        sinc*(0.5+0.5*cos(PI*x/12))
    }.let { k -> val sum=k.sum(); k.map { it/sum }.toDoubleArray() } }
    fun peak(samples:FloatArray):Double {
        var peak=0.0
        for(i in samples.indices) {
            peak=max(peak,abs(samples[i].toDouble()))
            for(k in kernels) {
                var y=0.0
                for(j in k.indices) { val pos=i+j-11; if(pos in samples.indices)y+=samples[pos]*k[j] }
                peak=max(peak,abs(y))
            }
        }
        return peak
    }
    fun normalize(pcm:Pcm,target:Double = -14.0,ceiling:Double = -1.0):Pcm {
        val l=integrated(pcm)
        if(!l.isFinite())return pcm
        val p=peak(pcm.samples)
        val gain=min(10.0.pow((target-l)/20),if(p>0)10.0.pow(ceiling/20)/p else 1.0)
        return Pcm(FloatArray(pcm.samples.size){(pcm.samples[it]*gain).toFloat()},pcm.rate)
    }
}
