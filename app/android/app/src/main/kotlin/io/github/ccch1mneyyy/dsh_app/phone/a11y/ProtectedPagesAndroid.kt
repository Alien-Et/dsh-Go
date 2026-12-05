package io.github.ccch1mneyyy.dsh_app.phone.a11y

import android.app.LocaleManager
import android.content.Context
import android.icu.util.ULocale
import android.os.Build

/** Match titles only when Settings is expected to use a language covered by the title list. */
internal fun isProtectedPage(context: Context, cap: Capture): Boolean {
    val packageName = cap.packageName
    if (packageName !in ProtectedPages.settingsPackages) return packageName in ProtectedPages.packages
    val titles = cap.windows.mapNotNull { it.title } + ProtectedPages.titleTexts(cap.windows.firstOrNull()?.root, cap.screen.height)
    if (ProtectedPages.isProtected(packageName, titles)) return true
    val locales = if (Build.VERSION.SDK_INT >= 33) {
        context.getSystemService(LocaleManager::class.java)?.systemLocales
    } else {
        context.resources.configuration.locales
    }
    return !ProtectedPages.supportsSettingsTitles(locales?.get(0)) {
        ULocale.addLikelySubtags(ULocale.forLocale(it)).script
    }
}
