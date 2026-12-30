package br.com.dennysmapper.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File

/** Guarda o motivo de um fechamento para mostrar na próxima abertura. Nada é enviado para fora do aparelho. */
class CrashLog(private val context: Context) {
    private val report = File(context.filesDir, "falha.txt")
    private val starting = File(context.filesDir, "iniciando")

    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { report.writeText("Fase: ${thread.name}\n${Log.getStackTraceString(error).ifBlank { error.toString() }}".take(12_000)) }
            previous?.uncaughtException(thread, error)
        }
    }

    /** true se a abertura anterior morreu antes de terminar, mesmo por falha nativa, que não gera exceção. */
    fun startupWasInterrupted() = starting.exists()
    fun markStarting() { runCatching { starting.writeText("1") } }
    fun markStarted() { starting.delete() }

    fun pending(): String? = if (!report.exists()) null else runCatching {
        val header = "Dennys Mapper ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"
        listOfNotNull(header, lastExit(), report.readText()).joinToString("\n\n")
    }.getOrNull()

    fun clear() { report.delete() }

    /** Registra uma falha sem exceção, como a de uma biblioteca nativa. */
    fun recordInterruptedStartup() { if (!report.exists()) runCatching { report.writeText("O app fechou enquanto a SDK da DJI iniciava, sem gerar exceção.") } }

    private fun lastExit(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val info: ApplicationExitInfo = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() ?: return null
        return "Saída: motivo ${info.reason}, status ${info.status}, ${info.description ?: "sem descrição"}"
    }
}
