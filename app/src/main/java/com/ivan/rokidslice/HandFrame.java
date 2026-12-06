package com.ivan.rokidslice;

/** One hand as the tracker saw it. 21 landmarks in MediaPipe's order (0 = wrist, 4 = thumb tip, 8 = index tip...). */
final class HandFrame {

    static final int POINTS = 21;

    /**
     * x, y: position in the upright camera frame, 0..1 from its top-left corner.
     * z: depth relative to the wrist in the same scale as x; negative is nearer the camera.
     */
    final float[] image = new float[POINTS * 3];
    /** Metres, relative to the middle of the hand; x right, y down, z away from the camera. */
    final float[] world = new float[POINTS * 3];
    /** Width divided by height of the upright camera frame. */
    float aspect = 0.75f;
}
