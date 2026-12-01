package com.github.ananbox
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class VineAnanboxActivity: Activity() {
    private lateinit var base: File
    private lateinit var layout: LinearLayout
    private lateinit var status: TextView
    private lateinit var start: Button
    private val busy=AtomicBoolean(false)
    @Volatile private var closing=false
    private var runtime=false
    private var attached=false
    private var guest=false
    private fun note(msg: String) {
        runCatching { File(base,"engine.log").appendText(msg+"\n") }
        runOnUiThread { if(!closing) status.text=msg }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        base=File(filesDir,"ab").apply { mkdirs() }
        layout=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(16,16,16,16) }
        status=TextView(this).apply { text="Ananbox / PRoot (experimental)\nStop Waydroid guests before testing." }
        layout.addView(status)
        start=Button(this).apply { text="Test engine and boot ROM"; setOnClickListener { prepare() } }
        layout.addView(start)
        layout.addView(Button(this).apply { text="Copy diagnostics"; setOnClickListener {
            val logs=listOf("engine.log","proot-version.log","proot.log","rootfs/data/system.log").joinToString("\n") { name ->
                "--- "+name+"\n"+runCatching {
                    java.io.RandomAccessFile(File(base,name),"r").use { f ->
                        val size=minOf(f.length(),32768L).toInt()
                        f.seek(f.length()-size)
                        ByteArray(size).also { f.readFully(it) }.toString(Charsets.UTF_8)
                    }
                }.getOrDefault("(unavailable)")
            }
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Ananbox",logs))
        } })
        layout.addView(Button(this).apply { text="Stop / return to VineOS"; setOnClickListener { stopAndClose() } })
        setContentView(layout)
    }
    private fun prepare() {
        if(!busy.compareAndSet(false,true)) return
        start.isEnabled=false
        Thread {
            try {
                note("Native Ananbox loaded: "+Anbox.stringFromJNI())
                val proot=File(applicationInfo.nativeLibraryDir,"libproot.so")
                if(!proot.isFile) error("Bundled PRoot missing")
                val output=File(base,"proot-version.log")
                val p=ProcessBuilder(proot.path,"--version").redirectErrorStream(true).redirectOutput(output).start()
                if(!p.waitFor(10,TimeUnit.SECONDS)) { p.destroyForcibly(); error("PRoot probe timeout") }
                if(p.exitValue()!=0) error("PRoot probe exit "+p.exitValue())
                note("PRoot verified: "+output.readText().take(500))
                // Check ordinary host API access before downloading the ROM.
                val schema=LegacyBridge.schema(::note)
                note("Host Binder schema found: "+schema.code)
                // Exercise the real parcel writer before the large ROM download.
                val probe=File(base,"bridge-preflight").apply { mkdirs() }
                try {
                    LegacyBridge.prepare(this,probe,schema)
                    if(listOf("localBroadcastIntent","binderBroadcastIntent","trans_code").any { !File(probe,it).isFile || File(probe,it).length()==0L })
                        error("Incomplete Binder preflight")
                    note("Binder template serialization verified (guest exchange not tested)")
                } finally {
                    VineBinderReceiver.closeSession()
                    for(name in listOf("localBroadcastIntent","binderBroadcastIntent","trans_code","localBroadcastIntent.part","binderBroadcastIntent.part"))
                        File(probe,name).delete()
                    probe.delete()
                }
                AnanboxRom.install(base,::note)
                if(closing) return@Thread
                File(base,"tmp").mkdirs()
                LegacyBridge.prepare(this,File(base,"rootfs"),schema)
                if(closing) return@Thread
                runOnUiThread { if(!closing) attachSurface(proot) }
            } catch(e: Throwable) {
                note("Ananbox cannot start: "+e.javaClass.simpleName+": "+e.message+". Waydroid unchanged.")
                runOnUiThread { if(!closing) start.isEnabled=true }
            } finally { busy.set(false) }
        }.start()
    }
    private fun attachSurface(proot: File) {
        val view=SurfaceView(this)
        view.holder.addCallback(object: SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if(closing) return
                try {
                    if(!runtime) {
                        Anbox.setPath(base.path)
                        runtime=Anbox.initRuntime(view.width.coerceAtLeast(1),view.height.coerceAtLeast(1),resources.displayMetrics.densityDpi)
                        if(!runtime) error("Renderer initialization failed")
                    }
                    Anbox.createSurface(holder.surface); attached=true
                    if(!guest) {
                        Anbox.startRuntime()
                        val pid=Anbox.startContainer(proot.path)
                        if(pid<=0) error("Container launch returned "+pid)
                        guest=true
                        note("Ananbox container PID "+pid+". Waiting for guest frames; boot unconfirmed.")
                    }
                } catch(e: Throwable) { note("Native startup error: "+e.message) }
            }
            override fun surfaceChanged(holder: SurfaceHolder,format: Int,width: Int,height: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                if(attached) { attached=false; runCatching { Anbox.destroySurface() } }
            }
        })
        view.setOnTouchListener { _,e ->
            if(!guest||closing) return@setOnTouchListener false
            val i=e.actionIndex
            when(e.actionMasked) {
                MotionEvent.ACTION_DOWN,MotionEvent.ACTION_POINTER_DOWN -> Anbox.pushFingerDown(e.getX(i).toInt(),e.getY(i).toInt(),e.getPointerId(i))
                MotionEvent.ACTION_UP,MotionEvent.ACTION_POINTER_UP -> Anbox.pushFingerUp(e.getPointerId(i))
                MotionEvent.ACTION_MOVE -> for(j in 0 until e.pointerCount) Anbox.pushFingerMotion(e.getX(j).toInt(),e.getY(j).toInt(),e.getPointerId(j))
                MotionEvent.ACTION_CANCEL -> for(j in 0 until e.pointerCount) Anbox.pushFingerUp(e.getPointerId(j))
            }
            true
        }
        layout.addView(view,LinearLayout.LayoutParams(-1,0,1f))
    }
    @Suppress("DEPRECATION")
    override fun onBackPressed() { stopAndClose() }
    private fun stopAndClose() {
        if(closing) return
        if(busy.get()) { note("ROM preparation in progress."); return }
        closing=true
        start.isEnabled=false
        status.text="Stopping experimental engine"
        if(attached) { attached=false; runCatching { Anbox.destroySurface() } }
        Thread {
            VineBinderReceiver.closeSession()
            if(guest) runCatching { Anbox.stopContainer() }
            if(runtime) runCatching { Anbox.stopRuntime() }
            runOnUiThread { finish() }
        }.start()
    }
    override fun onDestroy() {
        if(!closing&&isFinishing) {
            closing=true
            VineBinderReceiver.closeSession()
            if(attached) { attached=false; runCatching { Anbox.destroySurface() } }
            if(runtime) Thread {
                if(guest) runCatching { Anbox.stopContainer() }
                runCatching { Anbox.stopRuntime() }
            }.start()
        }
        super.onDestroy()
    }
}
