package br.com.dennysmapper.app

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Diário do app: avisos, conexões, missões e erros, com data e hora. Fica só no aparelho, até o usuário copiar ou salvar. */
class Journal(private val file: File, private val maxBytes: Long = 300_000) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "diario").apply { isDaemon = true } }
    private var last = ""

    /** Repetição seguida da mesma linha é ignorada. */
    @Synchronized
    fun add(kind: String, text: String) {
        val line = "$kind: ${text.trim()}"
        if (line == last) return
        last = line
        val stamp = System.currentTimeMillis()
        runCatching { worker.execute { write(stamp, line) } }
    }

    /** Para o momento em que o app está fechando: grava antes de voltar. */
    fun addNow(kind: String, text: String) = write(System.currentTimeMillis(), "$kind: ${text.trim()}")

    private fun write(at: Long, line: String) = synchronized(file) {
        runCatching {
            if (file.length() > maxBytes) file.writeText(file.readText().takeLast((maxBytes / 2).toInt()).substringAfter('\n'))
            file.appendText(SimpleDateFormat("dd/MM HH:mm:ss", Locale.ROOT).format(Date(at)) + " " + line + "\n")
        }
        Unit
    }

    fun read(): String = synchronized(file) { runCatching { if (file.exists()) file.readText() else "" }.getOrDefault("") }
    fun clear() = synchronized(file) { file.delete(); last = "" }
}
