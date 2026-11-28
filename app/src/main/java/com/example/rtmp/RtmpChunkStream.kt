package com.example.rtmp

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import kotlin.random.Random

/**
 * RTMP 1.0 low-latency wire framing: Handshake + Chunk Stream Reader & Writer.
 */
object RtmpProtocol {
    const val RTMP_VERSION = 0x03
    const val HANDSHAKE_SIZE = 1536
    const val DEFAULT_CHUNK_SIZE = 128
    const val FAST_CHUNK_SIZE = 4096

    // RTMP Message Type IDs
    const val MSG_SET_CHUNK_SIZE = 1
    const val MSG_ABORT = 2
    const val MSG_ACK = 3
    const val MSG_USER_CONTROL = 4
    const val MSG_WINDOW_ACK_SIZE = 5
    const val MSG_SET_PEER_BANDWIDTH = 6
    const val MSG_AUDIO = 8
    const val MSG_VIDEO = 9
    const val MSG_AMF0_DATA = 18
    const val MSG_AMF0_COMMAND = 20

    // Chunk Stream IDs
    const val CSID_PROTOCOL = 2
    const val CSID_COMMAND = 3
    const val CSID_VIDEO = 6

    fun performServerHandshake(input: DataInputStream, output: OutputStream) {
        val c0 = input.readByte().toInt() and 0xFF
        if (c0 != RTMP_VERSION) {
            throw IOException("Unsupported RTMP version: $c0")
        }
        val c1 = ByteArray(HANDSHAKE_SIZE)
        input.readFully(c1)

        // S0 + S1 + S2 (simple spec-compliant echo handshake for universal FFmpeg/VLC/OBS compat)
        val s1 = ByteArray(HANDSHAKE_SIZE)
        Random.nextBytes(s1)
        // Zero out S1 timestamp and version bytes
        for (i in 0 until 8) s1[i] = 0

        output.write(RTMP_VERSION)
        output.write(s1)
        output.write(c1) // S2 echoes C1
        output.flush()

        val c2 = ByteArray(HANDSHAKE_SIZE)
        input.readFully(c2)
    }

    fun performClientHandshake(input: DataInputStream, output: OutputStream) {
        val c1 = ByteArray(HANDSHAKE_SIZE)
        Random.nextBytes(c1)
        for (i in 0 until 8) c1[i] = 0

        output.write(RTMP_VERSION)
        output.write(c1)
        output.flush()

        val s0 = input.readByte().toInt() and 0xFF
        if (s0 != RTMP_VERSION) {
            throw IOException("Unsupported server RTMP version: $s0")
        }
        val s1 = ByteArray(HANDSHAKE_SIZE)
        input.readFully(s1)
        val s2 = ByteArray(HANDSHAKE_SIZE)
        input.readFully(s2)

        // C2 echoes S1
        output.write(s1)
        output.flush()
    }
}

data class RtmpMessage(
    val chunkStreamId: Int,
    val timestamp: Int,
    val messageTypeId: Int,
    val messageStreamId: Int,
    val payload: ByteArray
)

class RtmpChunkReader(private val input: DataInputStream) {
    private var inChunkSize = RtmpProtocol.DEFAULT_CHUNK_SIZE

    private class StreamState {
        var timestamp: Int = 0
        var timestampDelta: Int = 0
        var messageLength: Int = 0
        var messageTypeId: Int = 0
        var messageStreamId: Int = 0
        var buffer: ByteArray = ByteArray(0)
        var bytesRead: Int = 0
    }

    private val states = HashMap<Int, StreamState>()

    fun readMessage(): RtmpMessage {
        while (true) {
            val firstByte = input.read()
            if (firstByte == -1) throw EOFException("RTMP peer closed connection")
            val fmt = (firstByte ushr 6) and 0x03
            var csid = firstByte and 0x3F
            if (csid == 0) {
                csid = (input.readUnsignedByte()) + 64
            } else if (csid == 1) {
                val b1 = input.readUnsignedByte()
                val b2 = input.readUnsignedByte()
                csid = b2 * 256 + b1 + 64
            }

            val state = states.getOrPut(csid) { StreamState() }
            var extendedTimestampPresent = false

            when (fmt) {
                0 -> {
                    val ts = readUInt24()
                    state.messageLength = readUInt24()
                    state.messageTypeId = input.readUnsignedByte()
                    state.messageStreamId = readInt32LittleEndian()
                    if (ts == 0xFFFFFF) {
                        extendedTimestampPresent = true
                        state.timestamp = input.readInt()
                    } else {
                        state.timestamp = ts
                    }
                    state.timestampDelta = 0
                }
                1 -> {
                    val delta = readUInt24()
                    state.messageLength = readUInt24()
                    state.messageTypeId = input.readUnsignedByte()
                    if (delta == 0xFFFFFF) {
                        extendedTimestampPresent = true
                        state.timestampDelta = input.readInt()
                    } else {
                        state.timestampDelta = delta
                    }
                    state.timestamp += state.timestampDelta
                }
                2 -> {
                    val delta = readUInt24()
                    if (delta == 0xFFFFFF) {
                        extendedTimestampPresent = true
                        state.timestampDelta = input.readInt()
                    } else {
                        state.timestampDelta = delta
                    }
                    state.timestamp += state.timestampDelta
                }
                3 -> {
                    if (state.bytesRead == 0) {
                        if (state.timestampDelta >= 0xFFFFFF) {
                            extendedTimestampPresent = true
                            state.timestampDelta = input.readInt()
                        }
                        state.timestamp += state.timestampDelta
                    }
                }
            }

            if (state.bytesRead == 0) {
                if (state.messageLength < 0 || state.messageLength > 4 * 1024 * 1024) {
                    throw IOException("Invalid RTMP message length: ${state.messageLength}")
                }
                state.buffer = ByteArray(state.messageLength)
            }

            val remaining = state.messageLength - state.bytesRead
            val toRead = minOf(remaining, inChunkSize)
            if (toRead > 0) {
                input.readFully(state.buffer, state.bytesRead, toRead)
                state.bytesRead += toRead
            }

            if (state.bytesRead >= state.messageLength) {
                val payload = state.buffer
                state.bytesRead = 0
                state.buffer = ByteArray(0)

                if (state.messageTypeId == RtmpProtocol.MSG_SET_CHUNK_SIZE && payload.size >= 4) {
                    val newSize = ((payload[0].toInt() and 0x7F) shl 24) or
                        ((payload[1].toInt() and 0xFF) shl 16) or
                        ((payload[2].toInt() and 0xFF) shl 8) or
                        (payload[3].toInt() and 0xFF)
                    if (newSize in 128..65536) {
                        inChunkSize = newSize
                    }
                }

                return RtmpMessage(
                    chunkStreamId = csid,
                    timestamp = state.timestamp,
                    messageTypeId = state.messageTypeId,
                    messageStreamId = state.messageStreamId,
                    payload = payload
                )
            }
        }
    }

    private fun readUInt24(): Int {
        val b1 = input.readUnsignedByte()
        val b2 = input.readUnsignedByte()
        val b3 = input.readUnsignedByte()
        return (b1 shl 16) or (b2 shl 8) or b3
    }

    private fun readInt32LittleEndian(): Int {
        val b1 = input.readUnsignedByte()
        val b2 = input.readUnsignedByte()
        val b3 = input.readUnsignedByte()
        val b4 = input.readUnsignedByte()
        return b1 or (b2 shl 8) or (b3 shl 16) or (b4 shl 24)
    }
}

class RtmpChunkWriter(private val output: OutputStream) {
    private var outChunkSize = RtmpProtocol.DEFAULT_CHUNK_SIZE
    private val headerScratch = ByteArray(16)

    @Synchronized
    fun setChunkSize(newSize: Int) {
        val payload = byteArrayOf(
            ((newSize ushr 24) and 0x7F).toByte(),
            ((newSize ushr 16) and 0xFF).toByte(),
            ((newSize ushr 8) and 0xFF).toByte(),
            (newSize and 0xFF).toByte()
        )
        writeMessage(
            csid = RtmpProtocol.CSID_PROTOCOL,
            timestamp = 0,
            messageTypeId = RtmpProtocol.MSG_SET_CHUNK_SIZE,
            messageStreamId = 0,
            payload = payload,
            flush = true
        )
        outChunkSize = newSize
    }

    @Synchronized
    fun writeWindowAckSize(windowSize: Int) {
        val payload = byteArrayOf(
            ((windowSize ushr 24) and 0xFF).toByte(),
            ((windowSize ushr 16) and 0xFF).toByte(),
            ((windowSize ushr 8) and 0xFF).toByte(),
            (windowSize and 0xFF).toByte()
        )
        writeMessage(
            csid = RtmpProtocol.CSID_PROTOCOL,
            timestamp = 0,
            messageTypeId = RtmpProtocol.MSG_WINDOW_ACK_SIZE,
            messageStreamId = 0,
            payload = payload,
            flush = false
        )
    }

    @Synchronized
    fun writeSetPeerBandwidth(windowSize: Int, limitType: Int = 2) {
        val payload = byteArrayOf(
            ((windowSize ushr 24) and 0xFF).toByte(),
            ((windowSize ushr 16) and 0xFF).toByte(),
            ((windowSize ushr 8) and 0xFF).toByte(),
            (windowSize and 0xFF).toByte(),
            (limitType and 0xFF).toByte()
        )
        writeMessage(
            csid = RtmpProtocol.CSID_PROTOCOL,
            timestamp = 0,
            messageTypeId = RtmpProtocol.MSG_SET_PEER_BANDWIDTH,
            messageStreamId = 0,
            payload = payload,
            flush = false
        )
    }

    @Synchronized
    fun writeStreamBegin(streamId: Int) {
        val payload = byteArrayOf(
            0x00, 0x00, // EventType 0 = StreamBegin
            ((streamId ushr 24) and 0xFF).toByte(),
            ((streamId ushr 16) and 0xFF).toByte(),
            ((streamId ushr 8) and 0xFF).toByte(),
            (streamId and 0xFF).toByte()
        )
        writeMessage(
            csid = RtmpProtocol.CSID_PROTOCOL,
            timestamp = 0,
            messageTypeId = RtmpProtocol.MSG_USER_CONTROL,
            messageStreamId = 0,
            payload = payload,
            flush = false
        )
    }

    @Synchronized
    fun writeMessage(
        csid: Int,
        timestamp: Int,
        messageTypeId: Int,
        messageStreamId: Int,
        payload: ByteArray,
        flush: Boolean = true
    ) {
        val safeTs = timestamp.coerceAtLeast(0)
        val hasExtendedTs = safeTs >= 0xFFFFFF
        val headerTs = if (hasExtendedTs) 0xFFFFFF else safeTs

        // Chunk Type 0 (12 bytes + optional 4 bytes extended timestamp) for stateless reliability
        var hLen = 0
        headerScratch[hLen++] = (csid and 0x3F).toByte() // fmt=0 (00 << 6) | csid
        headerScratch[hLen++] = ((headerTs ushr 16) and 0xFF).toByte()
        headerScratch[hLen++] = ((headerTs ushr 8) and 0xFF).toByte()
        headerScratch[hLen++] = (headerTs and 0xFF).toByte()
        headerScratch[hLen++] = ((payload.size ushr 16) and 0xFF).toByte()
        headerScratch[hLen++] = ((payload.size ushr 8) and 0xFF).toByte()
        headerScratch[hLen++] = (payload.size and 0xFF).toByte()
        headerScratch[hLen++] = (messageTypeId and 0xFF).toByte()
        // messageStreamId is LITTLE-ENDIAN in RTMP Type 0 header
        headerScratch[hLen++] = (messageStreamId and 0xFF).toByte()
        headerScratch[hLen++] = ((messageStreamId ushr 8) and 0xFF).toByte()
        headerScratch[hLen++] = ((messageStreamId ushr 16) and 0xFF).toByte()
        headerScratch[hLen++] = ((messageStreamId ushr 24) and 0xFF).toByte()
        if (hasExtendedTs) {
            headerScratch[hLen++] = ((safeTs ushr 24) and 0xFF).toByte()
            headerScratch[hLen++] = ((safeTs ushr 16) and 0xFF).toByte()
            headerScratch[hLen++] = ((safeTs ushr 8) and 0xFF).toByte()
            headerScratch[hLen++] = (safeTs and 0xFF).toByte()
        }

        var offset = 0
        val firstChunk = minOf(outChunkSize, payload.size)
        output.write(headerScratch, 0, hLen)
        if (firstChunk > 0) {
            output.write(payload, 0, firstChunk)
            offset += firstChunk
        }

        // Remaining chunks use fmt=3 (0xC0 | csid)
        val contHeader = (0xC0 or (csid and 0x3F)).toByte()
        while (offset < payload.size) {
            output.write(contHeader.toInt())
            if (hasExtendedTs) {
                output.write(headerScratch, 12, 4)
            }
            val len = minOf(outChunkSize, payload.size - offset)
            output.write(payload, offset, len)
            offset += len
        }
        if (flush) {
            output.flush()
        }
    }
}
