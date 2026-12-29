package com.tellora.windows

import com.tellora.windows.core.PairingOffer
import com.tellora.windows.core.ProtocolInfo
import com.tellora.windows.platform.AumidRegistration
import com.tellora.windows.platform.ToastCodes
import com.tellora.windows.platform.ToastHost
import com.tellora.windows.platform.ToastLinks
import com.tellora.windows.platform.ToastXml
import com.tellora.windows.platform.WindowsIntegration
import org.w3c.dom.Element
import java.io.File
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The parts of Windows toasts and shell integration that don't need Windows. */
class WindowsToastsTest {

    private fun parse(xml: String) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream(Charsets.UTF_8)).documentElement

    @Test
    fun escapesXmlSpecialCharacters() {
        assertEquals("a &amp; b &lt;c&gt; &quot;d&quot; &apos;e&apos;", ToastXml.escape("a & b <c> \"d\" 'e'"))
        // Already-escaped text is escaped again, not passed through.
        assertEquals("&amp;amp;", ToastXml.escape("&amp;"))
    }

    @Test
    fun dropsCharactersXmlCannotHold() {
        assertEquals("ab\tc\nd", ToastXml.escape("a\u0000b\u0007\tc\nd\u001B"))
        // Emoji (surrogate pairs) survive; lone surrogates don't.
        assertEquals("hi 👋", ToastXml.escape("hi 👋"))
        assertEquals("xy", ToastXml.escape("x\uD83Dy\uDC4B"))
        assertEquals("Ünïcödé · 日本", ToastXml.escape("Ünïcödé · 日本"))
    }

    @Test
    fun buildsWellFormedToastGenericXml() {
        val title = "Alex <work> & \"friends\""
        val body = "Are we still on for 7? It's <b>important</b>\u0001"
        val xml = ToastXml.build(title, body, logo = "file:///C:/Users/A%20B/icon.png", launch = "tellora-pc:open")
        val toast = parse(xml)
        assertEquals("toast", toast.tagName)
        assertEquals("protocol", toast.getAttribute("activationType"))
        assertEquals("tellora-pc:open", toast.getAttribute("launch"))
        val binding = toast.getElementsByTagName("binding").item(0) as Element
        assertEquals("ToastGeneric", binding.getAttribute("template"))
        val image = toast.getElementsByTagName("image").item(0) as Element
        assertEquals("appLogoOverride", image.getAttribute("placement"))
        assertEquals("file:///C:/Users/A%20B/icon.png", image.getAttribute("src"))
        val texts = toast.getElementsByTagName("text")
        assertEquals(2, texts.length)
        assertEquals(title, texts.item(0).textContent)
        assertEquals("Are we still on for 7? It's <b>important</b>", texts.item(1).textContent)
    }

    @Test
    fun toastWithoutLogoLaunchOrBody() {
        val toast = parse(ToastXml.build("Only a title", " "))
        assertFalse(toast.hasAttribute("launch"))
        assertFalse(toast.hasAttribute("activationType"))
        assertEquals(0, toast.getElementsByTagName("image").length)
        assertEquals(1, toast.getElementsByTagName("text").length)
        assertEquals(0, toast.getElementsByTagName("actions").length, "no buttons unless asked for")
    }

    @Test
    fun copyButtonOpensItsOwnLink() {
        val link = ToastLinks.copyCode("0123456789abcdef0123456789abcdef")
        val xml = ToastXml.build("VK-MYBANK · Messages", "482913 is your OTP. Don't share it.",
            launch = ToastLinks.OPEN, buttons = listOf(ToastXml.Button("Copy 482913", link)))
        val toast = parse(xml)
        // The toast itself still opens the app; the button has a link of its own.
        assertEquals("tellora-pc:open", toast.getAttribute("launch"))
        val actions = toast.getElementsByTagName("actions").item(0) as Element
        assertEquals("toast", actions.parentNode.nodeName, "actions sit next to visual, not inside it")
        val buttons = actions.getElementsByTagName("action")
        assertEquals(1, buttons.length)
        val button = buttons.item(0) as Element
        assertEquals("Copy 482913", button.getAttribute("content"))
        assertEquals("protocol", button.getAttribute("activationType"))
        assertEquals("tellora-pc:copy-code/0123456789abcdef0123456789abcdef", button.getAttribute("arguments"))
        // At most five, as Windows allows.
        val many = parse(ToastXml.build("t", "b", buttons = List(7) { ToastXml.Button("B$it", ToastLinks.OPEN) }))
        assertEquals(5, many.getElementsByTagName("action").length)
    }

    @Test
    fun toastLinksSayWhatWasClicked() {
        val token = "0123456789abcdef0123456789abcdef"
        assertEquals(ToastLinks.Action.CopyCode(token), ToastLinks.parse(ToastLinks.copyCode(token)))
        // Windows or a browser may change the case or add a slash.
        assertEquals(ToastLinks.Action.CopyCode(token), ToastLinks.parse("TELLORA-PC:copy-code/${token.uppercase()}/"))
        assertEquals(ToastLinks.Action.CopyCode(token), ToastLinks.parse("tellora-pc://copy-code/$token"))
        // Anything else, such as toasts from before 2.0.6, opens the window.
        assertEquals(ToastLinks.Action.Open, ToastLinks.parse("tellora-pc:open"))
        assertEquals(ToastLinks.Action.Open, ToastLinks.parse("tellora-pc:copy-code/482913"), "a code is not a token")
        assertEquals(ToastLinks.Action.Open, ToastLinks.parse("tellora-pc:copy-code/$token\" C:\\secret.txt"))
        assertEquals(ToastLinks.Action.Open, ToastLinks.parse(""))
        assertTrue(ToastLinks.isLink("tellora-pc:open"))
        assertTrue(ToastLinks.isLink("Tellora-PC:copy-code/x"))
        assertFalse(ToastLinks.isLink("C:\\Users\\A\\tellora-pc.txt"))
        assertFalse(ToastLinks.isLink("tellora://pair?v=1"))
    }

    @Test
    fun copyButtonsCarryATokenNotTheCode() {
        val codes = ToastCodes(capacity = 2)
        val first = codes.add("482913")
        assertEquals(ToastCodes.TOKEN_LENGTH, first.length)
        assertTrue(first.all { it in "0123456789abcdef" }, first)
        assertFalse("482913" in ToastLinks.copyCode(first))
        assertEquals("482913", codes.code(first))
        assertEquals("482913", codes.code(first.uppercase()))
        // The same code twice gets two tokens; an unknown token has no code.
        val second = codes.add("482913")
        assertTrue(first != second)
        assertNull(codes.code("0".repeat(ToastCodes.TOKEN_LENGTH)))
        // Only the newest codes are kept.
        val third = codes.add("135790")
        assertNull(codes.code(first))
        assertEquals("482913", codes.code(second))
        assertEquals("135790", codes.code(third))
        // A link made from a token leads back to its code.
        val action = ToastLinks.parse(ToastLinks.copyCode(third)) as ToastLinks.Action.CopyCode
        assertEquals("135790", codes.code(action.token))
    }

    @Test
    fun fileUriHasThreeSlashes() {
        val uri = ToastXml.fileUri(File("/tmp/tellora icons/a.png"))
        assertTrue(uri.startsWith("file:///"), uri)
        assertTrue(uri.endsWith("/tellora%20icons/a.png"), uri)
    }

    @Test
    fun aumidRegistration() {
        assertEquals("Tellora", AumidRegistration.AUMID)
        assertEquals("Software\\Classes\\AppUserModelId\\Tellora", AumidRegistration.KEY_PATH)
        assertEquals(
            mapOf("DisplayName" to "Tellora", "IconUri" to "C:\\Users\\A\\AppData\\Roaming\\Tellora\\tellora.png"),
            AumidRegistration.values("C:\\Users\\A\\AppData\\Roaming\\Tellora\\tellora.png"),
        )
        assertEquals(mapOf("DisplayName" to "Tellora"), AumidRegistration.values(null))
    }

    @Test
    fun toastTagIsShortAndStable() {
        val tag = ToastHost.tag("0|com.whatsapp|1|null|10123")
        assertEquals(16, tag.length)
        assertEquals(tag, ToastHost.tag("0|com.whatsapp|1|null|10123"))
        assertTrue(tag != ToastHost.tag("battery-low"))
    }

    @Test
    fun hostScriptUsesTheRegisteredAumid() {
        assertTrue("CreateToastNotifier('Tellora')" in ToastHost.SCRIPT)
        assertTrue("ContentType = WindowsRuntime" in ToastHost.SCRIPT)
        assertTrue("[Console]::In.ReadLine()" in ToastHost.SCRIPT)
    }

    @Test
    fun unblockScriptQuotesThePath() {
        val script = WindowsIntegration.unblockScript("C:\\Users\\O'Brien\\Tellora")
        assertTrue("\$root = 'C:\\Users\\O''Brien\\Tellora'" in script, script)
        assertTrue("Get-ChildItem -LiteralPath \$root -Recurse -Force | Unblock-File" in script)
        assertTrue("Unblock-File -LiteralPath \$root" in script)
    }

    @Test
    fun toastClickCommandPassesTheLink() {
        assertEquals(
            "\"C:\\T\\runtime\\bin\\javaw.exe\" -jar \"C:\\T\\app\\Tellora.jar\" --toast \"%1\"",
            WindowsIntegration.protocolCommand("C:\\T\\runtime\\bin\\javaw.exe", "C:\\T\\app\\Tellora.jar"),
        )
        assertNull(WindowsIntegration.registerToastProtocol(), "only the packaged app on Windows registers it")
    }

    @Test
    fun protocolPathSchemeAndPort() {
        assertEquals("/tellora", ProtocolInfo.PATH)
        assertEquals(8765, ProtocolInfo.PORT)
        val offer = PairingOffer(ByteArray(32) { it.toByte() }, "192.168.1.5", 8765, "PC-ID", "My PC", Long.MAX_VALUE)
        val uri = URI(offer.url)
        assertEquals("tellora", uri.scheme)
        assertEquals("pair", uri.host)
        assertTrue(offer.url.startsWith("tellora://pair?v=1&host=192.168.1.5&port=8765&"), offer.url)
    }
}
