package com.trovic.grab

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        const val KEY_URL = "url"
        const val KEY_MODE = "mode"
        const val KEY_CHECK = "check_first"
        const val KEY_NAME = "name"
        const val KEY_PROGRESS = "progress"
        const val TAG = "grab"
    }

    private val url get() = inputData.getString(KEY_URL).orEmpty()
    private val mode get() = inputData.getString(KEY_MODE) ?: Mode.VIDEO
    private val name get() = inputData.getString(KEY_NAME)
    private val notifId get() = id.hashCode()

    @Volatile private var lostInternet = false

    private fun foreground(percent: Int?): ForegroundInfo {
        val n = Notifs.progress(applicationContext, Links.short(url), percent, mode)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notifId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(notifId, n)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(null)

    private fun noInternet(historyId: String): Result {
        History.update(applicationContext, historyId) { it.copy(state = "failed", message = Links.NO_INTERNET) }
        Notifs.noInternet(applicationContext, notifId + 1, url)
        return Result.failure()
    }

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (url.isEmpty()) return Result.failure()
        val historyId = id.toString()
        if (!Links.isOnline(ctx)) return noInternet(historyId)

        // Unknown site: make sure the link is really a video/audio before downloading anything.
        if (inputData.getBoolean(KEY_CHECK, false)) {
            val ok = withContext(Dispatchers.IO) { LinkFilter.probe(url) }
            if (!ok) {
                if (!Links.isOnline(ctx)) return noInternet(historyId)
                History.update(ctx, historyId) { it.copy(state = "skipped", message = "Not a video or audio link") }
                return Result.success()
            }
        }

        // Keeps the download alive if you leave the app. Allowed to fail (e.g. started from background).
        runCatching { setForeground(foreground(null)) }
        History.update(ctx, historyId) {
            it.copy(state = "running", message = if (mode == Mode.GIF) "Making GIF…" else "Downloading…")
        }

        return try {
            val saved = coroutineScope {
                // Watch the connection: if it's gone for ~6 seconds, stop instead of showing "Grabbing…" forever.
                val watchdog = launch {
                    var offlineFor = 0
                    while (isActive) {
                        delay(2000)
                        offlineFor = if (Links.isOnline(ctx)) 0 else offlineFor + 2
                        if (offlineFor >= 6) { lostInternet = true; Downloader.stop(historyId); break }
                    }
                }
                try {
                    Downloader.download(ctx, url, mode, name, historyId) { pct ->
                        setProgressAsync(workDataOf(KEY_PROGRESS to (pct ?: -1)))
                        Notifs.post(ctx, notifId, Notifs.progress(ctx, Links.short(url), pct, mode))
                    }
                } finally {
                    watchdog.cancel()
                }
            }
            val first = saved.first()
            val msg = when {
                mode == Mode.AUDIO -> "MP3 saved to Music"
                mode == Mode.GIF && first.mime == "image/gif" ->
                    if (saved.size == 1) "GIF saved to Gallery" else "Saved ${saved.size} GIFs to Gallery"
                saved.size == 1 -> "Saved to Gallery"
                else -> "Saved ${saved.size} files to Gallery"
            }
            History.update(ctx, historyId) {
                it.copy(state = "done", message = msg, uri = first.uri.toString(), mime = first.mime, name = first.name)
            }
            Notifs.done(ctx, notifId + 1, saved)
            Result.success()
        } catch (e: CancellationException) {
            History.update(ctx, historyId) { it.copy(state = "failed", message = "Stopped") }
            throw e
        } catch (e: Throwable) {
            if (lostInternet || !Links.isOnline(ctx)) return noInternet(historyId)
            val msg = Downloader.friendly(e, Downloader.cookiesFile(ctx).exists())
            History.update(ctx, historyId) { it.copy(state = "failed", message = msg) }
            Notifs.failed(ctx, notifId + 1, url, msg)
            Result.failure()
        }
    }
}
