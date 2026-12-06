package com.ivan.rokidslice;

/** Draws the game as white wireframe through the small {@link Pen} interface. No Android classes. */
final class Render {

    interface Pen {
        void line(float x1, float y1, float x2, float y2, boolean bright);

        void thick(float x1, float y1, float x2, float y2, float width);

        void circle(float x, float y, float radius, boolean bright);

        void dot(float x, float y, float radius);

        /**
         * Filled, smoothly shaded triangles.
         *
         * @param xy     screen position of each vertex (x, y pairs)
         * @param shade  brightness of each vertex, 0..255
         * @param index  three vertex numbers per triangle
         */
        void triangles(float[] xy, int[] shade, int vertexCount, short[] index, int indexCount);
    }

    /** Distance from the eye to an object's centre, in object radii; sets how strong the perspective is. */
    private static final float EYE = 3.6f;
    /** Direction towards the light: up, to the left, and in front of the scene. */
    private static final float[] LIGHT = unit(-0.5f, -0.62f, -0.6f);
    /** Halfway between the light and the viewer, for the highlight. */
    private static final float[] HALFWAY = unit(LIGHT[0], LIGHT[1], LIGHT[2] - 1f);
    private static final float AMBIENT = 0.42f;

    private static float[] unit(float x, float y, float z) {
        float len = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[] {x / len, y / len, z / len};
    }

    private float[] xy = new float[1024];
    private int[] shade = new int[512];
    private float[] facing = new float[512];
    private short[] visible = new short[4096];

    void draw(Pen pen, Game game, float time) {
        if (game.calibrating()) {
            calibration(pen, game);
            if (game.fingerVisible) pen.circle(game.width / 2f, game.height * 0.9f, game.unit * 0.012f, true);
            return;
        }
        for (Game.Piece piece : game.pieces) {
            // Cut halves dim a little as they fall away.
            float fade = Math.max(0.55f, 1f - 0.35f * piece.age);
            solid(pen, piece.solid, piece.rot, piece.x, piece.y, piece.radius, fade);
        }
        for (Game.Item item : game.items) {
            solid(pen, item.solid, item.rot, item.x, item.y, item.radius, 1f);
            // A mine blinks at its heart so it is never mistaken for fruit.
            if (item.mine && ((int) (time * 6f) & 1) == 0) pen.dot(item.x, item.y, item.radius * 0.16f);
        }
        for (Game.Drop drop : game.drops) {
            pen.dot(drop.x, drop.y, game.unit * 0.008f * (1f - drop.age / 0.6f) + 1f);
        }
        if (game.slashShow > 0f) {
            pen.thick(game.slashX1, game.slashY1, game.slashX2, game.slashY2, game.unit * 0.012f);
        }
        blade(pen, game);
    }

    /**
     * A lit, filled shape. Every vertex is turned, projected and given a brightness
     * from its own tone, the light falling on it and a highlight; triangles facing
     * away are skipped, which is all the hidden-surface removal these rounded
     * shapes need.
     */
    private void solid(Pen pen, Solid s, float[] m, float cx, float cy, float radius, float fade) {
        int count = s.vertexCount();
        if (xy.length < count * 2) xy = new float[count * 2];
        if (shade.length < count) {
            shade = new int[count];
            facing = new float[count];
        }
        if (visible.length < s.triangles.length) visible = new short[s.triangles.length];

        for (int v = 0; v < count; v++) {
            float x = s.pos[v * 3], y = s.pos[v * 3 + 1], z = s.pos[v * 3 + 2];
            float rz = m[6] * x + m[7] * y + m[8] * z;
            float k = radius * EYE / (EYE + rz); // nearer points are drawn larger
            xy[v * 2] = cx + k * (m[0] * x + m[1] * y + m[2] * z);
            xy[v * 2 + 1] = cy + k * (m[3] * x + m[4] * y + m[5] * z);

            float nx = s.normal[v * 3], ny = s.normal[v * 3 + 1], nz = s.normal[v * 3 + 2];
            float wx = m[0] * nx + m[1] * ny + m[2] * nz;
            float wy = m[3] * nx + m[4] * ny + m[5] * nz;
            float wz = m[6] * nx + m[7] * ny + m[8] * nz;
            facing[v] = wz; // negative = towards the viewer
            float lit = Math.max(0f, wx * LIGHT[0] + wy * LIGHT[1] + wz * LIGHT[2]);
            float glint = Math.max(0f, wx * HALFWAY[0] + wy * HALFWAY[1] + wz * HALFWAY[2]);
            glint *= glint;
            glint *= glint;
            glint *= glint;
            glint *= glint; // a tight highlight
            float value = fade * (s.tone[v] * (AMBIENT + (1f - AMBIENT) * lit) + 0.45f * s.gloss * glint);
            // Black is see-through on the glasses, so even the shadow side keeps some light.
            shade[v] = Math.max(26, Math.min(255, Math.round(value * 255f)));
        }

        int kept = 0;
        short[] tris = s.triangles;
        for (int i = 0; i < tris.length; i += 3) {
            int a = tris[i], b = tris[i + 1], c = tris[i + 2];
            if (facing[a] + facing[b] + facing[c] > 0.2f) continue; // facing away
            visible[kept++] = (short) a;
            visible[kept++] = (short) b;
            visible[kept++] = (short) c;
        }
        pen.triangles(xy, shade, count, visible, kept);

        for (int i = 0; i < s.wire.length; i += 6) {
            float az = m[6] * s.wire[i] + m[7] * s.wire[i + 1] + m[8] * s.wire[i + 2];
            float bz = m[6] * s.wire[i + 3] + m[7] * s.wire[i + 4] + m[8] * s.wire[i + 5];
            float ka = radius * EYE / (EYE + az), kb = radius * EYE / (EYE + bz);
            pen.line(cx + ka * (m[0] * s.wire[i] + m[1] * s.wire[i + 1] + m[2] * s.wire[i + 2]),
                    cy + ka * (m[3] * s.wire[i] + m[4] * s.wire[i + 1] + m[5] * s.wire[i + 2]),
                    cx + kb * (m[0] * s.wire[i + 3] + m[1] * s.wire[i + 4] + m[2] * s.wire[i + 5]),
                    cy + kb * (m[3] * s.wire[i + 3] + m[4] * s.wire[i + 4] + m[5] * s.wire[i + 5]),
                    az + bz < 0.6f);
        }
    }

    /** The blade: a streak that is widest at the fingertip and thins out behind it. */
    private void blade(Pen pen, Game game) {
        if (!game.bladeVisible) return;
        float tip = game.unit * 0.022f;
        for (int i = 1; i < game.trailCount; i++) {
            float along = i / (float) (game.trailCount - 1);
            pen.thick(game.trailX[i - 1], game.trailY[i - 1], game.trailX[i], game.trailY[i],
                    Math.max(2f, tip * along));
        }
        pen.circle(game.bladeX, game.bladeY, game.unit * 0.02f, true);
        pen.dot(game.bladeX, game.bladeY, game.unit * 0.007f);
    }

    /** A cross to put the real fingertip on, with a ring that fills while it is held there. */
    private void calibration(Pen pen, Game game) {
        float[] target = Game.TARGETS[game.phase == Game.Phase.CAL_FIRST ? 0 : 1];
        float x = target[0] * game.width, y = target[1] * game.height;
        float arm = game.unit * 0.045f, ring = game.unit * 0.075f;
        pen.line(x - arm, y, x + arm, y, true);
        pen.line(x, y - arm, x, y + arm, true);
        pen.circle(x, y, ring, false);
        int segments = 36, lit = Math.round(game.dwell * segments);
        for (int i = 0; i < lit; i++) {
            double a0 = -Math.PI / 2 + 2 * Math.PI * i / segments, a1 = -Math.PI / 2 + 2 * Math.PI * (i + 1) / segments;
            pen.line(x + ring * (float) Math.cos(a0), y + ring * (float) Math.sin(a0),
                    x + ring * (float) Math.cos(a1), y + ring * (float) Math.sin(a1), true);
        }
    }
}
