package np.org.batomesh

import android.app.Application
import android.content.Intent
import np.org.batomesh.data.BatoDatabase
import np.org.batomesh.data.PacketRepository
import np.org.batomesh.transport.MeshTransportManager
import java.io.File
import kotlin.system.exitProcess

class BatoMeshApp : Application() {
    val database: BatoDatabase by lazy { BatoDatabase(this) }
    val repository: PacketRepository by lazy { PacketRepository(database) }
    val transportManager: MeshTransportManager by lazy { MeshTransportManager(this, repository) }

    override fun onCreate() {
        super.onCreate()
        Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
            val trace = throwable.stackTraceToString()
            runCatching { File(filesDir, "last_crash.txt").writeText(trace) }
            runCatching {
                startActivity(
                    Intent(this, CrashActivity::class.java).apply {
                        putExtra("trace", trace)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    }
                )
                Thread.sleep(400)
            }
            exitProcess(1)
        }
        installHangWatchdog()
    }

    /** Dumps the main-thread stack into CrashActivity if the UI thread stalls >5s (ANR diagnostics). */
    private fun installHangWatchdog() {
        val mainLooper = android.os.Looper.getMainLooper()
        val handler = android.os.Handler(mainLooper)
        val beat = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        val reported = java.util.concurrent.atomic.AtomicBoolean(false)
        Thread({
            while (true) {
                handler.post { beat.set(System.currentTimeMillis()) }
                try { Thread.sleep(2500) } catch (_: InterruptedException) { return@Thread }
                if (System.currentTimeMillis() - beat.get() > 5000 && reported.compareAndSet(false, true)) {
                    val trace = "MAIN THREAD HANG:\n" + mainLooper.thread.stackTrace.joinToString("\n") { "  at $it" }
                    runCatching { File(filesDir, "last_hang.txt").writeText(trace) }
                    runCatching {
                        startActivity(Intent(this, CrashActivity::class.java).apply {
                            putExtra("trace", trace)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }
                }
            }
        }, "bato-hang-watchdog").apply { isDaemon = true }.start()
    }
}
