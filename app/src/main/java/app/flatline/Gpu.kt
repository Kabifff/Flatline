package app.flatline

import android.content.Context
import android.opengl.GLES31.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

/**
 * GPU tests. Frames are drawn off-screen at a fixed resolution and finished with a fence, so the frame rate is
 * neither capped by the display's refresh rate nor changed by the phone's screen resolution.
 */
object Gpu {
    enum class Job { IDLE, SCENE, COMPUTE, GAME }

    // The renderer can finish a frame after the service has started the next phase.
    // Each invocation owns its samples, even for consecutive runs of the same job.
    internal class Phase(val job: Job, val height: Int, val width: Int = height * 16 / 9, val neon: Boolean = false, val scene: Int = 0, val cap: Int = 60) {
        private val samples = ArrayList<Double>()
        private var window = 0.0
        private var count = 0
        @Volatile var lastFps = 0.0
            private set
        private var closed = false
        @Volatile var failure: String? = null
            private set

        @Synchronized fun record(value: Double) {
            if (closed || !value.isFinite() || value <= 0) return
            samples.add(value)
            if (job == Job.COMPUTE) return
            window += value
            count++
            if (window >= .5) {
                lastFps = count / window
                window = 0.0
                count = 0
            }
        }
        @Synchronized fun fail(reason: String) {
            if (!closed) failure = reason
        }
        @Synchronized fun finish(): List<Double> {
            closed = true
            return if (failure == null) samples.toList() else emptyList()
        }
    }
    @Volatile internal var active: Phase? = null
        private set
    @Volatile var renderHeight = 1440
    @Volatile var info = ""
    @Volatile var error: String? = null
    @Volatile var computeError: String? = null
    /** Set while a surface exists and the app is on screen. */
    @Volatile var view: GLSurfaceView? = null
    @Volatile var compileMs = 0L
    fun start(j: Job, width: Int, neon: Boolean, scene: Int = 0, cap: Int = 60): Boolean {
        val v = view ?: return false
        active = Phase(j, renderHeight, width, neon || scene > 0, scene, cap)
        v.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        return true
    }
    fun stop(): List<Double> {
        val phase = active ?: return emptyList()
        active = null
        view?.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        return phase.finish()
    }

    /** Frame rate including waiting, for the capped game test. */
    fun paced(times: List<Double>, cap: Int = 60): Double? = times.drop(times.size / 20).takeIf { it.size >= 3 }?.let { minOf(if(cap==0) Double.MAX_VALUE else cap.toDouble(), it.size / it.sum()) }

    /** Average fps, and the fps of the slowest 1% of frames. The first tenth is warm-up. */
    fun fps(times: List<Double>): Pair<Double, Double>? {
        val t = times.drop(times.size / 10); if (t.size < 3) return null
        val slow = t.sortedDescending().take(maxOf(1, t.size / 100))
        return t.size / t.sum() to 1 / slow.average()
    }
}

class StressSurface(ctx: Context) : GLSurfaceView(ctx) {
    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        setRenderer(StressRenderer())
        renderMode = RENDERMODE_WHEN_DIRTY
    }
}

private class StressRenderer : GLSurfaceView.Renderer {
    private var mesh = 0; private var march = 0; private var post = 0; private var comp = 0
    private var fbo = 0; private var tex = 0; private var depth = 0; private var fboH = 0
    private var vao = 0; private var emptyVao = 0; private var indexCount = 0; private var ssbo = 0
    private var sw = 1; private var sh = 1; private var frame = 0; private var ok = false; private var computeOk = false

    override fun onSurfaceCreated(gl: GL10?, c: EGLConfig?) {
        Gpu.compileMs = 0
        skyline = 0
        ok = false
        previous = null
        fbo = 0; tex = 0; depth = 0
        try {
            Gpu.info = "${glGetString(GL_RENDERER)} · ${glGetString(GL_VERSION)}"
            mesh = program(GL_VERTEX_SHADER to MESH_VS, GL_FRAGMENT_SHADER to MESH_FS)
            march = program(GL_VERTEX_SHADER to FULL_VS, GL_FRAGMENT_SHADER to MARCH_FS)
            post = program(GL_VERTEX_SHADER to FULL_VS, GL_FRAGMENT_SHADER to POST_FS)
            buildTorus(); fboH = 0
            emptyVao = gen { glGenVertexArrays(1, it, 0) }
            ok = true; Gpu.error = null
        } catch (e: RuntimeException) { Gpu.error = e.message; Log.e("Flatline", "3D setup failed", e) }
        // Compute needs OpenGL ES 3.1. Without it the 3D tests must still run.
        try {
            computeOk = false; comp = program(GL_COMPUTE_SHADER to COMPUTE)
            ssbo = gen { glGenBuffers(1, it, 0) }
            glBindBuffer(GL_SHADER_STORAGE_BUFFER, ssbo)
            glBufferData(GL_SHADER_STORAGE_BUFFER, COMP_ITEMS * 16, null, GL_DYNAMIC_COPY)
            computeOk = true; Gpu.computeError = null
        } catch (e: RuntimeException) { Gpu.computeError = e.message; Log.w("Flatline", "GPU compute is not available", e) }
        repeat(8) { glGetError() } // errors from the failed probe must not be blamed on the 3D test
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { sw = w; sh = h }

    override fun onDrawFrame(gl: GL10?) {
        val phase = Gpu.active
        if (phase == null || phase.failure != null || !(if (phase.job == Gpu.Job.COMPUTE) computeOk else ok)) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glClearColor(0f, 0f, 0f, 1f)
            glClear(GL_COLOR_BUFFER_BIT)
            return
        }
        val job = phase.job
        if (previous !== phase) {
            previous = phase
            if (phase.neon && lastScene != phase.scene) {
                if (skyline != 0) glDeleteProgram(skyline)
                skyline = 0
                lastScene = phase.scene
            }
            if (phase.neon && skyline == 0 && job != Gpu.Job.COMPUTE) {
                try { skyline = program(GL_VERTEX_SHADER to FULL_VS, GL_FRAGMENT_SHADER to (if (phase.scene == 0) SKYLINE else studioShader(phase.scene))) }
                catch (e: Exception) { phase.fail(e.message ?: "Shader unavailable"); return }
            }
            frame = 0
            lastGame = 0
            if (job == Gpu.Job.COMPUTE) {
                // The shader reads its previous output. Define the first input on every run.
                glBindBuffer(GL_SHADER_STORAGE_BUFFER, ssbo)
                glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, COMP_ITEMS * 16, ByteBuffer.allocateDirect(COMP_ITEMS * 16))
            }
        }
        if (job == Gpu.Job.GAME) { game(phase); return }
        val t0 = System.nanoTime()
        do {
            val a = System.nanoTime()
            if (job == Gpu.Job.SCENE) scene(phase) else compute()
            if (!fence(phase)) return
            val s = (System.nanoTime() - a) / 1e9
            phase.record(if (job == Gpu.Job.SCENE) s else COMP_FLOP / s / 1e9)
        } while (System.nanoTime() - t0 < 40_000_000L && Gpu.active === phase)
        present(job)
        checkGl(phase)
    }

    private var lastGame = 0L
    private var previous: Gpu.Phase? = null
    /** One frame every 1/60 s, like a game with a frame cap. */
    private fun game(phase: Gpu.Phase) {
        // Aim slightly early and let vsync do the final alignment.
        if (lastGame != 0L && phase.cap > 0) { val wait = lastGame + (if (phase.cap == 60) 15_500_000L else 1_000_000_000L / phase.cap - 1_000_000L) - System.nanoTime(); if (wait > 1_000_000L) Thread.sleep(wait / 1_000_000L, (wait % 1_000_000L).toInt()) }
        val start = System.nanoTime()
        scene(phase)
        if (!fence(phase)) return
        present(phase.job)
        if (!checkGl(phase)) return
        if (lastGame != 0L) phase.record((start - lastGame) / 1e9)
        lastGame = start
    }

    private fun checkGl(phase: Gpu.Phase): Boolean {
        val error = glGetError()
        if (error == GL_NO_ERROR) return true
        phase.fail("GL error 0x${error.toString(16)}")
        return false
    }

    private fun fence(phase: Gpu.Phase): Boolean {
        val sync = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
        val status = if (sync == 0L) GL_WAIT_FAILED else try {
            glClientWaitSync(sync, GL_SYNC_FLUSH_COMMANDS_BIT, 5_000_000_000L)
        } finally {
            glDeleteSync(sync)
        }
        if (!checkGl(phase)) return false
        if (status == GL_ALREADY_SIGNALED || status == GL_CONDITION_SATISFIED) return true
        phase.fail(if (status == GL_TIMEOUT_EXPIRED) "GPU timeout" else "GPU wait failed")
        return false
    }

    private var lastScene = -1
    private var skyline = 0
    private var fboW = 0
    private fun scene(phase: Gpu.Phase) {
        val h = phase.height
        val w = phase.width
        if (fboH != h || fboW != w) { buildTarget(w, h); fboW = w }
        val march = if (phase.neon) skyline else this.march
        val t = (frame++ % 3600) / 60f
        glBindFramebuffer(GL_FRAMEBUFFER, fbo); glViewport(0, 0, w, h)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        // Pixel-heavy pass: ray-marched fractal with soft shadows and ambient occlusion.
        glDisable(GL_DEPTH_TEST); glUseProgram(march); glBindVertexArray(emptyVao)
        glUniform2f(glGetUniformLocation(march, "res"), w.toFloat(), h.toFloat()); glUniform1f(glGetUniformLocation(march, "t"), t)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        // Geometry-heavy pass: 600 instances x 4,608 triangles = 2.8 million triangles.
        glEnable(GL_DEPTH_TEST); glUseProgram(mesh); glBindVertexArray(vao)
        val p = FloatArray(16); val v = FloatArray(16); val m = FloatArray(16)
        Matrix.perspectiveM(p, 0, 55f, w.toFloat() / h, .1f, 100f); Matrix.setLookAtM(v, 0, 14 * sin(t * .3f), 5f, 14 * cos(t * .3f), 0f, 0f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(m, 0, p, 0, v, 0)
        glUniformMatrix4fv(glGetUniformLocation(mesh, "vp"), 1, false, m, 0); glUniform1f(glGetUniformLocation(mesh, "t"), t)
        glDrawElementsInstanced(GL_TRIANGLES, indexCount, GL_UNSIGNED_SHORT, 0, 600)
    }

    private fun compute() {
        glUseProgram(comp); glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, ssbo)
        glDispatchCompute(COMP_ITEMS / 128, 1, 1); glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT)
    }

    private fun present(job: Gpu.Job) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0); glViewport(0, 0, sw, sh); glDisable(GL_DEPTH_TEST); glClear(GL_COLOR_BUFFER_BIT)
        if ((job != Gpu.Job.SCENE && job != Gpu.Job.GAME) || tex == 0) return
        glUseProgram(post); glBindVertexArray(emptyVao); glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, tex)
        glUniform1f(glGetUniformLocation(post, "aspect"), sw.toFloat() / sh * fboH / fboW)
        glDrawArrays(GL_TRIANGLES, 0, 3)
    }

    private fun buildTarget(w: Int, h: Int) {
        if (fbo != 0) { glDeleteFramebuffers(1, intArrayOf(fbo), 0); glDeleteTextures(1, intArrayOf(tex), 0); glDeleteRenderbuffers(1, intArrayOf(depth), 0) }
        tex = gen { glGenTextures(1, it, 0) }; glBindTexture(GL_TEXTURE_2D, tex); glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        depth = gen { glGenRenderbuffers(1, it, 0) }; glBindRenderbuffer(GL_RENDERBUFFER, depth); glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, w, h)
        fbo = gen { glGenFramebuffers(1, it, 0) }; glBindFramebuffer(GL_FRAMEBUFFER, fbo)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0); glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depth)
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) Gpu.error = "Off-screen target ${w}x$h is not supported"
        fboH = h
    }

    private fun buildTorus() {
        val a = 96; val b = 24; val f = FloatArray(a * b * 6); var i = 0
        for (u in 0 until a) for (v in 0 until b) {
            val p = u * 2 * Math.PI / a; val q = v * 2 * Math.PI / b
            val nx = cos(p) * cos(q); val ny = sin(q); val nz = sin(p) * cos(q)
            for (x in doubleArrayOf(cos(p) + .35 * nx, .35 * ny, sin(p) + .35 * nz, nx, ny, nz)) f[i++] = x.toFloat()
        }
        val ix = ShortArray(a * b * 6); i = 0
        for (u in 0 until a) for (v in 0 until b) {
            val p = u * b + v; val q = (u + 1) % a * b + v; val r = u * b + (v + 1) % b; val s = (u + 1) % a * b + (v + 1) % b
            for (x in intArrayOf(p, r, q, q, r, s)) ix[i++] = x.toShort()
        }
        indexCount = ix.size
        vao = gen { glGenVertexArrays(1, it, 0) }; glBindVertexArray(vao)
        glBindBuffer(GL_ARRAY_BUFFER, gen { glGenBuffers(1, it, 0) })
        glBufferData(GL_ARRAY_BUFFER, f.size * 4, ByteBuffer.allocateDirect(f.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(f).position(0), GL_STATIC_DRAW)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, gen { glGenBuffers(1, it, 0) })
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, ix.size * 2, ByteBuffer.allocateDirect(ix.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().put(ix).position(0), GL_STATIC_DRAW)
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, 24, 0)
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 3, GL_FLOAT, false, 24, 12)
        glBindVertexArray(0)
    }

    private fun gen(f: (IntArray) -> Unit) = IntArray(1).also(f)[0]

    private fun program(vararg stages: Pair<Int, String>): Int {
        val began = System.nanoTime()
        val p = glCreateProgram(); val st = IntArray(1)
        for ((type, src) in stages) {
            val s = glCreateShader(type); glShaderSource(s, src); glCompileShader(s); glGetShaderiv(s, GL_COMPILE_STATUS, st, 0)
            check(st[0] != 0) { "Shader failed: ${glGetShaderInfoLog(s)}" }; glAttachShader(p, s); glDeleteShader(s)
        }
        glLinkProgram(p); glGetProgramiv(p, GL_LINK_STATUS, st, 0); check(st[0] != 0) { "Link failed: ${glGetProgramInfoLog(p)}" }
        Gpu.compileMs += (System.nanoTime() - began) / 1_000_000
        return p
    }

    private companion object {
        const val COMP_ITEMS = 65536
        // 2048 iterations x two vec4 multiply-adds (8 FLOP each) per item.
        const val COMP_FLOP = COMP_ITEMS * 2048.0 * 16
        const val COMPUTE = """#version 310 es
layout(local_size_x=128) in; layout(std430,binding=0) buffer B{ vec4 d[]; };
void main(){ vec4 a=d[gl_GlobalInvocationID.x]+vec4(gl_GlobalInvocationID.x&255u)*.001, b=a.yzwx+.1;
 for(int i=0;i<2048;i++){ a=a*b+.013; b=b*-.37+a; a=fract(a); } d[gl_GlobalInvocationID.x]=fract(a+b); }"""
        const val FULL_VS = """#version 300 es
out vec2 uv; void main(){ uv=vec2(gl_VertexID&1,gl_VertexID>>1)*2.; gl_Position=vec4(uv*2.-1.,0,1); }"""
        const val POST_FS = """#version 300 es
precision highp float; in vec2 uv; out vec4 o; uniform sampler2D s; uniform float aspect;
void main(){ vec2 p=uv-.5; if(aspect<1.) p.x*=aspect; else p.y/=aspect; o=vec4(texture(s,p+.5).rgb,1); }"""
        const val MESH_VS = """#version 300 es
layout(location=0) in vec3 p; layout(location=1) in vec3 n; uniform mat4 vp; uniform float t; out vec3 N,W; flat out float id;
void main(){ float i=float(gl_InstanceID), a=i*2.39996+t*.1, r=1.5+sqrt(i)*.45, s=t+i; id=i;
 mat3 R=mat3(cos(s),sin(s),0,-sin(s),cos(s),0,0,0,1)*mat3(1,0,0,0,cos(s*.7),sin(s*.7),0,-sin(s*.7),cos(s*.7));
 W=R*p*.28+vec3(cos(a)*r,sin(i*.7+t)*1.6,sin(a)*r); N=R*n; gl_Position=vp*vec4(W,1); }"""
        const val MESH_FS = """#version 300 es
precision highp float; in vec3 N,W; flat in float id; out vec4 o;
void main(){ vec3 n=normalize(N), c=mix(vec3(.98,.7,.08),vec3(.2,.5,.9),fract(id*.618)), s=vec3(.02);
 for(int i=0;i<8;i++){ float a=float(i)*.785; vec3 l=vec3(cos(a)*8.,4.,sin(a)*8.)-W; float d=length(l); l/=d; vec3 h=normalize(l+normalize(-W));
  s+=(c*max(dot(n,l),0.)+pow(max(dot(n,h),0.),48.))*9./(d*d+4.); } o=vec4(s/(1.+s),1); }"""
        // Night Drive: an infinite illuminated causeway through mirrored towers.
        const val SKYLINE = """#version 300 es
precision highp float;
in vec2 uv; out vec4 o; uniform vec2 res; uniform float t;
void main(){
 vec2 p=(uv-.5)*vec2(res.x/res.y,1.);
 vec3 ice=vec3(.01,.94,1.), pink=vec3(1.,.025,.42);
 float y=p.y-.03, depth=1./max(abs(y),.001);
 vec2 road=vec2(p.x*depth,depth+t*2.);
 vec2 grid=abs(fract(road*.6)-.5)/max(fwidth(road*.6),vec2(.001));
 float d=length(p-vec2(.0,.16));
 vec3 col=mix(vec3(.024,.008,.13),pink,.48*exp(-d*5.));
 if(d<.13 && (p.y>.16 || fract(y*92.)>.35)) col=mix(pink,vec3(1.,.76,.1),smoothstep(.03,.29,p.y));
 if(y<0.) col+=mix(ice,pink,abs(sin(t*.3)))*exp(-min(grid.x,grid.y))*min(1.,abs(y)*10.);
 for(int i=0;i<22;i++){
   float z=mod(float(i)-t*1.5,22.)+1.;
   vec2 q=vec2(abs(p.x),y)*z-vec2(1.6+.45*sin(float(i)*12.),.3);
   vec2 b=abs(q)-vec2(.23,.55+.35*cos(float(i)*4.));
   float edge=max(b.x,b.y);
   if(edge<0.) col*=.28;
   col+=mix(ice,pink,step(.0,p.x))*.7*exp(-abs(edge)*64.);
 }
 o=vec4(col,1.);
}"""
        const val MARCH_FS = """#version 300 es
precision highp float; in vec2 uv; out vec4 o; uniform vec2 res; uniform float t;
float map(vec3 p){ float s=1.; vec3 q=p; for(int i=0;i<7;i++){ q=mod(q-1.,2.)-1.; float k=1.25/max(dot(q,q),.2); q*=k; s*=k; } return .25*abs(q.y)/s+.0006; }
void main(){ vec2 p=(uv*2.-1.)*vec2(res.x/res.y,1.); float a=t*.05; vec3 ro=vec3(sin(a)*2.,.6+.2*sin(a*2.),cos(a)*2.+t*.1), rd=normalize(vec3(p,1.6));
 rd.xz=mat2(cos(a),sin(a),-sin(a),cos(a))*rd.xz; float d=.01,h=0.; int n=0; for(;n<72;n++){ h=map(ro+rd*d); if(h<.001*d||d>12.) break; d+=h; }
 vec3 c=vec3(.01,.015,.03); if(d<12.){ vec3 x=ro+rd*d; vec2 e=vec2(.0015*d,0); vec3 g=normalize(vec3(map(x+e.xyy)-map(x-e.xyy),map(x+e.yxy)-map(x-e.yxy),map(x+e.yyx)-map(x-e.yyx)));
  vec3 l=normalize(vec3(.6,.8,-.4)); float sh=1.,k=.02; for(int i=0;i<20;i++){ float m=map(x+l*k); sh=min(sh,12.*m/k); k+=clamp(m,.01,.2); }
  float ao=1.-float(n)/72.; c=(vec3(.98,.75,.45)*max(dot(g,l),0.)*clamp(sh,0.,1.)+vec3(.1,.16,.28))*ao*exp(-d*.15); } o=vec4(sqrt(c),1); }"""
    }
}
