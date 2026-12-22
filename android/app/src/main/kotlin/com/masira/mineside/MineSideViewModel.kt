package com.masira.mineside

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.masira.mineside.data.AppPrefs
import com.masira.mineside.map.ChunkTile
import com.masira.mineside.map.EntityMark
import com.masira.mineside.map.MapAppearance
import com.masira.mineside.map.MapStore
import com.masira.mineside.map.MapUi
import com.masira.mineside.map.RadarSettings
import com.masira.mineside.map.SeedKey
import com.masira.mineside.map.SeedReliefTile
import com.masira.mineside.map.SeedSearchHit
import com.masira.mineside.map.SeedSearchUi
import com.masira.mineside.map.reliefKey
import com.masira.mineside.map.SeedStructure
import com.masira.mineside.map.SeedTile
import com.masira.mineside.map.seedTerrainKey
import com.masira.mineside.map.seedTerrainTile
import com.masira.mineside.map.Waypoint
import com.masira.mineside.map.WaypointLogic
import com.masira.mineside.map.WaypointSet
import com.masira.mineside.net.Session
import com.masira.mineside.net.Tls
import com.masira.mineside.protocol.FrameCodec.Frame
import com.masira.mineside.protocol.Messages
import com.masira.mineside.protocol.PayloadReader
import com.masira.mineside.protocol.PayloadWriter
import com.masira.mineside.protocol.Protocol
import com.masira.mineside.protocol.ProtocolException
import com.masira.mineside.ui.mc.McAssets
import java.io.EOFException
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.floor
import org.json.JSONArray
import org.json.JSONObject
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Transport(val label: String, val storageKey: String) {
    USB("USB", "usb"),
    WIFI("Wi-Fi", "wifi"),
}

enum class ConnectionStatus { DISCONNECTED, CONNECTING, AWAITING_PAIR_CODE, CONNECTED }

data class UiState(
    val transport: Transport = Transport.USB,
    val host: String = "127.0.0.1",
    val port: Int = Protocol.DEFAULT_PORT,
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val error: String? = null,
    val notice: String? = null,
    val paired: Boolean = false,
    val deviceName: String = "",
    val serverVersion: String? = null,
    val protocolVersion: Int = 0,
    val capabilities: Int = 0,
    val pairingOpen: Boolean = false,
    val rttMs: Long? = null,
    val world: WorldUi? = null,
    val player: PlayerUi? = null,
    val inventory: InventoryUi? = null,
    val lastDataAtMs: Long = 0L,
    val logs: List<String> = emptyList(),
) {
    val connected: Boolean get() = status == ConnectionStatus.CONNECTED
}

data class WorldUi(
    val worldKey: String,
    val worldName: String,
    val serverAddress: String,
    val dimension: String,
    val dayTime: Long,
    val gameTime: Long,
    val biome: String,
    val flags: Int,
    val difficulty: Int,
    val seaLevel: Int,
    val seed: Long = 0L,
)

data class EffectUi(val id: String, val amplifier: Int, val durationTicks: Int)

data class PlayerUi(
    val flags: Int,
    val x: Double,
    val y: Double,
    val z: Double,
    val yaw: Float,
    val pitch: Float,
    val health: Float,
    val maxHealth: Float,
    val absorption: Float,
    val food: Int,
    val saturation: Float,
    val armor: Int,
    val xpLevel: Int,
    val xpProgress: Float,
    val air: Int,
    val effects: List<EffectUi>,
    /** Le joueur voit le ciel (utilisé pour la bascule automatique surface/grotte). */
    val skyAccess: Boolean = true,
)

data class InventoryUi(val syncId: Int, val slots: List<Messages.Slot>)

private class FlowException(message: String) : Exception(message)

private data class PendingPair(
    val session: Session,
    val spkiHex: String,
    val ack: Messages.HelloAck,
    val host: String,
    val port: Int,
)

class MineSideViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = AppPrefs(application)
    private val mapStore = MapStore(application)
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val _mapState = MutableStateFlow(
        MapUi(appearance = currentAppearance(), radar = currentRadar(), waypointSets = emptyList()),
    )
    val mapState: StateFlow<MapUi> = _mapState.asStateFlow()

    private var activeSession: Session? = null
    private var pending: PendingPair? = null
    private var connectJob: Job? = null
    private var pairJob: Job? = null
    private var loopJob: Job? = null
    private var pingJob: Job? = null
    private var mapLoadJob: Job? = null
    private var mapActive = false
    private var entitiesActive = true
    private var loadedMapKey: String? = null
    private var loadSeq = 0L
    // Carte seed : demandes en vol (requestId -> clé + instant), dimensions déjà relues de SQLite.
    private val seedLock = Any()
    private var loadedSeedTag = ""
    private var seedNextRequestId = 1
    private val seedPending = HashMap<Int, Pair<SeedKey, Long>>()
    private val seedLoadedDims = HashSet<String>()
    private val seedStructPending = HashMap<Int, Pair<String, Long>>()
    private val seedTerrainPending = HashMap<Int, Pair<String, Long>>()
    private val seedStructFailed = HashSet<String>()
    private val seedTerrainFailed = HashSet<String>()
    private val seedReliefPending = HashMap<Int, Pair<String, Long>>()
    private val seedReliefFailed = HashSet<String>()
    private var seedSearchPendingId: Int? = null
    @Volatile private var seedReliefActive = false
    private var seedViewportJob: Job? = null
    private var seedRefillJob: Job? = null
    @Volatile
    private var lastSeedViewport: SeedViewport? = null
    // Réponses SEED_MAP_UNAVAILABLE consécutives : au-delà de 3, on affiche l'indisponibilité réelle
    // (un échec isolé peut être transitoire : serveur intégré pas prêt, exception de calcul).
    private var seedUnavailableStreak = 0

    init {
        // Précharge la police, les icônes et les noms français Minecraft hors thread principal.
        viewModelScope.launch(Dispatchers.IO) { McAssets.warmup() }
    }

    private fun initialState(): UiState {
        val transport = if (prefs.lastTransport == Transport.WIFI.storageKey) Transport.WIFI else Transport.USB
        val host = if (transport == Transport.WIFI) prefs.lastHost else "127.0.0.1"
        return UiState(
            transport = transport,
            host = host,
            paired = prefs.isPaired,
            deviceName = prefs.deviceName,
        )
    }

    // ------------------------------------------------------------ actions UI

    fun setTransport(transport: Transport) {
        if (_state.value.status == ConnectionStatus.CONNECTING || _state.value.status == ConnectionStatus.AWAITING_PAIR_CODE) return
        _state.update {
            val host = when (transport) {
                Transport.USB -> "127.0.0.1"
                Transport.WIFI -> prefs.lastHost.ifBlank { it.host.takeIf { h -> h != "127.0.0.1" } ?: "" }
            }
            it.copy(transport = transport, host = host, error = null)
        }
    }

    fun setHost(host: String) {
        if (host.length > 64) return
        _state.update { it.copy(host = host, error = null) }
    }

    fun connect() {
        val s = _state.value
        val host = s.host.trim()
        if (host.isEmpty()) {
            _state.update { it.copy(error = "Renseigne l'adresse IP du PC (visible avec /mineside status).") }
            return
        }
        cancelJobsAndClose()
        connectJob = viewModelScope.launch { runConnect(host, s.port, s.transport) }
    }

    fun submitPairCode(rawCode: String) {
        val code = rawCode.filter { it.isDigit() }
        if (code.length != 6) {
            _state.update { it.copy(error = "Le code d'appairage contient 6 chiffres.") }
            return
        }
        val p = pending
        if (p == null) {
            _state.update { it.copy(error = "Aucune session d'appairage en cours. Reconnecte-toi.") }
            return
        }
        if (pairJob?.isActive == true) return
        _state.update { it.copy(error = null, notice = "Vérification du code…") }
        pairJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    p.session.setReadTimeout(8000)
                    val w = PayloadWriter()
                    Messages.Pair(code, prefs.deviceName).encode(w)
                    p.session.send(Protocol.PAIR, w.toByteArray())
                    val frame = p.session.read() ?: throw FlowException("Le PC a fermé la connexion.")
                    val r = PayloadReader(frame.payload)
                    when (frame.type) {
                        Protocol.PAIR_OK -> {
                            val ok = Messages.PairOk.decode(r)
                            if (ok.deviceId.isBlank()) throw FlowException("Identifiant d'appareil invalide.")
                            prefs.savePairing(ok.token, ok.deviceId, p.spkiHex)
                            pending = null
                            addLog("Appareil appairé (empreinte ${p.spkiHex.take(12)}…)")
                            onAuthenticated(p.session, p.ack, p.spkiHex)
                        }
                        Protocol.ERROR -> {
                            val err = Messages.Error.decode(r)
                            p.session.close()
                            pending = null
                            fail(errorText(err))
                        }
                        else -> throw FlowException("Réponse inattendue du PC (0x${frame.type.toString(16)}).")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FlowException) {
                pending = null
                p.session.close()
                fail(e.message ?: "Erreur d'appairage")
            } catch (e: Exception) {
                pending = null
                p.session.close()
                fail(describe(e))
            }
        }
    }

    fun cancelPairing() {
        pairJob?.cancel()
        pending?.session?.close()
        pending = null
        activeSession?.close()
        activeSession = null
        _state.update { it.copy(status = ConnectionStatus.DISCONNECTED, error = null, notice = "Appairage annulé.", pairingOpen = false) }
        addLog("Appairage annulé")
    }

    fun disconnect() {
        cancelJobsAndClose()
        mapActive = false
        _mapState.update { it.copy(live = emptySet(), entities = emptyList()) }
        _state.update { it.copy(status = ConnectionStatus.DISCONNECTED, error = null, notice = "Déconnecté.", rttMs = null, pairingOpen = false, lastDataAtMs = 0L) }
        addLog("Déconnexion demandée")
    }

    fun forgetPairing() {
        cancelJobsAndClose()
        prefs.clearPairing()
        _state.update {
            it.copy(
                status = ConnectionStatus.DISCONNECTED, paired = false, error = null, rttMs = null, pairingOpen = false,
                notice = "Appairage supprimé. Sur le PC, tape /mineside pair pour ré-appairer.",
                world = null, player = null, inventory = null, lastDataAtMs = 0L,
            )
        }
        addLog("Appairage supprimé")
    }

    fun requestSync() {
        if (!_state.value.connected) return
        viewModelScope.launch(Dispatchers.IO) {
            val flags = Protocol.SYNC_WORLD or Protocol.SYNC_PLAYER or Protocol.SYNC_INVENTORY or
                (if (mapActive) Protocol.SYNC_MAP else 0)
            send(Protocol.REQUEST_SYNC) { Messages.RequestSync(flags).encode(it) }
        }
    }

    /** Active/désactive l'abonnement carte (onglet Carte visible) et force le renvoi du rayon. */
    fun setMapActive(active: Boolean) {
        if (mapActive == active) return
        mapActive = active
        if (!sessionIsReady()) return
        // Écriture socket interdit sur le thread principal (NetworkOnMainThreadException) : tout sur IO.
        viewModelScope.launch(Dispatchers.IO) {
            if (!sessionIsReady()) return@launch
            sendSubscriptions()
            if (mapActive) {
                send(Protocol.REQUEST_SYNC) {
                    Messages.RequestSync(Protocol.SYNC_WORLD or Protocol.SYNC_PLAYER or Protocol.SYNC_INVENTORY or Protocol.SYNC_MAP).encode(it)
                }
            }
        }
    }

    private fun currentAppearance() = MapAppearance(
        style = prefs.mapStyle,
        round = prefs.minimapRound,
        minimapSize = prefs.minimapSize,
        opacity = prefs.mapOpacity,
        textScale = prefs.mapTextScale,
        antialias = prefs.mapAntialias,
        frameColorArgb = prefs.mapFrameColor,
        hideInMenus = prefs.mapHideInMenus,
        previewTerrain = prefs.mapPreviewTerrain,
        minimapBlocks = prefs.minimapBlocks.coerceIn(64, 384),
    )

    private fun persistAppearance(a: MapAppearance) {
        prefs.mapStyle = a.style
        prefs.minimapRound = a.round
        prefs.minimapSize = a.minimapSize
        prefs.mapOpacity = a.opacity
        prefs.mapTextScale = a.textScale
        prefs.mapAntialias = a.antialias
        prefs.mapFrameColor = a.frameColorArgb
        prefs.mapHideInMenus = a.hideInMenus
        prefs.mapPreviewTerrain = a.previewTerrain
        prefs.minimapBlocks = a.minimapBlocks.coerceIn(64, 384)
    }

    private fun currentRadar() = RadarSettings(
        players = prefs.radarPlayers,
        hostiles = prefs.radarHostiles,
        passives = prefs.radarPassives,
        items = prefs.radarItems,
        maxCount = prefs.radarMax,
        heightFade = prefs.radarHeightFade,
    )

    private fun persistRadar(r: RadarSettings) {
        prefs.radarPlayers = r.players
        prefs.radarHostiles = r.hostiles
        prefs.radarPassives = r.passives
        prefs.radarItems = r.items
        prefs.radarMax = r.maxCount
        prefs.radarHeightFade = r.heightFade
    }

    fun updateAppearance(transform: (MapAppearance) -> MapAppearance) {
        val next = transform(_mapState.value.appearance).let {
            it.copy(
                style = it.style.coerceIn(0, 3),
                minimapSize = it.minimapSize.coerceIn(0.7f, 1f),
                opacity = it.opacity.coerceIn(0.25f, 1f),
                textScale = it.textScale.coerceIn(0.7f, 1.6f),
                minimapBlocks = it.minimapBlocks.coerceIn(64, 384),
            )
        }
        persistAppearance(next)
        _mapState.update { it.copy(appearance = next, revision = it.revision + 1) }
    }

    fun updateRadar(transform: (RadarSettings) -> RadarSettings) {
        val next = transform(_mapState.value.radar).let { it.copy(maxCount = it.maxCount.coerceIn(4, 256)) }
        persistRadar(next)
        _mapState.update { it.copy(radar = next, revision = it.revision + 1) }
    }

    private fun normalizeMode(mode: Int) = when (mode) {
        Protocol.MAP_KIND_CAVE -> Protocol.MAP_KIND_CAVE
        Protocol.MAP_KIND_AUTO -> Protocol.MAP_KIND_AUTO
        else -> Protocol.MAP_KIND_SURFACE
    }

    private fun normalizeMapY(y: Int): Int =
        if (y == Protocol.MAP_Y_AUTO) Protocol.MAP_Y_AUTO else Math.floorDiv(y.coerceIn(-64, 320), 16) * 16

    /** Couche effective (kind, tranche Y) selon le mode demandé, la tranche choisie et le joueur. */
    private fun computeLayer(mode: Int, mapY: Int, player: PlayerUi?): Pair<Int, Int> {
        val req = if (mode == Protocol.MAP_KIND_AUTO) {
            if (player != null && !player.skyAccess) Protocol.MAP_KIND_CAVE else Protocol.MAP_KIND_SURFACE
        } else {
            mode
        }
        if (req == Protocol.MAP_KIND_CAVE) {
            val py = player?.y?.toInt() ?: 64
            val y = if (mapY == Protocol.MAP_Y_AUTO) Math.floorDiv(py, 16) * 16 else normalizeMapY(mapY)
            return Protocol.MAP_KIND_CAVE to y
        }
        return Protocol.MAP_KIND_SURFACE to 0
    }

    /** Change le mode de carte (surface / grotte / auto) : recharge la base et réabonne la session. */
    fun setMapMode(mode: Int) {
        applyRequested(normalizeMode(mode), _mapState.value.mapY)
    }

    /** Choisit la tranche Y des grottes (MAP_Y_AUTO pour suivre le joueur). */
    fun setMapY(y: Int) {
        applyRequested(_mapState.value.requestedMode, normalizeMapY(y))
    }

    /** Monte/descend d'une tranche de 16 dans la carte des grottes (passe en mode grotte manuel). */
    fun stepMapY(deltaSlices: Int) {
        val st = _mapState.value
        val py = _state.value.player?.y?.toInt() ?: 64
        val base = when {
            st.requestedMode == Protocol.MAP_KIND_CAVE && st.mapY != Protocol.MAP_Y_AUTO -> st.mapY
            st.requestedMode == Protocol.MAP_KIND_CAVE -> st.sliceY
            else -> Math.floorDiv(py, 16) * 16
        }
        applyRequested(Protocol.MAP_KIND_CAVE, normalizeMapY(base + deltaSlices * 16))
    }

    fun resetMapYAuto() {
        applyRequested(_mapState.value.requestedMode, Protocol.MAP_Y_AUTO)
    }

    private fun applyRequested(mode: Int, mapY: Int) {
        val st = _mapState.value
        if (st.requestedMode == mode && st.mapY == mapY) return
        _mapState.update { it.copy(requestedMode = mode, mapY = mapY, revision = it.revision + 1) }
        reloadLayer(force = true)
        if (sessionIsReady()) {
            viewModelScope.launch(Dispatchers.IO) {
                if (!sessionIsReady()) return@launch
                sendSubscriptions()
            }
        }
    }

    private fun buildSets(ways: List<Waypoint>, existing: List<WaypointSet>): List<WaypointSet> =
        WaypointLogic.mergeSets(ways, existing, prefs.knownSets, prefs.disabledSets)

    private fun reloadLayer(force: Boolean = false) {
        val cur = _mapState.value
        val world = _state.value.world
        val wKey = world?.worldKey.orEmpty()
        val wSeed = world?.seed ?: 0L
        val dim = world?.dimension ?: cur.dimension
        val seedTag = "$wKey|$wSeed"
        val seedChanged = seedTag != loadedSeedTag
        if (seedChanged) {
            loadedSeedTag = seedTag
            synchronized(seedLock) {
                seedPending.clear()
                seedStructPending.clear()
                seedStructFailed.clear()
                seedTerrainPending.clear()
                seedTerrainFailed.clear()
                seedReliefPending.clear()
                seedReliefFailed.clear()
                seedSearchPendingId = null
                lastSeedViewport = null
                seedLoadedDims.clear()
                seedUnavailableStreak = 0
            }
            _mapState.update {
                it.copy(
                    seedTiles = emptyMap(),
                    seedStructures = emptyMap(),
                    seedStructureCells = emptySet(),
                    seedTerrain = emptyMap(),
                    seedRelief = emptyMap(),
                    seedSearch = SeedSearchUi(),
                    seedUnavailable = wKey.isNotBlank() && wSeed == 0L,
                    revision = it.revision + 1,
                )
            }
        }
        val (kind, y) = computeLayer(cur.requestedMode, cur.mapY, _state.value.player)
        val layerKey = "$wKey|$dim|$kind|$y"
        val worldChanged = wKey != cur.worldKey || dim != cur.dimension
        if (!force && !worldChanged && !seedChanged && layerKey == loadedMapKey && cur.mode == kind && cur.sliceY == y) return
        loadedMapKey = layerKey
        val seq = ++loadSeq
        _mapState.update { st ->
            st.copy(
                worldKey = wKey, dimension = dim, mode = kind, sliceY = y,
                chunks = emptyMap(), live = emptySet(), entities = emptyList(),
                waypoints = if (worldChanged) emptyList() else st.waypoints,
                autoMarks = if (worldChanged) emptyList() else st.autoMarks,
                waypointSets = if (worldChanged) emptyList() else st.waypointSets,
                deletedWaypoint = if (worldChanged) null else st.deletedWaypoint,
                selectedWaypointId = if (worldChanged) null else st.selectedWaypointId,
                trackedWaypointId = if (worldChanged) null else st.trackedWaypointId,
                revision = st.revision + 1,
            )
        }
        if (wKey.isBlank()) return
        mapLoadJob?.cancel()
        mapLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val stored = HashMap<Long, ChunkTile>()
            for ((chunkKey, payload) in mapStore.loadChunks(wKey, dim, kind, y)) {
                runCatching { ChunkTile.from(Messages.MapChunk.decode(PayloadReader(payload))) }
                    .getOrNull()?.let { stored[chunkKey] = it }
            }
            val storedWays = mapStore.listWaypoints(wKey, dim)
            val storedSeed = if (wSeed != 0L) {
                synchronized(seedLock) { seedLoadedDims.add(seedLoadTag(wKey, wSeed, dim)) }
                mapStore.loadSeedTiles(wKey, wSeed, dim)
            } else {
                emptyList()
            }
            val storedStructs = if (wSeed != 0L) mapStore.loadSeedStructures(wKey, wSeed, dim) else emptyList()
            val storedTerrain = if (wSeed != 0L) mapStore.loadSeedTerrain(wKey, wSeed, dim) else emptyList()
            val storedRelief = if (wSeed != 0L) mapStore.loadSeedRelief(wKey, wSeed, dim) else emptyList()
            val stats = mapStore.stats()
            _mapState.update { st ->
                if (seq != loadSeq) return@update st
                val merged = HashMap(stored)
                merged.putAll(st.chunks)
                val ways = (st.waypoints + storedWays).distinctBy { it.id }
                val mergedSeed = if (storedSeed.isEmpty()) st.seedTiles else {
                    val m = HashMap<SeedKey, SeedTile>()
                    storedSeed.forEach { m[it.key] = it }
                    m.putAll(st.seedTiles)
                    m
                }
                val mergedStructs = HashMap(st.seedStructures)
                val cells = HashSet(st.seedStructureCells)
                for ((cell, payload) in storedStructs) {
                    val msg = runCatching { Messages.SeedStructures.decode(PayloadReader(payload)) }.getOrNull() ?: continue
                    if (msg.flags and Protocol.SEED_STRUCTURES_UNAVAILABLE != 0) continue
                    val key = "${msg.dimension}|${msg.cellX}|${msg.cellZ}"
                    mergedStructs[key] = msg.structures.map { SeedStructure.from(it) }
                    cells.add(key)
                }
                val mergedTerrain = HashMap(st.seedTerrain)
                for ((chunkKey, payload) in storedTerrain) {
                    val msg = runCatching { Messages.SeedTerrainChunk.decode(PayloadReader(payload)) }.getOrNull() ?: continue
                    if (msg.flags and Protocol.SEED_TERRAIN_UNAVAILABLE != 0) continue
                    if (msg.columns.size < Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES) continue
                    mergedTerrain[seedTerrainKey(msg.dimension, msg.chunkX, msg.chunkZ)] = seedTerrainTile(msg)
                }
                val mergedRelief = HashMap(st.seedRelief)
                for (payload in storedRelief) {
                    val msg = runCatching { Messages.SeedRelief.decode(PayloadReader(payload)) }.getOrNull() ?: continue
                    if (msg.flags and Protocol.SEED_RELIEF_UNAVAILABLE != 0) continue
                    if (msg.heights.size < msg.size * msg.size) continue
                    val tile = SeedReliefTile.from(msg)
                    mergedRelief[tile.key] = tile
                }
                st.copy(
                    chunks = merged, waypoints = ways, waypointSets = buildSets(ways, st.waypointSets),
                    storedChunks = stats.first, storeBytes = stats.second,
                    seedTiles = mergedSeed, seedStructures = mergedStructs, seedStructureCells = cells,
                    seedTerrain = mergedTerrain, seedRelief = mergedRelief, revision = st.revision + 1,
                )
            }
        }
    }

    private fun seedLoadTag(worldKey: String, seed: Long, dimension: String): String = "$worldKey|$seed|$dimension"

    /** Charge une fois depuis SQLite les tuiles seed stockées pour une dimension (ex. Nether/End ouverts dans la carte seed). */
    private fun ensureSeedStoredLoaded(dimension: String) {
        val world = _state.value.world ?: return
        val wKey = world.worldKey
        val wSeed = world.seed
        if (wKey.isBlank() || wSeed == 0L) return
        val tag = seedLoadTag(wKey, wSeed, dimension)
        synchronized(seedLock) {
            if (!seedLoadedDims.add(tag)) return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = mapStore.loadSeedTiles(wKey, wSeed, dimension)
            val loadedStructs = mapStore.loadSeedStructures(wKey, wSeed, dimension)
            val loadedTerrain = mapStore.loadSeedTerrain(wKey, wSeed, dimension)
            val loadedRelief = mapStore.loadSeedRelief(wKey, wSeed, dimension)
            if (loaded.isEmpty() && loadedStructs.isEmpty() && loadedTerrain.isEmpty() && loadedRelief.isEmpty()) return@launch
            _mapState.update { st ->
                val w = _state.value.world
                if (w?.worldKey != wKey || w.seed != wSeed) return@update st
                val merged = HashMap(st.seedTiles)
                loaded.forEach { merged.putIfAbsent(it.key, it) }
                val structs = HashMap(st.seedStructures)
                val cells = HashSet(st.seedStructureCells)
                for ((cell, payload) in loadedStructs) {
                    val msg = runCatching { Messages.SeedStructures.decode(PayloadReader(payload)) }.getOrNull() ?: continue
                    if (msg.flags and Protocol.SEED_STRUCTURES_UNAVAILABLE != 0) continue
                    val key = "${msg.dimension}|${msg.cellX}|${msg.cellZ}"
                    structs[key] = msg.structures.map { SeedStructure.from(it) }
                    cells.add(key)
                }
                val terrain = HashMap(st.seedTerrain)
                for ((chunkKey, payload) in loadedTerrain) {
                    val msg = runCatching { Messages.SeedTerrainChunk.decode(PayloadReader(payload)) }.getOrNull() ?: continue
                    if (msg.flags and Protocol.SEED_TERRAIN_UNAVAILABLE != 0) continue
                    if (msg.columns.size < Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES) continue
                    terrain[seedTerrainKey(msg.dimension, msg.chunkX, msg.chunkZ)] = seedTerrainTile(msg)
                }
                val relief = HashMap(st.seedRelief)
                for (payload in loadedRelief) {
                    val msg = runCatching { Messages.SeedRelief.decode(PayloadReader(payload)) }.getOrNull() ?: continue
                    if (msg.flags and Protocol.SEED_RELIEF_UNAVAILABLE != 0) continue
                    if (msg.heights.size < msg.size * msg.size) continue
                    val tile = SeedReliefTile.from(msg)
                    relief[tile.key] = tile
                }
                st.copy(
                    seedTiles = merged, seedStructures = structs, seedStructureCells = cells,
                    seedTerrain = terrain, seedRelief = relief, revision = st.revision + 1,
                )
            }
        }
    }

    /**
     * Demande au PC les tuiles de biomes réelles couvrant la zone visible (LOD continu selon l'emprise :
     * 64 quarts = 256 blocs au plus près, 256 quarts puis 1024 quarts dézoomé), ainsi que les structures
     * déterministes (cellules de 512 blocs) et le terrain texturé (chunks) à fort zoom.
     * Les demandes suivent un debounce ; la file est ré-alimentée à chaque réponse.
     */
    fun ensureSeedTiles(
        dimension: String,
        minBlockX: Double,
        minBlockZ: Double,
        maxBlockX: Double,
        maxBlockZ: Double,
        quartY: Int = SEED_MAP_QUART_Y,
        pxPerBlock: Float = 0f,
    ) {
        val x0 = minOf(minBlockX, maxBlockX)
        val x1 = maxOf(minBlockX, maxBlockX)
        val z0 = minOf(minBlockZ, maxBlockZ)
        val z1 = maxOf(minBlockZ, maxBlockZ)
        synchronized(seedLock) {
            lastSeedViewport = SeedViewport(dimension, x0, z0, x1, z1, quartY, pxPerBlock)
        }
        seedViewportJob?.cancel()
        seedViewportJob = viewModelScope.launch {
            delay(SEED_DEBOUNCE_MS)
            requestSeedViewport()
        }
    }

    /** Relance immédiate (courte temporisation) après réception d'une réponse pour entretenir la file en vol. */
    private fun scheduleSeedRefill() {
        seedRefillJob?.cancel()
        seedRefillJob = viewModelScope.launch {
            delay(SEED_REFILL_DELAY_MS)
            requestSeedViewport()
        }
    }

    private fun requestSeedViewport() {
        val vp = synchronized(seedLock) { lastSeedViewport } ?: return
        val stateNow = _state.value
        val world = stateNow.world ?: return
        if (vp.dimension.isBlank()) return
        if (world.seed == 0L) {
            if (!_mapState.value.seedUnavailable) {
                _mapState.update { it.copy(seedUnavailable = true, revision = it.revision + 1) }
            }
            return
        }
        if (_mapState.value.seedUnavailable) return
        if (!sessionIsReady()) return
        if ((stateNow.capabilities and Protocol.CAP_SEED_MAP) == 0) return
        ensureSeedStoredLoaded(vp.dimension)
        val v2 = (stateNow.capabilities and Protocol.CAP_SEED_MAP_V2) != 0
        val size = Protocol.SEED_MAP_DEFAULT_SIZE
        val viewBlocks = maxOf(vp.x1 - vp.x0, vp.z1 - vp.z0)
        val span = if (!v2) size else when {
            viewBlocks <= SEED_LOD0_MAX_BLOCKS -> size
            viewBlocks <= SEED_LOD1_MAX_BLOCKS -> size * 4
            else -> size * 16
        }.coerceAtMost(Protocol.SEED_MAP_MAX_SPAN_QUARTS)
        val tileBlocks = span * 4
        val centerX = (vp.x0 + vp.x1) / 2.0
        val centerZ = (vp.z0 + vp.z1) / 2.0
        val qx0 = floor(vp.x0 / 4.0).toInt()
        val qx1 = floor(vp.x1 / 4.0).toInt()
        val qz0 = floor(vp.z0 / 4.0).toInt()
        val qz1 = floor(vp.z1 / 4.0).toInt()
        var txMin = Math.floorDiv(qx0, span)
        var txMax = Math.floorDiv(qx1, span)
        var tzMin = Math.floorDiv(qz0, span)
        var tzMax = Math.floorDiv(qz1, span)
        if (txMax - txMin >= SEED_MAX_TILES_PER_VIEW) {
            val ctx = Math.floorDiv(floor(centerX / 4.0).toInt(), span)
            txMin = maxOf(txMin, ctx - SEED_MAX_TILES_PER_VIEW / 2)
            txMax = minOf(txMax, ctx + SEED_MAX_TILES_PER_VIEW / 2)
        }
        if (tzMax - tzMin >= SEED_MAX_TILES_PER_VIEW) {
            val ctz = Math.floorDiv(floor(centerZ / 4.0).toInt(), span)
            tzMin = maxOf(tzMin, ctz - SEED_MAX_TILES_PER_VIEW / 2)
            tzMax = minOf(tzMax, ctz + SEED_MAX_TILES_PER_VIEW / 2)
        }
        if (txMin <= txMax && tzMin <= tzMax) {
            val tiles = _mapState.value.seedTiles
            val now = System.currentTimeMillis()
            val batch = ArrayList<Pair<Int, SeedKey>>()
            val inFlight = if (v2) SEED_MAX_IN_FLIGHT_V2 else SEED_MAX_IN_FLIGHT
            val perCall = if (v2) SEED_REQUESTS_PER_CALL_V2 else SEED_REQUESTS_PER_CALL
            synchronized(seedLock) {
                val it = seedPending.entries.iterator()
                while (it.hasNext()) {
                    val e = it.next()
                    val key = e.value.first
                    if (now - e.value.second > SEED_REQUEST_TIMEOUT_MS) {
                        it.remove()
                        continue
                    }
                    // Invalidation hors viewport ou changement de LOD : la réponse tardive sera ignorée.
                    if (key.dimension == vp.dimension && (key.spanQuarts != span || !viewportOverlaps(vp, key))) {
                        it.remove()
                    }
                }
                val pendingKeys = HashSet<SeedKey>()
                seedPending.values.forEach { pendingKeys.add(it.first) }
                val candidates = ArrayList<SeedKey>()
                for (tz in tzMin..tzMax) {
                    for (tx in txMin..txMax) {
                        val key = SeedKey(vp.dimension, tx * span, tz * span, vp.quartY, size, span)
                        if (!viewportOverlaps(vp, key) || key in tiles || key in pendingKeys) continue
                        val bx = key.quartX * 4
                        val bz = key.quartZ * 4
                        if (bx + tileBlocks <= vp.x0 - 128 || bx >= vp.x1 + 128 ||
                            bz + tileBlocks <= vp.z0 - 128 || bz >= vp.z1 + 128
                        ) continue
                        candidates.add(key)
                    }
                }
                candidates.sortBy { k ->
                    val dx = (k.quartX * 4 + tileBlocks / 2.0) - centerX
                    val dz = (k.quartZ * 4 + tileBlocks / 2.0) - centerZ
                    dx * dx + dz * dz
                }
                val budget = (inFlight - seedPending.size).coerceAtLeast(0).coerceAtMost(perCall)
                for (i in 0 until minOf(budget, candidates.size)) {
                    val key = candidates[i]
                    val rid = seedNextRequestId++
                    seedPending[rid] = key to now
                    batch.add(rid to key)
                }
            }
            if (batch.isNotEmpty()) {
                viewModelScope.launch(Dispatchers.IO) {
                    for ((rid, key) in batch) {
                        if (!sessionIsReady()) {
                            synchronized(seedLock) { seedPending.remove(rid) }
                            continue
                        }
                        send(Protocol.SEED_MAP_REQUEST) { w ->
                            Messages.SeedMapRequest(
                                rid, key.dimension, key.quartX, key.quartZ, key.quartY,
                                size, 0, key.spanQuarts,
                            ).encode(w)
                        }
                        if (!sessionIsReady()) {
                            synchronized(seedLock) { seedPending.remove(rid) }
                        }
                    }
                }
            }
        }
        if (v2 && (stateNow.capabilities and Protocol.CAP_SEED_STRUCTURES) != 0) requestSeedStructures(vp)
        if (v2 && (stateNow.capabilities and Protocol.CAP_SEED_TERRAIN) != 0) requestSeedTerrain(vp)
        if (v2 && seedReliefActive && (stateNow.capabilities and Protocol.CAP_SEED_RELIEF) != 0) requestSeedRelief(vp)
    }

    /** Structures déterministes : cellules de 512 blocs couvrant la vue (marge d'une demi-cellule). */
    private fun requestSeedStructures(vp: SeedViewport) {
        if (_mapState.value.seedUnavailable) return
        val st = _mapState.value
        val cell = Protocol.SEED_STRUCTURE_CELL_BLOCKS
        val margin = cell / 2
        val cxMin = Math.floorDiv(floor(vp.x0 - margin).toInt(), cell)
        val cxMax = Math.floorDiv(floor(vp.x1 + margin).toInt(), cell)
        val czMin = Math.floorDiv(floor(vp.z0 - margin).toInt(), cell)
        val czMax = Math.floorDiv(floor(vp.z1 + margin).toInt(), cell)
        val centerX = (vp.x0 + vp.x1) / 2.0
        val centerZ = (vp.z0 + vp.z1) / 2.0
        val now = System.currentTimeMillis()
        val batch = ArrayList<Pair<Int, SeedStructReq>>()
        synchronized(seedLock) {
            val it = seedStructPending.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (now - e.value.second > SEED_REQUEST_TIMEOUT_MS) it.remove()
            }
            val pendingKeys = HashSet<String>()
            seedStructPending.values.forEach { pendingKeys.add(it.first) }
            val candidates = ArrayList<Pair<Int, Int>>()
            for (cz in czMin..czMax) {
                for (cx in cxMin..cxMax) {
                    val key = "${vp.dimension}|$cx|$cz"
                    if (key in st.seedStructureCells || key in seedStructFailed || key in pendingKeys) continue
                    candidates.add(cx to cz)
                }
            }
            candidates.sortBy { (cx, cz) ->
                val dx = (cx * cell + cell / 2.0) - centerX
                val dz = (cz * cell + cell / 2.0) - centerZ
                dx * dx + dz * dz
            }
            val budget = (SEED_STRUCT_IN_FLIGHT - seedStructPending.size)
                .coerceAtLeast(0)
                .coerceAtMost(SEED_STRUCT_PER_CALL)
                .coerceAtMost(SEED_STRUCT_MAX_CELLS_PER_VIEW)
            for (i in 0 until minOf(budget, candidates.size)) {
                val (cx, cz) = candidates[i]
                val rid = seedNextRequestId++
                seedStructPending[rid] = "${vp.dimension}|$cx|$cz" to now
                batch.add(rid to SeedStructReq(vp.dimension, cx, cz))
            }
        }
        if (batch.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for ((rid, req) in batch) {
                if (!sessionIsReady()) {
                    synchronized(seedLock) { seedStructPending.remove(rid) }
                    continue
                }
                send(Protocol.SEED_STRUCTURES_REQUEST) { w ->
                    Messages.SeedStructuresRequest(rid, req.dimension, req.cellX, req.cellZ).encode(w)
                }
                if (!sessionIsReady()) {
                    synchronized(seedLock) { seedStructPending.remove(rid) }
                }
            }
        }
    }

    /** Terrain de surface (vraies textures de blocs) : uniquement à fort zoom (pixels par bloc >= seuil). */
    private fun requestSeedTerrain(vp: SeedViewport) {
        if (vp.pxPerBlock < SEED_TERRAIN_MIN_PPB) return
        if (_mapState.value.seedUnavailable) return
        val st = _mapState.value
        val cxMin = Math.floorDiv(floor(vp.x0).toInt(), 16)
        val cxMax = Math.floorDiv(floor(vp.x1).toInt(), 16)
        val czMin = Math.floorDiv(floor(vp.z0).toInt(), 16)
        val czMax = Math.floorDiv(floor(vp.z1).toInt(), 16)
        val centerX = (vp.x0 + vp.x1) / 2.0
        val centerZ = (vp.z0 + vp.z1) / 2.0
        val now = System.currentTimeMillis()
        val batch = ArrayList<Pair<Int, SeedTerrainReq>>()
        synchronized(seedLock) {
            val it = seedTerrainPending.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (now - e.value.second > SEED_REQUEST_TIMEOUT_MS) it.remove()
            }
            val pendingKeys = HashSet<String>()
            seedTerrainPending.values.forEach { pendingKeys.add(it.first) }
            val candidates = ArrayList<Pair<Int, Int>>()
            for (cz in czMin..czMax) {
                for (cx in cxMin..cxMax) {
                    val key = seedTerrainKey(vp.dimension, cx, cz)
                    if (key in st.seedTerrain || key in seedTerrainFailed || key in pendingKeys) continue
                    candidates.add(cx to cz)
                }
            }
            candidates.sortBy { (cx, cz) ->
                val dx = (cx * 16 + 8.0) - centerX
                val dz = (cz * 16 + 8.0) - centerZ
                dx * dx + dz * dz
            }
            val dimPrefix = "${vp.dimension}|"
            val loaded = st.seedTerrain.keys.count { it.startsWith(dimPrefix) }
            val remaining = (SEED_TERRAIN_MAX_CHUNKS - loaded - pendingKeys.size).coerceAtLeast(0)
            val budget = (SEED_TERRAIN_IN_FLIGHT - seedTerrainPending.size)
                .coerceAtLeast(0)
                .coerceAtMost(SEED_TERRAIN_PER_CALL)
                .coerceAtMost(remaining)
            for (i in 0 until minOf(budget, candidates.size)) {
                val (cx, cz) = candidates[i]
                val rid = seedNextRequestId++
                seedTerrainPending[rid] = seedTerrainKey(vp.dimension, cx, cz) to now
                batch.add(rid to SeedTerrainReq(vp.dimension, cx, cz))
            }
        }
        if (batch.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for ((rid, req) in batch) {
                if (!sessionIsReady()) {
                    synchronized(seedLock) { seedTerrainPending.remove(rid) }
                    continue
                }
                send(Protocol.SEED_TERRAIN_REQUEST) { w ->
                    Messages.SeedTerrainRequest(rid, req.dimension, req.chunkX, req.chunkZ).encode(w)
                }
                if (!sessionIsReady()) {
                    synchronized(seedLock) { seedTerrainPending.remove(rid) }
                }
            }
        }
    }

    /** Active/d?sactive les demandes de relief (calque Elevation) et relance la file. */
    fun setSeedReliefActive(active: Boolean) {
        if (seedReliefActive == active) return
        seedReliefActive = active
        if (active) scheduleSeedRefill()
    }

    /** Tuiles de relief (altitudes r?elles) couvrant la vue, LOD 1024/4096/8192 blocs, 32x32 points. */
    private fun requestSeedRelief(vp: SeedViewport) {
        if (!seedReliefActive) return
        if (_mapState.value.seedUnavailable) return
        val st = _mapState.value
        val size = Protocol.SEED_RELIEF_DEFAULT_SIZE
        val viewBlocks = maxOf(vp.x1 - vp.x0, vp.z1 - vp.z0)
        val span = when {
            viewBlocks <= SEED_LOD0_MAX_BLOCKS -> 1024
            viewBlocks <= SEED_LOD1_MAX_BLOCKS -> 4096
            else -> Protocol.SEED_RELIEF_MAX_SPAN_BLOCKS
        }
        val centerX = (vp.x0 + vp.x1) / 2.0
        val centerZ = (vp.z0 + vp.z1) / 2.0
        var txMin = Math.floorDiv(floor(vp.x0 - span / 2.0).toInt(), span)
        var txMax = Math.floorDiv(floor(vp.x1 + span / 2.0).toInt(), span)
        var tzMin = Math.floorDiv(floor(vp.z0 - span / 2.0).toInt(), span)
        var tzMax = Math.floorDiv(floor(vp.z1 + span / 2.0).toInt(), span)
        if (txMax - txMin + 1 > SEED_RELIEF_MAX_TILES_PER_VIEW) {
            val ctx = Math.floorDiv(floor(centerX).toInt(), span)
            txMin = ctx - SEED_RELIEF_MAX_TILES_PER_VIEW / 2
            txMax = ctx + SEED_RELIEF_MAX_TILES_PER_VIEW / 2
        }
        if (tzMax - tzMin + 1 > SEED_RELIEF_MAX_TILES_PER_VIEW) {
            val ctz = Math.floorDiv(floor(centerZ).toInt(), span)
            tzMin = ctz - SEED_RELIEF_MAX_TILES_PER_VIEW / 2
            tzMax = ctz + SEED_RELIEF_MAX_TILES_PER_VIEW / 2
        }
        val now = System.currentTimeMillis()
        val batch = ArrayList<Pair<Int, SeedReliefReq>>()
        synchronized(seedLock) {
            val it = seedReliefPending.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (now - e.value.second > SEED_REQUEST_TIMEOUT_MS) it.remove()
            }
            val pendingKeys = HashSet<String>()
            seedReliefPending.values.forEach { pendingKeys.add(it.first) }
            val candidates = ArrayList<SeedReliefReq>()
            for (tz in tzMin..tzMax) {
                for (tx in txMin..txMax) {
                    val bx = tx * span
                    val bz = tz * span
                    if (bx + span <= vp.x0 - span || bx >= vp.x1 + span ||
                        bz + span <= vp.z0 - span || bz >= vp.z1 + span
                    ) continue
                    val key = reliefKey(vp.dimension, bx, bz, span)
                    if (key in st.seedRelief || key in seedReliefFailed || key in pendingKeys) continue
                    candidates.add(SeedReliefReq(vp.dimension, bx, bz, span, size))
                }
            }
            candidates.sortBy { req ->
                val dx = (req.blockX + span / 2.0) - centerX
                val dz = (req.blockZ + span / 2.0) - centerZ
                dx * dx + dz * dz
            }
            val dimPrefix = "${vp.dimension}|"
            val loaded = st.seedRelief.keys.count { it.startsWith(dimPrefix) }
            val remaining = (SEED_RELIEF_MAX_TILES - loaded - pendingKeys.size).coerceAtLeast(0)
            val budget = (SEED_RELIEF_IN_FLIGHT - seedReliefPending.size)
                .coerceAtLeast(0)
                .coerceAtMost(SEED_RELIEF_PER_CALL)
                .coerceAtMost(remaining)
            for (i in 0 until minOf(budget, candidates.size)) {
                val req = candidates[i]
                val rid = seedNextRequestId++
                seedReliefPending[rid] = reliefKey(req.dimension, req.blockX, req.blockZ, req.span) to now
                batch.add(rid to req)
            }
        }
        if (batch.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            for ((rid, req) in batch) {
                if (!sessionIsReady()) {
                    synchronized(seedLock) { seedReliefPending.remove(rid) }
                    continue
                }
                send(Protocol.SEED_RELIEF_REQUEST) { w ->
                    Messages.SeedReliefRequest(rid, req.dimension, req.blockX, req.blockZ, req.span, req.size).encode(w)
                }
                if (!sessionIsReady()) {
                    synchronized(seedLock) { seedReliefPending.remove(rid) }
                }
            }
        }
    }

    /** Recherche avanc?e c?t? PC : structure/biome le plus proche, combinaison, conditions de terrain. */
    fun searchSeed(
        kind: Int,
        dimension: String,
        originX: Int,
        originZ: Int,
        maxRadius: Int = 8000,
        primary: String = "",
        secondary: String = "",
        maxDistance: Int = 0,
        minRadius: Int = 0,
    ) {
        val world = _state.value.world
        val caps = _state.value.capabilities
        val base = SeedSearchUi(kind = kind, originX = originX, originZ = originZ)
        if ((caps and Protocol.CAP_SEED_SEARCH) == 0) {
            _mapState.update {
                it.copy(seedSearch = base.copy(message = "Mets a jour le mod PC (protocole P6)."), revision = it.revision + 1)
            }
            return
        }
        if (world == null || world.seed == 0L) {
            _mapState.update {
                it.copy(seedSearch = base.copy(message = "Graine indisponible (fonctionne en solo)."), revision = it.revision + 1)
            }
            return
        }
        if (!sessionIsReady()) {
            _mapState.update {
                it.copy(seedSearch = base.copy(message = "Non connecte au PC."), revision = it.revision + 1)
            }
            return
        }
        val rid = synchronized(seedLock) {
            val id = seedNextRequestId++
            seedSearchPendingId = id
            id
        }
        _mapState.update {
            it.copy(seedSearch = base.copy(loading = true), revision = it.revision + 1)
        }
        val radius = maxRadius.coerceIn(1, Protocol.SEED_SEARCH_MAX_RADIUS)
        val maxD = maxDistance.coerceIn(0, Protocol.SEED_SEARCH_MAX_RADIUS)
        val minR = minRadius.coerceIn(0, 1024)
        val p = primary.trim().take(128)
        val s = secondary.trim().take(128)
        viewModelScope.launch(Dispatchers.IO) {
            send(Protocol.SEED_SEARCH_REQUEST) { w ->
                Messages.SeedSearchRequest(rid, kind, dimension, originX, originZ, radius, p, s, maxD, minR).encode(w)
            }
        }
    }

    fun clearSeedSearch() {
        synchronized(seedLock) { seedSearchPendingId = null }
        _mapState.update { it.copy(seedSearch = SeedSearchUi(), revision = it.revision + 1) }
    }

    private fun checkPlayerLayerAndArrivals(p: PlayerUi) {
        val cur = _mapState.value
        val (kind, y) = computeLayer(cur.requestedMode, cur.mapY, p)
        if (kind != cur.mode || y != cur.sliceY) reloadLayer(force = false)
        val st = _mapState.value
        val hits = st.waypoints.filter {
            it.temporary && it.dimension == st.dimension &&
                abs(it.x - p.x) <= 3.5 && abs(it.z - p.z) <= 3.5
        }
        if (hits.isEmpty()) return
        val ids = hits.map { it.id }.toSet()
        _mapState.update {
            it.copy(
                waypoints = it.waypoints.filterNot { w -> w.id in ids },
                selectedWaypointId = it.selectedWaypointId?.takeUnless { id -> id in ids },
                trackedWaypointId = it.trackedWaypointId?.takeUnless { id -> id in ids },
                revision = it.revision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { ids.forEach { mapStore.deleteWaypoint(it) } }
        val first = hits.first()
        addLog("Waypoint atteint : ${first.name}")
        _state.update { it.copy(notice = "Waypoint atteint : ${first.name}") }
    }

    /** Active/désactive le radar d'entités (message ENTITIES) sur la carte. */
    fun setEntitiesEnabled(enabled: Boolean) {
        if (entitiesActive == enabled) return
        entitiesActive = enabled
        _mapState.update {
            it.copy(
                entitiesEnabled = enabled,
                entities = if (enabled) it.entities else emptyList(),
                revision = it.revision + 1,
            )
        }
        if (sessionIsReady()) {
            viewModelScope.launch(Dispatchers.IO) {
                if (!sessionIsReady()) return@launch
                sendSubscriptions()
            }
        }
    }

    private fun sendSubscriptions() {
        val active = mapActive
        val st = _mapState.value
        val requested = st.requestedMode
        val mapY = if (requested == Protocol.MAP_KIND_CAVE) st.mapY else Protocol.MAP_Y_AUTO
        send(Protocol.SET_SUBSCRIPTIONS) {
            Messages.Subscriptions(
                mapEnabled = active,
                mapRadiusChunks = if (active) MAP_RADIUS_CHUNKS else 0,
                stateRateHz = 10,
                eventsEnabled = false,
                inventoryEnabled = true,
                mapMode = requested,
                entitiesEnabled = entitiesActive,
                mapY = mapY,
            ).encode(it)
        }
    }

    // ------------------------------------------------------------ waypoints

    fun addWaypoint(
        x: Double, y: Double, z: Double, name: String, colorArgb: Int, kind: Int = 0,
        icon: String = "", group: String = "", setName: String = "default", temporary: Boolean = false,
    ) {
        val world = _state.value.world ?: return
        val cleanName = name.trim().take(32).ifBlank { "Waypoint" }
        val cleanSet = setName.trim().ifBlank { "default" }.take(24)
        if (cleanSet !in prefs.knownSets) prefs.knownSets = prefs.knownSets + cleanSet
        val worldKey = world.worldKey
        val dimension = world.dimension
        viewModelScope.launch(Dispatchers.IO) {
            val wp = mapStore.addWaypoint(
                worldKey, dimension, x, y, z, cleanName, colorArgb, kind,
                icon, group.trim().take(24), cleanSet, temporary,
            ) ?: return@launch
            _mapState.update { st ->
                if (st.worldKey == worldKey && st.dimension == dimension) {
                    val ways = st.waypoints + wp
                    st.copy(
                        waypoints = ways, waypointSets = buildSets(ways, st.waypointSets),
                        revision = st.revision + 1,
                    )
                } else {
                    st
                }
            }
            addLog("Waypoint « ${wp.name} » ajouté (${oneDecimal(wp.x)}, ${oneDecimal(wp.y)}, ${oneDecimal(wp.z)})")
        }
    }

    fun updateWaypoint(wp: Waypoint) {
        if (wp.setName.isNotBlank() && wp.setName !in prefs.knownSets) prefs.knownSets = prefs.knownSets + wp.setName
        _mapState.update { st ->
            if (st.worldKey != wp.worldKey || st.dimension != wp.dimension) return@update st
            val ways = st.waypoints.map { if (it.id == wp.id) wp else it }
            st.copy(
                waypoints = ways, waypointSets = buildSets(ways, st.waypointSets),
                trackedWaypointId = if (st.trackedWaypointId == wp.id && wp.dimension != st.dimension) null else st.trackedWaypointId,
                revision = st.revision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { mapStore.saveWaypoint(wp) }
    }

    fun deleteWaypoint(id: Long) {
        val removed = _mapState.value.waypoints.firstOrNull { it.id == id }
        _mapState.update { st ->
            st.copy(
                waypoints = st.waypoints.filterNot { it.id == id },
                deletedWaypoint = removed ?: st.deletedWaypoint,
                selectedWaypointId = if (st.selectedWaypointId == id) null else st.selectedWaypointId,
                trackedWaypointId = if (st.trackedWaypointId == id) null else st.trackedWaypointId,
                revision = st.revision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            mapStore.deleteWaypoint(id)
        }
    }

    /** Annule la dernière suppression de waypoint. */
    fun undoDeleteWaypoint() {
        val wp = _mapState.value.deletedWaypoint ?: return
        _mapState.update { st ->
            if (st.worldKey != wp.worldKey || st.dimension != wp.dimension) {
                st.copy(deletedWaypoint = null)
            } else {
                val ways = (st.waypoints.filterNot { it.id == wp.id } + wp)
                st.copy(waypoints = ways, waypointSets = buildSets(ways, st.waypointSets), deletedWaypoint = null, revision = st.revision + 1)
            }
        }
        viewModelScope.launch(Dispatchers.IO) { mapStore.saveWaypoint(wp) }
        addLog("Suppression annulée : « ${wp.name} »")
    }

    fun dismissDeletedWaypoint() {
        _mapState.update { it.copy(deletedWaypoint = null) }
    }

    fun setWaypointSearch(query: String) {
        val clean = query.take(32)
        if (_mapState.value.waypointSearch == clean) return
        _mapState.update { it.copy(waypointSearch = clean, revision = it.revision + 1) }
    }

    fun setWaypointSort(sort: Int) {
        val s = sort.coerceIn(0, 2)
        if (_mapState.value.waypointSort == s) return
        _mapState.update { it.copy(waypointSort = s, revision = it.revision + 1) }
    }

    fun toggleWaypointSet(name: String, enabled: Boolean) {
        val disabled = prefs.disabledSets.toMutableSet()
        if (enabled) disabled.remove(name) else disabled.add(name)
        prefs.disabledSets = disabled
        _mapState.update { st ->
            st.copy(
                waypointSets = st.waypointSets.map { if (it.name == name) it.copy(enabled = enabled) else it },
                revision = st.revision + 1,
            )
        }
    }

    /** Crée un set vide (nom conservé même sans waypoint). */
    fun createWaypointSet(name: String) {
        val clean = name.trim().take(24)
        if (clean.isBlank() || clean == "default") return
        val known = prefs.knownSets + clean
        prefs.knownSets = known
        _mapState.update { st ->
            st.copy(
                waypointSets = WaypointLogic.mergeSets(st.waypoints, st.waypointSets, known, prefs.disabledSets),
                revision = st.revision + 1,
            )
        }
        addLog("Set « $clean » créé")
    }

    /** Renomme un set (et tous ses waypoints dans le monde courant, toutes dimensions). */
    fun renameWaypointSet(oldName: String, newName: String) {
        val cleanOld = oldName.trim().take(24)
        val cleanNew = newName.trim().take(24)
        if (cleanOld.isBlank() || cleanOld == "default" || cleanNew == cleanOld) return
        // Pas de fusion silencieuse : refuse default et tout set déjà existant.
        if (cleanNew.isBlank() || cleanNew == "default") return
        if (prefs.knownSets.contains(cleanNew) || _mapState.value.waypointSets.any { it.name == cleanNew }) return
        val world = _state.value.world ?: return
        val worldKey = world.worldKey
        val st = _mapState.value
        val enabledOld = st.waypointSets.firstOrNull { it.name == cleanOld }?.enabled ?: true
        val known = (prefs.knownSets - cleanOld) + cleanNew
        prefs.knownSets = known
        val disabled = prefs.disabledSets.toMutableSet()
        disabled.remove(cleanOld)
        if (enabledOld) disabled.remove(cleanNew) else disabled.add(cleanNew)
        prefs.disabledSets = disabled
        _mapState.update { cur ->
            val ways = cur.waypoints.map { if (it.setName == cleanOld) it.copy(setName = cleanNew) else it }
            val base = cur.waypointSets.filterNot { it.name == cleanOld || it.name == cleanNew } +
                WaypointSet(cleanNew, enabledOld)
            cur.copy(
                waypoints = ways,
                waypointSets = WaypointLogic.mergeSets(ways, base, known, disabled),
                deletedWaypoint = cur.deletedWaypoint?.let { if (it.setName == cleanOld) it.copy(setName = cleanNew) else it },
                revision = cur.revision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { mapStore.renameWaypointSet(worldKey, cleanOld, cleanNew) }
        addLog("Set « $cleanOld » renommé en « $cleanNew »")
    }

    /** Supprime un set et tous ses waypoints (toutes dimensions du monde courant). */
    fun deleteWaypointSet(name: String) {
        val clean = name.trim()
        if (clean.isBlank() || clean == "default") return
        val world = _state.value.world ?: return
        val worldKey = world.worldKey
        val removedIds = _mapState.value.waypoints.filter { it.setName == clean }.map { it.id }.toSet()
        prefs.knownSets = prefs.knownSets - clean
        prefs.disabledSets = prefs.disabledSets - clean
        _mapState.update { st ->
            val ways = st.waypoints.filterNot { it.setName == clean }
            st.copy(
                waypoints = ways,
                waypointSets = WaypointLogic.mergeSets(
                    ways, st.waypointSets.filterNot { it.name == clean }, prefs.knownSets, prefs.disabledSets,
                ),
                deletedWaypoint = if (st.deletedWaypoint?.setName == clean) null else st.deletedWaypoint,
                selectedWaypointId = st.selectedWaypointId?.takeUnless { it in removedIds },
                trackedWaypointId = st.trackedWaypointId?.takeUnless { it in removedIds },
                revision = st.revision + 1,
            )
        }
        viewModelScope.launch(Dispatchers.IO) { mapStore.deleteWaypointSet(worldKey, clean) }
        addLog("Set « $clean » supprimé (${removedIds.size} waypoint(s))")
    }

    /** Sélectionne un waypoint (fiche détail) ou null. */
    fun selectWaypoint(id: Long?) {
        val next = id?.takeIf { target -> _mapState.value.waypoints.any { it.id == target } }
        if (_mapState.value.selectedWaypointId == next) return
        _mapState.update { it.copy(selectedWaypointId = next, revision = it.revision + 1) }
    }

    /** Suit un waypoint (flèche + distance) ou arrête le suivi avec null. */
    fun trackWaypoint(id: Long?) {
        val next = if (id == null) null else {
            _mapState.value.waypoints.firstOrNull { it.id == id && it.dimension == _mapState.value.dimension }?.id
        }
        if (_mapState.value.trackedWaypointId == next) return
        _mapState.update { it.copy(trackedWaypointId = next, revision = it.revision + 1) }
        if (next != null) addLog("Suivi : ${_mapState.value.waypoints.firstOrNull { it.id == next }?.name.orEmpty()}")
    }

    /** Exporte les waypoints du monde/dimension courants en JSON (presse-papiers ou fichier). */
    fun exportWaypointsJson(): String {
        val st = _mapState.value
        val arr = JSONArray()
        for (wp in st.waypoints) {
            arr.put(
                JSONObject()
                    .put("name", wp.name)
                    .put("x", wp.x).put("y", wp.y).put("z", wp.z)
                    .put("color", wp.colorArgb)
                    .put("kind", wp.kind)
                    .put("icon", wp.icon)
                    .put("group", wp.group)
                    .put("set", wp.setName)
                    .put("temporary", wp.temporary),
            )
        }
        return arr.toString(2)
    }

    /** Importe des waypoints depuis un JSON (export MineSide ou liste d'objets {name,x,y,z,...}). */
    fun importWaypointsJson(text: String) {
        val world = _state.value.world ?: return
        val worldKey = world.worldKey
        val dimension = world.dimension
        viewModelScope.launch(Dispatchers.IO) {
            val parsed = runCatching {
                val arr = JSONArray(text.trim())
                val out = ArrayList<Waypoint>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val x = o.optDouble("x", Double.NaN)
                    val y = o.optDouble("y", 64.0)
                    val z = o.optDouble("z", Double.NaN)
                    if (x.isNaN() || z.isNaN()) continue
                    val name = o.optString("name", "Waypoint").trim().take(32).ifBlank { "Waypoint" }
                    val color = o.optInt("color", 0xFFFFFFFF.toInt())
                    val kind = o.optInt("kind", 0)
                    val icon = o.optString("icon", "")
                    val group = o.optString("group", "").take(24)
                    val set = o.optString("set", "default").take(24).ifBlank { "default" }
                    val temporary = o.optBoolean("temporary", false)
                    val wp = mapStore.addWaypoint(worldKey, dimension, x, y, z, name, color, kind, icon, group, set, temporary)
                    if (wp != null) out.add(wp)
                }
                out
            }.getOrDefault(emptyList())
            if (parsed.isEmpty()) {
                addLog("Import waypoints : aucun waypoint valide")
                _state.update { it.copy(notice = "Import waypoints : aucun waypoint valide") }
                return@launch
            }
            _mapState.update { st ->
                if (st.worldKey != worldKey || st.dimension != dimension) return@update st
                val ways = (st.waypoints + parsed).distinctBy { it.id }
                parsed.forEach { wp -> if (wp.setName.isNotBlank() && wp.setName !in prefs.knownSets) prefs.knownSets = prefs.knownSets + wp.setName }
                st.copy(waypoints = ways, waypointSets = buildSets(ways, st.waypointSets), revision = st.revision + 1)
            }
            addLog("${parsed.size} waypoint(s) importé(s)")
            _state.update { it.copy(notice = "${parsed.size} waypoint(s) importé(s)") }
        }
    }

    /** Partage un waypoint dans le chat Minecraft (via le mod, SEND_CHAT). */
    fun shareWaypointToChat(wp: Waypoint) {
        val text = "Waypoint ${wp.name}: ${oneDecimal(wp.x)} ${oneDecimal(wp.y)} ${oneDecimal(wp.z)}"
        sendChatToMinecraft(text)
    }

    /** Envoie un message dans le chat Minecraft (mod >= P3). */
    fun sendChatToMinecraft(text: String) {
        val clean = text.replace('\n', ' ').trim().take(256)
        if (clean.isEmpty() || !sessionIsReady()) return
        viewModelScope.launch(Dispatchers.IO) {
            if (!sessionIsReady()) return@launch
            send(Protocol.SEND_CHAT) { Messages.SendChat(clean).encode(it) }
        }
    }

    // ------------------------------------------------------------ gestion de la carte

    fun clearCurrentMap(wholeWorld: Boolean) {
        val world = _state.value.world ?: return
        val worldKey = world.worldKey
        val dimension = world.dimension
        viewModelScope.launch(Dispatchers.IO) {
            synchronized(seedLock) {
                seedPending.clear(); seedStructPending.clear(); seedStructFailed.clear(); seedTerrainPending.clear(); seedTerrainFailed.clear(); seedReliefPending.clear(); seedReliefFailed.clear(); seedSearchPendingId = null
            }
            if (wholeWorld) mapStore.clearWorld(worldKey) else mapStore.clearDimension(worldKey, dimension)
            synchronized(seedLock) {
                if (wholeWorld) seedLoadedDims.removeAll { it.startsWith("$worldKey|") }
                else seedLoadedDims.removeAll { it.startsWith("$worldKey|") && it.endsWith("|$dimension") }
            }
            val stats = mapStore.stats()
            _mapState.update { st ->
                if (st.worldKey != worldKey || (!wholeWorld && st.dimension != dimension)) return@update st
                st.copy(
                    chunks = emptyMap(), live = emptySet(),
                    waypoints = if (wholeWorld) emptyList() else st.waypoints,
                    waypointSets = if (wholeWorld) buildSets(emptyList(), emptyList()) else st.waypointSets,
                    deletedWaypoint = if (wholeWorld) null else st.deletedWaypoint,
                    seedTiles = if (wholeWorld) emptyMap() else st.seedTiles.filterValues { it.dimension != dimension },
                    seedStructures = if (wholeWorld) emptyMap() else st.seedStructures.filterKeys { !it.startsWith("$dimension|") },
                    seedStructureCells = if (wholeWorld) emptySet() else st.seedStructureCells.filterTo(HashSet()) { !it.startsWith("$dimension|") },
                    seedTerrain = if (wholeWorld) emptyMap() else st.seedTerrain.filterKeys { !it.startsWith("$dimension|") },
                    seedRelief = if (wholeWorld) emptyMap() else st.seedRelief.filterKeys { !it.startsWith("$dimension|") },
                    seedSearch = if (wholeWorld || st.dimension == dimension) SeedSearchUi() else st.seedSearch,
                    selectedWaypointId = if (wholeWorld) null else st.selectedWaypointId,
                    trackedWaypointId = if (wholeWorld) null else st.trackedWaypointId?.takeIf { id -> st.waypoints.any { it.id == id && it.dimension == st.dimension } },
                    storedChunks = stats.first, storeBytes = stats.second,
                    revision = st.revision + 1,
                )
            }
            addLog(if (wholeWorld) "Carte du monde effacée" else "Carte de la dimension effacée")
            _state.update { it.copy(notice = if (wholeWorld) "Carte du monde effacée" else "Carte de la dimension effacée") }
        }
    }

    fun optimizeMapStore() {
        viewModelScope.launch(Dispatchers.IO) {
            mapStore.vacuum()
            val stats = mapStore.stats()
            _mapState.update { it.copy(storedChunks = stats.first, storeBytes = stats.second, revision = it.revision + 1) }
            addLog("Base carte compactée (${stats.second / 1024} Ko)")
            _state.update { it.copy(notice = "Base carte compactée (${stats.second / 1024} Ko)") }
        }
    }

    private fun backupFile(): File = File(getApplication<Application>().filesDir, "mineside_map_backup.db")

    fun backupMapStore() {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = mapStore.backupTo(backupFile())
            addLog(if (ok) "Sauvegarde de la carte créée" else "Échec de la sauvegarde de la carte")
            _state.update { it.copy(notice = if (ok) "Sauvegarde de la carte créée" else "Échec de la sauvegarde de la carte") }
        }
    }

    fun restoreMapStore() {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = mapStore.restoreFrom(backupFile())
            if (ok) {
                loadedMapKey = null
                loadedSeedTag = ""
                synchronized(seedLock) {
                    seedPending.clear(); seedStructPending.clear(); seedStructFailed.clear(); seedTerrainPending.clear(); seedTerrainFailed.clear(); seedReliefPending.clear(); seedReliefFailed.clear(); seedSearchPendingId = null
                    seedLoadedDims.clear(); seedUnavailableStreak = 0
                }
                withContext(Dispatchers.Main) { reloadLayer(force = true) }
                addLog("Carte restaurée depuis la sauvegarde")
                _state.update { it.copy(notice = "Carte restaurée depuis la sauvegarde") }
            } else {
                addLog("Aucune sauvegarde valide à restaurer")
                _state.update { it.copy(notice = "Aucune sauvegarde valide à restaurer") }
            }
        }
    }

    fun refreshMapStoreStats() {
        viewModelScope.launch(Dispatchers.IO) {
            val stats = mapStore.stats()
            _mapState.update { it.copy(storedChunks = stats.first, storeBytes = stats.second, revision = it.revision + 1) }
        }
    }

    private fun switchMapWorld(worldKey: String, dimension: String, force: Boolean = false) {
        if (force) loadedMapKey = null
        reloadLayer(force = false)
    }

    private fun oneDecimal(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    private fun autoMarkLabel(kind: Int): String = when (kind) {
        Protocol.MARK_DEATH -> "Mort"
        Protocol.MARK_RESPAWN -> "Réapparition"
        Protocol.MARK_PORTAL -> "Portail du Nether"
        Protocol.MARK_BANNER -> "Bannière"
        Protocol.MARK_LODESTONE -> "Magnétite"
        else -> "Marque"
    }

    private fun autoMarkIcon(kind: Int): String = when (kind) {
        Protocol.MARK_DEATH -> "skull"
        Protocol.MARK_RESPAWN -> "bed"
        Protocol.MARK_PORTAL -> "portal"
        Protocol.MARK_BANNER -> "banner"
        Protocol.MARK_LODESTONE -> "lodestone"
        else -> "star"
    }

    private fun autoMarkColor(kind: Int): Int = when (kind) {
        Protocol.MARK_DEATH -> 0xFFFF5555.toInt()
        Protocol.MARK_RESPAWN -> 0xFF55FFFF.toInt()
        Protocol.MARK_PORTAL -> 0xFFAA55FF.toInt()
        Protocol.MARK_BANNER -> 0xFFFFAA00.toInt()
        Protocol.MARK_LODESTONE -> 0xFFCCCCCC.toInt()
        else -> 0xFFFFFFFF.toInt()
    }

    fun clearError() {
        if (_state.value.error != null) _state.update { it.copy(error = null) }
    }

    fun wifiConnected(): Boolean {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    // ------------------------------------------------------------ connexion

    private suspend fun runConnect(host: String, port: Int, transport: Transport) {
        _state.update {
            it.copy(
                status = ConnectionStatus.CONNECTING, error = null, notice = "Connexion à $host:$port…",
                rttMs = null, world = null, player = null, inventory = null, lastDataAtMs = 0L,
                serverVersion = null, protocolVersion = 0, capabilities = 0, pairingOpen = false,
            )
        }
        addLog("Connexion à $host:$port (${transport.label})")
        prefs.lastTransport = transport.storageKey
        if (transport == Transport.WIFI) prefs.lastHost = host

        withContext(Dispatchers.IO) {
            try {
                val hasToken = prefs.token != null && prefs.pairedDeviceId != null && prefs.pinSpkiHex != null
                val first = Tls.connect(host, port, if (hasToken) prefs.pinSpkiHex else null)
                var session = Session(first)
                var spkiHex = first.spkiHex
                activeSession = session
                session.setReadTimeout(8000)

                if (hasToken) {
                    addLog("Authentification de l'appareil appairé")
                    sendHello(session, authMode = 1)
                    var ack = readHelloAck(session)
                    applyServerInfo(ack)
                    val w = PayloadWriter()
                    Messages.Auth(prefs.pairedDeviceId!!, prefs.token!!).encode(w)
                    session.send(Protocol.AUTH, w.toByteArray())
                    val frame = session.read() ?: throw FlowException("Le PC a fermé la connexion.")
                    when (frame.type) {
                        Protocol.AUTH_OK -> {
                            val ok = Messages.AuthOk.decode(PayloadReader(frame.payload))
                            onAuthenticated(session, ack.copy(modVersion = ok.modVersion.ifBlank { ack.modVersion }), spkiHex)
                            return@withContext
                        }
                        Protocol.ERROR -> {
                            val err = Messages.Error.decode(PayloadReader(frame.payload))
                            if (err.code != Protocol.ERR_AUTH_FAILED) throw FlowException(errorText(err))
                            addLog("Jeton refusé par le PC : nouvel appairage nécessaire")
                            session.close()
                            activeSession = null
                            prefs.clearPairing()
                            _state.update { it.copy(paired = false) }
                            val next = Tls.connect(host, port, null)
                            session = Session(next)
                            spkiHex = next.spkiHex
                            activeSession = session
                            session.setReadTimeout(8000)
                        }
                        else -> throw FlowException("Réponse inattendue du PC (0x${frame.type.toString(16)}).")
                    }
                }

                sendHello(session, authMode = 0)
                val ack = readHelloAck(session)
                applyServerInfo(ack)
                if (!ack.pairingOpen) {
                    throw FlowException("Fenêtre d'appairage fermée. Sur le PC, tape /mineside pair, puis réessaie dans les 2 minutes.")
                }
                pending = PendingPair(session, spkiHex, ack, host, port)
                _state.update {
                    it.copy(
                        status = ConnectionStatus.AWAITING_PAIR_CODE, pairingOpen = true, error = null,
                        notice = "Fenêtre d'appairage ouverte : recopie le code à 6 chiffres affiché sur le PC.",
                    )
                }
                addLog("Fenêtre d'appairage ouverte")
            } catch (e: CancellationException) {
                throw e
            } catch (e: FlowException) {
                fail(e.message ?: "Erreur")
            } catch (e: Exception) {
                fail(describe(e))
            }
        }
    }

    private fun sendHello(session: Session, authMode: Int) {
        val w = PayloadWriter()
        Messages.Hello(Protocol.VERSION, APP_VERSION, prefs.deviceId, prefs.deviceName, authMode).encode(w)
        session.send(Protocol.HELLO, w.toByteArray())
    }

    private fun readHelloAck(session: Session): Messages.HelloAck {
        val frame = session.read() ?: throw FlowException("Le PC a fermé la connexion.")
        val r = PayloadReader(frame.payload)
        return when (frame.type) {
            Protocol.HELLO_ACK -> {
                val ack = Messages.HelloAck.decode(r)
                if (ack.proto < Protocol.VERSION) throw FlowException("Le mod PC est trop ancien (protocole ${ack.proto}).")
                ack
            }
            Protocol.ERROR -> throw FlowException(errorText(Messages.Error.decode(r)))
            else -> throw FlowException("Réponse inattendue du PC (0x${frame.type.toString(16)}).")
        }
    }

    private fun applyServerInfo(ack: Messages.HelloAck) {
        _state.update {
            it.copy(
                serverVersion = ack.modVersion, protocolVersion = ack.proto, capabilities = ack.capabilities,
                pairingOpen = ack.pairingOpen,
            )
        }
    }

    private fun onAuthenticated(session: Session, ack: Messages.HelloAck?, spkiHex: String) {
        if (activeSession !== session) {
            session.close()
            return
        }
        pending = null
        session.setReadTimeout(0)
        _state.update {
            it.copy(
                status = ConnectionStatus.CONNECTED, error = null, notice = null, paired = true,
                deviceName = prefs.deviceName,
                serverVersion = ack?.modVersion ?: it.serverVersion,
                protocolVersion = ack?.proto ?: it.protocolVersion,
                capabilities = ack?.capabilities ?: it.capabilities,
                pairingOpen = false, lastDataAtMs = 0L,
            )
        }
        addLog("Connecté (TLS 1.3, empreinte ${spkiHex.take(12)}…)")
        loadedMapKey = null
        loadedSeedTag = ""
        synchronized(seedLock) { seedPending.clear() }
        _mapState.update { it.copy(live = emptySet(), entities = emptyList(), autoMarks = emptyList()) }
        sendSubscriptions()
        requestSync()
        startReadLoop(session)
        startPingLoop(session)
    }

    private fun startReadLoop(session: Session) {
        loopJob?.cancel()
        loopJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                while (isActive) {
                    val frame = session.read() ?: break
                    dispatch(session, frame)
                    if (frame.type == Protocol.BYE) break
                }
                if (activeSession === session) handleDisconnect(session, "Déconnecté par le PC.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeSession === session) handleDisconnect(session, "Connexion perdue : ${describe(e)}")
            }
        }
    }

    private fun startPingLoop(session: Session) {
        pingJob?.cancel()
        pingJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive && activeSession === session) {
                delay(5_000)
                if (activeSession !== session) break
                try {
                    val w = PayloadWriter()
                    Messages.PingPong(System.currentTimeMillis()).encode(w)
                    session.send(Protocol.PING, w.toByteArray())
                } catch (e: IOException) {
                    break
                }
            }
        }
    }

    private fun handleDisconnect(session: Session, message: String) {
        if (activeSession !== session) return
        activeSession = null
        pending = null
        mapActive = false
        pingJob?.cancel()
        pingJob = null
        session.close()
        loadedMapKey = null
        loadedSeedTag = ""
        synchronized(seedLock) { seedPending.clear() }
        _mapState.update { it.copy(live = emptySet(), entities = emptyList(), autoMarks = emptyList()) }
        _state.update {
            it.copy(
                status = ConnectionStatus.DISCONNECTED, error = message, notice = null, rttMs = null,
                pairingOpen = false, lastDataAtMs = 0L,
            )
        }
        addLog(message)
    }

    private fun dispatch(session: Session, frame: Frame) {
        if (activeSession !== session) return
        val r = PayloadReader(frame.payload)
        try {
            when (frame.type) {
                Protocol.PING -> {
                    val ping = Messages.PingPong.decode(r)
                    val w = PayloadWriter()
                    ping.encode(w)
                    session.send(Protocol.PONG, w.toByteArray())
                }
                Protocol.PONG -> {
                    val pong = Messages.PingPong.decode(r)
                    val rtt = (System.currentTimeMillis() - pong.timestampMs).coerceIn(0, 60_000)
                    _state.update { it.copy(rttMs = rtt) }
                }
                Protocol.WORLD_STATE -> {
                    val w = Messages.WorldState.decode(r)
                    _state.update {
                        it.copy(
                            world = WorldUi(
                                w.worldKey, w.worldName, w.serverAddress, w.dimension, w.dayTime, w.gameTime, w.biome,
                                w.flags, w.difficulty, w.seaLevel, w.seed,
                            ),
                            lastDataAtMs = System.currentTimeMillis(),
                        )
                    }
                    switchMapWorld(w.worldKey, w.dimension)
                }
                Protocol.PLAYER_STATE -> {
                    val p = Messages.PlayerState.decode(r)
                    val ui = PlayerUi(
                        p.flags, p.x, p.y, p.z, p.yaw, p.pitch, p.health, p.maxHealth, p.absorption, p.food, p.saturation,
                        p.armor, p.xpLevel, p.xpProgress, p.air,
                        p.effects.map { e -> EffectUi(e.id, e.amplifier, e.durationTicks) },
                        p.skyAccess != 0,
                    )
                    _state.update {
                        it.copy(player = ui, lastDataAtMs = System.currentTimeMillis())
                    }
                    checkPlayerLayerAndArrivals(ui)
                }
                Protocol.INVENTORY_FULL -> {
                    val inv = Messages.InventoryFull.decode(r)
                    _state.update { it.copy(inventory = InventoryUi(inv.syncId, inv.slots), lastDataAtMs = System.currentTimeMillis()) }
                }
                Protocol.INVENTORY_SLOT -> {
                    val delta = Messages.InventorySlot.decode(r)
                    val slot = delta.slot
                    if (slot.index !in 0 until Protocol.INVENTORY_SLOTS) return
                    _state.update { st ->
                        val current = st.inventory
                        if (current == null || current.syncId != delta.syncId || current.slots.size != Protocol.INVENTORY_SLOTS) {
                            return@update st
                        }
                        val slots = current.slots.toMutableList()
                        slots[slot.index] = slot
                        st.copy(inventory = InventoryUi(delta.syncId, slots), lastDataAtMs = System.currentTimeMillis())
                    }
                }
                Protocol.MAP_CHUNK -> {
                    val mc = Messages.MapChunk.decode(r)
                    val tile = ChunkTile.from(mc)
                    val world = _state.value.world
                    val worldKey = world?.worldKey.orEmpty()
                    if (worldKey.isNotBlank()) {
                        mapStore.saveChunk(worldKey, mc.dimension, mc.chunkX, mc.chunkZ, mc.kind, frame.payload, mc.y)
                    }
                    if (mapActive) {
                        _mapState.update { st ->
                            if (st.dimension != mc.dimension || st.mode != mc.kind) return@update st
                            if (mc.kind == Protocol.MAP_KIND_CAVE && st.sliceY != mc.y) return@update st
                            st.copy(
                                chunks = st.chunks + (tile.key to tile),
                                live = st.live + tile.key,
                                revision = st.revision + 1,
                            )
                        }
                    }
                }
                Protocol.CHUNK_UNLOAD -> {
                    val unload = Messages.ChunkUnload.decode(r)
                    val key = ChunkTile.keyOf(unload.chunkX, unload.chunkZ)
                    _mapState.update { st ->
                        if (st.dimension != unload.dimension || st.mode != unload.kind) return@update st
                        if (unload.kind == Protocol.MAP_KIND_CAVE && st.sliceY != unload.y) return@update st
                        if (key !in st.live) return@update st
                        // Le chunk reste dans la carte explorée (base + rendu), seul le flux direct s'arrête.
                        st.copy(live = st.live - key, revision = st.revision + 1)
                    }
                }
                Protocol.ENTITIES -> {
                    val msg = Messages.Entities.decode(r)
                    val extras = msg.extras
                    val marks = msg.entities.mapIndexed { i, e ->
                        val ex = extras.getOrNull(i)
                        EntityMark(
                            e.id, e.x, e.y, e.z, e.typeId, e.flags, e.name,
                            ex?.teamColor ?: 0xFFFFFF, ex?.detail.orEmpty(),
                        )
                    }
                    _mapState.update { st ->
                        if (!st.entitiesEnabled || st.dimension != msg.dimension) return@update st
                        st.copy(entities = marks, revision = st.revision + 1)
                    }
                }
                Protocol.AUTO_MARKS -> {
                    val msg = Messages.AutoMarks.decode(r)
                    val world = _state.value.world
                    val worldKey = world?.worldKey.orEmpty()
                    if (worldKey.isNotBlank()) {
                        val auto = msg.marks.map { m ->
                            val label = autoMarkLabel(m.kind)
                            val icon = autoMarkIcon(m.kind)
                            val color = autoMarkColor(m.kind)
                            val id = -((abs(("${m.kind}:${Math.round(m.x * 4)}:${Math.round(m.y * 4)}:${Math.round(m.z * 4)}").hashCode()).toLong()) + 1L)
                            Waypoint(
                                id, worldKey, msg.dimension, m.x, m.y, m.z,
                                m.name.ifBlank { label }, color, m.kind, icon, "auto", "auto", false,
                            )
                        }
                        _mapState.update { st ->
                            if (st.dimension != msg.dimension) return@update st
                            st.copy(autoMarks = auto, revision = st.revision + 1)
                        }
                        // Points de mort : ajoutés comme waypoints persistants (dernier + anciens).
                        val deaths = msg.marks.filter { it.kind == Protocol.MARK_DEATH }
                        if (deaths.isNotEmpty()) {
                            val existing = _mapState.value.waypoints
                            val added = ArrayList<Waypoint>()
                            for (m in deaths) {
                                val near = existing.any {
                                    it.kind == 1 && it.dimension == msg.dimension &&
                                        abs(it.x - m.x) < 1.5 && abs(it.z - m.z) < 1.5
                                } || added.any { abs(it.x - m.x) < 1.5 && abs(it.z - m.z) < 1.5 }
                                if (!near) {
                                    mapStore.addWaypoint(
                                        worldKey, msg.dimension, m.x, m.y, m.z,
                                        m.name.ifBlank { "Mort" }, 0xFFFF5555.toInt(), 1, "skull", "auto", "default", false,
                                    )?.let { added.add(it) }
                                }
                            }
                            if (added.isNotEmpty()) {
                                _mapState.update { st ->
                                    if (st.worldKey != worldKey || st.dimension != msg.dimension) return@update st
                                    val ways = (st.waypoints + added).distinctBy { it.id }
                                    st.copy(waypoints = ways, waypointSets = buildSets(ways, st.waypointSets), revision = st.revision + 1)
                                }
                            }
                        }
                    }
                }
                Protocol.SEED_MAP_TILE -> {
                    val msg = Messages.SeedMapTile.decode(r)
                    val expected = synchronized(seedLock) { seedPending.remove(msg.requestId)?.first }
                    if (expected == null) return
                    val world = _state.value.world ?: return
                    if (world.seed == 0L) return
                    if (msg.flags and Protocol.SEED_MAP_UNAVAILABLE != 0) {
                        val streak = synchronized(seedLock) { ++seedUnavailableStreak }
                        if (streak >= 3) {
                            _mapState.update { it.copy(seedUnavailable = true, revision = it.revision + 1) }
                            if (streak == 3) {
                                addLog("Carte seed indisponible : graine inaccessible (multijoueur ou mod ancien)")
                            }
                        } else {
                            scheduleSeedRefill()
                        }
                        return
                    }
                    if (msg.size < 1 || msg.indices.size < msg.size * msg.size) return
                    if (msg.palette.size > Protocol.SEED_MAP_MAX_PALETTE) return
                    synchronized(seedLock) { seedUnavailableStreak = 0 }
                    val tile = SeedTile.from(msg)
                    _mapState.update { st ->
                        st.copy(seedTiles = st.seedTiles + (tile.key to tile), seedUnavailable = false, revision = st.revision + 1)
                    }
                    viewModelScope.launch(Dispatchers.IO) {
                        mapStore.saveSeedTile(world.worldKey, world.seed, tile)
                    }
                    scheduleSeedRefill()
                }
                Protocol.SEED_STRUCTURES -> {
                    val msg = Messages.SeedStructures.decode(r)
                    val expected = synchronized(seedLock) { seedStructPending.remove(msg.requestId)?.first }
                    if (expected == null) return
                    if (msg.flags and Protocol.SEED_STRUCTURES_UNAVAILABLE != 0) {
                        val key = "${msg.dimension}|${msg.cellX}|${msg.cellZ}"
                        synchronized(seedLock) { if (seedStructFailed.size < 4096) seedStructFailed.add(key) }
                        return
                    }
                    val world = _state.value.world ?: return
                    val key = "${msg.dimension}|${msg.cellX}|${msg.cellZ}"
                    val list = msg.structures.map { SeedStructure.from(it) }
                    _mapState.update { st ->
                        st.copy(
                            seedStructures = st.seedStructures + (key to list),
                            seedStructureCells = st.seedStructureCells + key,
                            revision = st.revision + 1,
                        )
                    }
                    val payload = PayloadWriter().also { msg.encode(it) }.toByteArray()
                    viewModelScope.launch(Dispatchers.IO) {
                        mapStore.saveSeedStructure(world.worldKey, world.seed, msg.dimension, msg.cellX, msg.cellZ, payload)
                    }
                    scheduleSeedRefill()
                }
                Protocol.SEED_TERRAIN -> {
                    val msg = Messages.SeedTerrainChunk.decode(r)
                    val expected = synchronized(seedLock) { seedTerrainPending.remove(msg.requestId)?.first }
                    if (expected == null) return
                    val key = seedTerrainKey(msg.dimension, msg.chunkX, msg.chunkZ)
                    if (msg.flags and Protocol.SEED_TERRAIN_UNAVAILABLE != 0) {
                        synchronized(seedLock) { if (seedTerrainFailed.size < 4096) seedTerrainFailed.add(key) }
                        return
                    }
                    if (msg.columns.size < Protocol.MAP_COLUMNS * Protocol.MAP_COLUMN_BYTES) return
                    val world = _state.value.world ?: return
                    val tile = seedTerrainTile(msg)
                    _mapState.update { st ->
                        st.copy(seedTerrain = st.seedTerrain + (key to tile), revision = st.revision + 1)
                    }
                    val payload = PayloadWriter().also { msg.encode(it) }.toByteArray()
                    viewModelScope.launch(Dispatchers.IO) {
                        mapStore.saveSeedTerrain(world.worldKey, world.seed, msg.dimension, msg.chunkX, msg.chunkZ, payload)
                    }
                    scheduleSeedRefill()
                }
                Protocol.SEED_RELIEF -> {
                    val msg = Messages.SeedRelief.decode(r)
                    val expected = synchronized(seedLock) { seedReliefPending.remove(msg.requestId)?.first }
                    if (expected == null) return
                    val key = reliefKey(msg.dimension, msg.blockX, msg.blockZ, msg.spanBlocks)
                    if (msg.flags and Protocol.SEED_RELIEF_UNAVAILABLE != 0) {
                        synchronized(seedLock) { if (seedReliefFailed.size < 4096) seedReliefFailed.add(key) }
                        return
                    }
                    if (msg.heights.size < msg.size * msg.size) return
                    val world = _state.value.world ?: return
                    val tile = SeedReliefTile.from(msg)
                    _mapState.update { st ->
                        st.copy(seedRelief = st.seedRelief + (key to tile), revision = st.revision + 1)
                    }
                    val payload = PayloadWriter().also { msg.encode(it) }.toByteArray()
                    viewModelScope.launch(Dispatchers.IO) {
                        mapStore.saveSeedRelief(world.worldKey, world.seed, msg.dimension, msg.blockX, msg.blockZ, msg.spanBlocks, payload)
                    }
                    scheduleSeedRefill()
                }
                Protocol.SEED_SEARCH -> {
                    val msg = Messages.SeedSearch.decode(r)
                    val currentId = synchronized(seedLock) { seedSearchPendingId }
                    if (currentId != msg.requestId) return
                    synchronized(seedLock) { seedSearchPendingId = null }
                    val unavailable = (msg.flags and Protocol.SEED_SEARCH_UNAVAILABLE) != 0
                    val hits = msg.results.map { SeedSearchHit.from(it) }
                    _mapState.update { st ->
                        val cur = st.seedSearch
                        st.copy(
                            seedSearch = cur.copy(
                                kind = msg.kind,
                                loading = false,
                                results = if (unavailable) emptyList() else hits,
                                message = if (unavailable) msg.message.ifBlank { "Recherche indisponible" } else msg.message,
                            ),
                            revision = st.revision + 1,
                        )
                    }
                }
                Protocol.GAME_EVENT -> {
                    // Événements : P3. Ignorés sans erreur.
                }
                Protocol.ERROR -> {
                    val err = Messages.Error.decode(r)
                    _state.update { it.copy(error = errorText(err)) }
                    addLog("Erreur PC : ${errorText(err)}")
                }
                Protocol.BYE -> {
                    val bye = Messages.Bye.decode(r)
                    addLog("Le PC dit au revoir : ${bye.reason}")
                }
                else -> {
                    // Type inconnu : ignoré (compatibilité ascendante).
                }
            }
        } catch (e: ProtocolException) {
            addLog("Trame ignorée (0x${frame.type.toString(16)}): ${e.message}")
        }
    }

    private fun send(type: Int, block: (PayloadWriter) -> Unit) {
        val session = activeSession ?: return
        if (!sessionIsReady()) return
        try {
            val w = PayloadWriter()
            block(w)
            session.send(type, w.toByteArray())
        } catch (e: IOException) {
            addLog("Envoi impossible : ${e.message}")
        }
    }

    private fun sessionIsReady(): Boolean =
        _state.value.status == ConnectionStatus.CONNECTED && activeSession != null

    private fun fail(message: String) {
        pending?.session?.close()
        pending = null
        activeSession?.close()
        activeSession = null
        mapActive = false
        pingJob?.cancel()
        pingJob = null
        loopJob?.cancel()
        loopJob = null
        _state.update {
            it.copy(status = ConnectionStatus.DISCONNECTED, error = message, notice = null, rttMs = null, pairingOpen = false)
        }
        addLog("Échec : $message")
    }

    private fun cancelJobsAndClose() {
        connectJob?.cancel()
        connectJob = null
        pairJob?.cancel()
        pairJob = null
        loopJob?.cancel()
        loopJob = null
        pingJob?.cancel()
        pingJob = null
        mapLoadJob?.cancel()
        mapLoadJob = null
        pending?.session?.close()
        pending = null
        activeSession?.close()
        activeSession = null
        synchronized(seedLock) { seedPending.clear() }
    }

    private fun addLog(message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        _state.update { it.copy(logs = (it.logs + "$stamp  $message").takeLast(40)) }
    }

    private fun errorText(err: Messages.Error): String = when (err.code) {
        Protocol.ERR_AUTH_FAILED -> "Appareil non reconnu par le PC."
        Protocol.ERR_PAIR_DENIED -> "Appairage refusé : fenêtre fermée (tape /mineside pair sur le PC)."
        Protocol.ERR_PAIR_EXPIRED -> "Code d'appairage expiré (valable 2 minutes)."
        Protocol.ERR_PAIR_BAD_CODE -> "Code d'appairage incorrect."
        Protocol.ERR_PROTOCOL_UNSUPPORTED -> "Protocole incompatible : mets à jour le mod PC et l'app."
        Protocol.ERR_RATE_LIMITED -> "Trop de requêtes : réessaie dans un instant."
        Protocol.ERR_FRAME_TOO_LARGE -> "Trame trop volumineuse."
        Protocol.ERR_NOT_READY -> "Le PC n'est pas prêt (réessaie)."
        else -> err.message.ifBlank { "Erreur du PC (${err.code})" }
    }

    private fun describe(e: Exception): String {
        val root = e.cause
        return when {
            e is FlowException -> e.message ?: "Erreur"
            e is SocketTimeoutException -> "Délai dépassé : PC injoignable. Vérifie le Wi-Fi (même réseau), que Minecraft tourne avec le mod, ou pour l'USB que « adb reverse tcp:27431 tcp:27431 » est lancé."
            e is ConnectException -> "Connexion refusée : Minecraft est-il lancé avec le mod MineSide ? (USB : « adb reverse tcp:27431 tcp:27431 » actif ?)"
            e is NoRouteToHostException -> "Aucune route vers le PC : vérifie l'adresse IP et le Wi-Fi."
            e is UnknownHostException -> "Adresse du PC invalide."
            e is SSLException || e is CertificateException || root is CertificateException ->
                "TLS refusé : ${root?.message ?: e.message ?: "le PC n'est pas celui qui a été appairé"}."
            e is EOFException -> "Le PC a interrompu la connexion."
            e is SocketException -> "Connexion interrompue : ${e.message ?: "socket fermée"}."
            e is ProtocolException -> "Protocole invalide : ${e.message}"
            else -> e.message ?: e.javaClass.simpleName
        }
    }

    override fun onCleared() {
        cancelJobsAndClose()
        mapStore.close()
        super.onCleared()
    }

    companion object {
        const val APP_VERSION = BuildConfig.VERSION_NAME
        const val MAP_RADIUS_CHUNKS = 6
        const val SEED_MAP_QUART_Y = 16
        const val SEED_MAX_IN_FLIGHT = 6
        const val SEED_REQUESTS_PER_CALL = 4
        const val SEED_MAX_IN_FLIGHT_V2 = 16
        const val SEED_REQUESTS_PER_CALL_V2 = 8
        const val SEED_MAX_SCAN_RADIUS = 8
        const val SEED_LOD0_MAX_BLOCKS = 900.0
        const val SEED_LOD1_MAX_BLOCKS = 3600.0
        const val SEED_MAX_TILES_PER_VIEW = 9
        const val SEED_DEBOUNCE_MS = 90L
        const val SEED_REFILL_DELAY_MS = 40L
        const val SEED_STRUCT_IN_FLIGHT = 8
        const val SEED_STRUCT_PER_CALL = 8
        const val SEED_STRUCT_MAX_CELLS_PER_VIEW = 12
        const val SEED_TERRAIN_MIN_PPB = 6f
        const val SEED_TERRAIN_IN_FLIGHT = 4
        const val SEED_TERRAIN_PER_CALL = 4
        const val SEED_TERRAIN_MAX_CHUNKS = 64
        const val SEED_RELIEF_IN_FLIGHT = 4
        const val SEED_RELIEF_PER_CALL = 4
        const val SEED_RELIEF_MAX_TILES = 96
        const val SEED_RELIEF_MAX_TILES_PER_VIEW = 9
        const val SEED_REQUEST_TIMEOUT_MS = 6000L
    }
}

private data class SeedViewport(
    val dimension: String,
    val x0: Double,
    val z0: Double,
    val x1: Double,
    val z1: Double,
    val quartY: Int,
    val pxPerBlock: Float,
)

private data class SeedStructReq(val dimension: String, val cellX: Int, val cellZ: Int)
private data class SeedTerrainReq(val dimension: String, val chunkX: Int, val chunkZ: Int)
private data class SeedReliefReq(val dimension: String, val blockX: Int, val blockZ: Int, val span: Int, val size: Int)

private fun viewportOverlaps(vp: SeedViewport, key: SeedKey): Boolean {
    val margin = 128
    val x = key.quartX * 4
    val z = key.quartZ * 4
    val b = key.spanQuarts * 4
    return x < vp.x1 + margin && x + b > vp.x0 - margin && z < vp.z1 + margin && z + b > vp.z0 - margin
}
