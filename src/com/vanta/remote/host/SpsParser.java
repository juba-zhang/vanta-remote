package com.vanta.remote.host;

/**
 * 从 H.264 SPS 中解析真实画面尺寸（含 crop）。
 *
 * screenrecord 输出的尺寸常常不是 16 的整数倍（例如 900x1600 → MB 对齐后 912x1600），
 * 真正可显示区域要靠 frame_cropping 修正，否则控制端会出现绿边/拉伸。
 */
public final class SpsParser {

    public static final class Size {
        public final int width;
        public final int height;

        Size(int w, int h) {
            this.width = w;
            this.height = h;
        }

        @Override
        public String toString() {
            return width + "x" + height;
        }
    }

    private static final class Bits {
        final byte[] d;
        int bitPos;

        Bits(byte[] d, int byteOffset) {
            this.d = d;
            this.bitPos = byteOffset * 8;
        }

        int u(int n) {
            int v = 0;
            for (int i = 0; i < n; i++) {
                int byteIdx = bitPos >> 3;
                int bitIdx = 7 - (bitPos & 7);
                int bit = (byteIdx < d.length) ? ((d[byteIdx] >> bitIdx) & 1) : 0;
                v = (v << 1) | bit;
                bitPos++;
            }
            return v;
        }

        boolean flag() {
            return u(1) == 1;
        }

        /** 无符号指数哥伦布。 */
        int ue() {
            int zeros = 0;
            while (bitPos < d.length * 8 && u(1) == 0) {
                zeros++;
                if (zeros > 32) return 0;
            }
            if (zeros == 0) return 0;
            return (1 << zeros) - 1 + u(zeros);
        }

        int se() {
            int v = ue();
            int mag = (v + 1) / 2;
            return (v & 1) == 1 ? mag : -mag;
        }
    }

    private SpsParser() {
    }

    /** @param nal 含 1 字节 NAL header 的 SPS 原始字节。 */
    public static Size parse(byte[] nal) {
        if (nal == null || nal.length < 8) return null;
        try {
            Bits b = new Bits(nal, 1); // 跳过 NAL header
            int profileIdc = b.u(8);
            b.u(8); // constraint flags + reserved
            b.u(8); // level_idc
            b.ue();  // seq_parameter_set_id

            int chromaFormatIdc = 1; // 默认 4:2:0
            boolean separateColourPlane = false;
            if (profileIdc == 100 || profileIdc == 110 || profileIdc == 122 || profileIdc == 244
                    || profileIdc == 44 || profileIdc == 83 || profileIdc == 86 || profileIdc == 118
                    || profileIdc == 128 || profileIdc == 138 || profileIdc == 139 || profileIdc == 134
                    || profileIdc == 135) {
                chromaFormatIdc = b.ue();
                if (chromaFormatIdc == 3) separateColourPlane = b.flag();
                b.ue(); // bit_depth_luma_minus8
                b.ue(); // bit_depth_chroma_minus8
                b.flag(); // qpprime_y_zero_transform_bypass_flag
                if (b.flag()) { // seq_scaling_matrix_present_flag
                    int count = (chromaFormatIdc != 3) ? 8 : 12;
                    for (int i = 0; i < count; i++) {
                        if (b.flag()) skipScalingList(b, i < 6 ? 16 : 64);
                    }
                }
            }

            b.ue(); // log2_max_frame_num_minus4
            int picOrderCntType = b.ue();
            if (picOrderCntType == 0) {
                b.ue();
            } else if (picOrderCntType == 1) {
                b.flag();
                b.se();
                b.se();
                int n = b.ue();
                for (int i = 0; i < n; i++) b.se();
            }
            b.ue(); // max_num_ref_frames
            b.flag(); // gaps_in_frame_num_value_allowed_flag
            int picWidthInMbsMinus1 = b.ue();
            int picHeightInMapUnitsMinus1 = b.ue();
            boolean frameMbsOnly = b.flag();
            if (!frameMbsOnly) b.flag(); // mb_adaptive_frame_field_flag
            b.flag(); // direct_8x8_inference_flag

            int cropLeft = 0, cropRight = 0, cropTop = 0, cropBottom = 0;
            if (b.flag()) { // frame_cropping_flag
                cropLeft = b.ue();
                cropRight = b.ue();
                cropTop = b.ue();
                cropBottom = b.ue();
            }

            int subWidthC;
            int subHeightC;
            if (chromaFormatIdc == 1) {
                subWidthC = 2;
                subHeightC = 2;
            } else if (chromaFormatIdc == 2) {
                subWidthC = 2;
                subHeightC = 1;
            } else {
                subWidthC = 1;
                subHeightC = 1;
            }
            if (separateColourPlane) {
                subWidthC = 1;
                subHeightC = 1;
            }

            int width = (picWidthInMbsMinus1 + 1) * 16 - (cropLeft + cropRight) * subWidthC;
            int height = (2 - (frameMbsOnly ? 1 : 0)) * (picHeightInMapUnitsMinus1 + 1) * 16
                    - (cropTop + cropBottom) * subHeightC;
            if (width <= 0 || height <= 0 || width > 8192 || height > 8192) return null;
            return new Size(width, height);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void skipScalingList(Bits b, int size) {
        int lastScale = 8;
        int nextScale = 8;
        for (int j = 0; j < size; j++) {
            if (nextScale != 0) {
                int delta = b.se();
                nextScale = (lastScale + delta + 256) % 256;
            }
            lastScale = (nextScale == 0) ? lastScale : nextScale;
        }
    }
}
