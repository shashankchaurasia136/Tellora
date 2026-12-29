package com.tellora.windows

import com.tellora.windows.platform.SingleInstance
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How a second start reaches the running copy: its command line, then the loopback socket. */
class LaunchTest {

    @Test
    fun commandLine() {
        assertEquals(LaunchArgs(emptyList(), background = false, toastLink = null), LaunchArgs.parse(arrayOf()))
        assertEquals(LaunchArgs(emptyList(), background = true, toastLink = null), LaunchArgs.parse(arrayOf("--background")))
        assertEquals(LaunchArgs(emptyList(), background = false, toastLink = null), LaunchArgs.parse(arrayOf("--open")))
        // Explorer's "Send to".
        assertEquals(listOf("C:\\a b.txt", "D:\\c.png"), LaunchArgs.parse(arrayOf("C:\\a b.txt", "D:\\c.png")).paths)
    }

    @Test
    fun toastClicks() {
        val click = LaunchArgs.parse(arrayOf("--toast", "tellora-pc:copy-code/0123456789abcdef0123456789abcdef"))
        assertEquals("tellora-pc:copy-code/0123456789abcdef0123456789abcdef", click.toastLink)
        assertTrue(click.paths.isEmpty())
        // Nothing in place of %1: just open.
        assertEquals("tellora-pc:open", LaunchArgs.parse(arrayOf("--toast")).toastLink)
        // A link that closed Windows' quotes to add arguments: they're ignored, and nothing is sent.
        val crafted = LaunchArgs.parse(arrayOf("--toast", "tellora-pc:x", "C:\\Users\\A\\secret.txt", "--background"))
        assertEquals(LaunchArgs(emptyList(), background = false, toastLink = "tellora-pc:x"), crafted)
        // A link is never a file, even without --toast.
        val bare = LaunchArgs.parse(arrayOf("TELLORA-PC:open", "C:\\a.txt"))
        assertEquals("TELLORA-PC:open", bare.toastLink)
        assertTrue(bare.paths.isEmpty())
    }

    @Test
    fun secondStartHandsOverToTheRunningCopy() {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val opened = LinkedBlockingQueue<Unit>()
        val files = LinkedBlockingQueue<List<File>>()
        val toasts = LinkedBlockingQueue<String>()
        val running = SingleInstance(port)
        running.listen(onOpen = { opened.put(Unit) }, onFiles = { files.put(it) }, onToast = { toasts.put(it) })
        try {
            // Each call returns once the running copy has handled it.
            assertTrue(SingleInstance(port).forwardToRunning(emptyList(), "tellora-pc:copy-code/abc"))
            assertEquals("tellora-pc:copy-code/abc", toasts.poll(5, TimeUnit.SECONDS))

            assertTrue(SingleInstance(port).forwardToRunning(listOf("C:\\a b.txt", "D:\\c.png")))
            assertEquals(listOf(File("C:\\a b.txt"), File("D:\\c.png")), files.poll(5, TimeUnit.SECONDS))

            assertTrue(SingleInstance(port).forwardToRunning(emptyList()))
            assertEquals(Unit, opened.poll(5, TimeUnit.SECONDS))

            // A link with a line break can't smuggle in a "file" line.
            assertTrue(SingleInstance(port).forwardToRunning(emptyList(), "tellora-pc:open\nfile C:\\secret.txt"))
            assertEquals("tellora-pc:openfile C:\\secret.txt", toasts.poll(5, TimeUnit.SECONDS))
            assertNull(files.poll(200, TimeUnit.MILLISECONDS))
        } finally {
            running.close()
        }
        // Nobody listening: this is the first copy.
        assertFalse(SingleInstance(port).forwardToRunning(emptyList()))
    }
}
