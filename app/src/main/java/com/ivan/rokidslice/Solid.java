package com.ivan.rokidslice;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A solid, shaded 3D shape: a triangle mesh with a normal and a "tone" (how
 * light the surface itself is, 0..1) at every vertex. Fruit are surfaces of
 * revolution about the x axis with a pattern painted on; {@link #half} cuts one
 * in two and closes each half with a cut face showing the inside.
 */
final class Solid {

    static final int ORANGE = 0, MELON = 1, LEMON = 2, APPLE = 3, PLUM = 4, MINE = 5;

    final int kind;
    final String name;
    /** x, y, z per vertex, sized so the shape roughly fits a sphere of radius 1. */
    final float[] pos;
    final float[] normal;
    final float[] tone;
    final short[] triangles;
    /** Loose line segments drawn on top (stem, leaf, spikes): x1, y1, z1, x2, y2, z2 ... */
    final float[] wire;
    /** How shiny the skin is, 0..1. */
    final float gloss;

    private Solid(int kind, String name, float[] pos, float[] normal, float[] tone, short[] triangles,
                  float[] wire, float gloss) {
        this.kind = kind;
        this.name = name;
        this.pos = pos;
        this.normal = normal;
        this.tone = tone;
        this.triangles = triangles;
        this.wire = wire;
        this.gloss = gloss;
    }

    int vertexCount() {
        return tone.length;
    }

    // -------------------------------------------------------------- building

    private interface Profile {
        /** @param t 0 at the +x pole, PI at the -x pole. @return {x, radius}. */
        float[] at(float t);
    }

    private interface Skin {
        float tone(float t, float phi, int ring, int column);
    }

    private static final int RINGS = 14, COLUMNS = 24;

    private static Solid revolve(int kind, String name, Profile profile, Skin skin, float[] wire, float gloss) {
        int rows = RINGS + 1;
        float[] pos = new float[rows * COLUMNS * 3];
        float[] tone = new float[rows * COLUMNS];
        for (int i = 0; i < rows; i++) {
            float t = (float) (Math.PI * i / RINGS);
            float[] xr = profile.at(t);
            for (int j = 0; j < COLUMNS; j++) {
                float phi = (float) (2 * Math.PI * j / COLUMNS);
                int v = i * COLUMNS + j;
                pos[v * 3] = xr[0];
                pos[v * 3 + 1] = xr[1] * (float) Math.cos(phi);
                pos[v * 3 + 2] = xr[1] * (float) Math.sin(phi);
                tone[v] = Math.max(0f, Math.min(1f, skin.tone(t, phi, i, j)));
            }
        }
        short[] tris = new short[RINGS * COLUMNS * 6];
        int n = 0;
        for (int i = 0; i < RINGS; i++) {
            for (int j = 0; j < COLUMNS; j++) {
                int a = i * COLUMNS + j, b = i * COLUMNS + (j + 1) % COLUMNS;
                int c = (i + 1) * COLUMNS + j, d = (i + 1) * COLUMNS + (j + 1) % COLUMNS;
                tris[n++] = (short) a;
                tris[n++] = (short) c;
                tris[n++] = (short) b;
                tris[n++] = (short) b;
                tris[n++] = (short) c;
                tris[n++] = (short) d;
            }
        }
        return new Solid(kind, name, pos, smoothNormals(pos, tris), tone, tris, wire, gloss);
    }

    /** Average the face normals around each vertex, pointing outwards. */
    private static float[] smoothNormals(float[] pos, short[] tris) {
        float[] normal = new float[pos.length];
        float[] e1 = new float[3], e2 = new float[3], face = new float[3];
        for (int i = 0; i < tris.length; i += 3) {
            int a = tris[i] * 3, b = tris[i + 1] * 3, c = tris[i + 2] * 3;
            for (int k = 0; k < 3; k++) {
                e1[k] = pos[b + k] - pos[a + k];
                e2[k] = pos[c + k] - pos[a + k];
            }
            Mat.cross(e1, e2, face);
            // Make it point away from the centre, whichever way the triangle winds.
            float out = face[0] * (pos[a] + pos[b] + pos[c]) + face[1] * (pos[a + 1] + pos[b + 1] + pos[c + 1])
                    + face[2] * (pos[a + 2] + pos[b + 2] + pos[c + 2]);
            float sign = out < 0f ? -1f : 1f;
            for (int k = 0; k < 3; k++) {
                normal[a + k] += sign * face[k];
                normal[b + k] += sign * face[k];
                normal[c + k] += sign * face[k];
            }
        }
        float[] one = new float[3];
        for (int v = 0; v < normal.length; v += 3) {
            one[0] = normal[v];
            one[1] = normal[v + 1];
            one[2] = normal[v + 2];
            if (one[0] * one[0] + one[1] * one[1] + one[2] * one[2] < 1e-12f) {
                // A pole: every triangle there is a sliver. Point along the axis.
                one[0] = pos[v] >= 0f ? 1f : -1f;
                one[1] = one[2] = 0f;
            }
            Mat.normalize(one, one);
            normal[v] = one[0];
            normal[v + 1] = one[1];
            normal[v + 2] = one[2];
        }
        return normal;
    }

    /** A repeatable speckle in -1..1 for a vertex. */
    private static float speckle(int ring, int column) {
        int h = ring * 374761393 + column * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return ((h ^ (h >>> 16)) & 0xffff) / 32767.5f - 1f;
    }

    private static float sin(float t) {
        return (float) Math.sin(t);
    }

    private static float cos(float t) {
        return (float) Math.cos(t);
    }

    private static final float PI = (float) Math.PI;

    static final Solid[] FRUIT = {
            // Orange: a ball with pitted peel and a darker navel at each end.
            revolve(ORANGE, "ORANGE",
                    t -> new float[] {cos(t), sin(t)},
                    (t, phi, i, j) -> (i == 0 || i == RINGS ? 0.45f : 0.8f) + 0.12f * speckle(i, j),
                    new float[0], 0.25f),
            // Watermelon: long, with light and dark stripes running end to end.
            revolve(MELON, "MELON",
                    t -> new float[] {1.25f * cos(t), 0.92f * sin(t)},
                    (t, phi, i, j) -> (j % 4 < 2 ? 0.92f : 0.42f) + 0.06f * speckle(i, j),
                    new float[0], 0.35f),
            // Lemon: pale, with a nub at each end.
            revolve(LEMON, "LEMON",
                    t -> {
                        float c = cos(t), tip = (float) Math.pow(Math.abs(c), 10);
                        return new float[] {1.05f * c * (1f + 0.26f * tip), 0.78f * (float) Math.pow(Math.max(0f, sin(t)), 0.8)};
                    },
                    (t, phi, i, j) -> 0.95f + 0.05f * speckle(i, j),
                    new float[0], 0.2f),
            // Apple: broad shoulders, dimples top and bottom, a stem and a leaf.
            revolve(APPLE, "APPLE",
                    t -> {
                        float dimpleTop = (float) Math.exp(-(t / 0.42f) * (t / 0.42f));
                        float dimpleBottom = (float) Math.exp(-((PI - t) / 0.36f) * ((PI - t) / 0.36f));
                        float x = 0.9f * cos(t) - 0.3f * dimpleTop + 0.2f * dimpleBottom;
                        float r = sin(t) * (1f + 0.14f * cos(t));
                        return new float[] {x, r};
                    },
                    (t, phi, i, j) -> 0.62f + 0.22f * cos(phi) + 0.05f * speckle(i, j),
                    new float[] {
                            0.6f, 0f, 0f, 1.12f, 0.06f, 0f,                 // stem
                            0.95f, 0.04f, 0f, 1.2f, 0.4f, 0.06f,            // leaf
                            1.2f, 0.4f, 0.06f, 0.9f, 0.34f, 0.14f,
                            0.9f, 0.34f, 0.14f, 0.95f, 0.04f, 0f},
                    0.75f),
            // Plum: small, dark and glossy, with a seam down one side.
            revolve(PLUM, "PLUM",
                    t -> new float[] {0.82f * cos(t), 0.72f * sin(t)},
                    (t, phi, i, j) -> j == 0 ? 0.3f : 0.52f,
                    new float[0], 1f),
    };

    /** The thing not to cut: a dark ball bristling with spikes. */
    static final Solid MINE_SHAPE = mine();

    private static Solid mine() {
        float t = (1f + (float) Math.sqrt(5)) / 2f, norm = (float) Math.sqrt(1 + t * t);
        float[] v = {
                -1, t, 0, 1, t, 0, -1, -t, 0, 1, -t, 0,
                0, -1, t, 0, 1, t, 0, -1, -t, 0, 1, -t,
                t, 0, -1, t, 0, 1, -t, 0, -1, -t, 0, 1};
        float[] wire = new float[12 * 6];
        for (int i = 0; i < 12; i++) {
            for (int k = 0; k < 3; k++) {
                wire[i * 6 + k] = v[i * 3 + k] / norm * 0.55f;
                wire[i * 6 + 3 + k] = v[i * 3 + k] / norm * 1.15f;
            }
        }
        return revolve(MINE, "MINE", a -> new float[] {0.6f * cos(a), 0.6f * sin(a)},
                (a, phi, i, j) -> 0.38f, wire, 0.9f);
    }

    // --------------------------------------------------------------- cutting

    /**
     * One half of this shape after a cut through its centre.
     *
     * @param n    unit normal of the cut plane, in the shape's own frame
     * @param side +1 for the half the normal points into, -1 for the other
     */
    Solid half(float[] n, int side) {
        int count = vertexCount();
        float[] dist = new float[count];
        for (int v = 0; v < count; v++) {
            dist[v] = side * (pos[v * 3] * n[0] + pos[v * 3 + 1] * n[1] + pos[v * 3 + 2] * n[2]);
        }
        Builder out = new Builder();
        int[] remap = new int[count];
        Arrays.fill(remap, -1);
        List<float[]> rim = new ArrayList<>();
        int[] poly = new int[4];

        for (int i = 0; i < triangles.length; i += 3) {
            int a = triangles[i], b = triangles[i + 1], c = triangles[i + 2];
            boolean ka = dist[a] >= 0f, kb = dist[b] >= 0f, kc = dist[c] >= 0f;
            if (!ka && !kb && !kc) continue;
            if (ka && kb && kc) {
                out.triangle(keep(out, remap, a), keep(out, remap, b), keep(out, remap, c));
                continue;
            }
            // Walk the triangle's edges, keeping the part on our side of the plane.
            int[] corner = {a, b, c};
            int size = 0;
            for (int k = 0; k < 3; k++) {
                int p = corner[k], q = corner[(k + 1) % 3];
                if (dist[p] >= 0f) poly[size++] = keep(out, remap, p);
                if ((dist[p] >= 0f) != (dist[q] >= 0f)) {
                    float t = dist[p] / (dist[p] - dist[q]);
                    int made = out.vertex(
                            pos[p * 3] + t * (pos[q * 3] - pos[p * 3]),
                            pos[p * 3 + 1] + t * (pos[q * 3 + 1] - pos[p * 3 + 1]),
                            pos[p * 3 + 2] + t * (pos[q * 3 + 2] - pos[p * 3 + 2]),
                            normal[p * 3] + t * (normal[q * 3] - normal[p * 3]),
                            normal[p * 3 + 1] + t * (normal[q * 3 + 1] - normal[p * 3 + 1]),
                            normal[p * 3 + 2] + t * (normal[q * 3 + 2] - normal[p * 3 + 2]),
                            tone[p] + t * (tone[q] - tone[p]));
                    poly[size++] = made;
                    rim.add(new float[] {out.pos.get(made * 3), out.pos.get(made * 3 + 1), out.pos.get(made * 3 + 2)});
                }
            }
            for (int k = 1; k + 1 < size; k++) out.triangle(poly[0], poly[k], poly[k + 1]);
        }
        cap(out, rim, n, side);

        float[] clipped = clipWire(n, side);
        return new Solid(kind, name, out.positions(), out.normals(), out.tones(), out.indices(), clipped, gloss);
    }

    private int keep(Builder out, int[] remap, int v) {
        if (remap[v] < 0) {
            remap[v] = out.vertex(pos[v * 3], pos[v * 3 + 1], pos[v * 3 + 2],
                    normal[v * 3], normal[v * 3 + 1], normal[v * 3 + 2], tone[v]);
        }
        return remap[v];
    }

    private static final int CAP_SPOKES = 30;
    private static final float[] CAP_RINGS = {0f, 0.3f, 0.6f, 0.86f, 1f};

    /** Close the cut with a flat face painted like the inside of the fruit. */
    private void cap(Builder out, List<float[]> rim, float[] n, int side) {
        if (rim.size() < 3) return;
        float[] u = new float[3], v = new float[3];
        float[] helper = Math.abs(n[0]) < 0.8f ? new float[] {1, 0, 0} : new float[] {0, 1, 0};
        Mat.cross(n, helper, u);
        Mat.normalize(u, u);
        Mat.cross(n, u, v);

        // The outline of the cut, as distance from the centre in each direction.
        int count = rim.size();
        double[] angle = new double[count];
        float[] reach = new float[count];
        Integer[] order = new Integer[count];
        for (int i = 0; i < count; i++) {
            float[] p = rim.get(i);
            float pu = p[0] * u[0] + p[1] * u[1] + p[2] * u[2], pv = p[0] * v[0] + p[1] * v[1] + p[2] * v[2];
            angle[i] = Math.atan2(pv, pu);
            reach[i] = (float) Math.sqrt(pu * pu + pv * pv);
            order[i] = i;
        }
        Arrays.sort(order, (x, y) -> Double.compare(angle[x], angle[y]));
        float[] outline = new float[CAP_SPOKES];
        int cursor = 0;
        for (int s = 0; s < CAP_SPOKES; s++) {
            double want = -Math.PI + 2 * Math.PI * s / CAP_SPOKES;
            while (cursor < count && angle[order[cursor]] < want) cursor++;
            int next = order[cursor % count], prev = order[(cursor - 1 + count) % count];
            double a0 = angle[prev], a1 = angle[next];
            if (cursor == 0) a0 -= 2 * Math.PI;
            if (cursor == count) a1 += 2 * Math.PI;
            double span = a1 - a0;
            float t = span < 1e-9 ? 0f : (float) ((want - a0) / span);
            outline[s] = reach[prev] + t * (reach[next] - reach[prev]);
        }

        // The face looks away from the half it closes.
        float nx = -side * n[0], ny = -side * n[1], nz = -side * n[2];
        int[][] grid = new int[CAP_RINGS.length][CAP_SPOKES];
        for (int r = 0; r < CAP_RINGS.length; r++) {
            for (int s = 0; s < CAP_SPOKES; s++) {
                double a = -Math.PI + 2 * Math.PI * s / CAP_SPOKES;
                float d = CAP_RINGS[r] * outline[s];
                float cu = d * (float) Math.cos(a), cv = d * (float) Math.sin(a);
                grid[r][s] = out.vertex(cu * u[0] + cv * v[0], cu * u[1] + cv * v[1], cu * u[2] + cv * v[2],
                        nx, ny, nz, flesh(r, s));
            }
        }
        for (int r = 0; r + 1 < CAP_RINGS.length; r++) {
            for (int s = 0; s < CAP_SPOKES; s++) {
                int s2 = (s + 1) % CAP_SPOKES;
                out.triangle(grid[r][s], grid[r + 1][s], grid[r][s2]);
                out.triangle(grid[r][s2], grid[r + 1][s], grid[r + 1][s2]);
            }
        }
    }

    /** What the inside looks like, ring by ring from the centre (0) to the skin (4). */
    private float flesh(int ring, int spoke) {
        boolean skin = ring == 4;
        switch (kind) {
            case ORANGE:
            case LEMON:
                // Peel, white pith, then segments divided by pale walls.
                if (skin) return 0.5f;
                if (ring == 3) return 1f;
                if (ring == 0) return 0.95f;
                return spoke % 3 == 0 ? 0.98f : 0.66f;
            case MELON:
                // Dark rind, pale layer, flesh with a ring of seeds.
                if (skin) return 0.4f;
                if (ring == 3) return 1f;
                if (ring == 2) return spoke % 3 == 1 ? 0.28f : 0.72f;
                return 0.72f;
            case APPLE:
                // Pale flesh, a core with pips.
                if (skin) return 0.5f;
                if (ring == 1) return spoke % 6 < 2 ? 0.3f : 0.7f;
                if (ring == 0) return 0.7f;
                return 0.97f;
            case PLUM:
                // Flesh around a dark stone.
                if (skin) return 0.35f;
                if (ring <= 1) return 0.3f;
                return 0.85f;
            default:
                return 0.6f;
        }
    }

    private float[] clipWire(float[] n, int side) {
        List<Float> out = new ArrayList<>();
        for (int i = 0; i < wire.length; i += 6) {
            float da = side * (wire[i] * n[0] + wire[i + 1] * n[1] + wire[i + 2] * n[2]);
            float db = side * (wire[i + 3] * n[0] + wire[i + 4] * n[1] + wire[i + 5] * n[2]);
            if (da < 0f && db < 0f) continue;
            float[] a = {wire[i], wire[i + 1], wire[i + 2]}, b = {wire[i + 3], wire[i + 4], wire[i + 5]};
            if (da < 0f || db < 0f) {
                float t = da / (da - db);
                float[] cut = {a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1]), a[2] + t * (b[2] - a[2])};
                if (da < 0f) a = cut; else b = cut;
            }
            for (float f : a) out.add(f);
            for (float f : b) out.add(f);
        }
        float[] flat = new float[out.size()];
        for (int i = 0; i < flat.length; i++) flat[i] = out.get(i);
        return flat;
    }

    /** Growing arrays for a mesh under construction. */
    private static final class Builder {
        final List<Float> pos = new ArrayList<>(), normal = new ArrayList<>(), tone = new ArrayList<>();
        final List<Short> index = new ArrayList<>();

        int vertex(float x, float y, float z, float nx, float ny, float nz, float t) {
            pos.add(x);
            pos.add(y);
            pos.add(z);
            float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (len < 1e-6f) len = 1f;
            normal.add(nx / len);
            normal.add(ny / len);
            normal.add(nz / len);
            tone.add(t);
            return tone.size() - 1;
        }

        void triangle(int a, int b, int c) {
            index.add((short) a);
            index.add((short) b);
            index.add((short) c);
        }

        private static float[] floats(List<Float> list) {
            float[] out = new float[list.size()];
            for (int i = 0; i < out.length; i++) out[i] = list.get(i);
            return out;
        }

        float[] positions() {
            return floats(pos);
        }

        float[] normals() {
            return floats(normal);
        }

        float[] tones() {
            return floats(tone);
        }

        short[] indices() {
            short[] out = new short[index.size()];
            for (int i = 0; i < out.length; i++) out[i] = index.get(i);
            return out;
        }
    }
}
