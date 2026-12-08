package com.kompakt.sleep.screens

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import com.kompakt.sleep.R
import com.kompakt.sleep.core.Cover
import com.kompakt.sleep.core.Option
import com.kompakt.sleep.core.Screens
import com.kompakt.sleep.core.SleepScreen

/**
 * The cover of the book open in KOReader, as a Kindle shows it. Not a Dynamic kind since version 50
 * (it was the same picture as E-reader mode's cover): its rows and Fit or Fill are on the E-reader tab.
 */
object CoverScreen : SleepScreen {
    override val id = "cover"
    override val title = "Book cover"
    override val description = "The book open in KOReader"
    // It follows the book: a new one in KOReader, a new picture.
    override val dynamic = true
    override val sized = true

    /** The version of the cover the last draw on this thread used: what Updater has just sent. */
    val drawn = ThreadLocal<String?>()

    override fun draw(c: Context, now: Long): Bitmap? {
        val (picture, version) = Cover.picture(c, Screens.fill(c, this))
        drawn.set(version)
        return picture     // none: the phone's default picture
    }

    override fun settings(c: Context): List<Option> {
        val status = Cover.status(c)
        val chosen = Cover.picked(c) != null
        val note = when (status) {
            Cover.Status.NO_ACCESS -> "Needs access to pictures"
            Cover.Status.MISSING -> "None yet. In KOReader: Menu, Cover image, Save cover image"
            Cover.Status.FOUND -> if (chosen) "From the file you chose" else "From KOReader's cover.jpg"
        }
        val rows = mutableListOf<Option>(
            Option.Action("Cover", note, R.drawable.ic_book) { host ->
                if (status == Cover.Status.NO_ACCESS) {
                    host.requestPermission(Manifest.permission.READ_MEDIA_IMAGES) { host.changed() }
                } else {
                    host.changed()      // reads the file again
                }
            },
            Option.Action("Choose file", "If KOReader saves its cover elsewhere", R.drawable.ic_picture) { host ->
                host.pickImages(multiple = false) { picked ->
                    Cover.setPicked(c, picked.first())
                    host.changed()
                }
            },
        )
        if (chosen) {
            rows += Option.Action("KOReader's own file", "Back to cover.jpg", R.drawable.ic_refresh) { host ->
                Cover.setPicked(c, null)
                host.changed()
            }
        }
        return rows
    }
}
