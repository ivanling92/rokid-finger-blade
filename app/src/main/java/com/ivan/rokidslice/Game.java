package com.ivan.rokidslice;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Finger Blade: fruit is tossed up from below and the fingertip is a blade.
 * Swipe through fruit to cut it; let one fall and you lose a life; cut a
 * spiked mine and you lose a life too.
 *
 * No Android classes. Screen space is pixels, x right and y down; depth (z)
 * runs away from the viewer.
 */
final class Game {

    enum Phase { TITLE, PLAYING, OVER, CAL_FIRST, CAL_SECOND }

    static final class Item {
        Solid solid;
        boolean mine;
        float x, y, vx, vy, radius;
        final float[] rot = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        final float[] axis = new float[3];
        float spin;
        /** The fruit on the title screens just hangs there until it is cut. */
        boolean floating;
    }

    static final class Piece {
        Solid solid;
        float x, y, vx, vy, radius, age;
        final float[] rot = new float[9];
        final float[] axis = new float[3];
        float spin;
    }

    static final class Drop {
        float x, y, vx, vy, age;
    }

    static final int START_LIVES = 3;
    private static final float TRAIL_SECONDS = 0.22f;
    private static final float DWELL_SECONDS = 1.2f, DWELL_STILL = 0.022f;
    /** Where the two set-up crosses sit, as fractions of the screen. */
    static final float[][] TARGETS = {{0.25f, 0.28f}, {0.75f, 0.72f}};
    /** Without set-up, this middle part of the camera's view is spread over the whole screen. */
    private static final float DEFAULT_SPAN = 0.6f;

    private final Random random;
    float width, height, unit;
    Phase phase = Phase.TITLE;
    private Phase beforeCal = Phase.TITLE;

    // The finger as the tracker sees it, and the blade that follows it.
    boolean fingerVisible;
    private float camX, camY, targetX, targetY;
    private float sinceFinger = 10f;
    /**
     * The blade has weight. It glides after the fingertip rather than jumping to
     * it, and when tracking drops out it carries on at the speed it had for about
     * a second. When tracking returns it sweeps over to the finger.
     */
    boolean bladeVisible;
    float bladeX, bladeY;
    private float bladeVx, bladeVy;
    private float regain; // seconds left of the slower sweep after tracking returns
    /** Longer than this without a tracker sample counts as "lost" (samples normally come every 40-70 ms). */
    private static final float TRACK_GRACE = 0.13f;
    private static final float COAST_SECONDS = 1f;
    private static final float CHASE = 22f, CHASE_REGAIN = 8f, REGAIN_SECONDS = 0.3f;
    final float[] trailX = new float[24], trailY = new float[24], trailAge = new float[24];
    int trailCount;

    // Camera-to-screen mapping: screen = a * camera + b, in fractions of the screen.
    boolean calibrated;
    float ax, bx, ay, by;
    float dwell;
    String calNote = "";
    private float dwellX, dwellY, dwellTime, firstCamX, firstCamY;

    // Play
    final List<Item> items = new ArrayList<>();
    final List<Piece> pieces = new ArrayList<>();
    final List<Drop> drops = new ArrayList<>();
    int score, best, lives = START_LIVES, combo;
    float comboShow;      // seconds left to show the combo
    float comboX, comboY;
    float flash;          // seconds left of the "hit a mine" flash
    float slashX1, slashY1, slashX2, slashY2, slashShow;
    private float sinceSlice = 10f;
    private float spawnIn, playTime, overTime;

    Game(long seed) {
        random = new Random(seed);
        resetMapping();
    }

    void resize(float w, float h) {
        width = w;
        height = h;
        unit = Math.min(w, h);
        if (phase == Phase.TITLE) toTitle();
    }

    private void resetMapping() {
        ax = ay = 1f / DEFAULT_SPAN;
        bx = by = -(1f - DEFAULT_SPAN) / 2f / DEFAULT_SPAN;
    }

    void setCalibration(float ax, float bx, float ay, float by) {
        this.ax = ax;
        this.bx = bx;
        this.ay = ay;
        this.by = by;
        calibrated = true;
    }

    // ------------------------------------------------------------------ flow

    private void toTitle() {
        phase = Phase.TITLE;
        clear();
        hang();
    }

    private void clear() {
        items.clear();
        pieces.clear();
        drops.clear();
    }

    /** One fruit hanging mid-screen: cut it to begin. */
    private void hang() {
        Item item = newItem(Solid.FRUIT[Solid.ORANGE], false);
        item.floating = true;
        item.x = width / 2f;
        item.y = height * 0.52f;
        item.vx = item.vy = 0f;
        item.radius = unit * 0.13f;
        items.add(item);
    }

    /** Also what a tap on the temple does on the title and game-over screens. */
    void start() {
        items.clear(); // the halves of the fruit that was cut to start keep falling
        score = 0;
        lives = START_LIVES;
        combo = 0;
        playTime = 0f;
        spawnIn = 0.8f;
        phase = Phase.PLAYING;
    }

    private void gameOver() {
        phase = Phase.OVER;
        overTime = 0f;
        best = Math.max(best, score);
        items.clear();
    }

    void startCalibration() {
        if (phase != Phase.CAL_FIRST && phase != Phase.CAL_SECOND) beforeCal = phase == Phase.PLAYING ? Phase.TITLE : phase;
        phase = Phase.CAL_FIRST;
        dwell = dwellTime = 0f;
        calNote = "";
        clear();
    }

    void cancelCalibration() {
        if (phase == Phase.CAL_FIRST || phase == Phase.CAL_SECOND) toTitle();
    }

    boolean calibrating() {
        return phase == Phase.CAL_FIRST || phase == Phase.CAL_SECOND;
    }

    // ---------------------------------------------------------------- finger

    /** A new fingertip position from the tracker, in the upright camera frame (0..1). */
    void onFinger(float cx, float cy) {
        boolean wasLost = sinceFinger > TRACK_GRACE;
        float gap = sinceFinger;
        sinceFinger = 0f;
        fingerVisible = true;
        camX = cx;
        camY = cy;
        float x = (ax * cx + bx) * width, y = (ay * cy + by) * height;
        if (bladeVisible && !wasLost && gap > 1e-3f) {
            // The finger's own speed, from sample to sample: this is the momentum the blade keeps.
            bladeVx += 0.6f * ((x - targetX) / gap - bladeVx);
            bladeVy += 0.6f * ((y - targetY) / gap - bladeVy);
        }
        targetX = x;
        targetY = y;
        if (!bladeVisible) {
            // Nothing to carry on from: the blade appears at the finger.
            bladeVisible = true;
            bladeX = targetX;
            bladeY = targetY;
            bladeVx = bladeVy = 0f;
            trailCount = 0;
            pushTrail(bladeX, bladeY);
        } else if (wasLost) {
            regain = REGAIN_SECONDS;
        }
    }

    /** Move the blade for this frame and cut whatever it passes through. */
    private void moveBlade(float dt) {
        if (!bladeVisible || dt <= 0f) return;
        float fromX = bladeX, fromY = bladeY;
        if (sinceFinger <= TRACK_GRACE) {
            // Tracked: close a fixed share of the gap to the finger each moment.
            regain = Math.max(0f, regain - dt);
            float k = 1f - (float) Math.exp(-(regain > 0f ? CHASE_REGAIN : CHASE) * dt);
            bladeX += (targetX - bladeX) * k;
            bladeY += (targetY - bladeY) * k;
        } else if (sinceFinger <= TRACK_GRACE + COAST_SECONDS) {
            // Lost: carry on with the momentum it had, easing off slightly.
            bladeX += bladeVx * dt;
            bladeY += bladeVy * dt;
            float keep = (float) Math.exp(-0.9f * dt);
            bladeVx *= keep;
            bladeVy *= keep;
        } else {
            bladeVisible = false;
            trailCount = 0;
            return;
        }
        if (!calibrating()) cut(fromX, fromY, bladeX, bladeY, dt);
        pushTrail(bladeX, bladeY);
    }

    private void pushTrail(float x, float y) {
        if (trailCount == trailX.length) {
            System.arraycopy(trailX, 1, trailX, 0, trailCount - 1);
            System.arraycopy(trailY, 1, trailY, 0, trailCount - 1);
            System.arraycopy(trailAge, 1, trailAge, 0, trailCount - 1);
            trailCount--;
        }
        trailX[trailCount] = x;
        trailY[trailCount] = y;
        trailAge[trailCount] = 0f;
        trailCount++;
    }

    /** Cut whatever the blade passed through between two tracker samples. */
    private void cut(float x1, float y1, float x2, float y2, float seconds) {
        float dx = x2 - x1, dy = y2 - y1;
        float length = (float) Math.sqrt(dx * dx + dy * dy);
        // A resting or slowly drifting blade does not cut.
        if (length < 1e-3f || length / seconds < unit * 0.7f) return;
        dx /= length;
        dy /= length;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (i >= items.size()) continue; // a cut can clear the list (starting a game)
            Item item = items.get(i);
            float t = Math.max(0f, Math.min(length, (item.x - x1) * dx + (item.y - y1) * dy));
            float px = x1 + dx * t - item.x, py = y1 + dy * t - item.y;
            float reach = item.radius * (item.mine ? 0.8f : 1.15f); // generous with fruit, strict with mines
            if (px * px + py * py > reach * reach) continue;
            items.remove(i);
            if (item.mine) {
                hitMine(item);
                return;
            }
            slice(item, dx, dy);
        }
    }

    private void slice(Item item, float dx, float dy) {
        // The cut plane holds the blade's direction and the line of sight; its normal lies in the screen.
        float[] normalScreen = {-dy, dx, 0f};
        float[] normalBody = { // rot^T * normal
                item.rot[0] * normalScreen[0] + item.rot[3] * normalScreen[1],
                item.rot[1] * normalScreen[0] + item.rot[4] * normalScreen[1],
                item.rot[2] * normalScreen[0] + item.rot[5] * normalScreen[1]};
        for (int side = -1; side <= 1; side += 2) {
            Piece piece = new Piece();
            piece.solid = item.solid.half(normalBody, side);
            piece.x = item.x;
            piece.y = item.y;
            piece.radius = item.radius;
            float apart = unit * 0.38f;
            piece.vx = item.vx * 0.5f + side * normalScreen[0] * apart + dx * unit * 0.12f;
            piece.vy = item.vy * 0.5f + side * normalScreen[1] * apart + dy * unit * 0.12f - unit * 0.1f;
            System.arraycopy(item.rot, 0, piece.rot, 0, 9);
            // Each half tumbles away from the cut.
            piece.axis[0] = dx;
            piece.axis[1] = dy;
            piece.axis[2] = 0f;
            piece.spin = side * (2.5f + random.nextFloat() * 2f);
            pieces.add(piece);
        }
        for (int i = 0; i < 7; i++) {
            Drop drop = new Drop();
            drop.x = item.x;
            drop.y = item.y;
            double angle = random.nextDouble() * Math.PI * 2;
            float speed = unit * (0.25f + random.nextFloat() * 0.5f);
            drop.vx = (float) Math.cos(angle) * speed;
            drop.vy = (float) Math.sin(angle) * speed - unit * 0.15f;
            drops.add(drop);
        }
        slashX1 = item.x - dx * item.radius * 1.7f;
        slashY1 = item.y - dy * item.radius * 1.7f;
        slashX2 = item.x + dx * item.radius * 1.7f;
        slashY2 = item.y + dy * item.radius * 1.7f;
        slashShow = 0.12f;

        if (item.floating) {
            if (phase == Phase.TITLE || phase == Phase.OVER) start();
            return;
        }
        // Several fruit in one stroke score extra.
        combo = sinceSlice < 0.4f ? combo + 1 : 1;
        sinceSlice = 0f;
        score += combo;
        if (combo >= 2) {
            comboShow = 0.9f;
            comboX = item.x;
            comboY = item.y;
        }
    }

    private void hitMine(Item mine) {
        flash = 0.35f;
        for (int i = 0; i < 14; i++) {
            Drop drop = new Drop();
            drop.x = mine.x;
            drop.y = mine.y;
            double angle = random.nextDouble() * Math.PI * 2;
            float speed = unit * (0.5f + random.nextFloat() * 0.8f);
            drop.vx = (float) Math.cos(angle) * speed;
            drop.vy = (float) Math.sin(angle) * speed;
            drops.add(drop);
        }
        items.clear(); // the blast clears the air, so it never costs more than one life
        spawnIn = 1.2f;
        loseLife();
    }

    private void loseLife() {
        lives--;
        if (lives <= 0) gameOver();
    }

    // ----------------------------------------------------------------- items

    private Item newItem(Solid solid, boolean mine) {
        Item item = new Item();
        item.solid = solid;
        item.mine = mine;
        float[] axis = {random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f};
        Mat.normalize(axis, item.axis);
        item.spin = 1.2f + random.nextFloat() * 2.2f;
        Mat.rotate(item.rot, item.axis, random.nextFloat() * 6f);
        return item;
    }

    private float gravity() {
        return height * 0.95f;
    }

    /** Toss one up from below the bottom edge so that it peaks somewhere in the upper half. */
    private void toss(boolean mine) {
        Solid solid = mine ? Solid.MINE_SHAPE : Solid.FRUIT[random.nextInt(Solid.FRUIT.length)];
        Item item = newItem(solid, mine);
        float size = solid.kind == Solid.MELON ? 0.12f : solid.kind == Solid.PLUM ? 0.095f : 0.105f;
        item.radius = unit * size;
        item.x = width * (0.18f + random.nextFloat() * 0.64f);
        item.y = height + item.radius;
        float peak = height * (0.52f + random.nextFloat() * 0.3f); // how far up from the bottom
        item.vy = -(float) Math.sqrt(2f * gravity() * peak);
        // Drift towards the middle so it stays on screen.
        item.vx = (width / 2f - item.x) * (0.25f + random.nextFloat() * 0.5f);
        items.add(item);
    }

    private void spawn() {
        // It starts gently: one fruit at a time, no mines. Then pairs and triples, faster, with mines.
        float level = Math.min(1f, playTime / 75f);
        int count = 1;
        if (random.nextFloat() < 0.15f + 0.5f * level) count++;
        if (random.nextFloat() < 0.35f * level) count++;
        for (int i = 0; i < count; i++) toss(false);
        if (playTime > 12f && random.nextFloat() < 0.1f + 0.14f * level) toss(true);
        spawnIn = 2.3f - 1.1f * level + random.nextFloat() * 0.5f;
    }

    // ------------------------------------------------------------------ step

    void step(float dt) {
        sinceFinger += dt;
        sinceSlice += dt;
        comboShow = Math.max(0f, comboShow - dt);
        flash = Math.max(0f, flash - dt);
        slashShow = Math.max(0f, slashShow - dt);
        if (sinceFinger > 0.3f) fingerVisible = false;
        moveBlade(dt);
        int drop = 0;
        for (int i = 0; i < trailCount; i++) {
            trailAge[i] += dt;
            if (trailAge[i] > TRAIL_SECONDS) drop = i + 1;
        }
        if (drop > 0) {
            int keep = trailCount - drop;
            System.arraycopy(trailX, drop, trailX, 0, keep);
            System.arraycopy(trailY, drop, trailY, 0, keep);
            System.arraycopy(trailAge, drop, trailAge, 0, keep);
            trailCount = keep;
        }

        if (calibrating()) {
            stepCalibration(dt);
            return;
        }

        float g = gravity();
        for (int i = items.size() - 1; i >= 0; i--) {
            Item item = items.get(i);
            Mat.rotate(item.rot, item.axis, item.spin * dt);
            if (item.floating) continue;
            item.vy += g * dt;
            item.x += item.vx * dt;
            item.y += item.vy * dt;
            if (item.vy > 0f && item.y - item.radius > height) {
                items.remove(i);
                if (!item.mine && phase == Phase.PLAYING) loseLife(); // a fruit got away
            }
        }
        for (int i = pieces.size() - 1; i >= 0; i--) {
            Piece piece = pieces.get(i);
            piece.age += dt;
            piece.vy += g * dt;
            piece.x += piece.vx * dt;
            piece.y += piece.vy * dt;
            Mat.rotate(piece.rot, piece.axis, piece.spin * dt);
            if (piece.y - piece.radius * 1.4f > height || piece.age > 3f) pieces.remove(i);
        }
        for (int i = drops.size() - 1; i >= 0; i--) {
            Drop d = drops.get(i);
            d.age += dt;
            d.vy += g * dt;
            d.x += d.vx * dt;
            d.y += d.vy * dt;
            if (d.age > 0.6f) drops.remove(i);
        }

        if (phase == Phase.PLAYING) {
            playTime += dt;
            spawnIn -= dt;
            if (spawnIn <= 0f) spawn();
        } else if (phase == Phase.OVER) {
            overTime += dt;
            // After a moment, hang a fruit to cut for another go.
            if (overTime > 1.2f && items.isEmpty()) hang();
        } else if (phase == Phase.TITLE && items.isEmpty() && pieces.isEmpty()) {
            hang();
        }
    }

    /** The fingertip has to rest on the cross for a moment; then that pairing is recorded. */
    private void stepCalibration(float dt) {
        if (!fingerVisible) {
            dwell = dwellTime = 0f;
            return;
        }
        float moved = (float) Math.hypot(camX - dwellX, camY - dwellY);
        if (dwellTime == 0f || moved > DWELL_STILL) {
            dwellX = camX;
            dwellY = camY;
            dwellTime = 1e-4f;
        } else {
            dwellTime += dt;
        }
        dwell = Math.min(1f, dwellTime / DWELL_SECONDS);
        if (dwell < 1f) return;

        dwell = dwellTime = 0f;
        if (phase == Phase.CAL_FIRST) {
            firstCamX = dwellX;
            firstCamY = dwellY;
            phase = Phase.CAL_SECOND;
            calNote = "";
            return;
        }
        float dxCam = dwellX - firstCamX, dyCam = dwellY - firstCamY;
        // The second cross is right of and below the first; the finger must have gone that way too.
        if (dxCam < 0.02f || dyCam < 0.02f) {
            calNote = "COULD NOT TELL THE TWO APART. AGAIN.";
            phase = Phase.CAL_FIRST;
            return;
        }
        float nax = (TARGETS[1][0] - TARGETS[0][0]) / dxCam, nay = (TARGETS[1][1] - TARGETS[0][1]) / dyCam;
        setCalibration(nax, TARGETS[0][0] - nax * firstCamX, nay, TARGETS[0][1] - nay * firstCamY);
        justCalibrated = true;
        trailCount = 0;
        fingerVisible = false;
        bladeVisible = false;
        sinceFinger = 10f;
        toTitle();
    }

    /** Set when a set-up has just finished; the view saves the mapping and clears this. */
    boolean justCalibrated;

    /** Forget the set-up and go back to the built-in mapping. */
    void resetCalibration() {
        calibrated = false;
        resetMapping();
    }
}
