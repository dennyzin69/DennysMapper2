package br.com.dennysmapper.app

/** Cadastro do cliente. As áreas se ligam a ele pelo nome, como já era antes de existir o cadastro. */
data class Client(
    val name: String, val phone: String = "", val city: String = "", val notes: String = "",
    /** Propriedades cadastradas, mesmo que ainda sem nenhuma área. */
    val farms: List<String> = emptyList(),
    /** Pastas de pontos deste cliente. */
    val folders: List<String> = emptyList(),
)

/** Todos os clientes: os cadastrados e os que só existem no nome de alguma área. */
fun allClients(saved: List<Client>, areas: List<Area>): List<Client> =
    (saved + areas.map { it.client }.filter { n -> n.isNotBlank() && saved.none { it.name == n } }.distinct().map { Client(it) }).sortedBy { it.name.lowercase() }

fun Client.allFarms(areas: List<Area>): List<String> = (farms + areas.filter { it.client == name }.map { it.farm }).filter { it.isNotBlank() }.distinct().sortedBy { it.lowercase() }

/** Um cliente por linha, campos separados por tabulação. */
object ClientCodec {
    private const val LIST = "\u001F"
    private fun String.hide() = replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")
    private fun String.show(): String {
        val out = StringBuilder()
        var i = 0
        while (i < length) {
            val c = this[i++]
            if (c != '\\' || i >= length) { out.append(c); continue }
            when (val n = this[i++]) { 't' -> out.append('\t'); 'n' -> out.append('\n'); else -> out.append(n) }
        }
        return out.toString()
    }

    fun encode(list: List<Client>) = list.joinToString("\n") { c -> listOf(c.name, c.phone, c.city, c.notes, c.farms.joinToString(LIST), c.folders.joinToString(LIST)).joinToString("\t") { it.hide() } }.toByteArray()
    fun decode(bytes: ByteArray): List<Client> = String(bytes).split("\n").filter { it.isNotBlank() }.mapNotNull { line ->
        val f = line.split("\t").map { it.show() }
        fun at(i: Int) = f.getOrNull(i).orEmpty()
        fun items(i: Int) = at(i).split(LIST).filter { it.isNotEmpty() }
        if (at(0).isBlank()) null else Client(at(0), at(1), at(2), at(3), items(4), items(5))
    }
}
