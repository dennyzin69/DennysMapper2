package br.com.dennys.skylive

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Mantém a live no ar se a tela apagar ou outro app vier para a frente. Sem isto o Android congela o app em segundos. */
class LiveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Live no ar", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.dennys_video).setContentTitle("SkyLive ao vivo").setContentText("Toque para voltar ao app").setContentIntent(open).setOngoing(true).build()
        val app = application as App
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val usb = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            try { startForeground(1, note, if (mic) usb or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else usb) } catch (e: RuntimeException) {
                app.journal.add("Live", "Sem microfone com o app fora da tela: ${e.message}")
                runCatching { startForeground(1, note, usb) }
            }
        } else startForeground(1, note)
        running = true
        // A live pode ter parado antes de o Android chegar aqui.
        if (!app.live.state.value.active) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() { running = false; super.onDestroy() }

    /** Fechar o app pela lista de recentes encerra a live. */
    override fun onTaskRemoved(rootIntent: Intent?) { (application as App).live.stop(); stopSelf() }

    companion object {
        private const val CHANNEL = "live"
        /** Mandar parar antes de o serviço abrir derruba o app; nesse caso ele mesmo se encerra. */
        @Volatile private var running = false
        fun start(context: Context) { runCatching { context.startForegroundService(Intent(context, LiveService::class.java)) } }
        fun stop(context: Context) { if (running) context.stopService(Intent(context, LiveService::class.java)) }
    }
}
