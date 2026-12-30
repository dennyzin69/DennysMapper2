package br.com.dennysmapper.drone.dji

import android.app.Application

/**
 * Desbloqueia as classes da SDK. Fica separado de [DjiLink] de propósito: este arquivo não pode
 * citar nenhum tipo da DJI, porque eles só existem depois desta chamada.
 */
object DjiBootstrap {
    /** Chamar em Application.attachBaseContext. Devolve o erro, ou null se deu certo. */
    fun install(app: Application): String? = try {
        com.cySdkyc.clx.Helper.install(app)
        null
    } catch (e: Throwable) {
        "Este aparelho não carregou a SDK da DJI: ${e.message ?: e.javaClass.simpleName}"
    }
}
