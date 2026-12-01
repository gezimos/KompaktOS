package com.kompakt.sleep.core

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.MediaStore
import android.util.Log
import com.kompakt.sleep.screens.CoverScreen

/**
 * Android starts this when a picture in the shared storage changes; KOReader's cover is one.
 * Nothing runs in between. The cover is checked again on every unlock, in case this missed one.
 */
class CoverJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val c = applicationContext
        Log.i(Cover.TAG, "a picture changed: checking the cover")
        Updater.coverCheck(c) {
            // A content trigger fires once. Watching again replaces this run, so it comes last.
            watch(c, again = true)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val ID = 1
        /** After a change, once the writes stop; KOReader writes a cover in one go. */
        private const val SETTLE_MS = 500L
        private const val MAX_WAIT_MS = 2_000L

        /** Watching while the Book cover kind or E-reader mode's cover is chosen. [again]: after a run. Blocking. */
        fun watch(c: Context, again: Boolean) {
            val jobs = c.getSystemService(JobScheduler::class.java) ?: return
            val wanted = (SleepScreenApi.selected(c) && Screens.active(c) === CoverScreen) || Cover.inReader(c)
            if (!wanted) {
                jobs.cancel(ID)
                return
            }
            if (!again && jobs.getPendingJob(ID) != null) return
            val uris = listOf(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
            )
            val job = JobInfo.Builder(ID, ComponentName(c, CoverJob::class.java)).apply {
                uris.forEach {
                    addTriggerContentUri(JobInfo.TriggerContentUri(it,
                        JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                }
                setTriggerContentUpdateDelay(SETTLE_MS)
                setTriggerContentMaxDelay(MAX_WAIT_MS)
            }.build()
            jobs.schedule(job)
        }
    }
}
