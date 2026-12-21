package com.masira.mineside

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.masira.mineside.data.AppPrefs
import com.masira.mineside.map.ChunkTile
import com.masira.mineside.map.EntityMark
import com.masira.mineside.map.MapStore
import com.masira.mineside.map.MapUi
import com.masira.mineside.map.Waypoint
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
import java.io.IOException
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
    private val _mapState = MutableStateFlow(MapUi())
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
    private var loadedMapKey: Triple<String, String, Int>? = null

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

    /** Change le mode de carte (surface / grotte) : recharge la base et réabonne la session. */
    fun setMapMode(mode: Int) {
        val m = if (mode == Protocol.MAP_KIND_CAVE) Protocol.MAP_KIND_CAVE else Protocol.MAP_KIND_SURFACE
        if (_mapState.value.mode == m) return
        _mapState.update {
            it.copy(mode = m, chunks = emptyMap(), live = emptySet(), entities = emptyList(), revision = it.revision + 1)
        }
        val world = _state.value.world
        if (world != null) switchMapWorld(world.worldKey, world.dimension, force = true)
        if (sessionIsReady()) {
            viewModelScope.launch(Dispatchers.IO) {
                if (!sessionIsReady()) return@launch
                sendSubscriptions()
            }
        }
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
        val mode = _mapState.value.mode
        send(Protocol.SET_SUBSCRIPTIONS) {
            Messages.Subscriptions(
                mapEnabled = active,
                mapRadiusChunks = if (active) MAP_RADIUS_CHUNKS else 0,
                stateRateHz = 10,
                eventsEnabled = false,
                inventoryEnabled = true,
                mapMode = mode,
                entitiesEnabled = entitiesActive,
            ).encode(it)
        }
    }

    // ------------------------------------------------------------ waypoints

    fun addWaypoint(x: Double, y: Double, z: Double, name: String, colorArgb: Int, kind: Int = 0) {
        val world = _state.value.world ?: return
        val cleanName = name.trim().take(32).ifBlank { "Waypoint" }
        val worldKey = world.worldKey
        val dimension = world.dimension
        viewModelScope.launch(Dispatchers.IO) {
            val wp = mapStore.addWaypoint(worldKey, dimension, x, y, z, cleanName, colorArgb, kind) ?: return@launch
            _mapState.update { st ->
                if (st.worldKey == worldKey && st.dimension == dimension) {
                    st.copy(waypoints = st.waypoints + wp, revision = st.revision + 1)
                } else {
                    st
                }
            }
            addLog("Waypoint « ${wp.name} » ajouté (${oneDecimal(wp.x)}, ${oneDecimal(wp.y)}, ${oneDecimal(wp.z)})")
        }
    }

    fun deleteWaypoint(id: Long) {
        _mapState.update { st ->
            st.copy(waypoints = st.waypoints.filterNot { it.id == id }, revision = st.revision + 1)
        }
        viewModelScope.launch(Dispatchers.IO) {
            mapStore.deleteWaypoint(id)
        }
    }

    private fun switchMapWorld(worldKey: String, dimension: String, force: Boolean = false) {
        val mode = _mapState.value.mode
        val key = Triple(worldKey, dimension, mode)
        if (!force && loadedMapKey == key && _mapState.value.worldKey == worldKey && _mapState.value.dimension == dimension) return
        loadedMapKey = key
        mapLoadJob?.cancel()
        _mapState.update {
            it.copy(
                worldKey = worldKey, dimension = dimension, chunks = emptyMap(), live = emptySet(),
                entities = emptyList(), waypoints = emptyList(), revision = it.revision + 1,
            )
        }
        if (worldKey.isBlank()) return
        mapLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val stored = HashMap<Long, ChunkTile>()
            for ((chunkKey, payload) in mapStore.loadChunks(worldKey, dimension, mode)) {
                runCatching { ChunkTile.from(Messages.MapChunk.decode(PayloadReader(payload))) }
                    .getOrNull()?.let { stored[chunkKey] = it }
            }
            val storedWays = mapStore.listWaypoints(worldKey, dimension)
            _mapState.update { st ->
                if (st.worldKey != worldKey || st.dimension != dimension || st.mode != mode) return@update st
                // Les chunks/waypoints arrivés en direct pendant le chargement priment sur la base.
                val merged = HashMap(stored)
                merged.putAll(st.chunks)
                val ways = (st.waypoints + storedWays).distinctBy { it.id }
                st.copy(chunks = merged, waypoints = ways, revision = st.revision + 1)
            }
        }
    }

    private fun oneDecimal(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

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
        _mapState.update { it.copy(live = emptySet(), entities = emptyList()) }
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
        _mapState.update { it.copy(live = emptySet(), entities = emptyList()) }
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
                    _state.update {
                        it.copy(
                            player = PlayerUi(
                                p.flags, p.x, p.y, p.z, p.yaw, p.pitch, p.health, p.maxHealth, p.absorption, p.food, p.saturation,
                                p.armor, p.xpLevel, p.xpProgress, p.air, p.effects.map { e -> EffectUi(e.id, e.amplifier, e.durationTicks) },
                            ),
                            lastDataAtMs = System.currentTimeMillis(),
                        )
                    }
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
                        mapStore.saveChunk(worldKey, mc.dimension, mc.chunkX, mc.chunkZ, mc.kind, frame.payload)
                    }
                    if (mapActive) {
                        _mapState.update { st ->
                            if (st.dimension != mc.dimension || st.mode != mc.kind) return@update st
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
                        if (st.dimension != unload.dimension || st.mode != unload.kind || key !in st.live) return@update st
                        // Le chunk reste dans la carte explorée (base + rendu), seul le flux direct s'arrête.
                        st.copy(live = st.live - key, revision = st.revision + 1)
                    }
                }
                Protocol.ENTITIES -> {
                    val msg = Messages.Entities.decode(r)
                    val marks = msg.entities.map { EntityMark(it.id, it.x, it.y, it.z, it.typeId, it.flags, it.name) }
                    _mapState.update { st ->
                        if (!st.entitiesEnabled || st.dimension != msg.dimension) return@update st
                        st.copy(entities = marks, revision = st.revision + 1)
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
        const val APP_VERSION = "0.1.0"
        const val MAP_RADIUS_CHUNKS = 6
    }
}
