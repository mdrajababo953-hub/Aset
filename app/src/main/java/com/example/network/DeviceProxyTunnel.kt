package com.example.network

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reverse Device-IP TCP Relay for Railway Cloud Python Runner.
 *
 * When a Python script running in the Railway container makes outbound HTTP/HTTPS/SOCKS5
 * connections, Railway's local loopback proxy queues `open`/`data`/`close` tunnel frames.
 * This client long-polls `/tunnel/poll` from the Android device, opens genuine outbound
 * sockets directly from the user's phone network (e.g., Bangladesh or India mobile/Wi-Fi IP),
 * and relays coalesced raw TCP bytes back via `/tunnel/io`.
 *
 * End-to-end TLS stays between the Python script and the target server; target servers
 * see the Android phone's real IP and GeoDNS resolution happens on the phone.
 */
class DeviceProxyTunnel(
  runnerUrl: String,
  private val railwayToken: String,
  private val sessionId: String,
) {

  private sealed class TunnelEvent(val connId: Int) {
    class Opened(connId: Int, val ok: Boolean) : TunnelEvent(connId)
    class Data(connId: Int, val bytes: ByteArray) : TunnelEvent(connId)
    class Close(connId: Int) : TunnelEvent(connId)
  }

  private val baseUrl = RailwayApiClient.normalizeRunnerBaseUrl(runnerUrl)
  private val running = AtomicBoolean(false)
  private val outQueue = LinkedBlockingQueue<TunnelEvent>(16384)
  private val connections = ConcurrentHashMap<Int, RelayConn>()

  private val ioExecutor: ExecutorService = Executors.newCachedThreadPool { r ->
    Thread(r, "A9X-Tunnel-IO").apply { isDaemon = true }
  }
  @Volatile
  private var pollThread: Thread? = null
  @Volatile
  private var senderThread: Thread? = null

  private class RelayConn(
    val id: Int,
    val socket: Socket,
    val writeQueue: LinkedBlockingQueue<ByteArray> = LinkedBlockingQueue(4096),
    val closed: AtomicBoolean = AtomicBoolean(false),
  )

  fun start() {
    if (baseUrl.isBlank() || railwayToken.isBlank() || sessionId.isBlank()) return
    if (!running.compareAndSet(false, true)) return

    pollThread = Thread({ runPollLoop() }, "A9X-Tunnel-Poll").apply {
      isDaemon = true
      start()
    }
    senderThread = Thread({ runSenderLoop() }, "A9X-Tunnel-Send").apply {
      isDaemon = true
      start()
    }
  }

  fun stop() {
    if (!running.compareAndSet(true, false)) return
    pollThread?.interrupt()
    senderThread?.interrupt()
    val snapshot = connections.values.toList()
    connections.clear()
    snapshot.forEach { closeConnLocally(it, notifyRemote = false) }
    outQueue.clear()
    runCatching { ioExecutor.shutdownNow() }
  }

  private fun enqueueEvent(ev: TunnelEvent) {
    if (!running.get()) return
    if (outQueue.offer(ev)) return
    runCatching { outQueue.offer(ev, 3L, TimeUnit.SECONDS) }
  }

  private fun enqueueOpened(connId: Int, ok: Boolean) {
    enqueueEvent(TunnelEvent.Opened(connId, ok))
  }

  private fun enqueueData(connId: Int, bytes: ByteArray, len: Int) {
    if (len <= 0 || !running.get()) return
    enqueueEvent(TunnelEvent.Data(connId, bytes.copyOf(len)))
  }

  private fun enqueueClose(connId: Int) {
    enqueueEvent(TunnelEvent.Close(connId))
  }

  private fun isSafePublicAddress(addr: InetAddress): Boolean {
    return !(addr.isLoopbackAddress ||
      addr.isSiteLocalAddress ||
      addr.isLinkLocalAddress ||
      addr.isAnyLocalAddress ||
      addr.isMulticastAddress)
  }

  private fun handleOpen(connId: Int, host: String, port: Int) {
    if (!running.get() || host.isBlank() || port !in 1..65535) {
      enqueueOpened(connId, ok = false)
      return
    }
    ioExecutor.execute {
      var sock: Socket? = null
      try {
        val addrs = InetAddress.getAllByName(host)
          .filter { isSafePublicAddress(it) }
          .sortedBy { if (it is Inet4Address) 0 else 1 }
        if (addrs.isEmpty()) {
          throw SecurityException("Blocked private/loopback target")
        }
        var lastConnectErr: Throwable? = null
        for (addr in addrs) {
          val candidate = Socket().apply {
            tcpNoDelay = true
            keepAlive = true
            runCatching {
              receiveBufferSize = 65536
              sendBufferSize = 65536
            }
          }
          try {
            candidate.connect(InetSocketAddress(addr, port), 4_500)
            sock = candidate
            break
          } catch (t: Throwable) {
            lastConnectErr = t
            runCatching { candidate.close() }
          }
        }
        val activeSock = sock ?: throw (lastConnectErr ?: IllegalStateException("Connect failed"))
        val conn = RelayConn(id = connId, socket = activeSock)
        connections[connId] = conn
        enqueueOpened(connId, ok = true)

        // Start dedicated writer for ordered TCP stream -> target
        ioExecutor.execute { runSocketWriter(conn) }
        // Run reader on current pooled thread: target -> Railway
        runSocketReader(conn, activeSock.getInputStream())
      } catch (_: Throwable) {
        runCatching { sock?.close() }
        connections.remove(connId)
        enqueueOpened(connId, ok = false)
        enqueueClose(connId)
      }
    }
  }

  private fun runSocketWriter(conn: RelayConn) {
    try {
      val out = conn.socket.getOutputStream()
      while (running.get() && !conn.closed.get()) {
        val chunk = conn.writeQueue.take()
        if (chunk === CLOSE_SENTINEL) break
        out.write(chunk)
        while (true) {
          val more = conn.writeQueue.poll() ?: break
          if (more === CLOSE_SENTINEL) {
            out.flush()
            return
          }
          out.write(more)
        }
        out.flush()
      }
    } catch (_: Throwable) {
    } finally {
      closeConnLocally(conn, notifyRemote = true)
    }
  }

  private fun runSocketReader(conn: RelayConn, input: InputStream) {
    val buf = ByteArray(65536)
    try {
      while (running.get() && !conn.closed.get()) {
        val n = input.read(buf)
        if (n < 0) break
        if (n > 0) {
          enqueueData(conn.id, buf, n)
        }
      }
    } catch (_: Throwable) {
    } finally {
      closeConnLocally(conn, notifyRemote = true)
    }
  }

  private fun closeConnLocally(conn: RelayConn, notifyRemote: Boolean) {
    if (!conn.closed.compareAndSet(false, true)) return
    connections.remove(conn.id)
    conn.writeQueue.offer(CLOSE_SENTINEL)
    runCatching { conn.socket.close() }
    if (notifyRemote && running.get()) {
      enqueueClose(conn.id)
    }
  }

  private fun runPollLoop() {
    var consecutiveErrors = 0
    while (running.get() && !Thread.currentThread().isInterrupted) {
      try {
        val req = Request.Builder()
          .url("$baseUrl/tunnel/poll?sessionId=$sessionId&waitMs=3500")
          .get()
          .header("Accept", "application/json")
          .header("Authorization", "Bearer $railwayToken")
          .build()
        pollHttpClient.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) {
            consecutiveErrors++
            Thread.sleep(minOf(1200L, 120L * consecutiveErrors))
            return@use
          }
          val body = resp.body?.string().orEmpty()
          if (body.isBlank()) return@use
          val obj = JSONObject(body)
          if (!obj.optBoolean("ok", false)) {
            if (obj.optBoolean("ended", false)) {
              running.set(false)
              return
            }
            consecutiveErrors++
            Thread.sleep(200L)
            return@use
          }
          consecutiveErrors = 0
          val events = obj.optJSONArray("events") ?: return@use
          for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            val type = ev.optString("t", "")
            val id = ev.optInt("id", -1)
            if (id < 0) continue
            when (type) {
              "open" -> {
                val host = ev.optString("h", "")
                val port = ev.optInt("p", 0)
                handleOpen(id, host, port)
              }
              "data" -> {
                val b64 = ev.optString("d", "")
                if (b64.isNotEmpty()) {
                  val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
                  if (bytes != null && bytes.isNotEmpty()) {
                    connections[id]?.let { conn ->
                      val queued = conn.writeQueue.offer(bytes) ||
                        runCatching { conn.writeQueue.offer(bytes, 5L, TimeUnit.SECONDS) }.getOrDefault(false)
                      if (!queued) {
                        closeConnLocally(conn, notifyRemote = true)
                      }
                    }
                  }
                }
              }
              "close" -> {
                connections[id]?.let { closeConnLocally(it, notifyRemote = false) }
              }
            }
          }
        }
      } catch (_: InterruptedException) {
        break
      } catch (_: Throwable) {
        consecutiveErrors++
        if (!running.get()) break
        runCatching { Thread.sleep(minOf(1500L, 150L * consecutiveErrors)) }
      }
    }
  }

  private fun serializeCoalescedBatch(rawBatch: List<TunnelEvent>): JSONArray {
    // Coalesce sequential Data frames per connId (capped at 256 KB per JSON chunk) to minimize HTTP/JSON overhead
    val out = ArrayList<Any>(rawBatch.size)
    val lastDataSlotByConn = HashMap<Int, Int>()
    for (ev in rawBatch) {
      when (ev) {
        is TunnelEvent.Opened -> {
          lastDataSlotByConn.remove(ev.connId)
          out.add(
            JSONObject().apply {
              put("t", "opened")
              put("id", ev.connId)
              put("ok", ev.ok)
            },
          )
        }
        is TunnelEvent.Close -> {
          lastDataSlotByConn.remove(ev.connId)
          out.add(
            JSONObject().apply {
              put("t", "close")
              put("id", ev.connId)
            },
          )
        }
        is TunnelEvent.Data -> {
          val slot = lastDataSlotByConn[ev.connId]
          val existing = if (slot != null) out[slot] as? Pair<*, *> else null
          val existingStream = existing?.second as? ByteArrayOutputStream
          if (existingStream != null && existingStream.size() + ev.bytes.size <= MAX_COALESCE_BYTES) {
            existingStream.write(ev.bytes)
          } else {
            val baos = ByteArrayOutputStream(maxOf(ev.bytes.size, 4096))
            baos.write(ev.bytes)
            lastDataSlotByConn[ev.connId] = out.size
            out.add(ev.connId to baos)
          }
        }
      }
    }
    val jsonEvents = JSONArray()
    for (item in out) {
      when (item) {
        is JSONObject -> jsonEvents.put(item)
        is Pair<*, *> -> {
          val cid = item.first as Int
          val raw = (item.second as ByteArrayOutputStream).toByteArray()
          jsonEvents.put(
            JSONObject().apply {
              put("t", "data")
              put("id", cid)
              put("d", Base64.encodeToString(raw, Base64.NO_WRAP))
            },
          )
        }
      }
    }
    return jsonEvents
  }

  private fun runSenderLoop() {
    val rawBatch = ArrayList<TunnelEvent>(256)
    while (running.get() && !Thread.currentThread().isInterrupted) {
      try {
        val first = outQueue.take()
        rawBatch.clear()
        rawBatch.add(first)
        outQueue.drainTo(rawBatch, 255)
        val payload = JSONObject().apply {
          put("sessionId", sessionId)
          put("events", serializeCoalescedBatch(rawBatch))
        }.toString()
        val req = Request.Builder()
          .url("$baseUrl/tunnel/io")
          .post(payload.toRequestBody(JSON_MEDIA_TYPE))
          .header("Content-Type", "application/json")
          .header("Accept", "application/json")
          .header("Authorization", "Bearer $railwayToken")
          .build()
        var sent = false
        for (attempt in 0 until 8) {
          try {
            ioHttpClient.newCall(req).execute().use { resp ->
              if (resp.isSuccessful) {
                sent = true
              }
            }
            if (sent) break
          } catch (_: Throwable) {
            if (!running.get()) break
          }
          if (running.get() && attempt < 7) {
            runCatching { Thread.sleep(minOf(1000L, 150L * (attempt + 1))) }
          }
        }
      } catch (_: InterruptedException) {
        break
      } catch (_: Throwable) {
        if (!running.get()) break
      }
    }
  }

  companion object {
    private const val MAX_COALESCE_BYTES = 262_144
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val CLOSE_SENTINEL = ByteArray(0)

    private val sharedPool = ConnectionPool(16, 5, TimeUnit.MINUTES)

    private fun highThroughputDispatcher(): Dispatcher = Dispatcher().apply {
      maxRequests = 64
      maxRequestsPerHost = 32
    }

    private val pollHttpClient: OkHttpClient by lazy {
      OkHttpClient.Builder()
        .dispatcher(highThroughputDispatcher())
        .connectionPool(sharedPool)
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()
    }

    private val ioHttpClient: OkHttpClient by lazy {
      OkHttpClient.Builder()
        .dispatcher(highThroughputDispatcher())
        .connectionPool(sharedPool)
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    }
  }
}
