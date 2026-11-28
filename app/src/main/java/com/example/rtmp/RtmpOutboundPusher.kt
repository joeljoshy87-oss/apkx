package com.example.rtmp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Optional outbound RTMP 1.0 publisher for pushing a channel directly to an external
 * RTMP ingest server (e.g., Termux MediaMTX, NGINX-RTMP, SRS, or live streaming ingest).
 */
class RtmpOutboundPusher(
    private val onConnectionStateChanged: (connected: Boolean, error: String?) -> Unit
) {
    private data class ParsedRtmpUrl(
        val host: String,
        val port: Int,
        val app: String,
        val streamKey: String,
        val tcUrl: String
    )

    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private val frameQueue = Channel<EncodedFlvFrame>(
        capacity = 6,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    @Volatile private var sequenceHeader: ByteArray? = null
    @Volatile private var width: Int = 1280
    @Volatile private var height: Int = 720
    @Volatile private var fps: Int = 30

    fun start(rtmpUrl: String, width: Int, height: Int, fps: Int) {
        stop()
        val parsed = parseRtmpUrl(rtmpUrl)
        if (parsed == null) {
            onConnectionStateChanged(false, "Invalid RTMP URL (use rtmp://host:port/app/key)")
            return
        }
        this.width = width
        this.height = height
        this.fps = fps

        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope
        job = newScope.launch {
            while (isActive) {
                var socket: Socket? = null
                try {
                    socket = Socket().apply {
                        tcpNoDelay = true
                        sendBufferSize = 256 * 1024
                        connect(InetSocketAddress(parsed.host, parsed.port), 5_000)
                    }
                    val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 8192))
                    val output = BufferedOutputStream(socket.getOutputStream(), 32 * 1024)

                    RtmpProtocol.performClientHandshake(input, output)
                    val writer = RtmpChunkWriter(output)
                    val reader = RtmpChunkReader(input)

                    writer.setChunkSize(RtmpProtocol.FAST_CHUNK_SIZE)

                    // 1. connect
                    val connectObj = linkedMapOf<String, Any?>(
                        "app" to parsed.app,
                        "type" to "nonprivate",
                        "flashVer" to "FMLE/3.0 (compatible; DualLink/2026)",
                        "tcUrl" to parsed.tcUrl
                    )
                    writer.writeMessage(
                        csid = RtmpProtocol.CSID_COMMAND,
                        timestamp = 0,
                        messageTypeId = RtmpProtocol.MSG_AMF0_COMMAND,
                        messageStreamId = 0,
                        payload = Amf0Codec.encodeValues("connect", 1.0, connectObj),
                        flush = true
                    )
                    awaitCommandAck(reader, timeoutMessages = 10)

                    // 2. releaseStream + FCPublish + createStream
                    writer.writeMessage(
                        RtmpProtocol.CSID_COMMAND, 0, RtmpProtocol.MSG_AMF0_COMMAND, 0,
                        Amf0Codec.encodeValues("releaseStream", 2.0, null, parsed.streamKey),
                        flush = false
                    )
                    writer.writeMessage(
                        RtmpProtocol.CSID_COMMAND, 0, RtmpProtocol.MSG_AMF0_COMMAND, 0,
                        Amf0Codec.encodeValues("FCPublish", 3.0, null, parsed.streamKey),
                        flush = false
                    )
                    writer.writeMessage(
                        RtmpProtocol.CSID_COMMAND, 0, RtmpProtocol.MSG_AMF0_COMMAND, 0,
                        Amf0Codec.encodeValues("createStream", 4.0, null),
                        flush = true
                    )
                    awaitCommandAck(reader, timeoutMessages = 10)

                    // 3. publish
                    writer.writeMessage(
                        RtmpProtocol.CSID_COMMAND, 0, RtmpProtocol.MSG_AMF0_COMMAND, 1,
                        Amf0Codec.encodeValues("publish", 5.0, null, parsed.streamKey, "live"),
                        flush = true
                    )

                    // 4. @setDataFrame onMetaData
                    val metaPrefix = Amf0Codec.encodeValues("@setDataFrame", "onMetaData")
                    val metaMap = Amf0Codec.encodeEcmaArray(
                        linkedMapOf(
                            "width" to this@RtmpOutboundPusher.width.toDouble(),
                            "height" to this@RtmpOutboundPusher.height.toDouble(),
                            "framerate" to this@RtmpOutboundPusher.fps.toDouble(),
                            "videocodecid" to 7.0
                        )
                    )
                    writer.writeMessage(
                        RtmpProtocol.CSID_VIDEO, 0, RtmpProtocol.MSG_AMF0_DATA, 1,
                        metaPrefix + metaMap, flush = true
                    )

                    onConnectionStateChanged(true, null)

                    var sentHeader = false
                    var baseTs: Int? = null
                    sequenceHeader?.let { seq ->
                        writer.writeMessage(
                            RtmpProtocol.CSID_VIDEO, 0, RtmpProtocol.MSG_VIDEO, 1,
                            seq, flush = true
                        )
                        sentHeader = true
                    }

                    for (frame in frameQueue) {
                        if (!isActive || socket.isClosed) break
                        if (frame.isSequenceHeader) {
                            writer.writeMessage(
                                RtmpProtocol.CSID_VIDEO, 0, RtmpProtocol.MSG_VIDEO, 1,
                                frame.flvVideoTag, flush = true
                            )
                            sentHeader = true
                            continue
                        }
                        if (!sentHeader) {
                            val seq = sequenceHeader ?: continue
                            writer.writeMessage(
                                RtmpProtocol.CSID_VIDEO, 0, RtmpProtocol.MSG_VIDEO, 1,
                                seq, flush = true
                            )
                            sentHeader = true
                        }
                        if (baseTs == null) {
                            if (!frame.isKeyFrame) continue
                            baseTs = frame.timestampMs
                        }
                        val relTs = (frame.timestampMs - (baseTs ?: 0)).coerceAtLeast(0)
                        writer.writeMessage(
                            RtmpProtocol.CSID_VIDEO, relTs, RtmpProtocol.MSG_VIDEO, 1,
                            frame.flvVideoTag, flush = true
                        )
                    }
                } catch (e: Exception) {
                    onConnectionStateChanged(false, e.message ?: "Push disconnected")
                } finally {
                    try {
                        socket?.close()
                    } catch (_: Exception) {
                    }
                }
                if (isActive) delay(2_500L)
            }
        }
    }

    fun updateSequenceHeader(seqHeader: ByteArray) {
        sequenceHeader = seqHeader
        frameQueue.trySend(
            EncodedFlvFrame(
                flvVideoTag = seqHeader,
                timestampMs = 0,
                isKeyFrame = true,
                isSequenceHeader = true
            )
        )
    }

    fun enqueueFrame(frame: EncodedFlvFrame) {
        frameQueue.trySend(frame)
    }

    fun stop() {
        job?.cancel()
        job = null
        scope?.cancel()
        scope = null
        onConnectionStateChanged(false, null)
    }

    private fun awaitCommandAck(reader: RtmpChunkReader, timeoutMessages: Int) {
        repeat(timeoutMessages) {
            val msg = reader.readMessage()
            if (msg.messageTypeId == RtmpProtocol.MSG_AMF0_COMMAND) {
                val values = Amf0Codec.decodeValues(msg.payload)
                val name = values.firstOrNull() as? String
                if (name == "_result" || name == "_error" || name == "onStatus") {
                    return
                }
            }
        }
    }

    private fun parseRtmpUrl(url: String): ParsedRtmpUrl? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("rtmp://", ignoreCase = true)) return null
        val withoutScheme = trimmed.substring(7)
        val firstSlash = withoutScheme.indexOf('/')
        if (firstSlash <= 0) return null
        val hostPort = withoutScheme.substring(0, firstSlash)
        val path = withoutScheme.substring(firstSlash + 1).trim('/')
        val pathParts = path.split('/').filter { it.isNotBlank() }
        if (pathParts.size < 2) return null

        val host: String
        val port: Int
        val colonIdx = hostPort.lastIndexOf(':')
        if (colonIdx > 0) {
            host = hostPort.substring(0, colonIdx)
            port = hostPort.substring(colonIdx + 1).toIntOrNull() ?: 1935
        } else {
            host = hostPort
            port = 1935
        }
        val app = pathParts.first()
        val streamKey = pathParts.drop(1).joinToString("/")
        val tcUrl = "rtmp://$host:$port/$app"
        return ParsedRtmpUrl(host, port, app, streamKey, tcUrl)
    }
}
