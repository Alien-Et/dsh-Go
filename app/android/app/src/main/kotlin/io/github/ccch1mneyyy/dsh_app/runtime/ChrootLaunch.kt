package io.github.ccch1mneyyy.dsh_app.runtime

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Optional chroot launch: the same prepared PRoot command, started through `su` by
 * [LIBRARY], which binds the Android directories into the rootfs, chroots, drops to
 * this app's uid and execs the guest command. Needs a rooted phone; every failure
 * falls back to PRoot.
 */
object ChrootLaunch {
    const val LIBRARY = "libdsh-chroot.so"

    /** Fallback reasons. */
    const val FAILED = "chrootFailed"
    const val NOT_BUNDLED = "chrootNotBundled"
    const val NO_ROOT = "chrootNoRoot"

    private val SU_CANDIDATES = listOf("su", "/system/bin/su", "/debug_ramdisk/su", "/sbin/su")

    @Volatile private var cached: Boolean? = null

    /** Why the last probe or helper run refused to work; shown in the engine log. */
    @Volatile private var lastError: String? = null

    fun lastFailure(): String? = lastError

    fun unavailable(nativeLibraryDir: String): String? =
        if (!File(nativeLibraryDir, LIBRARY).isFile) NOT_BUNDLED else null

    /**
     * Probes once per app process. A denial writes a marker so later starts do not
     * block on the root prompt again; delete the marker to retry.
     */
    fun rootAvailable(context: Context): Boolean {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val marker = File(context.filesDir, "runtime/chroot-denied")
            if (marker.exists()) {
                lastError = "denied earlier (marker)"
                cached = false
                return false
            }
            val granted = SU_CANDIDATES.any(::probe)
            if (!granted) {
                runCatching {
                    marker.parentFile?.mkdirs()
                    if (!marker.exists()) marker.createNewFile()
                }
            }
            cached = granted
            return granted
        }
    }

    /**
     * Drops the cached probe and the denial marker, so turning the switch on asks root again.
     */
    fun forget(context: Context) {
        cached = null
        runCatching { File(context.filesDir, "runtime/chroot-denied").delete() }
    }

    private fun probe(su: String): Boolean = try {
        val p = ProcessBuilder(su, "-c", "id").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }
        val done = p.waitFor(20, TimeUnit.SECONDS)
        val ok = done && out.contains("uid=0")
        if (!ok) {
            lastError = "$su: ${out.trim().take(60).ifEmpty { if (done) "no output" else "timeout" }}"
        }
        ok
    } catch (e: Exception) {
        lastError = "$su: ${e.javaClass.simpleName}"
        false
    }

    /**
     * Turns the prepared PRoot argv into
     * `su -c "cp <helper> /data/local/tmp/... && chmod 755 ... && <staged> <rootfs> <uid> --bind ... -- <guest cmd>"`.
     * The staged copy avoids SELinux refusing to exec the app's lib directory from the
     * root domain. Only `-b`/`--bind` before `/usr/bin/env` is read; everything from the
     * guest command on is passed through untouched.
     */
    fun prepare(rootfs: String, nativeLibraryDir: String, argv: List<String>, appUid: Int): List<String> {
        val envAt = argv.indexOf("/usr/bin/env")
        require(envAt > 0) { "chroot: unsupported launch template" }
        val mounts = ArrayList<String>()
        var at = 0
        while (at < envAt) {
            val arg = argv[at]
            when {
                arg == "-b" && at + 1 < envAt -> {
                    mounts += argv[at + 1]
                    at += 2
                }
                arg.startsWith("--bind=") -> {
                    mounts += arg.substringAfter('=')
                    at++
                }
                else -> at++
            }
        }
        val helper = "$nativeLibraryDir/$LIBRARY"
        val staged = "/data/local/tmp/dsh-chroot-$appUid"
        val command = ArrayList<String>()
        command += staged
        command += rootfs
        command += appUid.toString()
        for (spec in mounts.distinct()) {
            // The PRoot-only rootfs alias would nest the rootfs inside itself.
            if (spec.substringBefore(':') == rootfs) continue
            command += "--bind"
            command += spec
        }
        command += "--"
        command += argv.drop(envAt)
        val shell = "cp " + DirectLaunch.quote(helper) + " " + DirectLaunch.quote(staged) +
            " && chmod 755 " + DirectLaunch.quote(staged) +
            " && " + command.joinToString(" ", transform = DirectLaunch::quote)
        return listOf(suBinary(), "-c", shell)
    }

    /** The first su that exists, else the PATH lookup. */
    private fun suBinary(): String = SU_CANDIDATES.firstOrNull { File(it).isFile } ?: "su"
}
