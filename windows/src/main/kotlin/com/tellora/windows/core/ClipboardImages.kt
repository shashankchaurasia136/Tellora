package com.tellora.windows.core

import kotlinx.serialization.Serializable
import java.awt.Color
import java.awt.Image
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.imageio.ImageIO
import javax.imageio.ImageReader
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Binary frame header of a clipboard image (PROTOCOL.md, "Clipboard images"). */
@Serializable
data class ClipboardImageHeader(
    val type: String,
    val mime: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)

/** An image read from the PC's clipboard. */
sealed interface CopiedImage {
    /** The PNG another app put there, byte for byte (browsers, Snipping Tool, Office). */
    class Png(val bytes: ByteArray) : CopiedImage
    /** Only the pixels (a bitmap from Print Screen or Paint). */
    class Pixels(val image: BufferedImage) : CopiedImage
}

/** A PNG within the size limit, with its pixel size and a thumbnail for the history. */
class FittedImage(val png: ByteArray, val width: Int, val height: Int, val thumbnail: BufferedImage?)

/**
 * Image clipboard rules, as on the Mac (ClipboardImage.swift) and the phone
 * (ClipboardImageRules.kt): always PNG, at most 12 MiB, shrunk by about
 * √(limit / size) until it fits. Pure functions, safe off the core thread.
 */
object ClipboardImages {
    /** Advertised in `hello.capabilities`; images go only to a phone that lists it. */
    const val CAPABILITY = "clipboard_image"
    const val FRAME_TYPE = "clipboard_image"
    const val MIME = "image/png"
    /** Largest PNG sent or accepted (12 MiB, inside the 16 MiB frame limit). */
    const val MAX_BYTES = 12 * 1024 * 1024
    const val MAX_ATTEMPTS = 6
    /** Thumbnails in the history are at most this many pixels on their long side. */
    const val THUMBNAIL_PIXELS = 160

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun isPng(bytes: ByteArray): Boolean =
        bytes.size > PNG_SIGNATURE.size && PNG_SIGNATURE.indices.all { bytes[it] == PNG_SIGNATURE[it] }

    /** Width and height from a PNG's IHDR chunk, without decoding it. Null if it isn't a PNG. */
    fun pngSize(bytes: ByteArray): Pair<Int, Int>? {
        if (!isPng(bytes) || bytes.size < 24) return null
        val header = ByteBuffer.wrap(bytes, 8, 16)
        header.int   // chunk length
        if (header.int != 0x49484452) return null   // "IHDR"
        val width = header.int
        val height = header.int
        return if (width > 0 && height > 0) width to height else null
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun decode(png: ByteArray): BufferedImage? = runCatching { ImageIO.read(ByteArrayInputStream(png)) }.getOrNull()

    /**
     * The image as a PNG of at most [maxBytes]: a copied PNG as is when it
     * already fits, otherwise encoded and shrunk until it does. Null if it
     * can't be read or still doesn't fit after [MAX_ATTEMPTS] encodes.
     */
    fun fit(copied: CopiedImage, maxBytes: Int = MAX_BYTES): FittedImage? {
        if (copied is CopiedImage.Png && copied.bytes.size <= maxBytes) {
            val size = pngSize(copied.bytes)
            val thumbnail = thumbnail(copied.bytes)
            // A PNG that can't be decoded is re-encoded below, which also fails.
            if (size != null && thumbnail != null) return FittedImage(copied.bytes, size.first, size.second, thumbnail)
        }
        val image = when (copied) {
            is CopiedImage.Pixels -> copied.image
            is CopiedImage.Png -> decode(copied.bytes) ?: return null
        }
        var width = image.width
        var height = image.height
        if (width <= 0 || height <= 0) return null
        repeat(MAX_ATTEMPTS) {
            val scaled = if (width == image.width && height == image.height) image else scale(image, width, height)
            val png = encodePng(scaled) ?: return null
            if (png.size <= maxBytes) return FittedImage(png, width, height, thumbnail(scaled))
            val factor = sqrt(maxBytes.toDouble() / png.size) * 0.9
            val w = max(1, (width * factor).roundToInt())
            val h = max(1, (height * factor).roundToInt())
            // Always make progress, even for tiny images.
            if (w < width || h < height) {
                width = w
                height = h
            } else {
                width = max(1, width - 1)
                height = max(1, height - 1)
            }
        }
        return null
    }

    fun encodePng(image: BufferedImage): ByteArray? {
        val out = ByteArrayOutputStream()
        val written = runCatching { ImageIO.write(standard(image), "png", out) }.getOrDefault(false)
        return if (written) out.toByteArray() else null
    }

    /** A small copy of a PNG, decoded at reduced resolution so a huge image stays cheap. */
    fun thumbnail(png: ByteArray, maxPixels: Int = THUMBNAIL_PIXELS): BufferedImage? = runCatching {
        ImageIO.createImageInputStream(ByteArrayInputStream(png)).use { input ->
            val reader: ImageReader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.input = input
                val longSide = max(reader.getWidth(0), reader.getHeight(0))
                val param = reader.defaultReadParam
                // Every n-th pixel, to about twice the thumbnail size; scaled smoothly below.
                val step = max(1, longSide / (maxPixels * 2))
                param.setSourceSubsampling(step, step, 0, 0)
                thumbnail(reader.read(0, param), maxPixels)
            } finally {
                reader.dispose()
            }
        }
    }.getOrNull()

    fun thumbnail(image: BufferedImage, maxPixels: Int = THUMBNAIL_PIXELS): BufferedImage {
        val longSide = max(image.width, image.height)
        if (longSide <= maxPixels) return image
        val factor = maxPixels.toDouble() / longSide
        return scale(image, max(1, (image.width * factor).roundToInt()), max(1, (image.height * factor).roundToInt()))
    }

    /** [image] at [width]×[height], halving first for big reductions so it stays sharp. */
    fun scale(image: BufferedImage, width: Int, height: Int): BufferedImage {
        var current = standard(image)
        while (current.width / 2 >= width && current.height / 2 >= height) {
            current = draw(current, current.width / 2, current.height / 2)
        }
        return if (current.width == width && current.height == height) current else draw(current, width, height)
    }

    /**
     * The image without transparency, on white: for the clipboard's bitmap
     * formats, which have none (transparent areas would turn black).
     */
    fun opaque(image: BufferedImage): BufferedImage {
        if (!image.colorModel.hasAlpha()) return image
        val out = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            g.color = Color.WHITE
            g.fillRect(0, 0, image.width, image.height)
            g.drawImage(image, 0, 0, null)
        } finally {
            g.dispose()
        }
        return out
    }

    /** Any AWT image (the clipboard can return several kinds) as a BufferedImage, or null if its size is unknown. */
    fun toBufferedImage(image: Image): BufferedImage? {
        if (image is BufferedImage) return image
        val width = image.getWidth(null)
        val height = image.getHeight(null)
        if (width <= 0 || height <= 0) return null
        val out = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        try {
            g.drawImage(image, 0, 0, null)
        } finally {
            g.dispose()
        }
        return out
    }

    /** RGB or ARGB in ints: the types that scale well and that the PNG writer always takes. */
    private fun standard(image: BufferedImage): BufferedImage = when (image.type) {
        BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_RGB -> image
        else -> {
            val type = if (image.colorModel.hasAlpha()) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB
            val out = BufferedImage(image.width, image.height, type)
            val g = out.createGraphics()
            try {
                g.drawImage(image, 0, 0, null)
            } finally {
                g.dispose()
            }
            out
        }
    }

    private fun draw(image: BufferedImage, width: Int, height: Int): BufferedImage {
        val out = BufferedImage(width, height, if (image.colorModel.hasAlpha()) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(image, 0, 0, width, height, null)
        } finally {
            g.dispose()
        }
        return out
    }

    /** "1920 × 1080". */
    fun describe(width: Int, height: Int) = "$width × $height"
}
