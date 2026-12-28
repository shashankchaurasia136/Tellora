package com.tellora.windows.core

import java.text.BreakIterator
import java.util.regex.Pattern

/**
 * Finds a one-time code (OTP) in a phone notification, for "Copy Code".
 * A port of the Mac app's OneTimeCode.swift: keep the two in step.
 *
 * A code is 4 to 8 digits, or 3 + 3 digits split by a space or a hyphen
 * ("123 456", "123-456"), possibly after a prefix such as "G-" (Google),
 * which isn't copied. The notification must mention a code: "OTP", "code",
 * "PIN", "password", "verification"… (or ओटीपी, कोड).
 *
 * Numbers that are clearly something else are skipped: amounts (after Rs,
 * INR, ₹, $…), card and account numbers ("ending 1234", "XX1234"), times,
 * dates, phone numbers and parts of longer numbers. Of the rest, one right
 * next to the word wins ("OTP is 482913", "482913 is your code"); otherwise
 * the one closest to it. A year ("2025") only counts right next to the word.
 */
object OneTimeCode {

    /**
     * The code in a notification's [body], or null. [title] only counts for
     * the "mentions a code" check (an app may title it "Verification code").
     */
    fun find(title: String, body: String): String? {
        val keywords = wordMatches(KEYWORD, body).toList()
        if (keywords.isEmpty() && wordMatches(KEYWORD, title).none()) return null

        val found = candidates(body)
        found.firstOrNull { isNextToWord(body, it) }?.let { return it.code }

        val plausible = found.filter { !it.isYearLike }
        if (keywords.isEmpty()) {
            // Only the title mentions a code: the body's number, if it has just one.
            return plausible.singleOrNull()?.code
        }
        return plausible
            .map { candidate -> candidate to keywords.minOf { distance(candidate.span, it) } }
            .filter { (_, distance) -> distance <= MAX_DISTANCE }
            // Nearest first; on a tie, a 6-digit code, then the earlier one.
            .minWithOrNull(compareBy({ it.second }, { if (it.first.code.length == 6) 0 else 1 }))
            ?.first?.code
    }

    // Candidates

    /** Part of the body: [start] up to [end], in UTF-16 units like an NSRange. */
    private data class Span(val start: Int, val end: Int)

    private class Candidate(
        /** Digits only. */
        val code: String,
        /** In the body, including a prefix such as "G-". */
        val span: Span,
        val isYearLike: Boolean,
    )

    /** Characters between a code-word and a weak candidate, at most. */
    private const val MAX_DISTANCE = 80

    /**
     * Digits, possibly in groups split by single spaces or hyphens: ASCII
     * digits only, so the copied code types into any website.
     */
    private val RUN: Pattern = Pattern.compile("[0-9]+(?:[ \\-][0-9]+)*")

    /** As on the Mac: case-insensitive, and \s is any Unicode space (a no-break space too). */
    private val FLAGS = Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE or Pattern.UNICODE_CHARACTER_CLASS

    /**
     * A code-word. On the Mac this and [WORD_BEFORE] start with
     * (?<![\p{L}\p{M}\p{N}]), "not inside a longer word"; here [wordMatches]
     * checks that, because Java's look-behind reads only half of a character
     * outside the BMP (𝐀, 𝟗).
     */
    private val KEYWORD: Pattern = Pattern.compile(
        """(?:otp|passcode|password|[mt]?pin|codes?|verification|verify|2fa|ओटीपी|कोड)(?![\p{L}\p{M}\p{N}])""",
        FLAGS,
    )

    /** "OTP is ", "code: ", "PIN - " right before the number. */
    private val WORD_BEFORE: Pattern = Pattern.compile(
        """(?:otp|passcode|password|[mt]?pin|code|ओटीपी|कोड)\s*(?:is\s*)?[:=\-]?\s*$""",
        FLAGS,
    )

    /** " is your Amazon OTP", " as your verification code", " - OTP" right after the number. */
    private val WORD_AFTER: Pattern = Pattern.compile(
        """^(?:\s*(?:is|as)\s+(?:[\p{L}\p{M}'\-]+\s+){0,5}|\s*[:\-]\s*)(?:otp|passcode|password|[mt]?pin|code|ओटीपी|कोड)(?![\p{L}\p{M}\p{N}])""",
        FLAGS,
    )

    /** The word right before means the number is money, an account, a card, an order… */
    private val NOT_CODE_BEFORE = setOf(
        "rs", "inr", "usd", "eur", "gbp", "aed", "₹", "\$", "€", "£", "¥", "amt", "amount", "rupees",
        "bal", "balance", "ending", "card", "a/c", "ac", "acct", "account", "no", "ref", "order", "txn",
        "id", "call", "phone", "mobile", "tel", "dial", "flat", "room",
    )

    /** The word right after means the number is a time, an amount, a size… */
    private val NOT_CODE_AFTER = setOf(
        "hrs", "hr", "hours", "hour", "mins", "min", "minutes", "minute", "secs", "sec", "seconds",
        "am", "pm", "days", "day", "rs", "inr", "km", "kg", "gb", "mb", "kb", "points", "pts",
    )

    private val MONTHS = setOf(
        "jan", "january", "feb", "february", "mar", "march", "apr", "april", "may", "jun", "june",
        "jul", "july", "aug", "august", "sep", "sept", "september", "oct", "october", "nov",
        "november", "dec", "december",
    )

    /** Words that can sit before a hyphen in front of the code ("OTP-4829"). */
    private val CODE_WORDS = setOf("otp", "code", "pin", "mpin", "tpin", "passcode")

    private const val CURRENCY = "₹\$€£¥"

    private fun candidates(text: String): List<Candidate> {
        val found = mutableListOf<Candidate>()
        val match = RUN.matcher(text)
        while (match.find()) {
            val groups = match.group().split(' ', '-')
            val code = when {
                groups.size == 1 && groups[0].length in 4..8 -> groups[0]
                groups.size == 2 && groups.all { it.length == 3 } -> groups[0] + groups[1]
                else -> continue   // too short or long, or a phone number, date or longer number
            }
            val end = match.end()
            val start = start(text, match.start()) ?: continue
            if (!endIsClear(text, end)) continue

            val before = words(text, before = start, count = 2)
            if (before.firstOrNull()?.let { it in NOT_CODE_BEFORE } == true) continue
            if (before.size == 2 && before[1] == "ending") continue   // "ending in 1234"
            if (word(text, after = end)?.let { it in NOT_CODE_AFTER } == true) continue

            val yearLike = code.length == 4 && code.toInt() in 1900..2099
            if (yearLike && before.any { it in MONTHS }) continue   // "12 May 2025"
            found += Candidate(code, Span(start, end), yearLike)
        }
        return found
    }

    /**
     * Where the code starts, including a prefix such as "G-", or null if
     * what comes right before rules it out.
     */
    private fun start(text: String, start: Int): Int? {
        if (start == 0) return start
        val previous = charAt(text, start - 1)
        if (isLetter(previous) || isNumber(previous) || previous in "#*+₹\$€£¥@&%.,/_\\") return null
        return when (previous) {
            // "OTP:482913", but not the minutes of "10:30".
            ':', '=' -> if (start >= 2 && isNumber(charAt(text, start - 2))) null else start
            // "G-482913", "FB-12345", "OTP-4829"; not "May-2025".
            '-' -> {
                val word = letters(text, endingAt = start - 1)
                when {
                    word.isEmpty() -> start
                    graphemeCount(word) <= 2 && word == word.uppercase() -> start - 1 - word.length
                    word.lowercase() in CODE_WORDS -> start
                    else -> null
                }
            }
            else -> start
        }
    }

    /** False if the number goes on: "2000.00", "10:30", "4829abc", "50%". */
    private fun endIsClear(text: String, end: Int): Boolean {
        if (end >= text.length) return true
        val next = charAt(text, end)
        if (isLetter(next) || isNumber(next) || next in "%₹\$") return false
        if (next in ".,:/-" && end + 1 < text.length && isNumber(charAt(text, end + 1))) return false
        return true
    }

    private fun isNextToWord(text: String, candidate: Candidate): Boolean {
        val (start, end) = candidate.span
        if (wordMatches(WORD_BEFORE, text.substring(maxOf(0, start - 40), start)).any()) return true
        return WORD_AFTER.matcher(text.substring(end, minOf(text.length, end + 60))).find()
    }

    // Text helpers

    /** Matches of [pattern] that don't start inside a word (after a letter, mark or digit). */
    private fun wordMatches(pattern: Pattern, text: String): Sequence<Span> = sequence {
        val match = pattern.matcher(text)
        var from = 0
        while (match.find(from)) {
            val start = match.start()
            if (start > 0 && Character.getType(text.codePointBefore(start)) in WORD_PARTS) {
                from = start + 1   // as a look-behind would: try the next position
            } else {
                yield(Span(start, match.end()))
                from = match.end()
            }
        }
    }

    /** \p{L}, \p{M} and \p{N}: letters, marks and digits. */
    private val WORD_PARTS: Set<Int> = setOf(
        Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
        Character.MODIFIER_LETTER, Character.OTHER_LETTER,
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK,
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER,
    ).map { it.toInt() }.toSet()

    /** Characters between two spans (0 if they touch or overlap). */
    private fun distance(a: Span, b: Span): Int = when {
        a.end <= b.start -> b.start - a.end
        b.end <= a.start -> a.start - b.end
        else -> 0
    }

    /** The UTF-16 unit at [index]. Half of a surrogate pair reads as a space, as on the Mac. */
    private fun charAt(text: String, index: Int): Char = text[index].let { if (it.isSurrogate()) ' ' else it }

    /** Swift's Character.isLetter: Unicode's Alphabetic property, so Devanagari vowel signs count. */
    private fun isLetter(c: Char) = Character.isAlphabetic(c.code)

    /**
     * Swift's Character.isNumber: any digit or numeral, not only 0-9. (Swift
     * also counts Han numerals such as 十, which never follow a code.)
     */
    private fun isNumber(c: Char) = when (Character.getType(c).toByte()) {
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> false
    }

    /** Characters as a person counts them ("कोड" is 2), like Swift's String.count. */
    private fun graphemeCount(text: String): Int {
        val breaks = BreakIterator.getCharacterInstance()
        breaks.setText(text)
        var count = 0
        while (breaks.next() != BreakIterator.DONE) count++
        return count
    }

    /** The letters right before [endingAt] ("G" in "G-"). */
    private fun letters(text: String, endingAt: Int): String {
        var start = endingAt
        while (start > 0 && isLetter(charAt(text, start - 1))) start--
        return text.substring(start, endingAt)
    }

    /**
     * Up to [count] words before index [before], nearest first, lowercased.
     * A currency sign counts as a word; "a/c" is one word.
     */
    private fun words(text: String, before: Int, count: Int): List<String> {
        val words = mutableListOf<String>()
        var i = before
        while (words.size < count) {
            while (i > 0 && isSkippable(charAt(text, i - 1))) i--
            if (i == 0) break
            val last = charAt(text, i - 1)
            if (last in CURRENCY) {
                words += last.toString()
                i--
                continue
            }
            val end = i
            while (i > 0 && isWordCharacter(charAt(text, i - 1))) i--
            if (i == end) break
            words += text.substring(i, end).lowercase()
        }
        return words
    }

    /** The word right after index [after], lowercased. */
    private fun word(text: String, after: Int): String? {
        var i = after
        while (i < text.length && charAt(text, i) == ' ') i++
        val start = i
        while (i < text.length && isLetter(charAt(text, i))) i++
        return if (i > start) text.substring(start, i).lowercase() else null
    }

    private fun isWordCharacter(c: Char) = isLetter(c) || isNumber(c) || c == '/'

    private fun isSkippable(c: Char) = !isWordCharacter(c) && c !in CURRENCY
}
