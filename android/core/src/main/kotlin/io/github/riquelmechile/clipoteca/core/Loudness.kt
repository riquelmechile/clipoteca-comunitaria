package io.github.riquelmechile.clipoteca.core
import kotlin.math.*
import java.io.*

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
    /** Raw big-endian float PCM, bounded working memory for app videos. */
    data class FileLevel(val lufs: Double, val peak: Double, val scale: Double = 1.0)

    fun measureFile(
        file: File,
        rate: Int,
        truePeak: Boolean = true,
        check: () -> Unit = {}
    ): FileLevel {
        require(rate >= 8000 && file.length() % 4L == 0L)
        require(file.length() / 4 <= rate * AppVideo.MAX_SECONDS.toLong() + rate)
        val block = (rate * 0.4).roundToInt()
        val hop = (rate * 0.1).roundToInt()
        val ring = DoubleArray(block)
        val powers = DoubleArray((file.length() / 4 / hop + 1).toInt())
        var count = 0
        var sum = 0.0
        var index = 0
        var maxPeak = 0.0
        val s = shelf(rate)
        val h = highpass(rate)
        DataInputStream(file.inputStream().buffered()).use { input ->
            fun chunk(): FloatArray {
                val remaining = file.length() / 4 - index
                return FloatArray(min(4096L, remaining).toInt()) { input.readFloat() }
            }
            var previous = FloatArray(0)
            var current = chunk()
            while (current.isNotEmpty()) {
                check()
                for (x in current) {
                    require(x.isFinite())
                    val y = h.step(s.step(x.toDouble()))
                    val p = y * y
                    val slot = index % block
                    sum += p - ring[slot]
                    ring[slot] = p
                    index++
                    if (index >= block && (index - block) % hop == 0 && lu(sum / block) >= -70) {
                        powers[count++] = sum / block
                    }
                }
                val next = chunk()
                if (truePeak) {
                    // Include adjacent samples so the sinc estimator sees block boundaries.
                    maxPeak = max(maxPeak, peak(previous + current + next.take(24).toFloatArray()))
                    previous = current.takeLast(24).toFloatArray()
                }
                current = next
            }
        }
        if (count == 0) return FileLevel(Double.NEGATIVE_INFINITY, maxPeak)
        val absolute = powers.take(count)
        val gate = lu(absolute.average()) - 10
        return FileLevel(lu(absolute.filter { lu(it) >= gate }.average()), maxPeak)
    }

    /**
     * Limiter with one block (5 ms) of lookahead: the gain glides down before a peak and
     * recovers with a 50 ms release, never in steps. Gain and limiter threshold are corrected
     * over a few passes until the target is met.
     * The final sinc scan supplies a conservative correction for intersample peaks.
     * The caller applies scale while encoding the WAV, without another float buffer.
     */
    private const val PASSES = 6
    private const val OVERDRIVE_DB = 4.0

    fun normalizeFile(
        source: File,
        destination: File,
        rate: Int,
        target: Double = -14.0,
        ceiling: Double = -1.0,
        check: () -> Unit = {}
    ): FileLevel {
        val inputLevel = measureFile(source, rate, false, check).lufs
        val limit = 10.0.pow(ceiling / 20)
        var gain = if (inputLevel.isFinite()) 10.0.pow((target - inputLevel) / 20) else 1.0
        // The limiter works on sample peaks; it is aimed lower when intersample peaks pass the ceiling.
        var threshold = limit
        // Past this the limiter flattens the programme instead of making it louder.
        val most = gain * 10.0.pow(OVERDRIVE_DB / 20)
        var previousGainDb = Double.NaN
        var previousLufs = Double.NaN
        val block = (rate * 0.005).roundToInt().coerceAtLeast(1)
        val release = exp(-1.0 / (rate * 0.05))
        var result = FileLevel(Double.NEGATIVE_INFINITY, 0.0)
        repeat(PASSES) { pass ->
            DataInputStream(source.inputStream().buffered()).use { input ->
                DataOutputStream(destination.outputStream().buffered()).use { output ->
                    var remaining = source.length() / 4
                    fun read(): FloatArray {
                        val n = min(block.toLong(), remaining).toInt()
                        remaining -= n
                        return FloatArray(n) { input.readFloat() }
                    }
                    var current = read()
                    var next = read()
                    var envelope = 1.0
                    fun allowed(samples: FloatArray): Double {
                        val maximum = samples.maxOfOrNull { abs(it.toDouble()) } ?: 0.0
                        return if (maximum > 0) min(1.0, threshold / (gain * maximum)) else 1.0
                    }
                    var now = allowed(current)
                    while (current.isNotEmpty()) {
                        check()
                        val later = allowed(next)
                        val start = envelope
                        val cap = min(now, later)
                        for ((i, x) in current.withIndex()) {
                            envelope = if (later < start) {
                                // The next block needs less gain: glide there over this one, with no step.
                                min(now, start + (later - start) * (i + 1) / current.size)
                            } else {
                                min(cap, 1.0 + (envelope - 1.0) * release)
                            }
                            output.writeFloat((x * gain * envelope).toFloat())
                        }
                        now = later
                        current = next
                        next = read()
                    }
                }
            }
            val measured = measureFile(destination, rate, true, check)
            val scale = if (measured.peak > limit) limit / measured.peak else 1.0
            result = FileLevel(measured.lufs + 20 * log10(scale), measured.peak * scale, scale)
            val error = target - result.lufs
            if (!result.lufs.isFinite() || abs(error) <= 0.3 || pass == PASSES - 1) return result
            if (scale < 1.0) threshold *= scale
            // Once the limiter works, each dB of gain buys less than a dB of loudness: step by what it bought.
            val gainDb = 20 * log10(gain)
            val bought = if (previousLufs.isFinite() && abs(gainDb - previousGainDb) > 0.05) {
                ((result.lufs - previousLufs) / (gainDb - previousGainDb)).coerceIn(0.25, 1.0)
            } else 1.0
            previousGainDb = gainDb
            previousLufs = result.lufs
            val next = min(gain * 10.0.pow((error / bought).coerceIn(-6.0, 6.0) / 20), most)
            // Nothing left to correct without crushing the peaks further: keep what there is.
            if (next == gain && scale >= 1.0) return result
            gain = next
        }
        return result
    }

    fun normalize(pcm:Pcm,target:Double = -14.0,ceiling:Double = -1.0):Pcm {
        val l=integrated(pcm)
        if(!l.isFinite())return pcm
        val p=peak(pcm.samples)
        val gain=min(10.0.pow((target-l)/20),if(p>0)10.0.pow(ceiling/20)/p else 1.0)
        return Pcm(FloatArray(pcm.samples.size){(pcm.samples[it]*gain).toFloat()},pcm.rate)
    }
}
