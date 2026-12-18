package np.org.batomesh

import android.app.Application
import np.org.batomesh.data.BatoDatabase
import np.org.batomesh.data.PacketRepository
import np.org.batomesh.transport.MeshTransportManager
import java.io.File

class BatoMeshApp : Application() {
    lateinit var database: BatoDatabase
        private set
    lateinit var repository: PacketRepository
        private set
    lateinit var transportManager: MeshTransportManager
        private set

    override fun onCreate() {
        super.onCreate()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val trace = throwable.stackTraceToString()
                File(filesDir, "last_crash.txt").writeText(trace)
            }
            prevHandler?.uncaughtException(thread, throwable)
        }
        database = BatoDatabase(this)
        repository = PacketRepository(database)
        transportManager = MeshTransportManager(this, repository)
    }
}
