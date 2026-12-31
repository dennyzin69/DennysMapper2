package br.com.dennysmapper.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import br.com.dennysmapper.geo.GeoPoint

/** Posição do celular, ou seja, do piloto. */
data class PhoneFix(val point: GeoPoint, val accuracyM: Double)

/** GPS do próprio aparelho, sem serviços do Google. Fica desligado quando o app não está na tela. */
class PhoneGps(private val context: Context, private val onFix: (PhoneFix?) -> Unit) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var last: Location? = null
    private var running = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val old = last
            // A rede móvel erra mais: só vale quando o GPS está mudo há algum tempo.
            val newer = old == null || location.elapsedRealtimeNanos - old.elapsedRealtimeNanos > 10_000_000_000L
            if (!newer && location.accuracy > old!!.accuracy * 1.5f) return
            last = location
            onFix(PhoneFix(GeoPoint(location.latitude, location.longitude), location.accuracy.toDouble()))
        }
        // Obrigatórios até o Android 10; sem eles o app fecharia nesses aparelhos.
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        @Deprecated("Chamado só por versões antigas do Android")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    fun start() {
        if (running || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) runCatching {
            if (p in manager.allProviders) { manager.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper()); running = true }
        }
    }

    fun stop() { if (running) manager.removeUpdates(listener); running = false }
}
