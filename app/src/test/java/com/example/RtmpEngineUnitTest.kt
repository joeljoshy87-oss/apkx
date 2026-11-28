package com.example

import com.example.rtmp.Amf0Codec
import com.example.rtmp.FlvAvcPacketizer
import com.example.rtmp.RtmpChunkReader
import com.example.rtmp.RtmpChunkWriter
import com.example.rtmp.RtmpProtocol
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream

class RtmpEngineUnitTest {

    @Test
    fun amf0EncodeDecodeRoundTrip() {
        val encoded = Amf0Codec.encodeValues(
            "connect",
            1.0,
            mapOf("app" to "live", "tcUrl" to "rtmp://127.0.0.1:1935/live")
        )
        val decoded = Amf0Codec.decodeValues(encoded)
        assertEquals(3, decoded.size)
        assertEquals("connect", decoded[0])
        assertEquals(1.0, decoded[1])
        @Suppress("UNCHECKED_CAST")
        val obj = decoded[2] as Map<String, Any?>
        assertEquals("live", obj["app"])
        assertEquals("rtmp://127.0.0.1:1935/live", obj["tcUrl"])
    }

    @Test
    fun flvAvcSequenceHeaderAndNaluPacketization() {
        // Synthetic Annex-B SPS (NAL type 7 = 0x67) + PPS (NAL type 8 = 0x68)
        val csd = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0xC0.toByte(), 0x1F, 0x11,
            0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte()
        )
        val spsPps = FlvAvcPacketizer.extractSpsPps(csd, null)
        assertNotNull(spsPps)
        assertEquals(5, spsPps!!.sps.size)
        assertEquals(4, spsPps.pps.size)

        val seqHeader = FlvAvcPacketizer.buildAvcSequenceHeader(spsPps.sps, spsPps.pps)
        assertEquals(0x17.toByte(), seqHeader[0]) // Keyframe + AVC
        assertEquals(0x00.toByte(), seqHeader[1]) // Sequence header packet
        assertEquals(0x01.toByte(), seqHeader[5]) // AVCDecoderConfigurationRecord version 1
        assertEquals(0x42.toByte(), seqHeader[6]) // Profile

        // Annex-B IDR slice (NAL type 5 = 0x65)
        val idrAnnexB = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte(), 0x21
        )
        val naluResult = FlvAvcPacketizer.buildAvcNaluTag(idrAnnexB, isKeyFrameHint = true)
        assertNotNull(naluResult)
        val (tag, isKey) = naluResult!!
        assertTrue(isKey)
        assertEquals(0x17.toByte(), tag[0])
        assertEquals(0x01.toByte(), tag[1]) // AVC NALU
        // 4-byte length prefix = 4
        assertEquals(0x00.toByte(), tag[5])
        assertEquals(0x00.toByte(), tag[6])
        assertEquals(0x00.toByte(), tag[7])
        assertEquals(0x04.toByte(), tag[8])
        assertEquals(0x65.toByte(), tag[9])
    }

    @Test
    fun rtmpChunkWriterAndReaderMultiChunkRoundTrip() {
        val baos = ByteArrayOutputStream()
        val writer = RtmpChunkWriter(baos)
        writer.setChunkSize(512)

        val largePayload = ByteArray(1500) { (it % 251).toByte() }
        writer.writeMessage(
            csid = RtmpProtocol.CSID_VIDEO,
            timestamp = 1234,
            messageTypeId = RtmpProtocol.MSG_VIDEO,
            messageStreamId = 1,
            payload = largePayload,
            flush = true
        )

        val reader = RtmpChunkReader(DataInputStream(ByteArrayInputStream(baos.toByteArray())))
        val chunkSizeMsg = reader.readMessage()
        assertEquals(RtmpProtocol.MSG_SET_CHUNK_SIZE, chunkSizeMsg.messageTypeId)

        val videoMsg = reader.readMessage()
        assertEquals(RtmpProtocol.MSG_VIDEO, videoMsg.messageTypeId)
        assertEquals(1234, videoMsg.timestamp)
        assertEquals(1, videoMsg.messageStreamId)
        assertArrayEquals(largePayload, videoMsg.payload)
    }
}
