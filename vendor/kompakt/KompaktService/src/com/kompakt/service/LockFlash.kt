package com.kompakt.service

/** Kompakt: meink's white and black clearing flash at every lock, as on stock, not every eighth. */
object LockFlash {
    private const val DEGHOST = "/sys/module/meink_hal/parameters/deghost_every"

    /** From boot (EinkBoot), and again after the first unlock. */
    fun apply() {
        if (!Sysfs.writable(DEGHOST)) return
        Sysfs.onIo { Sysfs.putBlocking(DEGHOST, "1\n") }
    }
}
