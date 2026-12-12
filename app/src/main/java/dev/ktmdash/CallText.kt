package dev.ktmdash

/**
 * Who is calling, from whatever a call notification carries. The phone app, WhatsApp and
 * Teams all word it differently: some put the name in a Person and leave the title blank
 * (CallStyle), some put "Incoming voice call" in the title and the name in the text.
 * Pure, so it runs as a JVM unit test.
 */
object CallText {

    /** Apps whose call notifications are recognised even without CATEGORY_CALL. */
    val VOIP_APPS = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "com.microsoft.teams",
        "org.telegram.messenger", "org.thoughtcrime.securesms",
    )

    private val CALL_PHRASE = Regex(
        // Only call words and punctuation or a timer after them, so "Call me later" is a message.
        """^\s*(?:(?:incoming|ongoing|outgoing|missed|whatsapp|teams|telegram|signal)\s+)*(?:voice\s+|video\s+|audio\s+|group\s+)?call(?:ing)?[^\p{L}]*$|""" +
            """^\s*(?:ringing|calling|connecting|tap to return to call|on call|in call)[^\p{L}]*$""",
        RegexOption.IGNORE_CASE,
    )

    // "Incoming voice call from Asha", "Asha is calling you", "Asha is calling", "Call from Asha".
    private val FROM = Regex("""\bcall(?:ing)?\s+from\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val IS_CALLING = Regex("""^(.+?)\s+is\s+(?:calling|video calling|ringing)\b.*$""", RegexOption.IGNORE_CASE)

    /** True when [s] is only words about a call ("Incoming voice call", "Calling..."), not a name. */
    fun isCallPhrase(s: String?): Boolean {
        val t = s?.trim().orEmpty()
        return t.isNotEmpty() && CALL_PHRASE.matches(t) && FROM.find(t) == null
    }

    /** Does this look like a ringing or live call from a VoIP app (no CATEGORY_CALL)? */
    fun looksLikeCall(title: String?, text: String?): Boolean =
        listOf(title, text).any { s -> s != null && (isCallPhrase(s) || FROM.containsMatchIn(s) || IS_CALLING.matches(s.trim())) }

    /**
     * The caller's name. [person] is the CallStyle Person, [people] any other Person names
     * on the notification, [appLabel] the app's name ("WhatsApp"), used to skip a title that
     * is just the app and as the last resort.
     */
    fun callerName(title: String?, text: String?, person: String?, people: List<String> = emptyList(), appLabel: String? = null): String {
        fun usable(s: String?) = s?.trim()?.takeIf {
            it.isNotEmpty() && !isCallPhrase(it) && !it.equals(appLabel, ignoreCase = true) && !APP_NAME.matches(it)
        }
        fun named(s: String?): String? {
            val t = s?.trim().orEmpty()
            FROM.find(t)?.let { return it.groupValues[1].trim().trimEnd('.', '…') }
            IS_CALLING.matchEntire(t)?.let { return it.groupValues[1].trim() }
            return null
        }
        return usable(person)
            ?: people.firstNotNullOfOrNull(::usable)
            ?: named(title) ?: named(text)
            ?: usable(title) ?: usable(text)
            ?: appLabel?.let { "$it call" }
            ?: "Call"
    }

    /** The app's own name as a title ("Microsoft Teams", "WhatsApp Business"): never the caller. */
    private val APP_NAME = Regex("""(?:microsoft\s+)?teams|whatsapp(?:\s+business)?|telegram|signal""", RegexOption.IGNORE_CASE)

    private val ANSWER = Regex("""\b(answer|accept|pick up|join)\b""", RegexOption.IGNORE_CASE)
    private val END = Regex("""\b(decline|reject|hang ?up|end( call)?|leave|dismiss)\b""", RegexOption.IGNORE_CASE)

    /** Which notification action answers and which ends, by its button text. Indices or null. */
    fun actions(titles: List<String?>): Pair<Int?, Int?> {
        val answer = titles.indexOfFirst { it != null && ANSWER.containsMatchIn(it) }.takeIf { it >= 0 }
        val end = titles.indexOfFirst { it != null && END.containsMatchIn(it) }.takeIf { it >= 0 }
        return answer to end
    }
}
