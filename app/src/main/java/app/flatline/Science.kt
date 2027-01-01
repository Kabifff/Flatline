package app.flatline

import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.*

internal val sciencePhases = setOf(Phase.TOMOGRAPHY, Phase.GRAVITY)
internal val Config.science get() = phases.any { it in sciencePhases }
internal val Config.scienceOnly get() = science && phases.all { it in sciencePhases }

internal fun scienceAllowed(cfg:Config,s:Sample) =
    (!cfg.requirePower || s.plugged) && (s.level>15 || s.plugged) && s.batC>0 &&
        s.batC<minOf(45,cfg.pauseAt) && s.thermal<android.os.PowerManager.THERMAL_STATUS_SEVERE

internal object Science {
    const val SIDE = 96
    private const val VIEWS = 144
    private const val BINS = 160
    private val cosine = DoubleArray(VIEWS) { cos(it*PI/VIEWS) }
    private val sine = DoubleArray(VIEWS) { sin(it*PI/VIEWS) }

    // Synthetic cross-section. Each disc has an analytic parallel-beam line integral.
    private val projections by lazy {
        val discs = arrayOf(doubleArrayOf(0.0,0.0,40.0,1.0), doubleArrayOf(-15.0,-6.0,12.0,-.7),
            doubleArrayOf(15.0,-6.0,12.0,-.7), doubleArrayOf(0.0,20.0,6.0,1.0))
        Array(VIEWS) { v -> DoubleArray(BINS) { bin ->
            discs.sumOf { (x,y,r,d) ->
                val offset=bin-BINS/2-x*cosine[v]-y*sine[v]
                2*d*sqrt(max(0.0,r*r-offset*offset))
            }
        } }
    }
    private val ramp=DoubleArray(BINS) { k -> when {
        k==0 -> .25
        k%2==0 -> 0.0
        else -> -1.0/(PI*PI*k*k)
    } }

    class Slice {
        val pixels=DoubleArray(SIDE*SIDE)
        private val filtered=DoubleArray(BINS)
        fun reconstruct(stop:()->Boolean):Boolean {
            pixels.fill(0.0)
            for(v in 0 until VIEWS) {
                if(v%4==0 && stop()) return false
                val ray=projections[v]
                for(i in 0 until BINS) {
                    var sum=.25*ray[i]
                    for(j in (1-i%2) until BINS step 2) sum+=ray[j]*ramp[abs(i-j)]
                    filtered[i]=sum
                }
                for(y in 0 until SIDE) {
                    val offset=BINS/2+(y-SIDE/2)*sine[v]
                    for(x in 0 until SIDE) {
                        val t=offset+(x-SIDE/2)*cosine[v]
                        val i=t.toInt()
                        pixels[y*SIDE+x]+=filtered[i]+(t-i)*(filtered[i+1]-filtered[i])
                    }
                }
            }
            for(i in pixels.indices) pixels[i]*=PI/VIEWS
            return true
        }
        fun valid()=pixels[48*SIDE+48] in .9..1.1 && pixels[42*SIDE+33] in .2.. .4 &&
            pixels[68*SIDE+48] in 1.8..2.2 && abs(pixels[0])<.1
    }

    // One softened Newtonian force field evaluation on a fixed two-arm spiral.
    class Gravity {
        private val x=DoubleArray(512){sqrt(it+1.0)*cos(it*.097+it%2*PI)}
        private val y=DoubleArray(512){sqrt(it+1.0)*sin(it*.097+it%2*PI)}
        val force=DoubleArray(x.size*2)
        fun evaluate(stop:()->Boolean):Boolean {
            for(i in x.indices) {
                if(i%32==0 && stop())return false
                var ax=0.0
                var ay=0.0
                for(j in x.indices) {
                    val dx=x[j]-x[i]
                    val dy=y[j]-y[i]
                    val r2=dx*dx+dy*dy+.04
                    val inv=1/(r2*sqrt(r2))
                    ax+=dx*inv
                    ay+=dy*inv
                }
                force[2*i]=ax
                force[2*i+1]=ay
            }
            return true
        }
        fun valid():Boolean {
            var xSum=0.0
            var ySum=0.0
            for(i in x.indices) {
                xSum+=force[i*2]
                ySum+=force[i*2+1]
            }
            return force.any { abs(it)>.1 } && abs(xSum)<1e-6 && abs(ySum)<1e-6
        }
    }

    data class Reading(val units:Long,val seconds:Double,val workers:Int)
    fun measure(phase:Phase,threads:Int,ms:Int,stop:()->Boolean,report:(Long)->Unit):Reading? {
        require(phase in sciencePhases && ms>0)
        val workers=threads.coerceIn(1,Runtime.getRuntime().availableProcessors().coerceIn(1,64))
        if(phase==Phase.TOMOGRAPHY) projections
        val pool=Executors.newFixedThreadPool(workers)
        val total=AtomicLong()
        val start=CountDownLatch(1)
        val ready=CountDownLatch(workers)
        var deadline=0L
        try {
            val jobs=List(workers) {
                pool.submit(Callable {
                    val ct=if(phase==Phase.TOMOGRAPHY) Slice() else null
                    val gravity=if(ct==null) Gravity() else null
                    ready.countDown()
                    start.await()
                    val halted={stop() || Thread.currentThread().isInterrupted || System.nanoTime()>=deadline}
                    while(!halted()) {
                        if(ct!=null) {
                            if(!ct.reconstruct(halted))break
                            check(ct.valid()){"Reconstruction check failed"}
                        } else {
                            if(!gravity!!.evaluate(halted))break
                            check(gravity.valid()){"Force balance check failed"}
                        }
                        total.incrementAndGet()
                    }
                    Unit
                })
            }
            check(ready.await(10,TimeUnit.SECONDS))
            val began=System.nanoTime()
            deadline=began+ms*1_000_000L
            start.countDown()
            while(jobs.any { !it.isDone }) {
                if(stop())return null
                report(total.get())
                Thread.sleep(100)
            }
            jobs.forEach { it.get() }
            if(stop())return null
            return Reading(total.get(),ms/1000.0,workers)
        } finally {
            pool.shutdownNow()
            pool.awaitTermination(10,TimeUnit.SECONDS)
        }
    }
}
