package com.example.myapplication

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat

class ClassAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val serviceIntent = Intent(context, AutoJoinService::class.java)
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            context.startService(serviceIntent)
            return
        }

        if (!Settings.canDrawOverlays(context) || !AutoJoinService.shouldResumeAfterReplacement(context)) return
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (error: IllegalStateException) {
            Log.w("ClassAlarmReceiver", "Schedule service could not restart after installation", error)
        } catch (error: SecurityException) {
            Log.w("ClassAlarmReceiver", "Schedule service could not restart after installation", error)
        }
    }
}
