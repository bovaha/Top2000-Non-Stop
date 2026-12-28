package nl.top2000.radio2skipper.audio

import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight embedded HTTP server on port 8088 that serves the delayed NPO Radio 2 MP3 stream
 * to Sonos speakers over LAN (x-rincon-mp3radio://<phone-ip>:8088/radio.mp3) and to local ExoPlayer.
 */
class LocalStreamServer(
    private val buffer: DelayedMp3Buffer,
    private val getDelaySeconds: () -> Float,
    val port: Int = DEFAULT_PORT,
    private val onStreamClientEvent: ((String) -> Unit)? = null,
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val clientPool = Executors.newCachedThreadPool()
    private val activeClients = ConcurrentHashMap.newKeySet<Socket>()
    private val intentionalCloseClients = ConcurrentHashMap.newKeySet<Socket>()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val ss = ServerSocket(port)
            ss.reuseAddress = true
            serverSocket = ss
            acceptThread = Thread({
                while (running.get()) {
                    try {
                        val client = ss.accept()
                        clientPool.execute { handleClient(client) }
                    } catch (e: Exception) {
                        if (running.get()) Log.w(TAG, "Accept error: ${e.message}")
                    }
                }
            }, "Radio2-LocalHttpServer").apply {
                isDaemon = true
                start()
            }
        } catch (e: Exception) {
            running.set(false)
            Log.e(TAG, "Failed to start local HTTP server on port $port", e)
        }
    }

    fun stop() {
        running.set(false)
        disconnectActiveClients()
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
    }

    /** Immediately close all active HTTP radio stream connections (e.g. when switching away from Radio 2). */
    fun disconnectActiveClients() {
        val snapshot = activeClients.toList()
        activeClients.clear()
        snapshot.forEach { sock ->
            intentionalCloseClients.add(sock)
            runCatching { sock.close() }
        }
    }

    private fun handleClient(socket: Socket) {
        activeClients.add(socket)
        val remoteIp = runCatching { socket.inetAddress?.hostAddress.orEmpty() }.getOrDefault("")
        val isLanSpeaker = remoteIp.isNotBlank() && !remoteIp.startsWith("127.") && remoteIp != "::1"
        var startedStreaming = false

        socket.use { s ->
            try {
                runCatching {
                    s.tcpNoDelay = true
                    s.sendBufferSize = 65_536
                }
                s.soTimeout = 5000
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                val requestLine = reader.readLine() ?: return
                // Drain request headers
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }

                val parts = requestLine.split(" ")
                val method = parts.getOrNull(0)?.uppercase() ?: "GET"
                val path = parts.getOrNull(1) ?: "/"

                val out = s.getOutputStream()
                if (!path.startsWith("/radio.mp3")) {
                    val body = "Radio 2 Reclame-Vervanger Stream Server\r\n"
                    val resp = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                    out.write(resp.toByteArray(Charsets.US_ASCII))
                    out.flush()
                    return
                }

                val headers = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: audio/mpeg\r\n")
                    append("Cache-Control: no-store, no-cache\r\n")
                    append("Pragma: no-cache\r\n")
                    append("icy-name: NPO Radio 2 (Live)\r\n")
                    append("icy-br: 192\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.US_ASCII))
                out.flush()

                if (method == "HEAD") return

                s.soTimeout = 0
                startedStreaming = true
                buffer.streamDelayed(
                    getDelaySeconds = getDelaySeconds,
                    isRunning = { running.get() && !s.isClosed },
                    onBytes = { chunk ->
                        out.write(chunk)
                        out.flush()
                    },
                )
            } catch (e: Exception) {
                if (startedStreaming && isLanSpeaker && running.get() && !intentionalCloseClients.contains(s)) {
                    Log.w(TAG, "LAN speaker $remoteIp stream connection dropped: ${e.message}")
                    onStreamClientEvent?.invoke("Speaker ($remoteIp) verbrak lokale stream-verbinding — herverbindt...")
                }
            } finally {
                activeClients.remove(s)
                intentionalCloseClients.remove(s)
            }
        }
    }

    companion object {
        const val DEFAULT_PORT = 8088
        private const val TAG = "LocalStreamServer"
    }
}
