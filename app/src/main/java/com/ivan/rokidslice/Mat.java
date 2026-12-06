package com.ivan.rokidslice;

/** Small 3x3 matrix helpers; matrices are row-major float[9]. */
final class Mat {

    private Mat() {}

    static void identity(float[] m) {
        for (int i = 0; i < 9; i++) m[i] = (i % 4 == 0) ? 1f : 0f;
    }

    static void normalize(float[] v, float[] out) {
        float len = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        if (len < 1e-9f) {
            out[0] = 1f;
            out[1] = out[2] = 0f;
            return;
        }
        out[0] = v[0] / len;
        out[1] = v[1] / len;
        out[2] = v[2] / len;
    }

    static void cross(float[] a, float[] b, float[] out) {
        float x = a[1] * b[2] - a[2] * b[1];
        float y = a[2] * b[0] - a[0] * b[2];
        float z = a[0] * b[1] - a[1] * b[0];
        out[0] = x;
        out[1] = y;
        out[2] = z;
    }

    /** out = a * b. out may not alias a or b. */
    static void mul(float[] a, float[] b, float[] out) {
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                out[r * 3 + c] = a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c];
            }
        }
    }

    /** out = a * transpose(b). out may not alias a or b. */
    static void mulTransposeB(float[] a, float[] b, float[] out) {
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                out[r * 3 + c] = a[r * 3] * b[c * 3] + a[r * 3 + 1] * b[c * 3 + 1] + a[r * 3 + 2] * b[c * 3 + 2];
            }
        }
    }

    /** m = rotation(axis, angle) * m, then re-squared so rounding never skews it. */
    static void rotate(float[] m, float[] axis, float angle) {
        float x = axis[0], y = axis[1], z = axis[2];
        float c = (float) Math.cos(angle), s = (float) Math.sin(angle), k = 1f - c;
        float[] r = {
                c + x * x * k, x * y * k - z * s, x * z * k + y * s,
                y * x * k + z * s, c + y * y * k, y * z * k - x * s,
                z * x * k - y * s, z * y * k + x * s, c + z * z * k};
        float[] out = new float[9];
        mul(r, m, out);
        // Gram-Schmidt on the rows.
        float[] a = {out[0], out[1], out[2]}, b = {out[3], out[4], out[5]}, d = new float[3];
        normalize(a, a);
        float dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        for (int i = 0; i < 3; i++) b[i] -= dot * a[i];
        normalize(b, b);
        cross(a, b, d);
        for (int i = 0; i < 3; i++) {
            m[i] = a[i];
            m[3 + i] = b[i];
            m[6 + i] = d[i];
        }
    }
}
