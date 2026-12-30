package app.flatline

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlin.math.*

/**
 * A small character predictor. Fixed int8 recurrent reservoir and a nearest-centroid
 * readout fitted to the same original instrument text on every run. No downloads.
 */
internal class CaptionModel {
    private val alphabet=" abcdefghijklmnopqrstuvwxyz0123456789."
    private val rng=java.util.Random(84)
    private val dim=96
    private val drive=Array(alphabet.length){ ByteArray(dim).also(rng::nextBytes) }
    private val weights=Array(dim) { ByteArray(dim) { (rng.nextInt(15)-7).toByte() } }
    private val centers=Array(alphabet.length){ IntArray(dim) }
    private val counts=IntArray(alphabet.length)
    private var state=IntArray(dim)
    private var next=IntArray(dim)

    private fun step(c: Int) {
        for(i in 0 until dim) {
            var sum=0
            val row=weights[i]
            for(j in 0 until dim) sum+=row[j]*state[j]
            next[i]=(drive[c][i].toInt()+sum/64).coerceIn(-127,127)
        }
        val tmp=state
        state=next
        next=tmp
    }

    init {
        val corpus=buildString {
            repeat(60) { i ->
                append("flatline phase $i. battery ${100-i} percent. ")
                append(if (i%2==0) "cooling before next loop. " else "running graphics trial. ")
            }
        }
        for(i in 1 until corpus.length) {
            step(alphabet.indexOf(corpus[i-1]))
            val label=alphabet.indexOf(corpus[i])
            counts[label]++
            for(j in 0 until dim) centers[label][j]+=state[j]
        }
        for(i in centers.indices) for(j in 0 until dim) centers[i][j]/=max(1,counts[i])
        state.fill(0)
    }

    fun predict(c:Char):Char {
        step(alphabet.indexOf(c).coerceAtLeast(0))
        var best=Int.MAX_VALUE
        var token=0
        for(i in centers.indices) if(counts[i]>0) {
            var d=0
            for(j in 0 until dim) {
                val delta=centers[i][j]-state[j]
                d+=delta*delta
            }
            if(d<best){ best=d; token=i }
        }
        return alphabet[token]
    }
}

/** Locate one symbol in a noisy 32x32 grayscale tile using four signed 9x9 filters. */
internal object SymbolDetector {
    private val kernels=Array(4) { k -> IntArray(81) { p ->
        val x=p%9-4
        val y=p/9-4
        val ink=when(k) {
            0 -> abs(x)==abs(y)
            1 -> x==0 || y==0
            2 -> max(abs(x),abs(y))==4
            else -> abs(x)+abs(y)==4
        }
        if(ink) 1 else -1
    } }

    fun tile(k:Int,x:Int,y:Int,seed:Long):IntArray {
        val rng=java.util.Random(seed)
        val image=IntArray(1024){rng.nextInt(25)-12}
        for(i in 0..80) image[(y+i/9)*32+x+i%9]+=kernels[k][i]*100
        return image
    }

    fun locate(image:IntArray):Triple<Int,Int,Int> {
        var best=Int.MIN_VALUE
        var result=Triple(-1,0,0)
        for(k in kernels.indices) for(y in 0..23) for(x in 0..23) {
            var sum=0
            for(j in 0..8) for(i in 0..8) sum+=image[(y+j)*32+x+i]*kernels[k][j*9+i]
            if(sum>best){ best=sum; result=Triple(k,x,y) }
        }
        return result
    }
}

internal suspend fun inferenceReport(): String {
    val model=CaptionModel()
    val start=System.nanoTime()
    var c=model.predict('f')
    val first=System.nanoTime()
    var checksum=0
    repeat(4096) {
        if(it%128==0) currentCoroutineContext().ensureActive()
        c=model.predict(c)
        checksum=(checksum*31+c.code) and 65535
    }
    val end=System.nanoTime()
    val images=List(96){SymbolDetector.tile(it%4,it%24,it*7%24,it.toLong())}
    val t=System.nanoTime()
    var correct=0
    images.forEachIndexed { i,img ->
        currentCoroutineContext().ensureActive()
        if(SymbolDetector.locate(img)==Triple(i%4,i%24,i*7%24)) correct++
    }
    val elapsed=System.nanoTime()-t
    return "First character %.3f ms  /  %.0f chars/s  /  trace %04x\n%.1f tiles/s  /  %d of 96 located".format(
        (first-start)/1e6,4096e9/(end-first),checksum,96e9/elapsed,correct)
}

@Composable internal fun InferenceTools(act:MainActivity) {
    var open by remember {mutableStateOf(false)}
    Toggle("Offline inference lab",open) {open=it}
    if(!open)return
    val scope=rememberCoroutineScope()
    var result by remember {mutableStateOf("")}
    var busy by remember {mutableStateOf(false)}
    Panel {
        Heading("CPU  /  single worker")
        Note("Tiny int8 character predictor and synthetic symbol detection. Excludes fitting and image generation. These short tests do not predict large language model speed.")
        OutlinedButton({
            busy=true
            scope.launch {
                try {
                    result=withContext(Dispatchers.Default) {
                        val probe=Probe(act)
                        val before=probe.sample(0,true,false)
                        if(before.batC>=40 || before.thermal>=2) return@withContext "Let the phone cool before testing."
                        val report=inferenceReport()
                        val after=probe.sample(0,true,false)
                        report+"\nBattery ${before.batC} to ${after.batC} °C"
                    }
                } finally { busy=false }
            }
        },enabled=!busy){Text(if(busy) "Running" else "Run local models")}
        if(result.isNotBlank()) Note(result)
    }
}
