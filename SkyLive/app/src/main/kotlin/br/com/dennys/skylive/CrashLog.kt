package br.com.dennys.skylive

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File

/** Guarda o motivo de um fechamento para mostrar na próxima abertura. Nada é enviado para fora do aparelho. */
class CrashLog(private val context: Context) {
    val journal = Journal(File(context.filesDir, "diario.txt"))
    private val report = File(context.filesDir, "falha.txt")
    private val starting = File(context.filesDir, "iniciando")

    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { report.writeText("Fase: ${thread.name}\n${Log.getStackTraceString(error).ifBlank { error.toString() }}".take(12_000)) }
            journal.addNow("ERRO", "${thread.name}\n${Log.getStackTraceString(error).ifBlank { error.toString() }.take(6_000)}")
            previous?.uncaughtException(thread, error)
        }
    }

    /** true se a abertura anterior morreu antes de terminar, mesmo por falha nativa, que não gera exceção. */
    fun startupWasInterrupted() = starting.exists()
    fun markStarting() { runCatching { starting.writeText("1") } }
    fun markStarted() { starting.delete() }

    fun pending(): String? = if (!report.exists()) null else runCatching {
        val header = "SkyLive ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"
        listOfNotNull(header, lastExit(), report.readText()).joinToString("\n\n")
    }.getOrNull()

    fun clear() { report.delete() }

    /** Registra uma falha sem exceção, como a de uma biblioteca nativa. */
    fun recordInterruptedStartup() { if (!report.exists()) runCatching { report.writeText("O app fechou enquanto a SDK da DJI iniciava, sem gerar exceção.") } }

    /** Anota a abertura e, se o Android fechou o app da última vez, o motivo que ele guardou. */
    fun logStart() {
        journal.add("Abertura", "SkyLive ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val seen = context.getSharedPreferences("diario", Context.MODE_PRIVATE)
            val info = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() ?: return
            if (info.timestamp <= seen.getLong("saida", 0)) return
            seen.edit().putLong("saida", info.timestamp).apply()
            val why = when (info.reason) {
                ApplicationExitInfo.REASON_CRASH -> "erro no app"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "falha numa biblioteca nativa"
                ApplicationExitInfo.REASON_ANR -> "o app travou e não respondeu"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "o Android fechou por falta de memória"
                else -> return
            }
            val trace = if (info.reason == ApplicationExitInfo.REASON_ANR) runCatching { info.traceInputStream?.bufferedReader()?.use { r -> CharArray(6_000).let { b -> String(b, 0, r.read(b).coerceAtLeast(0)) } } }.getOrNull().orEmpty() else ""
            journal.add("ERRO", "Último fechamento: $why. ${info.description.orEmpty()}\n$trace")
        }
    }

    private fun lastExit(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val info: ApplicationExitInfo = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() ?: return null
        return "Saída: motivo ${info.reason}, status ${info.status}, ${info.description ?: "sem descrição"}"
    }
}
