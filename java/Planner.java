package com.plasticbuild.prism;

/** Native export decisions. This class and the two native method names are part of the JNI ABI. */
public final class Planner {
    static { System.loadLibrary("planner"); }
    private Planner() {}

    /**
     * Input: actual output dimensions and frame rate, output duration in milliseconds,
     * optional target size in KiB, and video and audio bitrates in decimal kb/s.
     * Quality 0 compact, 1 normal, 2 high. Mode 0 auto, 1 battery, 2 CPU, 3 prefer
     * hardware, 4 prefer copy. Codec 0 H.264, 1 HEVC, 2 AV1, 3 other.
     * Caller checks stream compatibility and device encoder capabilities first.
     * Output: route (0 CPU, 1 copy, 2 hardware), video kb/s, thread count, CRF,
     * estimated KiB (zero if duration unknown), and 1 for an infeasible size budget.
     */
    public static native int[] plan(int width, int height, int fps, long durationMs,
                                   long targetKb, int sourceKbps, int audioKbps,
                                   int quality, int mode, boolean canCopy,
                                   boolean canHardware, int codec);

    /** A permutation of indices. Unknown sizes (negative) sort last. Does not mutate sizes. */
    public static native int[] order(long[] sizes, boolean smallestFirst);
}
