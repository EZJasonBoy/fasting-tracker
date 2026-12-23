package com.fastingtracker.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.fastingtracker.domain.coordinator.FastingSessionCoordinator
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Restores ongoing Live Update notification, reschedules active fast or eating-window alarms,
 * re-enqueues the 15-min refresh worker, and updates Glance widgets after reboot.
 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject lateinit var coordinator: FastingSessionCoordinator

    companion object {
        private const val TAG = "BootReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                coordinator.syncActiveSurfaces(rescheduleAlarms = true)
                Log.d(TAG, "Restored fasting surfaces and alarms after reboot")
            } catch (e: Exception) {
                Log.e(TAG, "Error restoring fasting session after boot", e)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
