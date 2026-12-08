package com.trovic.grab

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText

/**
 * Invisible screen that flashes for a split second:
 *  - Share → Grab from any app
 *  - "Grab" in the text-selection menu
 *  - the Quick Settings tile (reads the clipboard; Android only allows that while an app is on screen)
 * With "Ask for a name when I share" on, it shows a small Save-as box first.
 */
class GrabActivity : AppCompatActivity() {

    companion object {
        const val ACTION_CLIPBOARD = "com.trovic.grab.FROM_CLIPBOARD"
        const val EXTRA_MODE = "com.trovic.grab.MODE"
    }

    private var handled = false

    /** "Grab MP3" / "Grab GIF" in the share menu are aliases of this screen; the audio tile passes EXTRA_MODE. */
    private val mode: String
        get() {
            val alias = intent?.component?.className.orEmpty()
            return when {
                intent?.getStringExtra(EXTRA_MODE) == Mode.AUDIO || alias.endsWith(".GrabAudio") -> Mode.AUDIO
                intent?.getStringExtra(EXTRA_MODE) == Mode.GIF || alias.endsWith(".GrabGif") -> Mode.GIF
                else -> Mode.VIDEO
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action != ACTION_CLIPBOARD) handle(sharedText(intent))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !handled && intent?.action == ACTION_CLIPBOARD) handle(Links.readClipboard(this))
    }

    private fun sharedText(i: Intent?): CharSequence? = when (i?.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            i.getCharSequenceExtra(Intent.EXTRA_TEXT),
            i.getStringExtra(Intent.EXTRA_SUBJECT),
        ).joinToString(" ")
        Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
        else -> null
    }

    private fun handle(text: CharSequence?) {
        handled = true
        val url = Links.find(text)
        if (url == null) {
            toast("No link found"); finish(); return
        }
        if (!Links.isOnline(this)) {
            toast("No internet. Connect and try again."); finish(); return
        }
        val verdict = Links.gate(this, url)
        if (verdict == LinkFilter.Verdict.NOT_MEDIA) {
            Toast.makeText(this, "Skipped — that link isn't a video or audio post", Toast.LENGTH_LONG).show()
            finish(); return
        }
        // Only ask when it came from Share / the text menu (the tile is meant to be instant).
        if (Prefs.askName(this) && intent?.action != ACTION_CLIPBOARD) askName(url, verdict) else go(url, verdict, null)
    }

    private fun askName(url: String, verdict: LinkFilter.Verdict) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_name, null)
        val input = view.findViewById<TextInputEditText>(R.id.nameInput)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(when (mode) { Mode.AUDIO -> "Save MP3 as"; Mode.GIF -> "Save GIF as"; else -> "Save as" })
            .setView(view)
            .setPositiveButton("Save") { _, _ -> go(url, verdict, Links.cleanName(input.text)) }
            .setNeutralButton("Skip name") { _, _ -> go(url, verdict, null) }
            .setNegativeButton("Cancel") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .create()
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { dialog.dismiss(); go(url, verdict, Links.cleanName(input.text)); true } else false
        }
        dialog.show()
        input.requestFocus()
    }

    private fun go(url: String, verdict: LinkFilter.Verdict, name: String?) {
        val m = mode
        val ok = Links.enqueue(this, url, m, checkFirst = verdict == LinkFilter.Verdict.UNKNOWN, name = name)
        val what = when (m) { Mode.AUDIO -> "Grabbing MP3 from"; Mode.GIF -> "Making a GIF from"; else -> "Grabbing" }
        when {
            !ok -> toast("No internet. Connect and try again.")
            verdict == LinkFilter.Verdict.UNKNOWN -> toast("Checking ${Links.short(url)}…")
            else -> toast("$what ${Links.short(url)}")
        }
        finish()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
