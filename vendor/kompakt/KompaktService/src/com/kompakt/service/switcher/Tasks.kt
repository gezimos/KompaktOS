package com.kompakt.service.switcher

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.ActivityTaskManager
import android.content.Context
import android.util.Log
import com.kompakt.service.Sysfs
import com.kompakt.service.controls.ControlsActivity

/** The open apps, read, opened and closed with the calls Launcher3's Recents makes. */
object Tasks {

    private const val MAX = 100

    class Task(val id: Int, val pkg: String, val lastActive: Long)

    /** Newest first, without the switcher ([skip] is its task) and without other users' apps. */
    fun list(skip: Int): List<Task> = try {
        val user = ActivityManager.getCurrentUser()
        ActivityTaskManager.getService()
            .getRecentTasks(MAX, ActivityManager.RECENT_IGNORE_UNAVAILABLE, user).list
            .filter { it.taskId != skip && it.userId == user }
            // Its task on its way up, before it has an id to skip; Kompakt Control is not an app either.
            .filter { it.baseIntent?.component?.className.let { c -> c != SwitcherActivity::class.java.name && c != ControlsActivity::class.java.name } }
            .mapNotNull { t ->
                val pkg = t.baseIntent?.component?.packageName ?: t.baseActivity?.packageName
                pkg?.let { Task(t.taskId, it, t.lastActiveTime) }
            }
    } catch (t: Throwable) {
        Log.w(Sysfs.TAG, "kompakt-switcher: cannot read the recent apps (${t.javaClass.simpleName})")
        emptyList()
    }

    /** Back to the app, as it was left; no animation. */
    fun open(c: Context, task: Task): Boolean = try {
        ActivityTaskManager.getService().startActivityFromRecents(task.id,
            ActivityOptions.makeCustomAnimation(c, 0, 0).toBundle()) >= 0
    } catch (t: Throwable) {
        Log.w(Sysfs.TAG, "kompakt-switcher: cannot open ${task.pkg} (${t.javaClass.simpleName})")
        false
    }

    fun close(task: Task) {
        try {
            ActivityTaskManager.getService().removeTask(task.id)
        } catch (t: Throwable) {
            Log.w(Sysfs.TAG, "kompakt-switcher: cannot close ${task.pkg} (${t.javaClass.simpleName})")
        }
    }
}
