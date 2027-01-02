package br.com.dennys.live

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer

/** Formato dos comandos do RTMP. Só os tipos que os servidores de live usam. */
internal object Amf0 {
    fun write(vararg values: Any?): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        values.forEach { put(out, it) }
        return bytes.toByteArray()
    }

    private fun put(o: DataOutputStream, v: Any?) {
        when (v) {
            null -> o.writeByte(5)
            is Number -> { o.writeByte(0); o.writeDouble(v.toDouble()) }
            is Boolean -> { o.writeByte(1); o.writeBoolean(v) }
            is String -> { val b = v.toByteArray(); if (b.size > 0xFFFF) { o.writeByte(12); o.writeInt(b.size) } else { o.writeByte(2); o.writeShort(b.size) }; o.write(b) }
            is Map<*, *> -> {
                o.writeByte(3)
                v.forEach { (k, x) -> val b = k.toString().toByteArray(); o.writeShort(b.size); o.write(b); put(o, x) }
                o.writeShort(0); o.writeByte(9)
            }
            else -> error("Tipo não previsto: ${v.javaClass}")
        }
    }

    /** Lê até o fim ou até um tipo desconhecido; o que já foi lido continua valendo. */
    fun read(data: ByteArray): List<Any?> {
        val b = ByteBuffer.wrap(data)
        val out = ArrayList<Any?>()
        try { while (b.hasRemaining()) out += get(b) } catch (_: RuntimeException) {}
        return out
    }

    private fun text(b: ByteBuffer, n: Int) = ByteArray(n).also { b.get(it) }.toString(Charsets.UTF_8)

    private fun fields(b: ByteBuffer): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        while (true) {
            val n = b.short.toInt() and 0xFFFF
            if (n == 0) { b.get(); return m }
            val k = text(b, n)
            m[k] = get(b)
        }
    }

    private fun get(b: ByteBuffer): Any? = when (val t = b.get().toInt()) {
        0 -> b.double
        1 -> b.get().toInt() != 0
        2 -> text(b, b.short.toInt() and 0xFFFF)
        3 -> fields(b)
        5, 6 -> null
        8 -> { b.int; fields(b) }
        10 -> List(b.int.coerceIn(0, 10_000)) { get(b) }
        11 -> { val d = b.double; b.short; d }
        12 -> text(b, b.int)
        else -> throw IllegalArgumentException("Tipo $t")
    }
}
