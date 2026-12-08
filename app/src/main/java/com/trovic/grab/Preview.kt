package com.trovic.grab

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.MediaController
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Small previews in the Recent list, and a full preview (plays videos and GIFs) when you tap one. */
object Preview {
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val missing = mutableSetOf<String>() // deleted from the Gallery, or not readable

    fun cached(uri: String): Bitmap? = cache.get(uri)
    fun isMissing(uri: String) = uri in missing

    /** A ~256px frame of the saved video/picture. Null for audio or if the file is gone. */
    suspend fun thumbnail(ctx: Context, uri: String, mime: String?): Bitmap? = withContext(Dispatchers.IO) {
        cache.get(uri)?.let { return@withContext it }
        if (uri in missing || mime?.startsWith("audio") == true) return@withContext null
        val u = Uri.parse(uri)
        // Try the Gallery's own thumbnail first, then read a frame / the picture ourselves.
        val bmp = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && u.scheme == "content") {
            runCatching { ctx.contentResolver.loadThumbnail(u, Size(256, 256), null) }.getOrNull()
        } else null) ?: runCatching {
            if (mime?.startsWith("video") == true) {
                MediaMetadataRetriever().run {
                    try { setDataSource(ctx, u); getFrameAtTime(0)?.let { scaled(it) } } finally { release() }
                }
            } else {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, opts) }
            }
        }.getOrNull()
        if (bmp == null) missing += uri else cache.put(uri, bmp)
        bmp
    }

    private fun scaled(b: Bitmap): Bitmap {
        val s = 256f / maxOf(b.width, b.height)
        return if (s >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true)
    }

    /** In-app preview: videos play (with sound), GIFs animate, pictures show. Buttons to share or open elsewhere. */
    fun show(activity: AppCompatActivity, e: History.Entry) {
        val uriStr = e.uri ?: return
        val uri = Uri.parse(uriStr)
        val mime = e.mime ?: "video/mp4"
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_preview, null)
        val video = view.findViewById<VideoView>(R.id.previewVideo)
        val image = view.findViewById<ImageView>(R.id.previewImage)
        view.findViewById<TextView>(R.id.previewInfo).text = e.name ?: Links.short(e.url)

        var gif: AnimatedImageDrawable? = null
        when {
            mime.startsWith("video") || mime.startsWith("audio") -> {
                video.visibility = View.VISIBLE
                if (mime.startsWith("audio")) {
                    image.visibility = View.VISIBLE
                    image.setImageResource(R.drawable.ic_music)
                    image.setColorFilter(activity.getColor(R.color.grab_accent))
                }
                val controls = MediaController(activity).apply { setAnchorView(video.parent as View) }
                video.setMediaController(controls)
                video.setVideoURI(uri)
                video.setOnPreparedListener { mp -> mp.isLooping = true; video.start(); controls.show(2500) }
                video.setOnErrorListener { _, _, _ -> toast(activity, "Can't play this here. Tap Open."); true }
            }
            else -> {
                image.visibility = View.VISIBLE
                activity.lifecycleScope.launch {
                    val drawable = withContext(Dispatchers.IO) {
                        runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                ImageDecoder.decodeDrawable(ImageDecoder.createSource(activity.contentResolver, uri)) { d, info, _ ->
                                    val max = 1080
                                    val w = info.size.width; val h = info.size.height
                                    if (maxOf(w, h) > max) {
                                        val s = max.toFloat() / maxOf(w, h)
                                        d.setTargetSize((w * s).toInt(), (h * s).toInt())
                                    }
                                }
                            } else {
                                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                                activity.contentResolver.openInputStream(uri)?.use {
                                    BitmapFactory.decodeStream(it, null, opts)
                                }?.let { android.graphics.drawable.BitmapDrawable(activity.resources, it) }
                            }
                        }.getOrNull()
                    }
                    if (drawable == null) { toast(activity, "This file was moved or deleted"); return@launch }
                    image.setImageDrawable(drawable)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
                        gif = drawable.also { it.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; it.start() }
                    }
                }
            }
        }

        MaterialAlertDialogBuilder(activity)
            .setView(view)
            .setPositiveButton("Share") { _, _ ->
                runCatching {
                    activity.startActivity(Intent.createChooser(Notifs.shareIntent(uri, mime), "Share"))
                }.onFailure { toast(activity, "Couldn't share this file") }
            }
            .setNeutralButton("Open") { _, _ -> open(activity, uri, mime) }
            .setNegativeButton("Close", null)
            .setOnDismissListener { video.stopPlayback(); gif?.stop() }
            .show()
    }

    fun open(ctx: Context, uri: Uri, mime: String) {
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (_: ActivityNotFoundException) {
            toast(ctx, "No app can open this file")
        }
    }

    private fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}
