package com.tellora.windows

import com.tellora.windows.core.OneTimeCode
import com.tellora.windows.core.PhoneNotification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Copy Code's code finder. Every expected answer is what the Mac app's
 * OneTimeCode.swift gives for the same text, so the two apps agree.
 */
class OneTimeCodeTest {

    private fun code(body: String, title: String = "") = OneTimeCode.find(title, body)

    @Test
    fun findsTheCodeNextToTheWord() {
        assertEquals("482913", code("482913 is your Amazon OTP. Do not share it with anyone."))
        assertEquals("482913", code("Your OTP is 482913. Valid for 10 mins."))
        assertEquals("482913", code("Your one time password is 482913 and is valid for 3 minutes."))
        assertEquals("4829", code("Use 4829 as Microsoft account security code"))
        assertEquals("4829", code("Dear customer, 4829 is the OTP for your transaction of INR 2,500.00 on card ending 1234. Valid for 5 mins."))
        assertEquals("482913", code("OTP:482913"))
        assertEquals("4829", code("Code=4829"))
        assertEquals("4829", code("CODE IS 4829"))
        assertEquals("4829", code("Verification Code\n4829\nDo not share"))
        assertEquals("482913", code("Your code\u00A0is\u00A0482913"))
        assertEquals("2468", code("Your login PIN is 2468"))
        assertEquals("4829", code("Your TPIN 4829"))
        assertEquals("4829", code("Your 2FA code: 4829"))
        assertEquals("004821", code("Your OTP is 004821"))
        assertEquals("48291357", code("Your code is 48291357"))
    }

    @Test
    fun splitCodesAndPrefixes() {
        assertEquals("123456", code("Your verification code is 123 456"))
        assertEquals("123456", code("Your WhatsApp code: 123-456\n\nDon't share this code with others"))
        assertEquals("482913", code("G-482913 is your Google verification code."))
        assertEquals("12345", code("FB-12345 is your Facebook confirmation code"))
        assertEquals("4829", code("Your OTP-4829 for login"))
        assertEquals("482913", code("कोड-482913"))
        // Only 3 + 3 digits are joined; a lowercase or long prefix isn't a prefix.
        assertNull(code("Your code is 48 29 13"))
        assertNull(code("Your code is 1234-5678"))
        assertNull(code("g-482913 is your code"))
        assertNull(code("ABC-4829 code"))
    }

    @Test
    fun hindi() {
        assertEquals("482913", code("आपका ओटीपी 482913 है"))
        assertEquals("482913", code("ओटीपी: 482913"))
        assertEquals("4829", code("आपका कोड 4829 है"))
        assertEquals("482913", code("482913 आपका ओटीपी है"))
    }

    @Test
    fun skipsAmountsAccountsTimesAndPhoneNumbers() {
        assertEquals("482913", code("Rs 5000 debited from A/c XX1234. OTP for txn is 482913"))
        assertEquals("482913", code("OTP for your card XX1234 is 482913"))
        assertEquals("4821", code("Call 1800 123 4567 for help. Your OTP is 4821."))
        assertEquals("5566", code("OTP for a/c 4829 is 5566"))
        assertEquals("4829", code("Your OTP is 4829. Expires on 12/05/2025"))
        assertNull(code("Your OTP request for ₹ 4999 failed"))
        assertNull(code("Pay 2000.00 using code"))
        assertNull(code("Use promo code at checkout to get 1500% off"))
        assertNull(code("Your verification code expires at 1430 hrs"))
        assertNull(code("Your code: 4829 mins"))
        assertNull(code("Your OTP is sent to 9876543210"))
        assertNull(code("OTP ending in 4829"))
        assertNull(code("Your code #4829"))
        assertNull(code("Your code 4829abc"))
        assertNull(code("Your code: 12:4829"))
        assertNull(code("Your code is 4829.5"))
    }

    @Test
    fun aYearOnlyCountsRightNextToTheWord() {
        assertEquals("2025", code("Code 2025 is your login code"))
        assertEquals("1999", code("Your OTP is 1999"))
        assertEquals("4829", code("© 2025 Acme. Your verification code: 4829"))
        assertNull(code("Your verification code is below. Valid in 2025."))
        assertNull(code("Your OTP was requested on 12 May 2025."))
        assertNull(code("Code valid till May-2025"))
    }

    @Test
    fun needsACodeWord() {
        assertNull(code("Your order 482913 has shipped"))
        assertNull(code("Order 123456 shipped"))
        assertNull(code(""))
        // The word can be in the title; then the body must hold just one number.
        assertEquals("482913", code("482913", title = "Verification code"))
        assertEquals("4829", code("Use 4829 to sign in", title = "Your code"))
        assertNull(code("4829 or 5730", title = "Your code"))
        assertEquals("4829", code("Use 1999 and 4829", title = "Password reset"))
    }

    @Test
    fun otherwiseTheNumberNearestTheWord() {
        assertEquals("4829", code("Enter 4829 to verify your phone number."))
        assertEquals("482913", code("verification " + "a ".repeat(30) + "482913"))
        assertNull(code("verification " + "a ".repeat(45) + "482913"))   // too far away
        // On a tie, a 6-digit code wins, then the earlier one.
        assertEquals("567890", code("1234 verification 567890"))
        assertEquals("1234", code("1234 verify 5678"))
    }

    @Test
    fun charactersOutsideTheBmp() {
        // "𝟗OTP" is one word, not the word OTP (Java's look-behind alone would miss the 𝟗).
        assertNull(code("Dec 6897799 card 𝟒𝟖𝟐𝟗OTP"))
        assertEquals("482913", code("🎉482913 is your code"))
    }

    @Test
    fun chatsUseTheNewestMessage() {
        val chat = PhoneNotification("k", title = "Alex", text = "Your OTP is 482913\nok thanks", latestMessage = "ok thanks")
        assertNull(chat.oneTimeCode)
        assertEquals("482913", chat.copy(latestMessage = "Your OTP is 482913").oneTimeCode)
        assertEquals("482913", PhoneNotification("k", title = "VK-MYBANK",
            text = "482913 is your OTP for login. Do not share it with anyone.").oneTimeCode)
    }

    @Test
    fun textAndroidHid() {
        // Android 15 and newer put this in place of a code's text; the Notifications screen then explains the fix.
        val hidden = PhoneNotification("k", title = "VK-MYBANK", text = "Sensitive notification content hidden")
        assertTrue(hidden.isRedacted)
        assertNull(hidden.oneTimeCode)
        assertTrue(PhoneNotification("k", title = "Alex", text = "hi",
            latestMessage = "sensitive notification content hidden").isRedacted)
        assertFalse(PhoneNotification("k", title = "VK-MYBANK", text = "482913 is your OTP").isRedacted)
    }
}
