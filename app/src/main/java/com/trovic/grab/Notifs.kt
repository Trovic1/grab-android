package com.trovic.grab

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

object Notifs {
    private const val CH_PROGRESS = "progress"
    private const val CH_DONE = "done"

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_PROGRESS, "Downloading", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun progress(ctx: Context, text: String, percent: Int?, mode: String = Mode.VIDEO): Notification =
        NotificationCompat.Builder(ctx, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_grab)
            .setContentTitle(when {
                percent == null -> "Grabbing…"
                percent >= 100 && mode == Mode.GIF -> "Making GIF…"
                percent >= 100 && mode == Mode.AUDIO -> "Making MP3…"
                else -> "Downloading $percent%"
            })
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, percent ?: 0, percent == null)
            .setContentIntent(openApp(ctx))
            .build()

    fun done(ctx: Context, id: Int, saved: List<Saved>) {
        val first = saved.first()
        val tap = if (first.uri.scheme == "content") {
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(first.uri, first.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            PendingIntent.getActivity(ctx, id, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        } else openApp(ctx)
        val audio = first.mime.startsWith("audio")
        val title = when {
            audio -> "MP3 saved to Music"
            saved.size > 1 -> "${saved.size} files saved to Gallery"
            first.mime == "image/gif" -> "GIF saved to Gallery"
            first.mime.startsWith("video") -> "Video saved to Gallery"
            else -> "Picture saved to Gallery"
        }
        post(
            ctx, id,
            NotificationCompat.Builder(ctx, CH_DONE)
                .setSmallIcon(if (audio) R.drawable.ic_music else R.drawable.ic_grab)
                .setContentTitle(title)
                .setContentText(if (audio) first.name.substringBeforeLast('.') else "Tap to open")
                .setAutoCancel(true)
                .setContentIntent(tap)
                .apply {
                    if (first.uri.scheme == "content") {
                        // Share straight to X, WhatsApp… (handy for GIFs).
                        val share = Intent.createChooser(shareIntent(first.uri, first.mime), "Share")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        addAction(0, "Share", PendingIntent.getActivity(
                            ctx, id + 7, share, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        ))
                    }
                }
                .build(),
        )
    }

    fun shareIntent(uri: android.net.Uri, mime: String): Intent =
        Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun noInternet(ctx: Context, id: Int, url: String) {
        post(
            ctx, id,
            NotificationCompat.Builder(ctx, CH_DONE)
                .setSmallIcon(R.drawable.ic_grab)
                .setContentTitle("No internet")
                .setContentText("Connect, then open Grab and tap the link to retry")
                .setSubText(Links.short(url))
                .setAutoCancel(true)
                .setContentIntent(openApp(ctx))
                .build(),
        )
    }

    fun failed(ctx: Context, id: Int, url: String, reason: String) {
        post(
            ctx, id,
            NotificationCompat.Builder(ctx, CH_DONE)
                .setSmallIcon(R.drawable.ic_grab)
                .setContentTitle("Couldn't download")
                .setContentText(Links.short(url))
                .setStyle(NotificationCompat.BigTextStyle().bigText("${Links.short(url)}\n$reason"))
                .setAutoCancel(true)
                .setContentIntent(openApp(ctx))
                .build(),
        )
    }

    @SuppressLint("MissingPermission")
    fun post(ctx: Context, id: Int, n: Notification) {
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (_: SecurityException) {
            // Notifications not allowed; the in-app history still shows the result.
        }
    }
}
