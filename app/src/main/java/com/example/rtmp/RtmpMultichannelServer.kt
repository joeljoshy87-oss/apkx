package com.example.rtmp

import com.example.data.ChannelId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

data class EncodedFlvFrame(
    val flvVideoTag: ByteArray,
    val timestampMs: Int,
    val isKeyFrame: Boolean,
    val isSequenceHeader: Boolean = false
)

/**
 * Embedded ultra-low-latency multichannel RTMP 1.0 server.
 * Serves independent live channels simultaneously:
 *   - rtmp://<ip>:<port>/live/cam1  (Phone Internal Camera)
 *   - rtmp://<ip>:<port>/live/cam2  (USB External Webcam)
 *
 * Designed for direct consumption by Termux (ffmpeg/ffplay/OpenCV), OBS, VLC, and MPV
 * with TCP_NODELAY, cached AVC sequence headers, and drop-oldest backpressure.
 */
class RtmpMultichannelServer(
    private val onRequestKeyframe: (ChannelId) -> Unit = {}
) {
    private class ChannelHub(val channelId: ChannelId) {
        @Volatile var sequenceHeader: ByteArray? = null
        @Volatile var latestKeyframe: EncodedFlvFrame? = null
        @Volatile var width: Int = 1280
        @Volatile var height: Int = 720
        @Volatile var fps: Int = 30
        val subscribers = CopyOnWriteArraySet<SubscriberSession>()
    }

    private class SubscriberSession(
        val channelId: ChannelId,
        val queue: Channel<EncodedFlvFrame> = Channel(
            capacity = 4,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )
    )

    private val hubs = mapOf(
        ChannelId.CH1_PHONE to ChannelHub(ChannelId.CH1_PHONE),
        ChannelId.CH2_USB to ChannelHub(ChannelId.CH2_USB)
    )

    private val _subscriberCounts = MutableStateFlow(
        mapOf(ChannelId.CH1_PHONE to 0, ChannelId.CH2_USB to 0)
    )
    val subscriberCounts: StateFlow<Map<ChannelId, Int>> = _subscriberCounts.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private var serverScope: CoroutineScope? = null
    private var serverSocket: ServerSocket? = null
    private val activeClientSockets = ConcurrentHashMap.newKeySet<Socket>()

    @Synchronized
    fun start(port: Int): Result<Unit> {
        if (_isRunning.value) return Result.success(Unit)
        return try {
            val socket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", port))
            }
            serverSocket = socket
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            serverScope = scope
            _isRunning.value = true

            scope.launch {
                while (isActive && !socket.isClosed) {
                    try {
                        val client = socket.accept()
                        activeClientSockets.add(client)
                        launch { handleClient(client) }
                    } catch (_: Exception) {
                        if (socket.isClosed) break
                    }
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            _isRunning.value = false
            Result.failure(e)
        }
    }

    @Synchronized
    fun stop() {
        _isRunning.value = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null

        for (client in activeClientSockets) {
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
        activeClientSockets.clear()

        for (hub in hubs.values) {
            for (sub in hub.subscribers) {
                sub.queue.close()
            }
            hub.subscribers.clear()
            hub.sequenceHeader = null
            hub.latestKeyframe = null
        }
        publishSubscriberCounts()

        serverScope?.cancel()
        serverScope = null
    }

    fun updateChannelFormat(
        channelId: ChannelId,
        width: Int,
        height: Int,
        fps: Int,
        avcSequenceHeader: ByteArray
    ) {
        val hub = hubs[channelId] ?: return
        hub.width = width
        hub.height = height
        hub.fps = fps
        hub.sequenceHeader = avcSequenceHeader

        val seqFrame = EncodedFlvFrame(
            flvVideoTag = avcSequenceHeader,
            timestampMs = 0,
            isKeyFrame = true,
            isSequenceHeader = true
        )
        for (sub in hub.subscribers) {
            sub.queue.trySend(seqFrame)
        }
    }

    fun publishVideoFrame(channelId: ChannelId, frame: EncodedFlvFrame) {
        val hub = hubs[channelId] ?: return
        if (frame.isKeyFrame && !frame.isSequenceHeader) {
            hub.latestKeyframe = frame
        }
        if (hub.subscribers.isEmpty()) return
        for (sub in hub.subscribers) {
            sub.queue.trySend(frame)
        }
    }

    private suspend fun handleClient(socket: Socket) {
        var attachedSession: SubscriberSession? = null
        var writerJob: Job? = null
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 0
            socket.sendBufferSize = 256 * 1024

            val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 16 * 1024))
            val output = BufferedOutputStream(socket.getOutputStream(), 32 * 1024)

            RtmpProtocol.performServerHandshake(input, output)

            val reader = RtmpChunkReader(input)
            val writer = RtmpChunkWriter(output)

            while (!socket.isClosed) {
                val msg = reader.readMessage()
                if (msg.messageTypeId != RtmpProtocol.MSG_AMF0_COMMAND) continue

                val args = Amf0Codec.decodeValues(msg.payload)
                val cmd = args.getOrNull(0) as? String ?: continue
                val txId = (args.getOrNull(1) as? Number)?.toDouble() ?: 0.0

                when (cmd) {
                    "connect" -> {
                        writer.writeWindowAckSize(2_500_000)
                        writer.writeSetPeerBandwidth(2_500_000, 2)
                        writer.setChunkSize(RtmpProtocol.FAST_CHUNK_SIZE)

                        val props = mapOf(
                            "fmsVer" to "FMS/5,0,17",
                            "capabilities" to 31.0,
                            "mode" to 1.0
                        )
                        val info = mapOf(
                            "level" to "status",
                            "code" to "NetConnection.Connect.Success",
                            "description" to "DualLink RTMP Multichannel Ready",
                            "objectEncoding" to 0.0
                        )
                        val payload = Amf0Codec.encodeValues("_result", txId, props, info)
                        writer.writeMessage(
                            csid = RtmpProtocol.CSID_COMMAND,
                            timestamp = 0,
                            messageTypeId = RtmpProtocol.MSG_AMF0_COMMAND,
                            messageStreamId = 0,
                            payload = payload,
                            flush = true
                        )
                    }

                    "createStream" -> {
                        val payload = Amf0Codec.encodeValues("_result", txId, null, 1.0)
                        writer.writeMessage(
                            csid = RtmpProtocol.CSID_COMMAND,
                            timestamp = 0,
                            messageTypeId = RtmpProtocol.MSG_AMF0_COMMAND,
                            messageStreamId = 0,
                            payload = payload,
                            flush = true
                        )
                    }

                    "getStreamLength" -> {
                        val payload = Amf0Codec.encodeValues("_result", txId, null, 0.0)
                        writer.writeMessage(
                            csid = RtmpProtocol.CSID_COMMAND,
                            timestamp = 0,
                            messageTypeId = RtmpProtocol.MSG_AMF0_COMMAND,
                            messageStreamId = 1,
                            payload = payload,
                            flush = true
                        )
                    }

                    "play" -> {
                        val rawStreamKey = (args.getOrNull(3) as? String).orEmpty()
                        val channelId = resolveChannel(rawStreamKey)
                        val hub = hubs[channelId] ?: continue

                        // Detach any prior subscription
                        attachedSession?.let { old ->
                            hubs[old.channelId]?.subscribers?.remove(old)
                            old.queue.close()
                        }
                        writerJob?.cancel()

                        // Send StreamBegin + NetStream.Play.Reset + NetStream.Play.Start
                        writer.writeStreamBegin(1)
                        val resetPayload = Amf0Codec.encodeValues(
                            "onStatus",
                            0.0,
                            null,
                            mapOf(
                                "level" to "status",
                                "code" to "NetStream.Play.Reset",
                                "description" to "Playing ${channelId.streamKey}"
                            )
                        )
                        writer.writeMessage(
                            csid = RtmpProtocol.CSID_COMMAND,
                            timestamp = 0,
                            messageTypeId = RtmpProtocol.MSG_AMF0_COMMAND,
                            messageStreamId = 1,
                            payload = resetPayload,
                            flush = false
                        )

                        val startPayload = Amf0Codec.encodeValues(
                            "onStatus",
                            0.0,
                            null,
                            mapOf(
                                "level" to "status",
                                "code" to "NetStream.Play.Start",
                                "description" to "Started live stream ${channelId.streamKey}"
                            )
                        )
                        writer.writeMessage(
                            csid = RtmpProtocol.CSID_COMMAND,
                            timestamp = 0,
                            messageTypeId = RtmpProtocol.MSG_AMF0_COMMAND,
                            messageStreamId = 1,
                            payload = startPayload,
                            flush = false
                        )

                        // Send onMetaData so FFmpeg/ffplay immediately locks codec & dimensions
                        val metaHeader = Amf0Codec.encodeValues("onMetaData")
                        val metaBody = Amf0Codec.encodeEcmaArray(
                            linkedMapOf(
                                "width" to hub.width.toDouble(),
                                "height" to hub.height.toDouble(),
                                "framerate" to hub.fps.toDouble(),
                                "videocodecid" to 7.0,
                                "encoder" to "DualLink-2026-HW"
                            )
                        )
                        writer.writeMessage(
                            csid = RtmpProtocol.CSID_VIDEO,
                            timestamp = 0,
                            messageTypeId = RtmpProtocol.MSG_AMF0_DATA,
                            messageStreamId = 1,
                            payload = metaHeader + metaBody,
                            flush = true
                        )

                        val session = SubscriberSession(channelId)
                        attachedSession = session
                        hub.subscribers.add(session)
                        publishSubscriberCounts()

                        // Ask hardware encoder for an instant IDR keyframe for ultra-fast lock
                        onRequestKeyframe(channelId)

                        val scope = serverScope ?: break
                        writerJob = scope.launch {
                            try {
                                var sentSeqHeader = false
                                var baseTimestampMs: Int? = null

                                hub.sequenceHeader?.let { seq ->
                                    writer.writeMessage(
                                        csid = RtmpProtocol.CSID_VIDEO,
                                        timestamp = 0,
                                        messageTypeId = RtmpProtocol.MSG_VIDEO,
                                        messageStreamId = 1,
                                        payload = seq,
                                        flush = true
                                    )
                                    sentSeqHeader = true
                                }

                                hub.latestKeyframe?.let { kf ->
                                    if (sentSeqHeader) {
                                        baseTimestampMs = kf.timestampMs
                                        writer.writeMessage(
                                            csid = RtmpProtocol.CSID_VIDEO,
                                            timestamp = 0,
                                            messageTypeId = RtmpProtocol.MSG_VIDEO,
                                            messageStreamId = 1,
                                            payload = kf.flvVideoTag,
                                            flush = true
                                        )
                                    }
                                }

                                for (frame in session.queue) {
                                    if (socket.isClosed) break
                                    if (frame.isSequenceHeader) {
                                        writer.writeMessage(
                                            csid = RtmpProtocol.CSID_VIDEO,
                                            timestamp = 0,
                                            messageTypeId = RtmpProtocol.MSG_VIDEO,
                                            messageStreamId = 1,
                                            payload = frame.flvVideoTag,
                                            flush = true
                                        )
                                        sentSeqHeader = true
                                        continue
                                    }
                                    if (!sentSeqHeader) {
                                        val cachedSeq = hub.sequenceHeader ?: continue
                                        writer.writeMessage(
                                            csid = RtmpProtocol.CSID_VIDEO,
                                            timestamp = 0,
                                            messageTypeId = RtmpProtocol.MSG_VIDEO,
                                            messageStreamId = 1,
                                            payload = cachedSeq,
                                            flush = true
                                        )
                                        sentSeqHeader = true
                                    }
                                    if (baseTimestampMs == null) {
                                        // Wait for first keyframe for crisp zero-artifact decode start
                                        if (!frame.isKeyFrame) continue
                                        baseTimestampMs = frame.timestampMs
                                    }
                                    val relTs = (frame.timestampMs - (baseTimestampMs ?: 0))
                                        .coerceAtLeast(0)
                                    writer.writeMessage(
                                        csid = RtmpProtocol.CSID_VIDEO,
                                        timestamp = relTs,
                                        messageTypeId = RtmpProtocol.MSG_VIDEO,
                                        messageStreamId = 1,
                                        payload = frame.flvVideoTag,
                                        flush = true
                                    )
                                }
                            } catch (_: Exception) {
                                try {
                                    socket.close()
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }

                    "deleteStream", "closeStream" -> {
                        break
                    }
                }
            }
        } catch (_: Exception) {
            // Client disconnected cleanly or timed out
        } finally {
            writerJob?.cancel()
            attachedSession?.let { session ->
                hubs[session.channelId]?.subscribers?.remove(session)
                session.queue.close()
            }
            activeClientSockets.remove(socket)
            try {
                socket.close()
            } catch (_: Exception) {
            }
            publishSubscriberCounts()
        }
    }

    private fun resolveChannel(rawKey: String): ChannelId {
        val cleaned = rawKey.substringBefore('?').trim().lowercase()
        return when {
            cleaned.contains("cam2") || cleaned.contains("ch2") || cleaned.contains("usb") ->
                ChannelId.CH2_USB
            else -> ChannelId.CH1_PHONE
        }
    }

    private fun publishSubscriberCounts() {
        _subscriberCounts.value = mapOf(
            ChannelId.CH1_PHONE to (hubs[ChannelId.CH1_PHONE]?.subscribers?.size ?: 0),
            ChannelId.CH2_USB to (hubs[ChannelId.CH2_USB]?.subscribers?.size ?: 0)
        )
    }
}
