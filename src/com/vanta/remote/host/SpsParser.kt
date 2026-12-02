package com.vanta.remote.host

/**
 * 从 H.264 SPS 中解析真实画面尺寸（含 crop）。
 *
 * screenrecord 输出的尺寸常常不是 16 的整数倍（例如 900x1600 → MB 对齐后 912x1600），
 * 真正可显示区域要靠 frame_cropping 修正，否则控制端会出现绿边/拉伸。
 */
object SpsParser {

    class Size(@JvmField val width: Int, @JvmField val height: Int) {

        override fun toString(): String {
            return "$width" + "x" + height
        }
    }

    private class Bits(private val d: ByteArray, byteOffset: Int) {
        var bitPos: Int = byteOffset * 8

        fun u(n: Int): Int {
            var v = 0
            for (i in 0 until n) {
                val byteIdx = bitPos shr 3
                val bitIdx = 7 - (bitPos and 7)
                val bit = if (byteIdx < d.size) ((d[byteIdx].toInt() shr bitIdx) and 1) else 0
                v = (v shl 1) or bit
                bitPos++
            }
            return v
        }

        fun flag(): Boolean {
            return u(1) == 1
        }

        /** 无符号指数哥伦布。 */
        fun ue(): Int {
            var zeros = 0
            while (bitPos < d.size * 8 && u(1) == 0) {
                zeros++
                if (zeros > 32) return 0
            }
            if (zeros == 0) return 0
            return (1 shl zeros) - 1 + u(zeros)
        }

        fun se(): Int {
            val v = ue()
            val mag = (v + 1) / 2
            return if ((v and 1) == 1) mag else -mag
        }
    }

    /** @param nal 含 1 字节 NAL header 的 SPS 原始字节。 */
    @JvmStatic
    fun parse(nal: ByteArray?): Size? {
        if (nal == null || nal.size < 8) return null
        try {
            val b = Bits(nal, 1) // 跳过 NAL header
            val profileIdc = b.u(8)
            b.u(8) // constraint flags + reserved
            b.u(8) // level_idc
            b.ue() // seq_parameter_set_id

            var chromaFormatIdc = 1 // 默认 4:2:0
            var separateColourPlane = false
            if (profileIdc == 100 || profileIdc == 110 || profileIdc == 122 || profileIdc == 244 ||
                profileIdc == 44 || profileIdc == 83 || profileIdc == 86 || profileIdc == 118 ||
                profileIdc == 128 || profileIdc == 138 || profileIdc == 139 || profileIdc == 134 ||
                profileIdc == 135
            ) {
                chromaFormatIdc = b.ue()
                if (chromaFormatIdc == 3) separateColourPlane = b.flag()
                b.ue() // bit_depth_luma_minus8
                b.ue() // bit_depth_chroma_minus8
                b.flag() // qpprime_y_zero_transform_bypass_flag
                if (b.flag()) { // seq_scaling_matrix_present_flag
                    val count = if (chromaFormatIdc != 3) 8 else 12
                    for (i in 0 until count) {
                        if (b.flag()) skipScalingList(b, if (i < 6) 16 else 64)
                    }
                }
            }

            b.ue() // log2_max_frame_num_minus4
            val picOrderCntType = b.ue()
            if (picOrderCntType == 0) {
                b.ue()
            } else if (picOrderCntType == 1) {
                b.flag()
                b.se()
                b.se()
                val n = b.ue()
                for (i in 0 until n) b.se()
            }
            b.ue() // max_num_ref_frames
            b.flag() // gaps_in_frame_num_value_allowed_flag
            val picWidthInMbsMinus1 = b.ue()
            val picHeightInMapUnitsMinus1 = b.ue()
            val frameMbsOnly = b.flag()
            if (!frameMbsOnly) b.flag() // mb_adaptive_frame_field_flag
            b.flag() // direct_8x8_inference_flag

            var cropLeft = 0
            var cropRight = 0
            var cropTop = 0
            var cropBottom = 0
            if (b.flag()) { // frame_cropping_flag
                cropLeft = b.ue()
                cropRight = b.ue()
                cropTop = b.ue()
                cropBottom = b.ue()
            }

            var subWidthC: Int
            var subHeightC: Int
            if (chromaFormatIdc == 1) {
                subWidthC = 2
                subHeightC = 2
            } else if (chromaFormatIdc == 2) {
                subWidthC = 2
                subHeightC = 1
            } else {
                subWidthC = 1
                subHeightC = 1
            }
            if (separateColourPlane) {
                subWidthC = 1
                subHeightC = 1
            }

            val width = (picWidthInMbsMinus1 + 1) * 16 - (cropLeft + cropRight) * subWidthC
            val height = (2 - (if (frameMbsOnly) 1 else 0)) * (picHeightInMapUnitsMinus1 + 1) * 16 -
                    (cropTop + cropBottom) * subHeightC
            if (width <= 0 || height <= 0 || width > 8192 || height > 8192) return null
            return Size(width, height)
        } catch (_: Throwable) {
            return null
        }
    }

    private fun skipScalingList(b: Bits, size: Int) {
        var lastScale = 8
        var nextScale = 8
        for (j in 0 until size) {
            if (nextScale != 0) {
                val delta = b.se()
                nextScale = (lastScale + delta + 256) % 256
            }
            lastScale = if (nextScale == 0) lastScale else nextScale
        }
    }
}
