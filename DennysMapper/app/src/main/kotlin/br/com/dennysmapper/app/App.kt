package br.com.dennysmapper.app

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import br.com.dennysmapper.drone.DroneLink
import br.com.dennysmapper.drone.UnavailableDrone
import br.com.dennysmapper.drone.dji.DjiBootstrap
import br.com.dennysmapper.drone.dji.DjiLink
import kotlinx.coroutines.flow.MutableStateFlow

class App : Application() {
    lateinit var crashLog: CrashLog
        private set
    val journal: Journal get() = crashLog.journal
    lateinit var drone: DroneLink
        private set
    /** Arquivo que outro app mandou abrir, esperando a tela. */
    val incoming = MutableStateFlow<Uri?>(null)
    private var sdkError: String? = null

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        crashLog = CrashLog(base)
        val mainProcess = getProcessName() == base.packageName
        if (mainProcess) {
            crashLog.install()
            if (crashLog.startupWasInterrupted()) {
                // Abre sem a DJI desta vez, para o app não entrar em ciclo de falhas; a próxima abertura tenta de novo.
                crashLog.recordInterruptedStartup()
                crashLog.markStarted()
                sdkError = "A SDK da DJI falhou na última abertura. O planejamento funciona; feche e abra o app para tentar de novo."
                return
            }
            crashLog.markStarting()
        }
        sdkError = DjiBootstrap.install(this)
    }

    override fun onCreate() {
        super.onCreate()
        if (getProcessName() == packageName) crashLog.logStart()
        val error = sdkError
        drone = if (error != null) UnavailableDrone(error) else try {
            DjiLink.also { if (getProcessName() == packageName) it.start(this, BuildConfig.HAS_DJI_KEY) }
        } catch (e: Throwable) {
            UnavailableDrone("A SDK da DJI não iniciou: ${e.message ?: e.javaClass.simpleName}")
        }
        Handler(Looper.getMainLooper()).postDelayed({ crashLog.markStarted() }, 10_000)
    }
}
