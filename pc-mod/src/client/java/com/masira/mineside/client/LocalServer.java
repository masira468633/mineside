package com.masira.mineside.client;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.masira.mineside.protocol.FrameCodec;
import com.masira.mineside.protocol.FrameCodec.Frame;
import com.masira.mineside.protocol.Messages;
import com.masira.mineside.protocol.PayloadReader;
import com.masira.mineside.protocol.PayloadWriter;
import com.masira.mineside.protocol.Protocol;
import com.masira.mineside.protocol.ProtocolException;

/**
 * Serveur TCP/TLS local du mod. Écoute sur 0.0.0.0:port (Wi-Fi) ; en USB, adb reverse amène le téléphone sur
 * 127.0.0.1:port. Aucun accès Internet, aucune donnée sortante.
 */
final class LocalServer {
	private static final Logger LOGGER = LoggerFactory.getLogger("mineside");
	private static final int MAX_QUEUE = 1024;
	private static final long PAIRING_WINDOW_MS = 120_000L;
	private static final int COMPRESS_THRESHOLD = 256;
	private static final int MAP_COMPRESS_THRESHOLD = 64;
	private static final int MAP_OUTBOX_LIMIT = 128;

	interface Listener {
		void onSessionReady(ClientSession session);

		void onSubscriptions(ClientSession session, Messages.Subscriptions subscriptions);

		void onRequestSync(ClientSession session, int flags);

		void onSendChat(ClientSession session, String text);

		void onSeedMapRequest(ClientSession session, Messages.SeedMapRequest request);
		void onSeedStructuresRequest(ClientSession session, Messages.SeedStructuresRequest request);
		void onSeedTerrainRequest(ClientSession session, Messages.SeedTerrainRequest request);
		void onSeedReliefRequest(ClientSession session, Messages.SeedReliefRequest request);
		void onSeedSearchRequest(ClientSession session, Messages.SeedSearchRequest request);

		void onSessionClosed(ClientSession session);
	}

	enum Phase {
		NEW, WAIT_PAIR, WAIT_AUTH, READY
	}

	static final class ClientSession {
		final long id;
		final SSLSocket socket;
		final String remote;
		final long connectedAt = System.currentTimeMillis();
		final BlockingQueue<Frame> outbox = new LinkedBlockingQueue<>(MAX_QUEUE);
		final AtomicInteger outSeq = new AtomicInteger();
		final AtomicBoolean closed = new AtomicBoolean();
		volatile Phase phase = Phase.NEW;
		volatile String deviceId = "";
		volatile String deviceName = "";
		volatile boolean ready;
		volatile Messages.Subscriptions subscriptions = Messages.Subscriptions.defaults();
		volatile long lastPongMs;
		int pairAttempts;
		/** Chunks carte déjà envoyés à cette session, par dimension (accès concurrents client/lecteur). */
		final Map<String, java.util.Set<Long>> sentChunks = new java.util.concurrent.ConcurrentHashMap<>();
		/** Empreintes des derniers payloads envoyés (clé mode#chunk) pour détecter les constructions. */
		final Map<String, Long> chunkHashes = new java.util.concurrent.ConcurrentHashMap<>();
		Thread writerThread;
		Thread readerThread;

		ClientSession(long id, SSLSocket socket) {
			this.id = id;
			this.socket = socket;
			this.remote = String.valueOf(socket.getRemoteSocketAddress());
		}

		String shortId() {
			return deviceId.length() > 8 ? deviceId.substring(0, 8) : deviceId;
		}
	}

	static final class Device {
		String name = "";
		String tokenHash = "";
		long addedAt;

		Device() {
		}

		Device(String name, String tokenHash, long addedAt) {
			this.name = name;
			this.tokenHash = tokenHash;
			this.addedAt = addedAt;
		}
	}

	record DeviceView(String deviceId, String name, long addedAt, boolean connected) {
	}

	private final ModConfig config;
	private final Identity identity;
	private final Listener listener;
	private final Path devicesFile;
	private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
	private final SecureRandom random = new SecureRandom();
	private final Map<String, Device> devices = new LinkedHashMap<>();
	private final List<ClientSession> sessions = new ArrayList<>();
	private final AtomicLong nextSessionId = new AtomicLong(1);
	private final AtomicLong framesOut = new AtomicLong();
	private final AtomicLong bytesOut = new AtomicLong();
	private final AtomicLong framesIn = new AtomicLong();
	private final AtomicLong bytesIn = new AtomicLong();

	private volatile SSLServerSocket serverSocket;
	private volatile Thread acceptThread;
	private volatile boolean running;
	private volatile long startedAt;
	private volatile long pairingExpiresAt;

	LocalServer(ModConfig config, Identity identity, Listener listener) {
		this.config = config;
		this.identity = identity;
		this.listener = listener;
		this.devicesFile = ModConfig.configDir().resolve("devices.json");
		loadDevices();
	}

	// ------------------------------------------------------------ cycle de vie

	synchronized void start() throws Exception {
		if (running) {
			return;
		}
		SSLContext ctx = identity.createSslContext();
		SSLServerSocket socket = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket();
		socket.setReuseAddress(true);
		socket.bind(new InetSocketAddress(config.port), 8);
		socket.setEnabledProtocols(new String[] {"TLSv1.3"});
		serverSocket = socket;
		startedAt = System.currentTimeMillis();
		running = true;
		acceptThread = Thread.ofPlatform().daemon().name("MineSide-Accept").start(this::acceptLoop);
		LOGGER.info("Serveur MineSide à l'écoute sur le port {} (TLS 1.3)", config.port);
	}

	synchronized void stop() {
		running = false;
		SSLServerSocket socket = serverSocket;
		if (socket != null) {
			try {
				socket.close();
			} catch (IOException ignored) {
			}
		}
		serverSocket = null;
		List<ClientSession> copy;
		synchronized (sessions) {
			copy = new ArrayList<>(sessions);
		}
		for (ClientSession session : copy) {
			closeSession(session, "serveur arrêté");
		}
		acceptThread = null;
	}

	boolean isRunning() {
		return running;
	}

	int port() {
		return config.port;
	}

	private void acceptLoop() {
		while (running) {
			try {
				SSLSocket socket = (SSLSocket) serverSocket.accept();
				socket.setTcpNoDelay(true);
				ClientSession session = new ClientSession(nextSessionId.getAndIncrement(), socket);
				synchronized (sessions) {
					sessions.add(session);
				}
				Thread.ofVirtual().name("MineSide-Reader-" + session.id).start(() -> runSession(session));
			} catch (SocketException e) {
				if (running) {
					LOGGER.warn("Erreur d'acceptation MineSide: {}", e.getMessage());
				}
				if (!running || serverSocket == null || serverSocket.isClosed()) {
					break;
				}
			} catch (Exception e) {
				LOGGER.warn("Connexion MineSide refusée: {}", e.toString());
			}
		}
	}

	// ------------------------------------------------------------ session

	private void runSession(ClientSession session) {
		try {
			session.socket.setEnabledProtocols(new String[] {"TLSv1.3"});
			session.socket.setSoTimeout(15_000);
			session.socket.startHandshake();
			session.socket.setSoTimeout(0);
			session.socket.setKeepAlive(true);
			session.writerThread = Thread.ofVirtual().name("MineSide-Writer-" + session.id).start(() -> writerLoop(session));
			readerLoop(session);
		} catch (Exception e) {
			if (!session.closed.get()) {
				LOGGER.debug("Session MineSide {} terminée: {}", session.remote, e.toString());
			}
		} finally {
			flushOutboxBriefly(session);
			closeSession(session, "fin de session");
		}
	}

	/** Laisse au writer le temps d'envoyer une dernière trame (ERROR, PAIR_OK...) avant la fermeture. */
	private static void flushOutboxBriefly(ClientSession session) {
		if (session.writerThread == null || session.outbox.isEmpty()) {
			return;
		}
		long deadline = System.currentTimeMillis() + 250;
		while (!session.outbox.isEmpty() && session.writerThread.isAlive() && System.currentTimeMillis() < deadline) {
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
		}
	}

	private void readerLoop(ClientSession session) throws IOException {
		BufferedInputStream in = new BufferedInputStream(session.socket.getInputStream(), 8192);
		while (running && !session.closed.get()) {
			Frame frame;
			try {
				frame = FrameCodec.read(in);
			} catch (ProtocolException e) {
				sendError(session, Protocol.ERR_PROTOCOL_UNSUPPORTED, "Trame invalide: " + e.getMessage());
				break;
			}
			if (frame == null) {
				break;
			}
			framesIn.incrementAndGet();
			bytesIn.addAndGet(Protocol.HEADER_SIZE + frame.payload().length);
			try {
				if (!dispatch(session, frame)) {
					break;
				}
			} catch (ProtocolException e) {
				sendError(session, Protocol.ERR_PROTOCOL_UNSUPPORTED, "Message invalide: " + e.getMessage());
				break;
			}
		}
	}

	/** Renvoie false pour fermer la session. */
	private boolean dispatch(ClientSession session, Frame frame) {
		int type = frame.type();
		PayloadReader r = new PayloadReader(frame.payload());
		switch (session.phase) {
			case NEW -> {
				if (type == Protocol.PING) {
					reply(session, Protocol.PONG, new Messages.PingPong(r.readI64()));
					return true;
				}
				if (type != Protocol.HELLO) {
					sendError(session, Protocol.ERR_PROTOCOL_UNSUPPORTED, "HELLO attendu");
					return false;
				}
				Messages.Hello hello = Messages.Hello.decode(r);
				if (hello.protoMax() < Protocol.VERSION) {
					sendError(session, Protocol.ERR_PROTOCOL_UNSUPPORTED, "Protocole v1 requis");
					return false;
				}
				if (hello.deviceId().isBlank() || hello.deviceId().length() > 64 || hello.deviceName().length() > 64) {
					sendError(session, Protocol.ERR_PROTOCOL_UNSUPPORTED, "Identité d'appareil invalide");
					return false;
				}
				session.deviceId = hello.deviceId();
				session.deviceName = hello.deviceName().isBlank() ? "Android" : hello.deviceName();
				reply(session, Protocol.HELLO_ACK, new Messages.HelloAck(Protocol.VERSION, MineSideClient.MOD_VERSION,
						"MineSide", isPairingOpen(),
						Protocol.CAP_INVENTORY | Protocol.CAP_MAP | Protocol.CAP_MAP_CAVE | Protocol.CAP_ENTITIES
								| Protocol.CAP_CHAT | Protocol.CAP_CAVE_LAYERS | Protocol.CAP_AUTO_MARKS
								| Protocol.CAP_SEED_MAP | Protocol.CAP_SEED_MAP_V2 | Protocol.CAP_SEED_STRUCTURES
								| Protocol.CAP_SEED_TERRAIN | Protocol.CAP_SEED_RELIEF | Protocol.CAP_SEED_SEARCH));
				session.phase = hello.authMode() == 1 ? Phase.WAIT_AUTH : Phase.WAIT_PAIR;
				return true;
			}
			case WAIT_PAIR -> {
				if (type != Protocol.PAIR) {
					sendError(session, Protocol.ERR_NOT_READY, "PAIR attendu");
					return false;
				}
				Messages.Pair pair = Messages.Pair.decode(r);
				if (++session.pairAttempts > 5) {
					sendError(session, Protocol.ERR_RATE_LIMITED, "Trop de tentatives d'appairage");
					return false;
				}
				if (!isPairingOpen()) {
					sendError(session, Protocol.ERR_PAIR_DENIED, "Fenêtre d'appairage fermée : fais /mineside pair sur le PC");
					return false;
				}
				if (!MessageDigest.isEqual(pair.code().getBytes(StandardCharsets.UTF_8),
						identity.pairingCode.getBytes(StandardCharsets.UTF_8))) {
					sendError(session, Protocol.ERR_PAIR_BAD_CODE, "Code d'appairage incorrect");
					return false;
				}
				byte[] token = new byte[32];
				random.nextBytes(token);
				synchronized (devices) {
					devices.put(session.deviceId, new Device(session.deviceName, hashToken(session.deviceId, token),
							System.currentTimeMillis()));
					saveDevices();
				}
				reply(session, Protocol.PAIR_OK, new Messages.PairOk(token, session.deviceId));
				LOGGER.info("Nouvel appareil appairé: {} ({})", session.deviceName, session.shortId());
				markReady(session);
				return true;
			}
			case WAIT_AUTH -> {
				if (type != Protocol.AUTH) {
					sendError(session, Protocol.ERR_AUTH_FAILED, "AUTH attendu");
					return false;
				}
				Messages.Auth auth = Messages.Auth.decode(r);
				Device device;
				synchronized (devices) {
					device = devices.get(auth.deviceId());
				}
				boolean ok = device != null && auth.deviceId().equals(session.deviceId)
						&& MessageDigest.isEqual(device.tokenHash.getBytes(StandardCharsets.UTF_8),
								hashToken(auth.deviceId(), auth.token()).getBytes(StandardCharsets.UTF_8));
				if (!ok) {
					sendError(session, Protocol.ERR_AUTH_FAILED, "Appareil non reconnu, ré-appairage nécessaire");
					return false;
				}
				session.deviceName = device.name;
				reply(session, Protocol.AUTH_OK, new Messages.AuthOk(Protocol.VERSION, MineSideClient.MOD_VERSION));
				LOGGER.info("Appareil reconnecté: {} ({})", device.name, session.shortId());
				markReady(session);
				return true;
			}
			case READY -> {
				switch (type) {
					case Protocol.PING -> reply(session, Protocol.PONG, new Messages.PingPong(r.readI64()));
					case Protocol.PONG -> {
						Messages.PingPong pong = Messages.PingPong.decode(r);
						session.lastPongMs = pong.timestampMs();
					}
					case Protocol.SET_SUBSCRIPTIONS -> {
						Messages.Subscriptions sub = Messages.Subscriptions.decode(r);
						boolean mapOn = sub.mapEnabled() && config.mapStreaming == 1 && config.mapRadiusChunks > 0;
						int mode = sub.mapMode() == Protocol.MAP_KIND_CAVE ? Protocol.MAP_KIND_CAVE
								: sub.mapMode() == Protocol.MAP_KIND_AUTO ? Protocol.MAP_KIND_AUTO : Protocol.MAP_KIND_SURFACE;
						int mapY = mode == Protocol.MAP_KIND_CAVE ? sub.mapY() : Protocol.MAP_Y_AUTO;
						Messages.Subscriptions sanitized = new Messages.Subscriptions(
								mapOn,
								sub.mapEnabled() ? Math.min(sub.mapRadiusChunks(), config.mapRadiusChunks) : 0,
								Math.min(sub.stateRateHz(), config.stateRateHz), sub.eventsEnabled(), sub.inventoryEnabled(),
								mode, mapOn && sub.entitiesEnabled(), mapY);
						session.subscriptions = sanitized;
						listener.onSubscriptions(session, sanitized);
					}
					case Protocol.REQUEST_SYNC -> listener.onRequestSync(session, Messages.RequestSync.decode(r).flags());
					case Protocol.SEND_CHAT -> {
						Messages.SendChat chat = Messages.SendChat.decode(r);
						listener.onSendChat(session, chat.text());
					}
					case Protocol.SEED_MAP_REQUEST -> {
						listener.onSeedMapRequest(session, Messages.SeedMapRequest.decode(r));
					}
					case Protocol.SEED_STRUCTURES_REQUEST -> {
						listener.onSeedStructuresRequest(session, Messages.SeedStructuresRequest.decode(r));
					}
					case Protocol.SEED_TERRAIN_REQUEST -> {
						listener.onSeedTerrainRequest(session, Messages.SeedTerrainRequest.decode(r));
					}
					case Protocol.SEED_RELIEF_REQUEST -> {
						listener.onSeedReliefRequest(session, Messages.SeedReliefRequest.decode(r));
					}
					case Protocol.SEED_SEARCH_REQUEST -> {
						listener.onSeedSearchRequest(session, Messages.SeedSearchRequest.decode(r));
					}
					case Protocol.BYE -> {
						return false;
					}
					default -> {
						// Type inconnu : ignoré (compatibilité ascendante).
					}
				}
				return true;
			}
			default -> {
				return false;
			}
		}
	}

	private void markReady(ClientSession session) {
		session.phase = Phase.READY;
		session.ready = true;
		try {
			listener.onSessionReady(session);
		} catch (Exception e) {
			LOGGER.warn("Erreur onSessionReady: {}", e.toString());
		}
	}

	private void reply(ClientSession session, int type, Object message) {
		byte[] payload = encode(message);
		send(session, type, payload);
	}

	static byte[] encode(Object message) {
		PayloadWriter w = new PayloadWriter();
		switch (message) {
			case Messages.HelloAck m -> m.encode(w);
			case Messages.PairOk m -> m.encode(w);
			case Messages.AuthOk m -> m.encode(w);
			case Messages.Error m -> m.encode(w);
			case Messages.PingPong m -> m.encode(w);
			case Messages.Bye m -> m.encode(w);
			case Messages.WorldState m -> m.encode(w);
			case Messages.PlayerState m -> m.encode(w);
			case Messages.InventoryFull m -> m.encode(w);
			case Messages.InventorySlot m -> m.encode(w);
			case Messages.MapChunk m -> m.encode(w);
			case Messages.ChunkUnload m -> m.encode(w);
			case Messages.Entities m -> m.encode(w);
			case Messages.AutoMarks m -> m.encode(w);
			case Messages.SeedMapTile m -> m.encode(w);
			case Messages.SeedStructures m -> m.encode(w);
			case Messages.SeedTerrainChunk m -> m.encode(w);
			case Messages.SeedRelief m -> m.encode(w);
			case Messages.SeedSearch m -> m.encode(w);
			case Messages.SendChat m -> m.encode(w);
			default -> throw new IllegalArgumentException("Message non encodable: " + message.getClass());
		}
		return w.toByteArray();
	}

	// ------------------------------------------------------------ envoi

	void send(ClientSession session, int type, byte[] payload) {
		if (session == null || session.closed.get()) {
			return;
		}
		byte[] body = payload;
		int flags = 0;
		if (payload.length > COMPRESS_THRESHOLD) {
			byte[] compressed = FrameCodec.deflate(payload);
			if (compressed.length < payload.length) {
				body = compressed;
				flags = Protocol.FLAG_COMPRESSED;
			}
		}
		Frame frame = new Frame(type, flags, session.outSeq.getAndIncrement(), body);
		if (!session.outbox.offer(frame)) {
			closeSession(session, "file sortante pleine");
		}
	}

	/**
	 * Envoie une trame carte (MAP_CHUNK) sans jamais fermer la session : si la file sortante est trop
	 * remplie (backpressure), la trame est abandonnée et le chunk sera retenté plus tard.
	 */
	boolean sendMap(ClientSession session, int type, byte[] payload) {
		if (session == null || session.closed.get() || !session.ready) {
			return false;
		}
		if (session.outbox.size() > MAP_OUTBOX_LIMIT) {
			return false;
		}
		byte[] body = payload;
		int flags = 0;
		if (payload.length > MAP_COMPRESS_THRESHOLD) {
			byte[] compressed = FrameCodec.deflate(payload);
			if (compressed.length < payload.length) {
				body = compressed;
				flags = Protocol.FLAG_COMPRESSED;
			}
		}
		Frame frame = new Frame(type, flags, session.outSeq.getAndIncrement(), body);
		return session.outbox.offer(frame);
	}

	/** Envoie à toutes les sessions prêtes ; renvoie le nombre de destinataires. */
	int broadcast(int type, byte[] payload) {
		if (!running) {
			return 0;
		}
		byte[] body = payload;
		int flags = 0;
		if (payload.length > COMPRESS_THRESHOLD) {
			byte[] compressed = FrameCodec.deflate(payload);
			if (compressed.length < payload.length) {
				body = compressed;
				flags = Protocol.FLAG_COMPRESSED;
			}
		}
		List<ClientSession> targets;
		synchronized (sessions) {
			targets = new ArrayList<>();
			for (ClientSession s : sessions) {
				if (s.ready && !s.closed.get()) {
					targets.add(s);
				}
			}
		}
		int count = 0;
		for (ClientSession session : targets) {
			Frame frame = new Frame(type, flags, session.outSeq.getAndIncrement(), body);
			if (session.outbox.offer(frame)) {
				count++;
			} else {
				closeSession(session, "file sortante pleine");
			}
		}
		return count;
	}

	private void sendError(ClientSession session, int code, String message) {
		try {
			byte[] payload = encode(new Messages.Error(code, message));
			// Même si la session n'est pas encore READY, on pousse directement dans la file.
			if (!session.closed.get()) {
				session.outbox.offer(new Frame(Protocol.ERROR, 0, session.outSeq.getAndIncrement(), payload));
			}
		} catch (Exception ignored) {
		}
	}

	private void writerLoop(ClientSession session) {
		try {
			BufferedOutputStream out = new BufferedOutputStream(session.socket.getOutputStream(), 8192);
			while (running && !session.closed.get()) {
				Frame frame = session.outbox.take();
				FrameCodec.write(out, frame);
				framesOut.incrementAndGet();
				bytesOut.addAndGet(Protocol.HEADER_SIZE + frame.payload().length);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (IOException e) {
			if (!session.closed.get()) {
				LOGGER.debug("Écriture MineSide interrompue ({}): {}", session.remote, e.toString());
			}
		} catch (RuntimeException e) {
			LOGGER.warn("Écriture MineSide en échec ({}): {}", session.remote, e.toString());
		} finally {
			closeSession(session, "writer terminé");
		}
	}

	void closeSession(ClientSession session, String reason) {
		if (!session.closed.compareAndSet(false, true)) {
			return;
		}
		synchronized (sessions) {
			sessions.remove(session);
		}
		try {
			session.socket.close();
		} catch (IOException ignored) {
		}
		if (session.writerThread != null) {
			session.writerThread.interrupt();
		}
		try {
			listener.onSessionClosed(session);
		} catch (Exception e) {
			LOGGER.debug("Erreur onSessionClosed: {}", e.toString());
		}
		LOGGER.info("Session MineSide fermée: {} ({})", session.remote, reason);
	}

	List<ClientSession> readySessions() {
		List<ClientSession> out = new ArrayList<>();
		synchronized (sessions) {
			for (ClientSession s : sessions) {
				if (s.ready && !s.closed.get()) {
					out.add(s);
				}
			}
		}
		return out;
	}

	int readyCount() {
		return readySessions().size();
	}

	// ------------------------------------------------------------ appairage et appareils

	void openPairing() {
		pairingExpiresAt = System.currentTimeMillis() + PAIRING_WINDOW_MS;
	}

	boolean isPairingOpen() {
		return System.currentTimeMillis() < pairingExpiresAt;
	}

	long pairingRemainingSeconds() {
		return Math.max(0, (pairingExpiresAt - System.currentTimeMillis() + 999) / 1000);
	}

	String pairingCode() {
		return identity.pairingCode;
	}

	List<DeviceView> deviceViews() {
		List<DeviceView> out = new ArrayList<>();
		synchronized (devices) {
			for (Map.Entry<String, Device> e : devices.entrySet()) {
				boolean connected = false;
				synchronized (sessions) {
					for (ClientSession s : sessions) {
						if (e.getKey().equals(s.deviceId) && s.ready) {
							connected = true;
							break;
						}
					}
				}
				out.add(new DeviceView(e.getKey(), e.getValue().name, e.getValue().addedAt, connected));
			}
		}
		return out;
	}

	/** Révoque un appareil par identifiant complet ou préfixe. Renvoie l'identifiant révoqué ou null. */
	String revokeDevice(String idOrPrefix) {
		String target = null;
		synchronized (devices) {
			if (devices.containsKey(idOrPrefix)) {
				target = idOrPrefix;
			} else {
				for (String id : devices.keySet()) {
					if (id.startsWith(idOrPrefix)) {
						target = id;
						break;
					}
				}
			}
			if (target != null) {
				devices.remove(target);
				saveDevices();
			}
		}
		if (target != null) {
			List<ClientSession> copy;
			synchronized (sessions) {
				copy = new ArrayList<>(sessions);
			}
			for (ClientSession s : copy) {
				if (target.equals(s.deviceId)) {
					closeSession(s, "appareil révoqué");
				}
			}
		}
		return target;
	}

	private String hashToken(String deviceId, byte[] token) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			md.update(deviceId.getBytes(StandardCharsets.UTF_8));
			md.update((byte) 0);
			md.update(token);
			return FrameCodec.hex(md.digest());
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private void loadDevices() {
		if (!Files.isRegularFile(devicesFile)) {
			return;
		}
		try {
			String json = Files.readString(devicesFile, StandardCharsets.UTF_8);
			DeviceMap parsed = gson.fromJson(json, DeviceMap.class);
			if (parsed != null && parsed.devices != null) {
				synchronized (devices) {
					devices.clear();
					devices.putAll(parsed.devices);
				}
			}
		} catch (IOException | JsonParseException e) {
			LOGGER.warn("devices.json illisible, ignoré: {}", e.getMessage());
		}
	}

	private void saveDevices() {
		try {
			Files.createDirectories(devicesFile.getParent());
			DeviceMap map = new DeviceMap();
			map.devices = new LinkedHashMap<>(devices);
			Files.writeString(devicesFile, gson.toJson(map) + System.lineSeparator(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			LOGGER.warn("Impossible d'écrire devices.json: {}", e.getMessage());
		}
	}

	private static final class DeviceMap {
		Map<String, Device> devices;
	}

	// ------------------------------------------------------------ statistiques

	record Stats(long uptimeSeconds, int readyClients, long framesOut, long bytesOut, long framesIn, long bytesIn) {
	}

	Stats stats() {
		long uptime = running ? Math.max(0, (System.currentTimeMillis() - startedAt) / 1000) : 0;
		return new Stats(uptime, readyCount(), framesOut.get(), bytesOut.get(), framesIn.get(), bytesIn.get());
	}
}
