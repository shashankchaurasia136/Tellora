package com.tellora.windows.platform

import com.tellora.windows.core.bestEffort
import com.tellora.windows.core.Log
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Keeps one Tellora running. A second start (from the Start Menu, from
 * Explorer's "Send to" with file paths as arguments, or from a click on a
 * toast with its tellora-pc: link) hands its arguments to the running copy
 * over a loopback socket and exits.
 *
 * Wire format, one line each (UTF-8): "Tellora/1", then "open", "toast <link>"
 * or "file <path>" lines. Copies before 2.0.6 don't know "toast" and just
 * show the window.
 */
class SingleInstance(private val port: Int) {
    private var server: ServerSocket? = null

    /**
     * Tries to hand [paths], or the [toastLink] that was clicked, to a running
     * copy. True if one took them (this process should exit).
     */
    fun forwardToRunning(paths: List<String>, toastLink: String? = null): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 500)
            socket.soTimeout = 2_000
            val writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)
            writer.write("$HEADER\n")
            // One line: a link can't add lines of its own.
            if (toastLink != null) writer.write("toast ${toastLink.filterNot { it == '\n' || it == '\r' }}\n")
            else if (paths.isEmpty()) writer.write("open\n")
            for (path in paths) writer.write("file $path\n")
            writer.flush()
            socket.shutdownOutput()
            // Wait for "ok" so the files aren't lost if we exit too early.
            socket.getInputStream().bufferedReader(Charsets.UTF_8).readLine() == "ok"
        }
    } catch (e: Exception) {
        false   // nobody listening: we're the first copy
    }

    /**
     * Listens on loopback for later starts. [onOpen] shows the window,
     * [onFiles] sends files, and [onToast] gets the link of a clicked toast.
     */
    fun listen(onOpen: () -> Unit, onFiles: (List<File>) -> Unit, onToast: (String) -> Unit) {
        val socket = try {
            ServerSocket(port, 10, InetAddress.getLoopbackAddress())
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't listen on 127.0.0.1:$port: $e")
            return
        }
        server = socket
        thread(name = "single-instance", isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) { serve(client, onOpen, onFiles, onToast) }
            }
        }
    }

    private fun serve(client: Socket, onOpen: () -> Unit, onFiles: (List<File>) -> Unit, onToast: (String) -> Unit) {
        client.use {
            try {
                it.soTimeout = 3_000
                // Not readLines(): closing the reader would close the socket before "ok".
                val reader = it.getInputStream().bufferedReader(Charsets.UTF_8)
                val lines = generateSequence { reader.readLine() }.toList()
                if (lines.firstOrNull() != HEADER) return
                val files = lines.drop(1).filter { line -> line.startsWith("file ") }.map { line -> File(line.removePrefix("file ")) }
                val toast = lines.drop(1).firstOrNull { line -> line.startsWith("toast ") }?.removePrefix("toast ")
                when {
                    toast != null -> {
                        Log.i(TAG, "A toast was clicked")
                        onToast(toast)
                    }
                    files.isNotEmpty() -> {
                        Log.i(TAG, "Another copy sent ${files.size} file(s)")
                        onFiles(files)
                    }
                    else -> {
                        Log.i(TAG, "Another copy asked to open the window")
                        onOpen()
                    }
                }
                it.getOutputStream().write("ok\n".toByteArray())
            } catch (e: Exception) {
                Log.w(TAG, "Bad request from another copy: $e")
            }
        }
    }

    fun close() {
        bestEffort { server?.close() }
    }

    private companion object {
        const val TAG = "Instance"
        const val HEADER = "Tellora/1"
    }
}
