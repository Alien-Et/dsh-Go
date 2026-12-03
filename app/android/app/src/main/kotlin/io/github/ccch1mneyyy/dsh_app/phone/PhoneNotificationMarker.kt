package io.github.ccch1mneyyy.dsh_app.phone

/** Visible on both the collapsed title and detached actions; never used to grant access. */
internal object PhoneNotificationMarker {
    private const val PREFIX = "[DSH control]" // l10n:keep accessibility ownership marker

    fun label(text: CharSequence): String = "$PREFIX $text"

    fun present(text: CharSequence?): Boolean = text?.contains(PREFIX, ignoreCase = true) == true
}
