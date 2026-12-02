package com.kompakt.service

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Kompakt: from LOCKED_BOOT_COMPLETED to BOOT_COMPLETED, the modem follows the Offline+ switch.
 * OfflineWatcherService needs the unlocked user's storage; this reads none.
 */
class ModemGateService : Service() {

    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running) {
            running = true
            Sysfs.onIo { flip() }
            OfflineSwitch.watch("modem-gate", { running }) { flip() }
        }
        return START_NOT_STICKY
    }

    private fun flip() {
        if (running) OfflineSwitch.applyRadio(this, OfflineSwitch.engaged(), writeLock = true)
    }

    override fun onDestroy() {
        running = false
    }
}
