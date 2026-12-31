package com.baemin.navreceiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = Prefs(context)
        if (!prefs.wantRunning) return
        try {
            val i = Intent(context, ReceiverService::class.java).setAction(ReceiverService.ACTION_START)
            ContextCompat.startForegroundService(context, i)
        } catch (_: Throwable) {
        }
    }
}
