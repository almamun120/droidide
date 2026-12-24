package com.droidide

import android.os.Handler
import android.os.Looper
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors

// A live pipe to one running script: Termux connects back to this phone-only port.
class Session(private val onText: (String) -> Unit) {
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 20000 }
    val port = server.localPort
    val token = UUID.randomUUID().toString()
    private var socket: Socket? = null
    private val writer = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val pending = StringBuilder()
    private var scheduled = false

    init {
        Thread {
            try {
                while (socket == null) {
                    val s = server.accept()
                    s.soTimeout = 3000
                    // Only the script we started knows the token; drop anyone else.
                    val input = s.getInputStream()
                    val first = StringBuilder()
                    while (first.length < 64) {
                        val b = input.read()
                        if (b < 0 || b == '\n'.code) break
                        first.append(b.toChar())
                    }
                    if (first.toString() != token) { s.close(); continue }
                    s.soTimeout = 0
                    socket = s
                }
                val reader = socket!!.getInputStream().reader()
                val chunk = CharArray(4096)
                while (true) {
                    val n = reader.read(chunk)
                    if (n < 0) break
                    add(String(chunk, 0, n))
                }
            } catch (e: Exception) {
                // Closed by close(), or the script never connected.
            } finally { close() }
        }.start()
    }

    // Batches fast output so the screen is redrawn at most ten times a second.
    private fun add(text: String) = synchronized(pending) {
        pending.append(text)
        if (pending.length > 100000) pending.delete(0, pending.length - 100000)
        if (!scheduled) {
            scheduled = true
            ui.postDelayed({
                val batch = synchronized(pending) { scheduled = false; pending.toString().also { pending.setLength(0) } }
                onText(batch)
            }, 100)
        }
    }

    private fun write(action: (Socket) -> Unit) {
        if (!writer.isShutdown) writer.execute { try { socket?.let(action) } catch (e: Exception) { } }
    }
    fun send(line: String) = write { it.getOutputStream().apply { write("$line\n".toByteArray()); flush() } }
    fun endInput() = write { it.shutdownOutput() }

    fun close() {
        writer.shutdown()
        try { server.close() } catch (e: Exception) { }
        try { socket?.close() } catch (e: Exception) { }
    }
}
