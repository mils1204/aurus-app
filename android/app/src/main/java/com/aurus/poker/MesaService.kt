package com.aurus.poker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * Mientras estás en una mesa y sales de la app, este aviso fijo "Sigues en la mesa" evita que Android congele AURUS:
 * así la mesa sigue al día y llega el "¡Te toca!". Se apaga al volver a la app o a los 30 minutos.
 */
class MesaService : Service() {
    private val h = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("mesa", "Sigues en la mesa", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 8, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "mesa").setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Sigues en la mesa").setContentText("Te avisamos cuando sea tu turno")
            .setOngoing(true).setContentIntent(open).build()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(2, n)
        } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ stopSelf() }, 30 * 60 * 1000L)
        return START_NOT_STICKY
    }

    override fun onDestroy() { h.removeCallbacksAndMessages(null); super.onDestroy() }
}
