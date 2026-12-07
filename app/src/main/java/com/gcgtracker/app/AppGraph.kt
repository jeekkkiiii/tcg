package com.gcgtracker.app

import android.content.Context
import android.util.Log
import com.gcgtracker.app.persist.GameStore
import com.gcgtracker.app.persist.launchAutosave
import com.gcgtracker.app.setup.ImageSize
import com.gcgtracker.app.setup.SavedSetup
import com.gcgtracker.app.setup.SetupStore
import com.gcgtracker.core.cards.CardDb
import com.gcgtracker.core.game.GameSession
import com.gcgtracker.core.track.TableSetup
import com.gcgtracker.server.TableServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader

/** App-wide singletons, created once in [GcgApp.onCreate]. */
object AppGraph {
    private const val TAG = "AppGraph"
    private const val AUTOSAVE_INTERVAL_MS = 1000L

    lateinit var cardDb: CardDb
        private set
    lateinit var session: GameSession
        private set
    lateinit var server: TableServer
        private set
    lateinit var setupStore: SetupStore
        private set
    lateinit var gameStore: GameStore
        private set

    /** The phone server's port once it is listening; null while starting or if it failed. */
    private val _port = MutableStateFlow<Int?>(null)
    val port: StateFlow<Int?> = _port.asStateFlow()

    /** The saved table setup; null until the first setup is saved. */
    private val _setup = MutableStateFlow<TableSetup?>(null)
    val setup: StateFlow<TableSetup?> = _setup.asStateFlow()

    /** The analysis image size [setup]'s corners were tapped in (null if unknown). */
    private val _setupImageSize = MutableStateFlow<ImageSize?>(null)
    val setupImageSize: StateFlow<ImageSize?> = _setupImageSize.asStateFlow()

    /** False if the OpenCV native library failed to load (detection and setup are unavailable). */
    var openCvReady = false
        private set

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** All file writes run here, one at a time, so a newer snapshot is never overwritten by an older one. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val storeDispatcher = Dispatchers.IO.limitedParallelism(1)

    private var initialized = false

    fun init(ctx: Context) {
        if (initialized) return
        initialized = true
        val app = ctx.applicationContext

        openCvReady = OpenCVLoader.initLocal()
        if (!openCvReady) Log.e(TAG, "OpenCV failed to load")

        cardDb = CardDb.loadBundled()
        session = GameSession(cardDb)
        setupStore = SetupStore(app)
        gameStore = GameStore(app)

        // Cards first, then the setup, so the tracker's first id is above the restored cards'.
        gameStore.load()?.let { session.restore(it, System.currentTimeMillis()) }
        setupStore.load()?.let {
            session.setSetup(it.setup)
            _setupImageSize.value = it.imageSize
            _setup.value = it.setup
        }

        server = TableServer(session, cardDb)
        scope.launch(Dispatchers.IO) {
            try {
                _port.value = server.start()
            } catch (e: Exception) {
                Log.e(TAG, "phone server failed to start", e)
            }
        }

        scope.launchAutosave(session.view, AUTOSAVE_INTERVAL_MS, onError = { Log.w(TAG, "autosave failed", it) }) {
            withContext(storeDispatcher) { gameStore.save(session.save()) }
        }
    }

    /**
     * Stores [s] (tapped in frames of [imageSize]), starts tracking with it and publishes it to [setup].
     * An unchanged setup (e.g. setup reopened only to rename players) does not restart tracking.
     */
    fun applySetup(s: TableSetup, imageSize: ImageSize) {
        if (s != _setup.value) session.setSetup(s)
        _setupImageSize.value = imageSize // before the setup, so readers never pair it with a stale size
        _setup.value = s
        scope.launch(storeDispatcher) { setupStore.save(SavedSetup(s, imageSize)) }
    }

    /** Saves the game now (e.g. when the app goes to the background), off the caller's thread. */
    fun saveNow() {
        if (!initialized) return
        scope.launch(storeDispatcher) { gameStore.save(session.save()) }
    }
}
