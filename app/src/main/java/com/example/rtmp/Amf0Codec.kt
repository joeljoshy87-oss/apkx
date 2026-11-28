package com.example.rtmp

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * Minimal, spec-compliant AMF0 encoder/decoder for RTMP 1.0 command & metadata messages.
 */
object Amf0Codec {
    private const val TYPE_NUMBER: Int = 0x00
    private const val TYPE_BOOLEAN: Int = 0x01
    private const val TYPE_STRING: Int = 0x02
    private const val TYPE_OBJECT: Int = 0x03
    private const val TYPE_NULL: Int = 0x05
    private const val TYPE_UNDEFINED: Int = 0x06
    private const val TYPE_ECMA_ARRAY: Int = 0x08
    private const val TYPE_OBJECT_END: Int = 0x09
    private const val TYPE_STRICT_ARRAY: Int = 0x0A
    private const val TYPE_DATE: Int = 0x0B
    private const val TYPE_LONG_STRING: Int = 0x0C

    fun encodeValues(vararg values: Any?): ByteArray {
        val baos = ByteArrayOutputStream(256)
        val dos = DataOutputStream(baos)
        for (value in values) {
            writeValue(dos, value)
        }
        dos.flush()
        return baos.toByteArray()
    }

    fun encodeEcmaArray(entries: Map<String, Any?>): ByteArray {
        val baos = ByteArrayOutputStream(256)
        val dos = DataOutputStream(baos)
        dos.writeByte(TYPE_ECMA_ARRAY)
        dos.writeInt(entries.size)
        for ((k, v) in entries) {
            writeUtf8PropertyKey(dos, k)
            writeValue(dos, v)
        }
        dos.writeShort(0)
        dos.writeByte(TYPE_OBJECT_END)
        dos.flush()
        return baos.toByteArray()
    }

    private fun writeValue(dos: DataOutputStream, value: Any?) {
        when (value) {
            null -> dos.writeByte(TYPE_NULL)
            is Number -> {
                dos.writeByte(TYPE_NUMBER)
                dos.writeDouble(value.toDouble())
            }
            is Boolean -> {
                dos.writeByte(TYPE_BOOLEAN)
                dos.writeByte(if (value) 1 else 0)
            }
            is String -> {
                val bytes = value.toByteArray(StandardCharsets.UTF_8)
                if (bytes.size <= 0xFFFF) {
                    dos.writeByte(TYPE_STRING)
                    dos.writeShort(bytes.size)
                    dos.write(bytes)
                } else {
                    dos.writeByte(TYPE_LONG_STRING)
                    dos.writeInt(bytes.size)
                    dos.write(bytes)
                }
            }
            is Map<*, *> -> {
                dos.writeByte(TYPE_OBJECT)
                for ((k, v) in value) {
                    writeUtf8PropertyKey(dos, k.toString())
                    writeValue(dos, v)
                }
                dos.writeShort(0)
                dos.writeByte(TYPE_OBJECT_END)
            }
            else -> dos.writeByte(TYPE_NULL)
        }
    }

    private fun writeUtf8PropertyKey(dos: DataOutputStream, key: String) {
        val bytes = key.toByteArray(StandardCharsets.UTF_8)
        dos.writeShort(bytes.size)
        dos.write(bytes)
    }

    fun decodeValues(data: ByteArray): List<Any?> {
        val buf = ByteBuffer.wrap(data)
        val result = mutableListOf<Any?>()
        while (buf.hasRemaining()) {
            val value = readValue(buf)
            result.add(value)
        }
        return result
    }

    private fun readValue(buf: ByteBuffer): Any? {
        if (!buf.hasRemaining()) return null
        val type = buf.get().toInt() and 0xFF
        return when (type) {
            TYPE_NUMBER -> if (buf.remaining() >= 8) buf.double else 0.0
            TYPE_BOOLEAN -> if (buf.hasRemaining()) (buf.get().toInt() != 0) else false
            TYPE_STRING -> readString(buf)
            TYPE_LONG_STRING -> {
                if (buf.remaining() < 4) return ""
                val len = buf.int.coerceIn(0, buf.remaining())
                val bytes = ByteArray(len)
                buf.get(bytes)
                String(bytes, StandardCharsets.UTF_8)
            }
            TYPE_OBJECT -> readObject(buf)
            TYPE_ECMA_ARRAY -> {
                if (buf.remaining() >= 4) buf.int // array count hint
                readObject(buf)
            }
            TYPE_STRICT_ARRAY -> {
                if (buf.remaining() < 4) return emptyList<Any?>()
                val count = buf.int.coerceIn(0, 1024)
                List(count) { readValue(buf) }
            }
            TYPE_DATE -> {
                if (buf.remaining() >= 10) {
                    val millis = buf.double
                    buf.short // timezone offset
                    millis
                } else 0.0
            }
            TYPE_NULL, TYPE_UNDEFINED -> null
            TYPE_OBJECT_END -> null
            else -> {
                // Consume remaining to prevent infinite loop on unknown marker
                buf.position(buf.limit())
                null
            }
        }
    }

    private fun readString(buf: ByteBuffer): String {
        if (buf.remaining() < 2) return ""
        val len = buf.short.toInt() and 0xFFFF
        val safeLen = len.coerceIn(0, buf.remaining())
        val bytes = ByteArray(safeLen)
        buf.get(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    private fun readObject(buf: ByteBuffer): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        while (buf.remaining() >= 3) {
            val keyLen = buf.short.toInt() and 0xFFFF
            if (keyLen == 0) {
                val endMarker = buf.get().toInt() and 0xFF
                if (endMarker == TYPE_OBJECT_END) break
            }
            val safeLen = keyLen.coerceIn(0, buf.remaining())
            val keyBytes = ByteArray(safeLen)
            buf.get(keyBytes)
            val key = String(keyBytes, StandardCharsets.UTF_8)
            val value = readValue(buf)
            map[key] = value
        }
        return map
    }
}
