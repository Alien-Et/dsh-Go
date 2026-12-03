package io.github.ccch1mneyyy.dsh_app.phone

/** Visible on both the collapsed title and detached actions; never used to grant access. */
internal object PhoneNotificationMarker {
    private const val PREFIX = "[DSH]" // l10n:keep accessibility ownership marker

    fun label(text: CharSequence): String = "$PREFIX $text"

    /** Small text slots keep the whole marker and only the status characters that fit. */
    fun compact(text: CharSequence, maxChars: Int = 7): String {
        require(maxChars >= PREFIX.length)
        var end = minOf(text.length, maxChars - PREFIX.length)
        if (end > 0 && end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        return PREFIX + text.subSequence(0, end)
    }

    fun present(text: CharSequence?): Boolean = text?.contains(PREFIX, ignoreCase = true) == true
}
