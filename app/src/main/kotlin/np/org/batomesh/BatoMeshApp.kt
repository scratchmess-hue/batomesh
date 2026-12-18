package np.org.batomesh

import android.app.Application
import android.content.Intent
import np.org.batomesh.data.BatoDatabase
import np.org.batomesh.data.PacketRepository
import np.org.batomesh.transport.MeshTransportManager
import java.io.File
import kotlin.system.exitProcess

class BatoMeshApp : Application() {
    lateinit var database: BatoDatabase
        private set
    lateinit var repository: PacketRepository
        private set
    lateinit var transportManager: MeshTransportManager
        private set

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
        database = BatoDatabase(this)
        repository = PacketRepository(database)
        transportManager = MeshTransportManager(this, repository)
    }
}
