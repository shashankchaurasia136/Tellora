package com.tellora.windows.core.services

import com.tellora.windows.core.bestEffort
import com.tellora.windows.core.ClipboardAckPayload
import com.tellora.windows.core.ClipboardImageHeader
import com.tellora.windows.core.ClipboardImages
import com.tellora.windows.core.ClipboardMessage
import com.tellora.windows.core.ClipboardUpdatePayload
import com.tellora.windows.core.CopiedImage
import com.tellora.windows.core.Envelope
import com.tellora.windows.core.Feature
import com.tellora.windows.core.Log
import com.tellora.windows.core.MessageCodec
import com.tellora.windows.core.PhoneLink
import com.tellora.windows.core.Prefs
import com.tellora.windows.core.WireJson
import com.tellora.windows.core.newId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage

/** The PC's clipboard. The app uses AWT; tests use a fake. Any call may throw while another app has the clipboard open. */
interface ClipboardAccess {
    /** The clipboard's text, or null if it holds no text. */
    fun readText(): String?
    fun writeText(text: String)
    /** True if the current item asks not to be synced (password managers). */
    fun isPrivate(): Boolean = false
    /**
     * A number that changes whenever anything is copied (Windows' clipboard
     * sequence number), or null where there's none. Without it only text
     * changes are noticed, and images go to the phone only by hand.
     */
    fun changeCount(): Long? = null
    /** The clipboard's image, or null if it holds none. */
    fun readImage(): CopiedImage? = null
    /** Puts a PNG on the clipboard; [image] is the same picture, decoded. */
    fun writeImage(png: ByteArray, image: BufferedImage): Unit =
        throw UnsupportedOperationException("This clipboard can't hold images.")
}

/**
 * Clipboard text and images between the PC and the phone.
 *
 * PC → phone: every 0.5 s while the phone is connected (Windows has no
 * prompt for this) it checks the clipboard's sequence number and, when it
 * changed, sends the text, or with no text an image as PNG (only to a phone
 * that advertised `clipboard_image`), as the Mac does. Phone → PC: text and
 * images from the phone go straight onto the clipboard. Clipboard reads and
 * writes run one at a time on their own thread.
 */
class ClipboardService(
    private val prefs: Prefs,
    private val link: PhoneLink,
    private val clipboard: ClipboardAccess,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
) : Feature {

    data class Entry(
        val id: String,
        val direction: Direction,
        /** Empty for images. */
        val text: String,
        /** Epoch ms. */
        val date: Long,
        val status: Status,
        /** Images only. */
        val image: Picture? = null,
    ) {
        enum class Direction { TO_PHONE, FROM_PHONE }
        sealed interface Status {
            data object Sending : Status
            data object Delivered : Status
            data class Failed(val reason: String) : Status
        }

        val isImage: Boolean get() = image != null
    }

    /** An image in the history: its pixel size, a thumbnail, and the PNG (kept for the newest few, for "Copy again"). */
    class Picture(val width: Int, val height: Int, val thumbnail: BufferedImage?, val png: ByteArray?) {
        fun withoutPng() = Picture(width, height, thumbnail, null)
    }

    /** Newest first. */
    private val _history = MutableStateFlow<List<Entry>>(emptyList())
    val history: StateFlow<List<Entry>> = _history.asStateFlow()

    /** The clipboard thread: every read and write, one at a time, in order. */
    private val lane = Dispatchers.IO.limitedParallelism(1)
    /** Text and images from the phone go on the clipboard in the order they came (an image takes a while to decode). */
    private val arrivals = Mutex()

    /** The clipboard's sequence number at the last look (null where there's none). */
    private var lastChangeCount: Long? = null
    /** The text the clipboard held at the last look (null: no text). */
    private var lastSeen: String? = null
    /** The last text that crossed in either direction, to avoid echoes. */
    private var lastSynced: String? = null
    /** SHA-256 of the last image (PNG) that crossed in either direction. */
    private var lastImageHash: String? = null
    /** Text put on the clipboard by [copyCode] or [copyCommand]: it stays on the PC. */
    private var keptOnPc: String? = null
    /** Our own clipboard writes in progress: the change they make isn't a copy to send. */
    private var writing = 0
    private var pollJob: Job? = null

    /** What a look at the clipboard found. */
    private class Seen(val count: Long?, val text: String?, val image: CopiedImage?, val private: Boolean)

    // MARK: - Lifecycle

    /** Starts watching the clipboard. Whatever is on it already isn't sent. */
    override fun phoneConnected() {
        pollJob?.cancel()
        pollJob = scope.launch(dispatcher) {
            withContext(lane) { look(known = null, wantImage = false) }?.let {
                lastChangeCount = it.count
                lastSeen = it.text
            }
            while (isActive) {
                delay(POLL_MS)
                poll()
            }
        }
    }

    override fun phoneDisconnected() {
        pollJob?.cancel()
        pollJob = null
        _history.value = _history.value.map {
            if (it.status == Entry.Status.Sending) it.copy(status = Entry.Status.Failed("Phone disconnected")) else it
        }
    }

    private suspend fun poll() {
        if (writing > 0) return
        val known = lastChangeCount
        // Without a sequence number, every poll would have to read the image: only text is watched then.
        val wantImage = known != null && prefs.value.clipboardAutoSend && link.phoneSupports(ClipboardImages.CAPABILITY)
        val seen = withContext(lane) { look(known, wantImage) } ?: return
        // Our own write finished meanwhile: it already noted its change.
        if (writing > 0 || lastChangeCount != known) return
        lastChangeCount = seen.count
        val text = seen.text
        if (text == null) {
            lastSeen = null
            keptOnPc = null
            val image = seen.image ?: return
            if (prefs.value.clipboardAutoSend) sendImage(image, seen, manual = false)
            return
        }
        if (text == lastSeen) return
        lastSeen = text
        if (text == keptOnPc) return
        keptOnPc = null
        if (!prefs.value.clipboardAutoSend) return
        sendText(text, seen.private, manual = false)
    }

    /**
     * Reads the clipboard, on [lane]: null if its sequence number is still
     * [known], or if another app has it open (the next poll tries again).
     * The image is read only when there's no text and [wantImage].
     */
    private fun look(known: Long?, wantImage: Boolean): Seen? = try {
        val count = clipboard.changeCount()
        if (count != null && count == known) {
            null
        } else {
            val text = clipboard.readText()?.takeIf { it.isNotEmpty() }
            val image = if (text == null && wantImage) clipboard.readImage() else null
            Seen(count, text, image, runCatching { clipboard.isPrivate() }.getOrDefault(false))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null   // another app has the clipboard open; try again next time
    }

    // MARK: - PC → phone

    /** Sends the PC's clipboard text, or its image when there's no text. Manual sends go even if unchanged. */
    fun sendClipboard(manual: Boolean = true) = scope.launch(dispatcher) {
        val seen = withContext(lane) { look(known = null, wantImage = true) } ?: return@launch
        val text = seen.text
        val image = seen.image
        when {
            text != null -> sendText(text, seen.private, manual)
            image != null -> sendImage(image, seen, manual)
        }
    }

    private suspend fun sendText(text: String, private: Boolean, manual: Boolean) {
        if (private) {
            Log.i(TAG, "Skipped a private clipboard item")
            return
        }
        if (text.length > MAX_CHARS) {
            Log.i(TAG, "Clipboard text too long to sync")
            return
        }
        if (!manual && text == lastSynced) return
        if (!link.isConnected) return
        lastSynced = text
        lastImageHash = null
        val entry = Entry(newId(), Entry.Direction.TO_PHONE, text, System.currentTimeMillis(), Entry.Status.Sending)
        record(entry)
        try {
            link.send(ClipboardMessage.UPDATE, MessageCodec.toJson(ClipboardUpdatePayload(text)))
            Log.i(TAG, "Sent clipboard to phone (${text.length} chars)")
        } catch (e: Exception) {
            update(entry.id, Entry.Status.Failed(e.message ?: "Couldn't send"))
        }
    }

    /** Sends a copied image as PNG, shrunk to fit the limit if needed. */
    private suspend fun sendImage(copied: CopiedImage, seen: Seen, manual: Boolean) {
        if (seen.private) {
            Log.i(TAG, "Skipped a private clipboard item")
            return
        }
        if (!link.isConnected) return
        if (!link.phoneSupports(ClipboardImages.CAPABILITY)) {
            Log.i(TAG, "The phone doesn't accept clipboard images")
            if (manual) failedImage(copied, "Update Tellora on the phone to send it images.")
            return
        }
        // Encoding a big image takes a while: not on the core thread.
        val fitted = withContext(Dispatchers.Default) { ClipboardImages.fit(copied) }
        if (fitted == null) {
            Log.i(TAG, "Clipboard image skipped: over ${ClipboardImages.MAX_BYTES} bytes even after downscaling")
            if (manual) failedImage(copied, "Image too large to sync")
            return
        }
        val hash = withContext(Dispatchers.Default) { ClipboardImages.sha256(fitted.png) }
        if (!manual && hash == lastImageHash) return
        // Something newer was copied while encoding: that one is sent instead.
        if (!manual && seen.count != null &&
            withContext(lane) { runCatching { clipboard.changeCount() }.getOrNull() } != seen.count) return
        if (!link.isConnected) return
        lastImageHash = hash
        lastSynced = null
        val entry = Entry(newId(), Entry.Direction.TO_PHONE, "", System.currentTimeMillis(), Entry.Status.Sending,
            Picture(fitted.width, fitted.height, fitted.thumbnail, fitted.png))
        record(entry)
        try {
            val header = WireJson.encodeToString(ClipboardImageHeader.serializer(), ClipboardImageHeader(
                ClipboardImages.FRAME_TYPE, ClipboardImages.MIME, fitted.width, fitted.height))
            link.sendBinary(header.toByteArray(Charsets.UTF_8), fitted.png)
            Log.i(TAG, "Sent clipboard image to phone (${fitted.width}x${fitted.height}, ${fitted.png.size} bytes)")
        } catch (e: Exception) {
            update(entry.id, Entry.Status.Failed(e.message ?: "Couldn't send"))
        }
    }

    /** A manual image send that couldn't go, in the history so the click isn't silent. */
    private fun failedImage(copied: CopiedImage, reason: String) {
        val size = when (copied) {
            is CopiedImage.Png -> ClipboardImages.pngSize(copied.bytes) ?: (0 to 0)
            is CopiedImage.Pixels -> copied.image.width to copied.image.height
        }
        record(Entry(newId(), Entry.Direction.TO_PHONE, "", System.currentTimeMillis(), Entry.Status.Failed(reason),
            Picture(size.first, size.second, null, null)))
    }

    // MARK: - Phone → PC

    override fun handle(message: Envelope): Boolean {
        try {
            when (message.type) {
                ClipboardMessage.UPDATE -> {
                    val text = message.decode<ClipboardUpdatePayload>().text
                    scope.launch(dispatcher) {
                        val error = receive(text)
                        bestEffort {
                            link.send(ClipboardMessage.ACK, MessageCodec.toJson(ClipboardAckPayload(error == null, error)), re = message.id)
                        }
                    }
                }
                ClipboardMessage.ACK -> {
                    val ack = message.decode<ClipboardAckPayload>()
                    val isImage = ack.kind == ClipboardMessage.IMAGE_KIND
                    if (!ack.ok) Log.i(TAG, "Phone refused the clipboard${if (isImage) " image" else ""}: ${ack.message ?: "no reason given"}")
                    // Acks arrive in order, and history is newest first: match the oldest pending send of this kind.
                    val pending = _history.value.lastOrNull {
                        it.status == Entry.Status.Sending && it.direction == Entry.Direction.TO_PHONE && it.isImage == isImage
                    }
                    if (pending != null) {
                        update(pending.id, if (ack.ok) Entry.Status.Delivered
                            else Entry.Status.Failed(ack.message ?: "The phone couldn't set its clipboard."))
                    }
                }
                else -> return false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Bad ${message.type} message", e)
        }
        return true
    }

    /** A binary frame: false if it isn't a clipboard image. */
    override fun handleBinary(header: ByteArray, payload: ByteArray): Boolean {
        val image = runCatching { WireJson.decodeFromString(ClipboardImageHeader.serializer(), String(header, Charsets.UTF_8)) }.getOrNull()
        if (image?.type != ClipboardImages.FRAME_TYPE) return false
        scope.launch(dispatcher) {
            val error = receiveImage(payload)
            bestEffort {
                link.send(ClipboardMessage.ACK, MessageCodec.toJson(
                    ClipboardAckPayload(error == null, error, kind = ClipboardMessage.IMAGE_KIND)))
            }
        }
        return true
    }

    /** Puts the phone's text on the clipboard. Returns an error message, or null. */
    private suspend fun receive(text: String): String? = arrivals.withLock {
        // Before writing, so the change isn't sent back to the phone.
        lastSynced = text
        lastSeen = text
        lastImageHash = null
        keptOnPc = null
        if (!ownWrite { clipboard.writeText(text) }) return "The PC couldn't set its clipboard."
        record(Entry(newId(), Entry.Direction.FROM_PHONE, text, System.currentTimeMillis(), Entry.Status.Delivered))
        Log.i(TAG, "Clipboard set from phone (${text.length} chars)")
        null
    }

    /** Puts a PNG from the phone on the clipboard. Returns an error message, or null. */
    private suspend fun receiveImage(png: ByteArray): String? = arrivals.withLock {
        if (png.size > ClipboardImages.MAX_BYTES) {
            Log.i(TAG, "Clipboard image from phone refused: ${png.size} bytes")
            return "Image is too large: ${png.size} bytes, the limit is ${ClipboardImages.MAX_BYTES}."
        }
        val decoded = if (ClipboardImages.isPng(png)) {
            withContext(Dispatchers.Default) {
                ClipboardImages.decode(png)?.let { Triple(it, ClipboardImages.thumbnail(it), ClipboardImages.sha256(png)) }
            }
        } else {
            null
        }
        if (decoded == null) {
            Log.i(TAG, "Clipboard image from phone refused: not a PNG")
            return "The image isn't a valid PNG."
        }
        val (image, thumbnail, hash) = decoded
        // Before writing, so the change isn't sent back to the phone.
        lastImageHash = hash
        lastSynced = null
        lastSeen = null
        keptOnPc = null
        if (!ownWrite { clipboard.writeImage(png, image) }) return "The PC couldn't set its clipboard."
        record(Entry(newId(), Entry.Direction.FROM_PHONE, "", System.currentTimeMillis(), Entry.Status.Delivered,
            Picture(image.width, image.height, thumbnail, png)))
        Log.i(TAG, "Clipboard image set from phone (${image.width}x${image.height}, ${png.size} bytes)")
        null
    }

    /**
     * Runs [write] on the clipboard thread, trying again for a moment if
     * another app has the clipboard open (Windows then refuses the write;
     * it never waits), and notes the change it made so it isn't sent back.
     * False if the clipboard stayed busy.
     */
    private suspend fun ownWrite(write: () -> Unit): Boolean {
        writing++
        try {
            val (ok, count) = withContext(lane) {
                val ok = retrying(write)
                ok to (if (ok) runCatching { clipboard.changeCount() }.getOrNull() else null)
            }
            if (count != null) lastChangeCount = count
            return ok
        } finally {
            writing--
        }
    }

    /** Runs [write] up to [WRITE_ATTEMPTS] times while the clipboard is busy. On [lane]. */
    private fun retrying(write: () -> Unit): Boolean {
        repeat(WRITE_ATTEMPTS) { attempt ->
            try {
                write()
                return true
            } catch (e: Exception) {
                if (attempt < WRITE_ATTEMPTS - 1) Thread.sleep(RETRY_MS) else Log.w(TAG, "Couldn't write the clipboard: $e")
            }
        }
        return false
    }

    // MARK: - History

    /**
     * Puts a one-time code from a phone notification on the PC's clipboard,
     * without sending it back to the phone (the Mac marks it concealed for
     * the same reason). Whatever is copied next syncs as usual.
     */
    fun copyCode(code: String) = copyOnPc(code, "a one-time code")

    /** Puts a command for Command Prompt on the clipboard; the phone has no use for it. */
    fun copyCommand(command: String) = copyOnPc(command, "a command")

    private fun copyOnPc(text: String, what: String) = scope.launch(dispatcher) {
        keptOnPc = text   // before the write, so no poll can send it first
        if (ownWrite { clipboard.writeText(text) }) Log.i(TAG, "Copied $what")
        else Log.w(TAG, "Couldn't copy $what: the clipboard stayed busy")
    }

    /** Copies an earlier item back onto the PC's clipboard (it'll sync as usual). */
    fun copyAgain(entry: Entry) = scope.launch(dispatcher) {
        val image = entry.image
        withContext(lane) {
            bestEffort {
                if (image == null) {
                    clipboard.writeText(entry.text)
                } else {
                    val png = image.png ?: return@bestEffort
                    ClipboardImages.decode(png)?.let { clipboard.writeImage(png, it) }
                }
            }
        }
    }

    fun clearHistory() {
        _history.value = emptyList()
    }

    fun setAutoSend(enabled: Boolean) = prefs.update { it.copy(clipboardAutoSend = enabled) }

    private fun record(entry: Entry) {
        // Full-size images are big: only the newest few keep theirs.
        var images = 0
        _history.value = (listOf(entry) + _history.value).take(30).map {
            val image = it.image
            if (image?.png != null && ++images > IMAGES_KEPT) it.copy(image = image.withoutPng()) else it
        }
    }

    private fun update(id: String, status: Entry.Status) {
        _history.value = _history.value.map { if (it.id == id) it.copy(status = status) else it }
    }

    companion object {
        const val MAX_CHARS = 200_000
        private const val POLL_MS = 500L
        private const val WRITE_ATTEMPTS = 3
        private const val RETRY_MS = 100L
        /** Image entries that keep their PNG for "Copy again". */
        private const val IMAGES_KEPT = 5
        private const val TAG = "Clipboard"
    }
}
