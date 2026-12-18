package np.org.batomesh

import android.app.Application
import np.org.batomesh.data.BatoDatabase
import np.org.batomesh.data.PacketRepository
import np.org.batomesh.transport.MeshTransportManager

class BatoMeshApp : Application() {
    lateinit var database: BatoDatabase
        private set
    lateinit var repository: PacketRepository
        private set
    lateinit var transportManager: MeshTransportManager
        private set

    override fun onCreate() {
        super.onCreate()
        database = BatoDatabase(this)
        repository = PacketRepository(database)
        transportManager = MeshTransportManager(this, repository)
    }
}
