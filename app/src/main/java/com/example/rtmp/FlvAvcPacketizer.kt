package com.example.rtmp

import java.io.ByteArrayOutputStream

/**
 * Hardware MediaCodec H.264/AVC Annex-B to FLV/RTMP AVC Video Tag packetizer.
 */
object FlvAvcPacketizer {

    private const val NAL_TYPE_SPS = 7
    private const val NAL_TYPE_PPS = 8
    private const val NAL_TYPE_IDR = 5

    data class SpsPps(
        val sps: ByteArray,
        val pps: ByteArray
    )

    /**
     * Extracts raw SPS and PPS NAL units (without Annex-B start codes) from MediaCodec CSD buffers.
     */
    fun extractSpsPps(csd0: ByteArray?, csd1: ByteArray?): SpsPps? {
        var sps: ByteArray? = null
        var pps: ByteArray? = null

        if (csd0 != null) {
            for (nal in splitAnnexBNalus(csd0)) {
                if (nal.isEmpty()) continue
                when (nal[0].toInt() and 0x1F) {
                    NAL_TYPE_SPS -> sps = nal
                    NAL_TYPE_PPS -> pps = nal
                }
            }
        }
        if (csd1 != null) {
            for (nal in splitAnnexBNalus(csd1)) {
                if (nal.isEmpty()) continue
                when (nal[0].toInt() and 0x1F) {
                    NAL_TYPE_SPS -> if (sps == null) sps = nal
                    NAL_TYPE_PPS -> pps = nal
                }
            }
        }
        val finalSps = sps ?: return null
        val finalPps = pps ?: return null
        return SpsPps(finalSps, finalPps)
    }

    /**
     * Builds the FLV Video Tag body for an AVC Sequence Header (AVCDecoderConfigurationRecord).
     * Sent immediately upon stream start and upon every new Termux/RTMP subscriber attach.
     */
    fun buildAvcSequenceHeader(sps: ByteArray, pps: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(16 + sps.size + pps.size)
        // FLV Video Tag header: Keyframe (1 << 4) | AVC CodecID (7) = 0x17
        out.write(0x17)
        // AVCPacketType: 0 = AVC sequence header
        out.write(0x00)
        // CompositionTime offset: 0 (24-bit big endian)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)

        // AVCDecoderConfigurationRecord (ISO/IEC 14496-15)
        out.write(0x01) // configurationVersion
        out.write(if (sps.size > 1) sps[1].toInt() and 0xFF else 0x42) // AVCProfileIndication
        out.write(if (sps.size > 2) sps[2].toInt() and 0xFF else 0xC0) // profile_compatibility
        out.write(if (sps.size > 3) sps[3].toInt() and 0xFF else 0x1F) // AVCLevelIndication
        out.write(0xFF) // lengthSizeMinusOne = 3 (4-byte NALU length fields)

        // SPS list (1 SPS)
        out.write(0xE1) // 111 + numOfSequenceParameterSets (1)
        out.write((sps.size shr 8) and 0xFF)
        out.write(sps.size and 0xFF)
        out.write(sps)

        // PPS list (1 PPS)
        out.write(0x01) // numOfPictureParameterSets (1)
        out.write((pps.size shr 8) and 0xFF)
        out.write(pps.size and 0xFF)
        out.write(pps)

        return out.toByteArray()
    }

    /**
     * Converts an encoded H.264 Annex-B buffer into an FLV AVC NALU Video Tag payload.
     */
    fun buildAvcNaluTag(
        encodedBytes: ByteArray,
        isKeyFrameHint: Boolean
    ): Pair<ByteArray, Boolean>? {
        val nalus = splitAnnexBNalus(encodedBytes)
            .filter { nal ->
                if (nal.isEmpty()) return@filter false
                val type = nal[0].toInt() and 0x1F
                // Skip SPS/PPS inside NALU body (already delivered in AVC sequence header)
                type != NAL_TYPE_SPS && type != NAL_TYPE_PPS && type != 9
            }
        if (nalus.isEmpty()) return null

        val hasIdr = isKeyFrameHint || nalus.any { (it[0].toInt() and 0x1F) == NAL_TYPE_IDR }
        var totalSize = 5
        for (nal in nalus) {
            totalSize += 4 + nal.size
        }
        val out = ByteArray(totalSize)
        var pos = 0
        // FrameType (1=keyframe, 2=inter) | CodecID (7=AVC)
        out[pos++] = if (hasIdr) 0x17.toByte() else 0x27.toByte()
        // AVCPacketType: 1 = AVC NALU
        out[pos++] = 0x01
        // CompositionTime = 0 (zero B-frame low-latency profile)
        out[pos++] = 0x00
        out[pos++] = 0x00
        out[pos++] = 0x00

        for (nal in nalus) {
            val len = nal.size
            out[pos++] = ((len ushr 24) and 0xFF).toByte()
            out[pos++] = ((len ushr 16) and 0xFF).toByte()
            out[pos++] = ((len ushr 8) and 0xFF).toByte()
            out[pos++] = (len and 0xFF).toByte()
            System.arraycopy(nal, 0, out, pos, len)
            pos += len
        }
        return out to hasIdr
    }

    fun splitAnnexBNalus(data: ByteArray): List<ByteArray> {
        val result = mutableListOf<ByteArray>()
        val size = data.size
        if (size == 0) return result

        var i = 0
        var nalStart = -1
        while (i < size) {
            val startCodeLen = matchStartCode(data, i, size)
            if (startCodeLen > 0) {
                if (nalStart >= 0 && i > nalStart) {
                    result.add(data.copyOfRange(nalStart, i))
                }
                i += startCodeLen
                nalStart = i
            } else {
                i++
            }
        }
        if (nalStart >= 0 && nalStart < size) {
            result.add(data.copyOfRange(nalStart, size))
        } else if (nalStart == -1 && size > 0) {
            // Raw NALU without Annex-B start code
            result.add(data)
        }
        return result
    }

    private fun matchStartCode(data: ByteArray, index: Int, size: Int): Int {
        if (index + 3 <= size &&
            data[index] == 0.toByte() &&
            data[index + 1] == 0.toByte()
        ) {
            if (data[index + 2] == 1.toByte()) return 3
            if (index + 4 <= size &&
                data[index + 2] == 0.toByte() &&
                data[index + 3] == 1.toByte()
            ) return 4
        }
        return 0
    }
}
