package com.tellora.windows.platform

import com.tellora.windows.core.ClipboardImages
import com.tellora.windows.core.CopiedImage
import com.tellora.windows.core.Log
import com.tellora.windows.core.Platform
import com.tellora.windows.core.services.ClipboardAccess
import com.sun.jna.Native
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.ClipboardOwner
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.SystemFlavorMap
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * The system clipboard through AWT: text, and images as PNG.
 *
 * Images are read from Windows' "PNG" clipboard format when the copying app
 * offers it (browsers, Snipping Tool, Office: sent as is, transparency
 * kept), else from any bitmap AWT can read. Images from the phone are
 * written as that "PNG" format, byte for byte, plus the bitmap formats AWT
 * makes from the picture (DIB, JPEG, metafiles) for apps such as Paint.
 */
class AwtClipboard : ClipboardAccess {
    private val clipboard: Clipboard get() = Toolkit.getDefaultToolkit().systemClipboard

    // Only what's asked for is read: getContents() would fetch every format, image data included.
    override fun readText(): String? {
        if (!clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) return null
        return clipboard.getData(DataFlavor.stringFlavor) as? String
    }

    override fun writeText(text: String) {
        val selection = StringSelection(text)
        clipboard.setContents(selection, selection)
    }

    /**
     * Windows' clipboard sequence number: it changes with every copy, so
     * the clipboard is read only after one, as the Mac uses NSPasteboard's
     * changeCount.
     */
    override fun changeCount(): Long? {
        val user32 = user32 ?: return null
        return user32.GetClipboardSequenceNumber().toLong() and 0xFFFF_FFFFL
    }

    override fun readImage(): CopiedImage? {
        pngFlavor?.let { flavor ->
            if (clipboard.isDataFlavorAvailable(flavor)) {
                val bytes = (clipboard.getData(flavor) as? InputStream)?.use { it.readBytes() }
                if (bytes != null && ClipboardImages.isPng(bytes)) return CopiedImage.Png(bytes)
            }
        }
        if (!clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)) return null
        val image = clipboard.getData(DataFlavor.imageFlavor) as? Image ?: return null
        return ClipboardImages.toBufferedImage(image)?.let { CopiedImage.Pixels(it) }
    }

    override fun writeImage(png: ByteArray, image: BufferedImage) {
        val selection = ImageSelection(png, ClipboardImages.opaque(image))
        clipboard.setContents(selection, selection)
    }

    /**
     * Password managers mark secrets with formats clipboard tools should
     * skip ("ExcludeClipboardContentFromMonitorProcessing", and KeePass's
     * "Clipboard Viewer Ignore"). AWT can't see custom formats, so ask
     * Windows directly. The Mac checks the matching NSPasteboard markers.
     */
    override fun isPrivate(): Boolean {
        val user32 = user32 ?: return false
        return privateFormats.any { it != 0 && user32.IsClipboardFormatAvailable(it) }
    }

    /** A picture for the clipboard: the PNG as is in "PNG", and the pixels for every other image format. */
    private class ImageSelection(private val png: ByteArray, private val image: BufferedImage) : Transferable, ClipboardOwner {
        // The PNG flavor comes first, so AWT fills "PNG" from it rather than re-encoding the pixels.
        private val flavors = listOfNotNull(pngFlavor, DataFlavor.imageFlavor)

        override fun getTransferDataFlavors(): Array<DataFlavor> = flavors.toTypedArray()
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in flavors
        override fun getTransferData(flavor: DataFlavor): Any = when (flavor) {
            pngFlavor -> ByteArrayInputStream(png)
            DataFlavor.imageFlavor -> image
            else -> throw UnsupportedFlavorException(flavor)
        }
        override fun lostOwnership(clipboard: Clipboard?, contents: Transferable?) {}
    }

    @Suppress("FunctionName")
    private interface User32Clipboard : StdCallLibrary {
        fun RegisterClipboardFormat(name: WString): Int
        fun IsClipboardFormatAvailable(format: Int): Boolean
        fun GetClipboardSequenceNumber(): Int
    }

    private companion object {
        val user32: User32Clipboard? by lazy {
            if (!Platform.isWindows) return@lazy null
            runCatching { Native.load("user32", User32Clipboard::class.java, W32APIOptions.DEFAULT_OPTIONS) }
                .onFailure { Log.w("Clipboard", "Couldn't load user32: $it") }
                .getOrNull()
        }
        val privateFormats: List<Int> by lazy {
            val api = user32 ?: return@lazy emptyList()
            listOf("ExcludeClipboardContentFromMonitorProcessing", "Clipboard Viewer Ignore")
                .map { runCatching { api.RegisterClipboardFormat(WString(it)) }.getOrDefault(0) }
        }

        /**
         * Windows' registered "PNG" clipboard format as raw bytes. AWT only
         * maps it to decoded images, so map it to a stream of the bytes too,
         * both ways. Null where it isn't available (then images go through
         * AWT's own conversion).
         */
        val pngFlavor: DataFlavor? by lazy {
            if (!Platform.isWindows) return@lazy null
            runCatching {
                val flavor = DataFlavor("image/png", "PNG")   // an InputStream of the bytes
                val map = SystemFlavorMap.getDefaultFlavorMap() as SystemFlavorMap
                map.addUnencodedNativeForFlavor(flavor, "PNG")
                map.addFlavorForUnencodedNative("PNG", flavor)
                flavor
            }.onFailure { Log.w("Clipboard", "Couldn't map the PNG clipboard format: $it") }.getOrNull()
        }
    }
}
