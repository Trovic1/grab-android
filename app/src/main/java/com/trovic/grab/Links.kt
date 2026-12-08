package com.trovic.grab

import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf

object Links {
    private val URL_RE = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /** First http(s) link inside a piece of text (shared text often has a caption around it). */
    fun find(text: CharSequence?): String? =
        text?.let { URL_RE.find(it)?.value?.trimEnd('.', ',', ')', ']', '!', '?', ';', ':') }

    fun readClipboard(ctx: Context): CharSequence? = try {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        val clip = cm?.primaryClip
        if (clip == null || clip.itemCount == 0) null else clip.getItemAt(0).coerceToText(ctx)
    } catch (e: SecurityException) {
        null
    }

    /**
     * For links Grab didn't get from the Download button: MEDIA = go, NOT_MEDIA = skip,
     * UNKNOWN = queue it but let the worker check the link first.
     */
    fun gate(ctx: Context, url: String): LinkFilter.Verdict =
        if (!Prefs.mediaOnly(ctx)) LinkFilter.Verdict.MEDIA else LinkFilter.quick(url)

    const val NO_INTERNET = "No internet. Connect, then tap to retry."

    fun isOnline(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Letters, numbers, spaces and - _ . ( ) only, so the Gallery and every app accept it. */
    fun cleanName(raw: CharSequence?): String? = raw?.toString()
        ?.replace(Regex("""\.(mp4|mp3|gif|jpe?g|png|webp|mov|webm)$""", RegexOption.IGNORE_CASE), "")
        ?.replace(Regex("""[\\/:*?"<>|#%&{}$!'@+`=\n\r\t]+"""), " ")
        ?.replace(Regex("""\s+"""), " ")?.trim()?.take(80)
        ?.ifEmpty { null }

    /**
     * Queue a download in the background. Same link twice at once is ignored.
     * Returns false (and queues nothing) when the phone has no internet, so nothing sits on "Grabbing…".
     */
    fun enqueue(
        ctx: Context, url: String, mode: String = Mode.VIDEO, checkFirst: Boolean = false, name: String? = null,
    ): Boolean {
        if (!isOnline(ctx)) {
            History.put(ctx, History.Entry(
                "offline:" + System.nanoTime(), url, "failed", NO_INTERNET, System.currentTimeMillis(), null, null, mode, name,
            ))
            Prefs.markHandled(ctx, url) // don't add it again every time Grab is opened
            return false
        }
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(
                DownloadWorker.KEY_URL to url, DownloadWorker.KEY_MODE to mode, DownloadWorker.KEY_CHECK to checkFirst,
                DownloadWorker.KEY_NAME to name,
            ))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(DownloadWorker.TAG)
            .build()
        History.put(
            ctx,
            History.Entry(
                request.id.toString(), url, "queued", if (checkFirst) "Checking link…" else "Waiting…",
                System.currentTimeMillis(), null, null, mode, name,
            ),
        )
        WorkManager.getInstance(ctx).enqueueUniqueWork("dl:$mode:$url", ExistingWorkPolicy.KEEP, request)
        Prefs.markHandled(ctx, url)
        return true
    }

    fun short(url: String): String =
        url.removePrefix("https://").removePrefix("http://").removePrefix("www.").take(70)
}
