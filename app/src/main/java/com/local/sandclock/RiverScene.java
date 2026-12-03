package com.local.sandclock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The firefly river as pixels (plain Java, no Android, so it can be tested on a desktop): drifting
 * down a river at night in a small boat, trees on both banks, fireflies in the trees.
 *
 * The day is the journey: a jungle stream in the hills after midnight, kampungs by late morning,
 * the berembang and nipah of the tidal river (where the fireflies of Kuala Selangor live) through
 * the afternoon and evening, the sea at midnight. Fireflies grow in number all the way. Before
 * midnight they leave the trees and rise to become stars. A bright wandering firefly is the
 * seconds hand: it crosses each minute, and at :00 its flash runs down both banks.
 *
 * Flashing: every tree keeps its own beat and is pulled towards the others (coupled oscillators),
 * so the banks drift into step by themselves; rain breaks them up and they find it again. Real
 * Pteroptyx flash faster; slowed here to be restful. A flash lasts about a third of a second.
 *
 * Where everything is follows from the time of day alone, so a restart shows the same place.
 *
 * Power: sky and stars are composed once a minute; trees are ready-made shapes, only scaled; what
 * is outside the screen is skipped; and only the 16 x 16 tiles that really changed are uploaded.
 */
final class RiverScene {
    static final int DAY_MS = 86_400_000;
    static final long DEMO_MS = 100_000;
    static final int QUICK_MS = 7000, WAKE_MS = 5000;

    private static final int TS = 16;
    private static final float TAU = (float) (2 * Math.PI);
    private static final float CAM = 1.15f;          // eye height over the water (metres, as all sizes)
    private static final float GAP = 2.6f;           // between trees along a bank
    private static final float FAR = 62f, NEAR = 2.2f;
    private static final float BEAT_S = 1.7f;
    static final float[] SPEED = {0f, 0.3f, 0.55f}; // by Prefs.riverDrift

    final int cols, rows, day;
    final int[] px, textPx;
    private final int[] shown, base;
    private final Prefs prefs;
    private final Random rnd;
    private int rs = 0x1F123BB5;
    private final int hor;                           // the horizon's row
    private final float focal, mid;

    private final int tc, tr;
    final int[] dirty;
    int nDirty;
    boolean fullDirty = true;

    // ---- text ----
    private List<ClockText.Slot> slots = new ArrayList<>();
    private final byte[] text;                       // 1 wall, 2 inside
    private final byte[] halo;                       // 1 close to a letter: kept dark
    private final float[] fill;
    private final int[] fresh;                       // order in which a new letter's cells light (0 = lit)
    private int[] textCells = new int[0], haloCells = new int[0];
    private final Map<String, Long> born = new HashMap<>();
    private String shownKey = "";
    private long revealAt = -1;
    boolean textChanged = true;

    // ---- the river ----
    private float cam, dayPos, width, biome;         // how far along; 0..1 of the day; half width
    private final int[] bankL, bankR;                // per row below the horizon
    private long lastT = -1, lastWall;
    private int lastMinute = -1, colorKey = Integer.MIN_VALUE;
    private float dayLight, stormDark;
    private boolean raining;
    private final int[] storm;
    private float lit = 1f;                          // trees woken so far when starting, as depth

    // ---- the beat of every tree ----
    private static final int RING = 64;
    private final float[][] phase = new float[2][RING], pace = new float[2][RING];
    private final int[][] owner = new int[2][RING];

    // ---- things that come and go ----
    private static final int OTTERS = 0, CROC = 1, BOAT = 2, FISH = 3, BATS = 4, STAR = 5;
    private static final class Thing {
        int kind, dir, n;
        float x, z, age, life, seed;
        float[] ox, oz;
    }
    private final List<Thing> things = new ArrayList<>();
    private long nextThingAt, nextFishAt, nextStarAt;
    private static final int MAX_P = 160;
    private final float[] pX = new float[MAX_P], pY = new float[MAX_P], pTx = new float[MAX_P], pTy = new float[MAX_P],
            pAge = new float[MAX_P], pLife = new float[MAX_P];
    private int nP;
    private static final int DRIFTERS = 9;

    // ---- start and end of the day ----
    private long wakeStart = -1, quickStart = -1, demoStart = -1;
    private float rise = -1;                         // 0..1 through the rising, -1 otherwise
    private boolean risen, riseCounted;
    private int starStep = -1;

    private Stats stats;
    private boolean recording;
    private float countedCam = -1;
    private long noteStart = -1;
    private static final int NOTE_MS = 45_000, NOTE_OUT = 6_000;    // the last NOTE_OUT ms: back to the trees
    // The stats line, written by fireflies: one to each font cell, from a tree and back to one.
    private float[] nSx = new float[0], nSy = new float[0], nTx = new float[0], nTy = new float[0],
            nEx = new float[0], nEy = new float[0], nGo = new float[0], nDur = new float[0], nOut = new float[0], nPh = new float[0];
    private int nNote, noteScale = 1;
    private long noteIn;                             // ms after the start when the last one has landed
    private boolean noteMoving;
    private boolean hasLamp, hasCat, hasEgrets, hasLotus;
    private int[] moonCells = new int[0], moonColors = new int[0];
    private int nMoon;

    RiverScene(int cols, int rows, int day, Prefs prefs) {
        this.cols = cols;
        this.rows = rows;
        this.day = day;
        this.prefs = prefs;
        int n = cols * rows;
        px = new int[n];
        shown = new int[n];
        base = new int[n];
        textPx = new int[n];
        text = new byte[n];
        halo = new byte[n];
        fill = new float[n];
        fresh = new int[n];
        hor = Math.round(rows * 0.63f);
        focal = cols * 0.5f;
        mid = cols / 2f;
        bankL = new int[rows];
        bankR = new int[rows];
        tc = (cols + TS - 1) / TS;
        tr = (rows + TS - 1) / TS;
        dirty = new int[4 * tc * tr];
        rnd = new Random(day * 31L + System.nanoTime());
        storm = KampungScene.stormFor(day);
        for (int[] o : owner) Arrays.fill(o, Integer.MIN_VALUE);
    }

    void setStats(Stats s, boolean record) {
        stats = s;
        recording = record && s != null;
    }

    // =====================================================================================
    // Helpers
    // =====================================================================================

    private static int hash(int i) {
        int h = i * 0x9E3779B1;
        h ^= h >>> 15;
        h *= 0x85EBCA6B;
        h ^= h >>> 13;
        h *= 0xC2B2AE35;
        return (h ^ (h >>> 16)) & 0x7FFFFFFF;
    }

    private static float h01(int i) { return (hash(i) & 0xFFFFF) / (float) 0x100000; }

    private float rf() {
        rs ^= rs << 13; rs ^= rs >>> 17; rs ^= rs << 5;
        return (rs >>> 8) / 16777216f;
    }

    private static int clampI(int v, int lo, int hi) { return v < lo ? lo : v > hi ? hi : v; }
    private static float clamp01(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }

    private static int mix(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private static int minuteOfDay(Calendar c) { return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE); }

    private void dot(int x, int y, int argb) {
        if (x >= 0 && y >= 0 && x < cols && y < rows) px[y * cols + x] = argb;
    }

    /** Adds light to a cell. */
    private void glow(int x, int y, int argb) {
        if (x < 0 || y < 0 || x >= cols || y >= rows) return;
        int i = y * cols + x, b = px[i];
        px[i] = 0xFF000000 | Math.min(255, ((b >> 16) & 255) + ((argb >> 16) & 255)) << 16
                | Math.min(255, ((b >> 8) & 255) + ((argb >> 8) & 255)) << 8 | Math.min(255, (b & 255) + (argb & 255));
    }

    private void box(int x, int y, int w, int h, int argb) {
        int x1 = Math.min(cols, x + w), y1 = Math.min(rows, y + h);
        for (int b = Math.max(0, y); b < y1; b++) for (int a = Math.max(0, x); a < x1; a++) px[b * cols + a] = argb;
    }

    /** The river's middle, winding. */
    private static float bend(float z) {
        return (float) (3.0 * Math.sin(z / 21) + 1.6 * Math.sin(z / 9.7 + 1));
    }

    /** Sideways place of the river's middle `z` ahead, as seen looking along the boat. */
    private float centre(float z) {
        float slope = bend(cam + 3) - bend(cam);
        return bend(cam + z) - bend(cam) - slope / 3 * Math.min(z, 25) * 0.75f;
    }

    private int sx(float x, float z) { return Math.round(mid + x * focal / z); }
    private int sy(float h, float z) { return Math.round(hor - (h - CAM) * focal / z); }

    /** How far down the river a place is: 0 hills .. 1 the sea. */
    private float placeAt(float worldZ) {
        float per = SPEED[Math.max(1, prefs.riverDrift)] * 86400f;
        return clamp01(worldZ / per);
    }

    private static float widthAt(float p) {
        if (p < 0.3f) return 3.0f + p;
        if (p < 0.5f) return 3.3f + (p - 0.3f) * 5;
        if (p < 0.94f) return 4.3f + (p - 0.5f) * 1.6f;
        return 5f + (p - 0.94f) / 0.06f * 3.5f;
    }

    // =====================================================================================
    // Shapes (made once, scaled when drawn)
    // =====================================================================================

    private static final int JUNGLE = 0, PALM = 1, BEREMBANG = 2, NIPAH = 3, BUSH = 4, KINDS = 5, VARS = 3;
    private static final float[] TREE_H = {9.5f, 8f, 6f, 4.2f, 1.9f}, TREE_W = {5.2f, 5f, 6.4f, 4.6f, 3.4f};

    /** Leaf shades 2..4 and trunk 1 on a small grid; spots are where fireflies can sit. */
    private static final class Shape {
        final int w, h;
        final byte[] m;
        int[] spots = new int[0];
        byte[] fine;                 // three times finer, with leafy edges, for close up
        Shape(int w, int h) { this.w = w; this.h = h; m = new byte[w * h]; }
        void set(int x, int y, int v) { if (x >= 0 && y >= 0 && x < w && y < h) m[y * w + x] = (byte) v; }
        void blob(float cx, float cy, float rx, float ry, Random r) {
            for (int y = (int) (cy - ry) - 1; y <= cy + ry + 1; y++) for (int x = (int) (cx - rx) - 1; x <= cx + rx + 1; x++) {
                float dx = (x - cx) / rx, dy = (y - cy) / ry, d = dx * dx + dy * dy + (r.nextFloat() - 0.5f) * 0.45f;
                if (d > 1) continue;
                float top = -dy * 0.6f - dx * 0.15f + (r.nextFloat() - 0.5f) * 0.7f;
                set(x, y, top > 0.35f ? 4 : top > -0.15f ? 3 : 2);
            }
        }
        void line(float x0, float y0, float x1, float y1, int v, int thick) {
            int n = (int) Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)) + 1;
            for (int k = 0; k <= n; k++) for (int a = 0; a < thick; a++) {
                set(Math.round(x0 + (x1 - x0) * k / n) + a - thick / 2, Math.round(y0 + (y1 - y0) * k / n), v);
            }
        }
        void frond(float x, float y, double a, float len, float droop, int v) {
            float px = x, py = y;
            for (int k = 1; k <= len; k++) {
                float f = k / len;
                float nx = (float) (x + Math.cos(a) * k), ny = (float) (y + Math.sin(a) * k + droop * f * f);
                set(Math.round(nx), Math.round(ny), v);
                if (k > 2 && k < len - 1) { set(Math.round(nx), Math.round(ny) + 1, 2); if (k % 2 == 0) set(Math.round(nx), Math.round(ny) + 2, v - 1); }
                px = nx; py = ny;
            }
        }
        Shape done(Random r, int want) {
            List<Integer> leaf = new ArrayList<>();
            for (int i = 0; i < m.length; i++) if (m[i] > 1) leaf.add(i);
            java.util.Collections.shuffle(leaf, r);
            spots = new int[Math.min(want, leaf.size())];
            for (int k = 0; k < spots.length; k++) spots[k] = leaf.get(k);
            fine = new byte[m.length * 9];
            for (int y = 0; y < h * 3; y++) for (int x = 0; x < w * 3; x++) {
                int a = clampI((int) ((x + 0.5f) / 3 + (r.nextFloat() - 0.5f) * 1.5f), 0, w - 1), b = clampI((int) ((y + 0.5f) / 3 + (r.nextFloat() - 0.5f) * 1.5f), 0, h - 1);
                int v = m[b * w + a];
                if (v == 1 || m[y / 3 * w + x / 3] == 1) v = m[y / 3 * w + x / 3]; // trunks stay smooth
                fine[y * w * 3 + x] = (byte) v;
            }
            return this;
        }
    }

    private static final Shape[][] SHAPES = shapes();

    private static Shape[][] shapes() {
        Random r = new Random(71);
        Shape[][] out = new Shape[KINDS][VARS];
        for (int v = 0; v < VARS; v++) {
            Shape s = new Shape(52, 95); // tall rainforest tree, crown on top
            float tx = 26 + r.nextInt(5) - 2;
            s.line(tx, 94, tx + r.nextInt(5) - 2, 30, 1, 3);
            s.line(tx - 3, 94, tx, 86, 1, 2); s.line(tx + 4, 94, tx, 86, 1, 2);
            for (int k = 0; k < 11; k++) s.blob(11 + r.nextInt(30), 8 + r.nextInt(28), 7 + r.nextInt(5), 5 + r.nextInt(4), r);
            for (int k = 0; k < 4; k++) s.blob(tx + r.nextInt(19) - 9, 42 + r.nextInt(30), 5 + r.nextInt(3), 3 + r.nextInt(3), r);
            out[JUNGLE][v] = s.done(r, 60);

            s = new Shape(56, 90); // coconut palm
            float bx = 24 + r.nextInt(8), lean = (v - 1) * 9, hx = bx + lean;
            for (int y = 89; y > 20; y--) {
                float f = (89 - y) / 69f;
                int x = Math.round(bx + lean * f * f);
                s.set(x, y, 1); s.set(x + 1, y, 1);
            }
            for (int k = 0; k < 11; k++) s.frond(hx, 20, -Math.PI * (0.02 + 0.96 * k / 10), 20 + r.nextInt(5), 14 + r.nextInt(8), 3 + k % 2);
            for (int k = 0; k < 4; k++) s.set(Math.round(hx) - 2 + k, 22, 1);
            out[PALM][v] = s.done(r, 40);

            s = new Shape(68, 64); // berembang: wide, rounded, drooping to the water
            for (int k = 0; k < 5; k++) s.line(34 + (k - 2) * 2, 63, 14 + k * 10, 26, 1, 2);
            for (int k = 0; k < 20; k++) {
                double a = Math.PI * k / 19;
                s.blob((float) (34 - Math.cos(a) * (14 + r.nextInt(12))), (float) (34 - Math.sin(a) * (8 + r.nextInt(16))), 8 + r.nextInt(4), 6 + r.nextInt(4), r);
            }
            for (int k = 0; k < 26; k++) { // hanging twigs
                int x = 5 + r.nextInt(58), y = 32 + r.nextInt(12), l = 4 + r.nextInt(11);
                for (int j = 0; j < l; j++) s.set(x, y + j, 2 + (j + k) % 3 / 2);
            }
            out[BEREMBANG][v] = s.done(r, 130);

            s = new Shape(56, 50); // nipah: a fan of fronds from the mud
            for (int k = 0; k < 15; k++) s.frond(28 + r.nextInt(7) - 3, 48, -Math.PI * (0.1 + 0.8 * k / 14), 30 + r.nextInt(14), 6 + r.nextInt(12), 3 + (k + v) % 2);
            out[NIPAH][v] = s.done(r, 40);

            s = new Shape(44, 24);
            for (int k = 0; k < 9; k++) s.blob(6 + r.nextInt(32), 12 + r.nextInt(8), 6 + r.nextInt(4), 4 + r.nextInt(4), r);
            for (int x = 2; x < 42; x++) for (int y = 18 + r.nextInt(3); y < 24; y++) s.set(x, y, 2);
            out[BUSH][v] = s.done(r, 10);
        }
        return out;
    }

    // =====================================================================================
    // Colours
    // =====================================================================================

    private static final int DEPTHS = 12, GLOWS = 16;
    private final int[][] leaf = new int[DEPTHS][5];     // by depth, then shade
    private final int[] flyCol = new int[GLOWS], haloCol = new int[GLOWS], waterFly = new int[GLOWS];
    private final int[] bank = new int[4];
    private int cText, cInner, cWater, cGlint0, cGlint1, cLamp, cStar0, cStar1, cWood0, cWood1, cWood2;

    private boolean updateColors() {
        int key = prefs.style * 1000 + prefs.theme * 100 + prefs.brightness * 10000 + Math.round(prefs.warmth * 20)
                + Math.round(dayLight * 8) * 100000 + Math.round(stormDark * 4) * 10000000;
        if (key == colorKey) return false;
        colorKey = key;
        float lum = prefs.style == 0 ? 0.75f : prefs.style == 1 ? 1f : 1.5f;
        lum *= 1 - 0.3f * stormDark;
        for (int d = 0; d < DEPTHS; d++) {
            float f = d / (DEPTHS - 1f);
            // Near trees catch a little of the boat's lamp; far ones sink into the night.
            float l = lum * (1.25f - 0.95f * f);
            leaf[d][0] = 0;
            leaf[d][1] = prefs.color(mix(0x1E1811, 0x0E1012, f) & 0xFFFFFF, l);
            leaf[d][2] = prefs.color(mix(0x0A1409, 0x070E0E, f) & 0xFFFFFF, l);
            leaf[d][3] = prefs.color(mix(0x13260F, 0x0B1818, f) & 0xFFFFFF, l);
            leaf[d][4] = prefs.color(mix(0x20381A, 0x10221F, f) & 0xFFFFFF, l);
        }
        for (int g = 0; g < GLOWS; g++) {
            float f = (g + 1f) / GLOWS;
            flyCol[g] = prefs.color(mix(0x5E7A10, 0xF2FF9A, f) & 0xFFFFFF, 0.25f + 0.75f * f);
            haloCol[g] = prefs.color(0x6E8A18, 0.45f * f);
            waterFly[g] = prefs.color(0x9AB430, 0.42f * f);
        }
        bank[0] = prefs.color(0x0B0D07, lum); bank[1] = prefs.color(0x10130A, lum);
        bank[2] = prefs.color(0x16180D, lum); bank[3] = prefs.color(0x0C1108, lum);
        cWater = prefs.style == 0 ? 0xFF000000 : prefs.color(prefs.style == 1 ? 0x03070A : 0x081420, 1f);
        cGlint0 = prefs.color(0x0C1A20, lum); cGlint1 = prefs.color(0x16303A, lum);
        // The default theme's letters are firefly yellow-green; the others keep their own colour.
        cText = prefs.theme == 0 ? prefs.color(0xC2D86A, 1f) : prefs.textColor(1f);
        cInner = prefs.theme == 0 ? prefs.color(0x8A9A28, 1f) : prefs.textColor(0.6f);
        cLamp = prefs.color(0xFFC870, 1f);
        cStar0 = prefs.color(0x50586A, 1f); cStar1 = prefs.color(0xA8B0C0, 1f);
        cWood0 = prefs.color(0x2A1C10, 1f); cWood1 = prefs.color(0x48321E, 1f); cWood2 = prefs.color(0x64482C, 1f);
        fillTextPx();
        return true;
    }

    private void fillTextPx() {
        Arrays.fill(textPx, 0);
        for (int i : textCells) if (text[i] == 1) textPx[i] = cText;
        textChanged = true;
    }

    // =====================================================================================
    // The sky (once a minute)
    // =====================================================================================

    private void composeSky(Calendar c) {
        int skyRgb = prefs.style == 0 ? 0xFF000000 : prefs.color(prefs.style == 1 ? 0x03060C : 0x081022, 1f);
        Arrays.fill(base, 0, hor * cols, skyRgb);
        Arrays.fill(base, hor * cols, base.length, cWater);
        // A little of the real day lingers at the horizon: dusk colours, never bright.
        int[] st = SunMoon.times(prefs, c);
        int m = minuteOfDay(c);
        float dusk = Math.max(clamp01(1 - Math.abs(m - st[1]) / 50f), clamp01(1 - Math.abs(m - st[0]) / 50f));
        int glowRgb = mix(mix(0x060B12, 0x12262E, dayLight), 0x5A2A1C, dusk * 0.8f) & 0xFFFFFF;
        int band = Math.round(rows * 0.17f);
        for (int y = hor - band; y < hor; y++) {
            float f = (y - (hor - band)) / (float) band;
            int col = prefs.color(glowRgb, f * f * (prefs.style == 0 ? 0.85f : 1f) * (1 - 0.5f * stormDark));
            for (int x = 0; x < cols; x++) {
                int i = y * cols + x;
                if ((hash(i) & 255) < 40 + 215 * f) base[i] = mix(skyRgb, col, 0.35f + 0.65f * f);
            }
        }
        // Stars, and the fireflies that have risen among them, in a band like the Milky Way.
        int n = (int) ((70 + 60 * (1 - dayLight)) * (1 - stormDark));
        for (int k = 0; k < n; k++) star(hash(k * 3 + day) % cols, hash(k * 3 + 1 + day) % Math.max(1, hor - 14), hash(k) % 5 == 0 ? cStar1 : cStar0);
        if (rise >= 0) {
            int count = (int) (900 * clamp01((rise - 0.15f) / 0.65f) * clamp01((1 - rise) / 0.07f));
            for (int k = 0; k < count; k++) {
                int[] p = milky(k);
                star(p[0], p[1], k % 3 == 0 ? flyCol[9] : k % 3 == 1 ? cStar0 : flyCol[5]);
            }
        }
        if (width > 5.2f) for (int k = 0; k < 6; k++) {   // fishing boats out at sea
            int x = hash(k * 97 + day) % cols;
            base[(hor - 1) * cols + x] = cLamp;
            if (k % 2 == 0) base[(hor + 2) * cols + x] = mix(cWater, cLamp, 0.3f);
        }
        nMoon = 0;
        if (!SunMoon.isDay(prefs, c) && stormDark < 0.5f) {
            int max = SunMoon.maxCells(rows);
            if (moonCells.length < max) { moonCells = new int[max]; moonColors = new int[max]; }
            nMoon = SunMoon.draw(prefs, c, cols, rows, hor - 6, Math.round(rows * 0.07f), moonCells, moonColors);
            for (int k = 0; k < nMoon; k++) {
                int i = moonCells[k], x = i % cols, y = i / cols;
                base[i] = mix(0xFF000000, moonColors[k], 0.8f);
                // Its reflection, broken by the water.
                int ry = hor + (hor - y) * (rows - hor) / hor;
                if (width > 5.2f && ry > hor && ry < rows && ry % 2 == 0) base[ry * cols + clampI(x + hash(ry) % 5 - 2, 0, cols - 1)] = mix(cWater, moonColors[k], 0.3f);
            }
        }
    }

    private void star(int x, int y, int argb) {
        if (x >= 0 && x < cols && y >= 0 && y < hor) base[y * cols + x] = argb;
    }

    private final int[] mw = new int[2];

    private int[] milky(int k) {
        float u = h01(k * 5 + 11), v = h01(k * 5 + 12) + h01(k * 5 + 13) - 1;
        mw[0] = (int) (u * cols);
        mw[1] = Math.round(rows * (0.40f - 0.3f * u) + v * rows * 0.15f);
        mw[1] = clampI(mw[1], 1, hor - 10);
        return mw;
    }

    // =====================================================================================
    // Water and banks
    // =====================================================================================

    private static final byte[] SPECK = new byte[1024];   // ready-made speckle for the mud
    static { for (int k = 0; k < SPECK.length; k++) SPECK[k] = (byte) (hash(k) & 3); }

    private void drawGround(long t) {
        System.arraycopy(base, 0, px, 0, px.length);
        float wob = (t % 100_000) / 1000f;
        for (int y = hor; y < rows; y++) {
            float z = CAM * focal / (y - hor + 0.7f);
            float mx = centre(z);
            int l = Math.round(mid + (mx - width) * focal / z), r = Math.round(mid + (mx + width) * focal / z);
            // The bank's edge wanders a little, in step with the world going by.
            int zi = (int) Math.floor((cam + z) * 1.6f);
            l += Math.round((h01(zi) - 0.5f) * focal / z * 0.5f);
            r += Math.round((h01(zi + 7777) - 0.5f) * focal / z * 0.5f);
            if (z > FAR && width > 5.2f) { l = -1; r = cols; }   // open water at the river's mouth
            bankL[y] = l; bankR[y] = r;
            int row = y * cols;
            float zz = z / 40;
            for (int x = 0; x < Math.min(cols, l); x++) px[row + x] = bank[SPECK[((int) ((x - l) * zz) * 31 + zi) & 1023]];
            for (int x = Math.max(0, r); x < cols; x++) px[row + x] = bank[SPECK[((int) ((x - r) * zz) * 31 + zi + 5) & 1023]];
            // Ripples: short glints fixed to the moving water.
            int zf = (int) Math.floor((cam + z) * 11);
            if (l < r) for (int k = 0; k < 3; k++) {
                int h = hash(zf * 13 + k);
                if ((h & 15) > 2) continue;
                float wx = (h >> 4) % 1000 / 1000f * 2 - 1;
                int gx = Math.round(mid + (mx + wx * width * 0.95f + 0.25f * (float) Math.sin(wob + h)) * focal / z);
                int len = Math.max(1, Math.round(focal / z * (0.08f + 0.14f * h01(h))));
                for (int a = 0; a < len; a++) if (gx + a > l && gx + a < r) dot(gx + a, y, k == 0 ? cGlint1 : cGlint0);
            }
        }
    }

    private boolean onWater(int x, int y) {
        return y > hor && y < rows && x >= 0 && x < cols && x > bankL[y] && x < bankR[y];
    }

    // =====================================================================================
    // Trees, houses, bridges and the fireflies
    // =====================================================================================

    private int kindAt(int k, int side, float place) {
        float r = h01(k * 17 + side * 5 + 3);
        // Places blend into one another.
        float p = place + (h01(k * 17 + side * 5 + 9) - 0.5f) * 0.1f;
        if (p < 0.3f) return r < 0.72f ? JUNGLE : r < 0.9f ? BUSH : PALM;
        if (p < 0.52f) return r < 0.5f ? PALM : r < 0.72f ? BEREMBANG : r < 0.85f ? JUNGLE : BUSH;
        if (p < 0.95f) return r < 0.66f ? BEREMBANG : r < 0.92f ? NIPAH : PALM;
        return r < 0.5f ? BEREMBANG : r < 0.8f ? NIPAH : BUSH;
    }

    private boolean houseAt(int k, int side, float place) {
        return place > 0.27f && place < 0.56f && hash(k * 29 + side) % 9 == 0;
    }

    /** keep < 64: thinned out, as it slips past the boat. */
    private void drawShape(Shape s, int x0, int x1, int y0, int y1, boolean flip, int[] shade, int keep) {
        int w = x1 - x0, h = y1 - y0;
        if (w < 1 || h < 1) return;
        int ca = Math.max(0, x0), cb = Math.min(cols, x1), ya = Math.max(0, y0), ye = Math.min(rows, y1);
        if (ca >= cb || ya >= ye) return;
        boolean fine = w > s.w * 3 / 2;
        byte[] m = fine ? s.fine : s.m;
        int sw = fine ? s.w * 3 : s.w, sh = fine ? s.h * 3 : s.h;
        int stepX = (sw << 16) / w, startX = (ca - x0) * stepX;
        if (flip) { startX = (sw << 16) - 1 - startX; stepX = -stepX; }
        for (int y = ya; y < ye; y++) {
            int my = (y - y0) * sh / h * sw, fx = startX;
            for (int i = y * cols + ca, e = y * cols + cb; i < e; i++, fx += stepX) {
                int v = m[my + (fx >> 16)];
                if (v != 0 && (keep >= 64 || (hash(i) & 63) < keep)) px[i] = shade[v];
            }
        }
    }

    private int fade(float z) { return clampI((int) (z / 38f * DEPTHS), 0, DEPTHS - 1); }

    private void drawBanks(long t, boolean animate) {
        int near = (int) Math.ceil((cam + NEAR) / GAP), far = (int) Math.floor((cam + FAR) / GAP);
        float was = FAR + 1;
        for (int k = far; k >= near; k--) {
            float zk = k * GAP - cam;
            drawThings(was, zk, t);
            was = zk;
            for (int side = 0; side < 2; side++) {
                int dir = side == 0 ? -1 : 1;
                float place = placeAt(k * GAP);
                if (demoStart >= 0) place = Math.max(place, biome);
                // Thinner woods towards the sea.
                if (place > 0.95f && h01(k * 3 + side) < (place - 0.95f) * 6) continue;
                // A taller tree or two behind, then the undergrowth, then the bank's own tree.
                if (k % 2 == side && zk < 45) {
                    int v = hash(k * 7 + side) % VARS;
                    tree(place < 0.35f || hash(k * 11 + side) % 3 == 0 ? JUNGLE : PALM, v, dir, zk + 1.3f, 3.6f + 2 * h01(k * 5 + side), 0.8f + 0.3f * h01(k * 9 + side), -1, side, t);
                }
                float z = zk + (h01(k * 23 + side) - 0.5f) * 1.2f;
                if (z < NEAR) continue;
                if (houseAt(k, side, place)) { house(dir, z, t, k); continue; }
                tree(BUSH, hash(k + side * 3) % VARS, dir, z + 0.3f, 1.1f + h01(k * 41 + side), 0.9f + 0.5f * h01(k * 43 + side), -1, side, t);
                int kind = kindAt(k, side, place);
                tree(kind, hash(k * 19 + side) % VARS, dir, z, 0.8f + 1.2f * h01(k * 31 + side) + (kind == JUNGLE ? 0.8f : 0), 0.85f + 0.35f * h01(k * 37 + side), k, side, t);
                if (hasEgrets && place > 0.4f && hash(k * 47 + side) % 7 == 0 && z > 4) egret(dir, z, k);
                if (hasLotus && hash(k * 53 + side) % 4 == 0) lotus(dir, z, k);
                if (place < 0.3f && hash(k * 59 + side) % 4 == 0) rock(dir, z, k, t);
                if (hash(k * 61 + side) % 13 == 0) eyes(dir, z, k, t);
                lamps(dir, z, k, t);
            }
            float pl = placeAt(k * GAP);
            if (pl > 0.28f && pl < 0.55f && k % 60 == 7 && zk > NEAR) bridge(zk);
        }
        drawThings(was, NEAR, t);
    }

    /** k >= 0: fireflies live in it. */
    private void tree(int kind, int v, int dir, float z, float back, float size, int k, int side, long t) {
        if (z < 3.2f) return;
        Shape s = SHAPES[kind][v];
        float x = centre(z) + dir * (width + back), f = focal / z;
        float wh = TREE_H[kind] * size * f, ww = TREE_W[kind] * size * f;
        int x0 = Math.round(mid + x * f - ww / 2), x1 = x0 + Math.round(ww);
        if (x1 < -2 || x0 > cols + 2) return;
        int y1 = sy(0.1f, z) + 1, y0 = y1 - Math.round(wh);
        boolean flip = (hash(k * 3 + v) & 1) == 0;
        drawShape(s, x0, x1, y0, y1, flip, leaf[fade(z)], z > 4.6f ? 64 : (int) ((z - 3.2f) / 1.4f * 64));
        if (k < 0 || z > lit * FAR) return;
        // How many are out: more through the day, most in the berembang.
        float like = kind == BEREMBANG ? 1f : kind == NIPAH ? 0.5f : 0.45f;
        float many = Math.min(1f, 0.2f + dayPos) * like * (0.4f + 0.6f * h01(k * 67 + side)) * (raining ? 0.35f : 1f);
        int n = Math.min(s.spots.length, Math.round(s.spots.length * many));
        if (z > 22) n = n / 2;
        float ph = phaseOf(k, side);
        for (int j = 0; j < n; j++) {
            int sp = s.spots[j];
            int mx = sp % s.w, my = sp / s.w;
            float own = ph + (h01(sp + k * 7) - 0.5f) * 0.10f;
            own -= (float) Math.floor(own);
            float b = flash(own);
            if (h01(sp * 3 + k) < 0.06f) b = 0.35f + 0.2f * (float) Math.sin(t / 900.0 + sp); // a female: longer, dimmer
            float fx = x0 + ((flip ? s.w - 1 - mx : mx) + 0.5f) * (x1 - x0) / s.w, fy = y0 + (my + 0.5f) * (y1 - y0) / s.h;
            if (rise >= 0) {
                float go = h01(k * 71 + j * 13 + side) * 0.75f, a = (rise - go) / 0.16f;
                if (a >= 1) continue;                  // up among the stars now
                if (a > 0) {
                    int[] m = milky(hash(k * 31 + j) % 900);
                    float e = a * a * (3 - 2 * a);
                    fx += (m[0] - fx) * e + (float) Math.sin(a * 9 + j) * 5 * (1 - e);
                    fy += (m[1] - fy) * e;
                    b = Math.max(b, 0.45f);
                }
            }
            fly(Math.round(fx), Math.round(fy), b, z);
        }
    }

    /** One flash: quick up, about a third of a second in all. */
    private static float flash(float p) {
        if (p < 0.05f) return p / 0.05f;
        if (p > 0.45f) return 0;
        return (float) Math.exp(-(p - 0.05f) * 11);
    }

    private void fly(int x, int y, float b, float z) {
        if (b < 0.07f) return;
        float dim = Math.max(0.4f, 1 - z / 90f);
        int g = clampI((int) (b * dim * GLOWS), 0, GLOWS - 1);
        if (x < 0 || x >= cols || y < 0 || y >= rows) return;
        int c = flyCol[g];
        glow(x, y, c);
        if (z < 11) {
            glow(x + 1, y, c); glow(x, y + 1, c); glow(x + 1, y + 1, c);
            if (g > 4) { int h = haloCol[g]; glow(x - 1, y, h); glow(x + 2, y, h); glow(x, y - 1, h); glow(x + 1, y - 1, h); glow(x, y + 2, h); glow(x + 1, y + 2, h); glow(x - 1, y + 1, h); glow(x + 2, y + 1, h); }
        } else if (z < 24 && g > 6) {
            int h = haloCol[g / 2];
            glow(x - 1, y, h); glow(x + 1, y, h); glow(x, y - 1, h); glow(x, y + 1, h);
        }
        // In the water, upside down and broken.
        int ry = Math.round(2 * hor - y + 2 * CAM * focal / z);
        int rx = x + (hash(ry + (int) (cam * 6)) % 3) - 1;
        if (g > 2 && onWater(rx, ry)) {
            glow(rx, ry, waterFly[g]);
            if (z < 14) glow(rx, ry + 1, waterFly[g / 2]);
        }
    }

    private void house(int dir, float z, long t, int k) {
        float x = centre(z) + dir * (width + 2.1f), f = focal / z;
        int w = Math.round(3.4f * f), h = Math.round(1.7f * f), cx = Math.round(mid + x * f), floor = sy(1.1f, z), ground = sy(0.1f, z);
        if (cx + w < 0 || cx - w > cols || w < 3) return;
        int x0 = cx - w / 2;
        int wall = mix(cWood0, 0xFF000000, 0.25f + z / FAR * 0.5f), roof = mix(cWood1, 0xFF000000, 0.4f + z / FAR * 0.4f);
        for (int p = 0; p < 4; p++) box(x0 + p * (w - 1) / 3, floor, Math.max(1, w / 18), ground - floor, wall); // stilts
        box(x0, floor - h, w, h, wall);
        int rh = Math.max(2, Math.round(1.2f * f));
        for (int a = 0; a < rh; a++) box(x0 - w / 10 + a * w / (2 * rh) , floor - h - a, w + w / 5 - a * w / rh, 1, roof);
        int ww = Math.max(1, w / 7), wy = floor - h * 2 / 3, win = Math.max(1, h / 3);
        for (int p = 0; p < 2; p++) {
            int wx = x0 + w / 5 + p * w * 2 / 5;
            box(wx, wy, ww, win, cLamp);
            for (int r = 0; r < win * 2; r++) {        // the light on the water
                int ry = 2 * hor - wy + Math.round(2 * CAM * f) + r * 2;
                for (int a = 0; a < ww; a++) if (onWater(wx + a, ry)) glow(wx + a + hash(ry + (int) (t / 400)) % 3 - 1, ry, mix(0xFF000000, cLamp, 0.22f));
            }
        }
        // Its little jetty.
        int jx = sx(centre(z) + dir * (width - 0.9f), z), jl = Math.abs(sx(centre(z) + dir * (width + 1f), z) - jx);
        box(dir < 0 ? jx - jl : jx, sy(0.35f, z), jl, Math.max(1, Math.round(0.09f * f)), roof);
        box(jx, sy(0.35f, z), Math.max(1, Math.round(0.08f * f)), Math.round(0.4f * f), roof);
    }

    /** A hanging footbridge, high enough to pass under. */
    private void bridge(float z) {
        float f = focal / z, m = centre(z);
        int l = sx(m - width - 1.2f, z), r = sx(m + width + 1.2f, z), th = Math.max(1, Math.round(0.12f * f));
        int wood = mix(cWood1, 0xFF000000, Math.min(0.7f, z / 40f));
        for (int x = Math.max(0, l); x <= Math.min(cols - 1, r); x++) {
            float u = (x - l) / (float) Math.max(1, r - l), sag = 4 * u * (1 - u);
            int y = sy(4.3f - 0.8f * sag, z), top = sy(5.1f - 0.9f * sag, z);
            for (int a = 0; a < th; a++) dot(x, y + a, wood);
            dot(x, top, wood);
            if ((x - l) % Math.max(3, Math.round(0.7f * f)) == 0) for (int b = top; b < y; b++) dot(x, b, wood);
        }
        for (int p = 0; p < 2; p++) box((p == 0 ? l : r) - th, sy(5.4f, z), th * 2, sy(0, z) - sy(5.4f, z), wood);
        int lx = (l + r) / 2, ly = sy(3.5f, z) + th;
        box(lx, ly, Math.max(1, th), Math.max(1, th), cLamp);
    }

    private void egret(int dir, float z, int k) {
        int x = sx(centre(z) + dir * (width + 0.9f + h01(k) * 0.8f), z), y = sy(2.6f + 2 * h01(k + 5), z);
        int c = mix(0xFF000000, cStar1, clamp01(0.75f - z / 60)), s = z < 14 ? 2 : 1;
        if (z < 5) return;
        box(x, y, s * 3, s * 2, c);
        box(x + (dir < 0 ? s * 2 - 1 : 0), y - s, Math.max(1, s / 2), s, c);
    }

    private void lotus(int dir, float z, int k) {
        if (z > 26) return;
        float f = focal / z;
        for (int j = 0; j < 3; j++) {
            int x = sx(centre(z) + dir * (width - 0.4f - 0.55f * h01(k * 3 + j)), z), y = sy(0, z) + Math.round((h01(k + j) - 0.5f) * f * 0.3f), w = Math.max(2, Math.round(0.3f * f));
            box(x, y, w, Math.max(1, w / 5), leaf[fade(z)][3]);
            if (j == 0) { int p = prefs.color(0xB0506C, 0.8f * clamp01(1.2f - z / 26)); box(x + w / 3, y - Math.max(1, w / 4), Math.max(1, w / 3), Math.max(1, w / 4), p); }
        }
    }

    /** Boulders in the hill stream, with a little white water. */
    private void rock(int dir, float z, int k, long t) {
        float f = focal / z;
        int x = sx(centre(z) + dir * (width - 0.3f - 0.8f * h01(k * 5)), z), y = sy(0, z), w = Math.max(2, Math.round((0.5f + 0.5f * h01(k)) * f)), h = Math.max(1, w / 2);
        int c = prefs.color(0x24262A, clamp01(1.1f - z / 45)), hi = prefs.color(0x34383C, clamp01(1.1f - z / 45));
        for (int a = 0; a < h; a++) { int hw = (int) (w / 2f * Math.sqrt(1 - (a * a) / (float) (h * h))); box(x - hw, y - a, hw * 2, 1, a > h / 2 ? hi : c); }
        for (int a = -w / 2 - 2; a < w / 2 + 2; a++) if ((hash(a + (int) (t / 250) * 17) & 3) == 0) dot(x + a, y + 1, cStar0);
    }

    /** Someone watching from the leaves: langurs (silvered leaf monkeys) or an owl, blinking now and then. */
    private void eyes(int dir, float z, int k, long t) {
        if (z < 4 || z > 22 || (t / 250 + k * 7) % 17 == 0) return;
        int x = sx(centre(z) + dir * (width + 1.2f), z), y = sy(2f + 2 * h01(k * 3), z), s = z < 9 ? 2 : 1;
        int c = prefs.color(0xD89840, clamp01(1.1f - z / 24) * 0.8f);
        box(x, y, s, s, c); box(x + s * 2 + 1, y, s, s, c);
    }

    private static final int[] FLAG = {0xF03028, 0xF0F0F0, 0x4060F0, 0xF8D030}, PARTY = {0xF8D060, 0xE060C0, 0x60D0E0};
    private int fest;
    private boolean festOut;

    /** Festival nights: lamps along the banks (pelita, lanterns, diyas, flag colours, strings of lights). */
    private void lamps(int dir, float z, int k, long t) {
        if (!festOut || k % 2 != 0 || z < 3) return;
        int c;
        switch (fest) {
            case Festivals.CNY: c = 0xF03020; break;
            case Festivals.RAYA: c = k % 4 == 0 ? 0xFFC050 : 0x60D060; break;
            case Festivals.DEEPAVALI: c = k % 4 == 0 ? 0xFFA030 : 0xE050A0; break;
            case Festivals.MERDEKA: case Festivals.MSIA: c = FLAG[(k / 2) & 3]; break;
            case Festivals.XMAS: c = k % 4 == 0 ? 0xE03028 : 0x30C050; break;
            default: c = PARTY[(k / 2) % 3];
        }
        float flick = 0.75f + 0.25f * h01(k * 7 + (int) (t / 300));
        int x = sx(centre(z) + dir * (width + 0.15f), z), y = sy(0.75f, z), s = Math.max(1, Math.round(0.13f * focal / z));
        int col = prefs.color(c, flick * clamp01(1.2f - z / 50));
        box(x, y, s, s, col);
        int soft = mix(0xFF000000, col, 0.25f);
        for (int a = -1; a <= s; a++) { glow(x + a, y - 1, soft); glow(x + a, y + s, soft); }
        int ry = 2 * hor - y + Math.round(2 * CAM * focal / z);
        for (int b = 0; b < s + 2; b++) if (onWater(x, ry + b * 2)) glow(x + hash(b + (int) (t / 300)) % 2, ry + b * 2, soft);
    }

    // ---- the beat ----

    private float phaseOf(int k, int side) {
        int i = (k & (RING - 1));
        if (owner[side][i] != k) {
            owner[side][i] = k;
            phase[side][i] = rf();
            pace[side][i] = 0.97f + 0.06f * h01(k * 83 + side);
        }
        return phase[side][i];
    }

    /** Each tree runs at its own pace and is pulled towards the rest: they fall into step. */
    private void runBeat(float dt) {
        int near = (int) Math.ceil((cam + NEAR) / GAP), far = (int) Math.floor((cam + FAR) / GAP);
        float sc = 0, ss = 0;
        int n = 0;
        for (int side = 0; side < 2; side++) for (int k = near; k <= far; k++) {
            float p = phaseOf(k, side) * TAU;
            sc += Math.cos(p); ss += Math.sin(p);
            n++;
        }
        if (n == 0) return;
        float r = (float) Math.sqrt(sc * sc + ss * ss) / n, psi = (float) Math.atan2(ss, sc);
        float pull = raining ? 0 : 0.55f * Math.max(0.12f, r);
        for (int side = 0; side < 2; side++) for (int k = near; k <= far; k++) {
            int i = (k & (RING - 1));
            float p = phase[side][i];
            p += dt * (pace[side][i] / BEAT_S + pull / TAU * (float) Math.sin(psi - p * TAU));
            if (raining) p += (rf() - 0.5f) * dt * 0.6f;
            phase[side][i] = p - (float) Math.floor(p);
        }
    }

    /** At :00 the leader's flash runs away down both banks. */
    private void startWave() {
        for (int side = 0; side < 2; side++) for (int i = 0; i < RING; i++) {
            if (owner[side][i] == Integer.MIN_VALUE) continue;
            float z = owner[side][i] * GAP - cam, p = -z / FAR * 0.75f;
            phase[side][i] = p - (float) Math.floor(p);
        }
    }

    // =====================================================================================
    // Things that come and go
    // =====================================================================================

    private void spawn(Calendar c, long t) {
        if (!prefs.riverLife || rise >= 0) return;
        if (nextThingAt == 0) { nextThingAt = t + 12_000; nextFishAt = t + 4000; nextStarAt = t + 60_000; }
        if (t >= nextThingAt && things.size() < 3) {
            nextThingAt = t + 30_000 + rnd.nextInt(40_000);
            int hour = c.get(Calendar.HOUR_OF_DAY), r = rnd.nextInt(100);
            boolean boats = dayPos > 0.28f && (hour >= 18 || hour < 1 || r < 60);
            add(r < 34 ? OTTERS : r < 52 ? CROC : r < 80 && boats ? BOAT : BATS);
        }
        if (t >= nextFishAt) {
            nextFishAt = t + 3000 + rnd.nextInt(8000);
            add(FISH);
        }
        if (t >= nextStarAt) {
            nextStarAt = t + 150_000 + rnd.nextInt(240_000);
            if (stormDark == 0) add(STAR);
        }
    }

    void add(int kind) {
        Thing m = new Thing();
        m.kind = kind;
        m.dir = rnd.nextBoolean() ? 1 : -1;
        m.seed = rnd.nextFloat() * 10;
        m.life = 60;
        switch (kind) {
            case OTTERS: m.n = 3; m.z = 9 + rnd.nextFloat() * 5; m.x = -m.dir * (width + 0.2f); m.life = (2 * width + 4) / 0.75f; break;
            case CROC: m.z = 13 + rnd.nextFloat() * 4; m.x = m.dir * (width - 1.1f); break;
            case BOAT: m.z = 48; m.x = m.dir * Math.min(width * 0.5f, 1.9f); m.life = 120; break;
            case FISH: m.z = 4 + rnd.nextFloat() * 12; m.x = (rnd.nextFloat() - 0.5f) * width * 1.5f; m.life = 2.4f; break;
            case BATS: m.n = 5 + rnd.nextInt(5); m.x = m.dir > 0 ? -30 : cols + 30; m.z = rows * (0.04f + 0.1f * rnd.nextFloat()); m.life = (cols + 120) / 26f; break;
            default: m.x = cols * (0.15f + 0.6f * rnd.nextFloat()); m.z = rows * (0.03f + 0.1f * rnd.nextFloat()); m.life = 0.9f;
        }
        things.add(m);
        if (recording) stats.sawRiver(kind);
    }

    private void runThings(float dt) {
        float v = SPEED[prefs.riverDrift];
        for (Iterator<Thing> it = things.iterator(); it.hasNext(); ) {
            Thing m = it.next();
            m.age += dt;
            if (m.kind == OTTERS) { m.x += m.dir * 0.75f * dt; m.z -= v * dt; }
            else if (m.kind == CROC) m.z -= v * dt;
            else if (m.kind == BOAT) m.z -= (v + 1.0f) * dt;       // coming upstream
            else if (m.kind == FISH) m.z -= v * dt;
            else if (m.kind == BATS) m.x += m.dir * 26 * dt;
            if (m.age > m.life || (m.kind < BATS && m.z < NEAR) || (m.kind == CROC && m.z < 5.5f)) it.remove();
        }
    }

    /** Those between two depths, drawn among the trees of that depth. */
    private void drawThings(float from, float to, long t) {
        for (int q = 0; q < things.size(); q++) {
            Thing m = things.get(q);
            if (m.kind >= BATS || m.z > from || m.z <= to) continue;
            float f = focal / m.z, mx = centre(m.z);
            if (m.kind == OTTERS) {
                for (int j = 0; j < m.n; j++) {
                    float ox = m.x - m.dir * j * 0.9f;
                    if (Math.abs(ox) > width) continue;
                    if (Math.sin(m.age * 1.1 + j * 2 + m.seed) > 0.86) continue;   // under for a moment
                    int x = sx(mx + ox, m.z), y = sy(0, m.z) + (j & 1), s = Math.max(2, Math.round(0.2f * f));
                    box(x, y - s * 2 / 3, s, Math.max(1, s * 2 / 3), prefs.color(0x3A2C20, 1f));
                    dot(x + (m.dir > 0 ? s - 1 : 0), y - s * 2 / 3, prefs.color(0xC8B060, 1f));
                    for (int a = 1; a < s * 4; a++) if (a % 3 != 0) { // the V they draw
                        dot(x + (m.dir > 0 ? -a : s + a), y + a / 5, cGlint1);
                        dot(x + (m.dir > 0 ? -a : s + a), y - a / 9, cGlint0);
                    }
                }
            } else if (m.kind == CROC) {
                // Only the eyes, until the boat gets close.
                int x = sx(mx + m.x, m.z), y = sy(0.06f, m.z), gap = Math.max(2, Math.round(0.22f * f));
                int c = prefs.color(0xE04818, (Math.sin(m.age * 0.9) > -0.85 ? 1f : 0.1f) * clamp01(m.z - 5.5f));
                dot(x, y, c); dot(x + gap, y, c);
                glow(x, y + 2, mix(0xFF000000, c, 0.3f)); glow(x + gap, y + 2, mix(0xFF000000, c, 0.3f));
            } else if (m.kind == FISH) {
                float r = m.age * 0.35f;
                int cx = sx(mx + m.x, m.z), cy = sy(0, m.z), n = Math.max(6, Math.round(r * f * 2));
                for (int j = 0; j < n; j++) {
                    double a = j * TAU / n;
                    int x = cx + (int) Math.round(Math.cos(a) * r * f), y = cy + (int) Math.round(Math.sin(a) * r * f * 0.22);
                    if (onWater(x, y)) dot(x, y, m.age < 1.2f ? cGlint1 : cGlint0);
                }
            } else {
                rowboat(m, mx, f, t);
            }
        }
    }

    /** A sampan of visitors coming upstream, its lamp low so as not to disturb the fireflies. */
    private void rowboat(Thing m, float mx, float f, long t) {
        int w = Math.max(5, Math.round(2f * f)), h = Math.max(1, Math.round(0.3f * f));
        int x = sx(mx + m.x, m.z), y = sy(0, m.z) + (int) Math.round(Math.sin(m.age * 2) * 0.4);
        for (int a = 0; a < h; a++) box(x - w / 2 + a * w / (5 * h), y - h + a, w - 2 * (a * w / (5 * h)), 1, a == 0 ? cWood2 : cWood0);
        int ph = Math.max(1, Math.round(0.36f * f));
        for (int j = 0; j < 3; j++) {
            int px0 = x - w / 3 + j * w / 3, pw = Math.max(1, Math.round(0.26f * f));
            box(px0 - pw / 2, y - h - ph, pw, ph, mix(0xFF000000, cWood1, 0.6f));
            box(px0 - pw / 2, y - h - ph - Math.max(1, pw * 3 / 4), Math.max(1, pw * 3 / 4), Math.max(1, pw * 3 / 4), mix(0xFF000000, cWood2, 0.8f));
        }
        int s = Math.max(1, Math.round(0.1f * f));
        box(x, y - h - s, s, s, cLamp);
        for (int b = 1; b < 5; b++) if (onWater(x, y + b * 2)) box(x + hash(b + (int) (t / 250)) % 3 - 1, y + b * 2, s, 1, mix(cWater, cLamp, 0.4f - b * 0.06f));
    }

    private void drawAir(long t) {
        for (int q = 0; q < things.size(); q++) {
            Thing m = things.get(q);
            if (m.kind == BATS) {                  // flying foxes against the stars
                int c = prefs.color(0x2E2A2C, 1f);
                for (int j = 0; j < m.n; j++) {
                    int x = Math.round(m.x - m.dir * (j * 13 + 7 * h01(j)) ), y = Math.round(m.z + 14 * h01(j + 3) + (float) Math.sin(m.age * 1.3 + j) * 3);
                    int up = (int) ((m.age * 3.2f + j * 0.7f) % 2);
                    box(x - 1, y, 3, 2, c);
                    for (int a = 2; a < 6; a++) { int dy = up == 0 ? -(a - 1) / 2 : (a - 1) / 2; dot(x - a, y + dy, c); dot(x + a, y + dy, c); }
                }
            } else if (m.kind == STAR) {
                for (int a = 0; a < 16; a++) {
                    float u = m.age / m.life * 60 - a;
                    if (u > 0) dot(Math.round(m.x + m.dir * u), Math.round(m.z + u * 0.4f), mix(0xFF000000, cStar1, (1 - a / 16f) * (1 - m.age / m.life)));
                }
            }
        }
        // A few wander over the water on their own.
        if (rise < 0) for (int k = 0; k < DRIFTERS; k++) {
            double ph = t / (5200.0 + k * 700) + k * 2.1;
            float x = mid + (float) (Math.sin(ph) * cols * 0.2 + Math.sin(ph * 2.3 + k) * cols * 0.12 + (k - 4) * cols * 0.05);
            float y = hor + rows * (0.02f + 0.02f * (k % 4)) + (float) Math.sin(ph * 3.1) * rows * 0.035f;
            fly(Math.round(x), Math.round(y), flash(((t + k * 613) % 2300) / 2300f), 16);
        }
    }

    // ---- the seconds hand ----

    private void drawLeader(Calendar c, long t, boolean animate) {
        int sec = c.get(Calendar.SECOND);
        float s = (sec + (animate ? c.get(Calendar.MILLISECOND) / 1000f : 0)) / 60f;
        boolean right = minuteOfDay(c) % 2 == 0;
        for (int j = animate ? 5 : 0; j >= 0; j--) {        // a fading trail
            float u = s - j * 0.006f;
            if (u < 0) continue;
            float p = right ? u : 1 - u;
            int x = Math.round(6 + p * (cols - 13));
            int y = Math.round(rows * 0.585f + (float) (Math.sin(p * 19 + day) * rows * 0.018 + Math.sin(p * 47) * rows * 0.008));
            if (j == 0) {
                box(x - 1, y - 1, 3, 3, flyCol[10]);
                box(x, y, 1, 1, flyCol[GLOWS - 1]);
                int h = haloCol[GLOWS - 1];
                float big = sec == 0 ? 6 : 3;
                for (int b = -6; b <= 6; b++) for (int a = -6; a <= 6; a++) {
                    float d = (float) Math.sqrt(a * a + b * b);
                    if (d > 1.5f && d <= big) glow(x + a, y + b, mix(0xFF000000, h, 1 - d / (big + 1)));
                }
                int ry = 2 * hor - y + 8;
                for (int b = 0; b < 4; b++) if (onWater(x, ry + b * 2)) glow(x + hash(b + (int) (t / 300)) % 2, ry + b * 2, waterFly[GLOWS - 1 - b * 3]);
            } else {
                glow(x, y, flyCol[8 - j]);
            }
        }
    }

    // ---- the boat we sit in ----

    private void drawBow(long t, boolean animate) {
        int bob = animate ? (int) Math.round(Math.sin(t / 1500.0) * 0.8) : 0;
        int top = rows - Math.round(rows * 0.125f) + bob, cx = cols / 2;
        for (int y = top; y < rows; y++) {
            float f = (y - top) / (float) (rows - top);
            int hw = Math.round(cols * 0.115f * (float) Math.pow(f, 0.62)) + 1;
            int x0 = Math.max(0, cx - hw), x1 = Math.min(cols - 1, cx + hw);
            for (int x = x0; x <= x1; x++) {
                int e = Math.min(x - x0, x1 - x);
                int c = e < 2 ? cWood2 : e < 4 ? cWood0 : (x - cx) == 0 ? cWood0 : (y - top) % 7 == 5 && f > 0.35f ? cWood0 : cWood1;
                px[y * cols + x] = mix(c, 0xFF000000, e < 2 ? 0.25f : 0.45f);
            }
            for (int a = 1; a < 5; a++) { if ((hash(y + (int) (t / 300) * 3 + a) & 3) == 0) { dot(x0 - a, y, cGlint1); dot(x1 + a, y, cGlint1); } }
        }
        if (hasLamp) {
            int lx = cx, ly = top - 3;
            box(lx - 2, ly, 5, 6, cWood0);
            box(lx - 1, ly + 1, 3, 4, prefs.color(0xE89838, 0.8f + 0.2f * h01((int) (t / 250))));
            dot(lx, ly + 2, cLamp);
            box(lx - 1, ly - 2, 3, 1, cWood1);
        }
        if (hasCat) { // curled up in the bow, tail twitching
            String[] cat = {"..........o.o.", "..ooooooo.ooo.", ".ooOooOooooko.", "oooOooOoooooo.", "oooooooooooo..", ".oooooooooo..."};
            int px0 = cx - 24, py0 = rows - 13 + bob;
            for (int y = 0; y < cat.length; y++) for (int x = 0; x < cat[y].length(); x++) {
                char ch = cat[y].charAt(x);
                if (ch != '.') dot(px0 + x, py0 + y, prefs.color(ch == 'o' ? 0x7A4E24 : ch == 'O' ? 0x4E3018 : 0x181008, 1f));
            }
            int tw = (t / 700) % 9 == 0 ? 1 : 0;
            for (int a = 0; a < 5; a++) dot(px0 - 1 - a / 2, py0 + 4 - a + tw, prefs.color(0x7A4E24, 1f));
        }
    }

    // ---- weather ----

    private void runWeather(Calendar c) {
        raining = false;
        stormDark = 0;
        if (!prefs.kampungWeather || storm == null || demoStart >= 0) return;
        float into = minuteOfDay(c) + c.get(Calendar.SECOND) / 60f - storm[0];
        int len = storm[1];
        if (into < -3 || into > len + 3) return;
        stormDark = Math.round(4 * (into < 0 ? (into + 3) / 3 : into > len ? (len + 3 - into) / 3 : 1)) / 4f;
        raining = into >= 0 && into < len;
    }

    private void drawRain(long t) {
        if (!raining) return;
        // Sheet lightning now and then, only along the horizon and never sudden white.
        int q = (int) (t / 250);
        if (hash(q / 40) % 3 == 0 && q % 40 < 2) {
            int c = prefs.color(0x28303C, 1f);
            for (int y = hor - Math.round(rows * 0.12f); y < hor; y++) for (int x = (y & 1); x < cols; x += 2) if (px[y * cols + x] == base[y * cols + x]) dot(x, y, c);
        }
        int c = prefs.color(0x2A343C, 1f);
        for (int k = 0; k < 70; k++) {
            int x = (int) (rf() * cols), y = (int) (rf() * rows);
            for (int a = 0; a < 5; a++) dot(x - a / 3, y + a, c);
        }
        for (int k = 0; k < 26; k++) {
            int y = hor + 2 + (int) (rf() * (rows - hor - 3)), x = (int) (rf() * cols), w = 1 + (y - hor) / 22;
            if (onWater(x, y)) { box(x - w, y, w, 1, cGlint1); box(x + 1, y, w, 1, cGlint1); }
        }
    }

    /** Mist on the water: early mornings, and as the day turns. */
    private void drawMist(Calendar c, long t) {
        int m = minuteOfDay(c);
        float a = clamp01(1 - Math.abs(m - 360) / 75f) * 0.6f;
        if (rise > 0.8f) a = Math.max(a, (rise - 0.8f) / 0.2f);
        if (a <= 0.02f) return;
        int c0 = prefs.color(0x3A444A, 0.6f);
        int half = Math.round(rows * 0.07f);
        for (int y = hor - half; y < hor + half; y++) {
            float f = (1 - Math.abs(y - hor) / (float) half) * a;
            for (int x = 0; x < cols; x++) {
                float n = 0.5f + 0.5f * (float) Math.sin(x / 31.0 + t / 9000.0 + Math.sin(y / 5.0) * 2);
                int i = y * cols + x;
                if (((x * 7 + y * 13) & 7) < f * n * 8) px[i] = mix(px[i], c0, 0.55f);
            }
        }
    }

    // =====================================================================================
    // Text
    // =====================================================================================

    private List<ClockText.Slot> layout(Calendar c) {
        int st = Math.max(1, Math.round(rows * 0.2f / PixelFont.H)), sd = Math.max(1, Math.round(rows * 0.075f / PixelFont.H));
        return ClockText.layoutAt(prefs, c, cols, rows, Math.round(rows * 0.41f), st, sd);
    }

    private void layoutText(Calendar c, long wall, long t, boolean first) {
        List<ClockText.Slot> next = layout(c);
        HashSet<String> ids = new HashSet<>();
        for (ClockText.Slot s : next) ids.add(s.id);
        if (!first) for (ClockText.Slot s : slots) {       // a letter that goes flies off to the trees
            if (ids.contains(s.id)) continue;
            for (int k = 0; k < s.cells.length; k += 1 + s.cells.length / 26) {
                int i = s.cells[k], x = i % cols;
                particle(x, i / cols, x < mid ? -rf() * cols * 0.1f : cols + rf() * cols * 0.1f, rows * (0.2f + 0.4f * rf()), 2.2f + 1.5f * rf());
            }
            born.remove(s.id);
        }
        for (int i : textCells) { text[i] = 0; fresh[i] = 0; }
        for (int i : haloCells) halo[i] = 0;
        slots = next;
        if (first) ages(c, wall);
        int n = 0;
        for (ClockText.Slot s : slots) n += s.cells.length + s.lids.length + s.inner.length;
        textCells = new int[n];
        n = 0;
        for (ClockText.Slot s : slots) {
            boolean isNew = !born.containsKey(s.id);
            if (isNew) born.put(s.id, wall);
            for (int[] part : new int[][]{s.cells, s.lids}) for (int i : part) {
                text[i] = 1;
                textCells[n++] = i;
                if (isNew && !first) fresh[i] = 1 + hash(i) % 1500;
            }
            for (int i : s.inner) { text[i] = 2; textCells[n++] = i; }
            if (isNew && !first) for (int k = 0; k < s.cells.length; k += 1 + s.cells.length / 22) { // and one comes in
                int i = s.cells[k], x = i % cols;
                particle(x < mid ? -rf() * 20 : cols + rf() * 20, rows * (0.25f + 0.35f * rf()), x, i / cols, 0.9f + 0.6f * rf());
            }
        }
        if (!first) revealAt = t;
        int[] h = new int[cols * rows];
        int hn = 0;
        for (ClockText.Slot s : slots) for (int[] part : new int[][]{s.cells, s.lids}) for (int i : part) {
            int x = i % cols, y = i / cols;
            for (int b = -2; b <= 2; b++) for (int a = -2; a <= 2; a++) {
                int xx = x + a, yy = y + b;
                if (xx < 0 || yy < 0 || xx >= cols || yy >= rows) continue;
                int j = yy * cols + xx;
                if (text[j] == 0 && halo[j] == 0) { halo[j] = 1; h[hn++] = j; }
            }
        }
        haloCells = Arrays.copyOf(h, hn);
        fillTextPx();
    }

    private void ages(Calendar c, long wall) {
        born.clear();
        HashSet<String> alive = new HashSet<>();
        for (ClockText.Slot s : slots) alive.add(s.id);
        for (int back = 1; back <= 60 && !alive.isEmpty(); back++) {
            Calendar b = (Calendar) c.clone();
            b.add(Calendar.MINUTE, -back);
            HashSet<String> then = new HashSet<>();
            for (ClockText.Slot s : layout(b)) then.add(s.id);
            for (Iterator<String> it = alive.iterator(); it.hasNext(); ) {
                String id = it.next();
                if (!then.contains(id)) {
                    born.put(id, wall - (back - 1) * 60_000L - c.get(Calendar.SECOND) * 1000L);
                    it.remove();
                }
            }
        }
        for (String id : alive) born.put(id, wall - 3_600_000L);
    }

    /** Fireflies settle inside letters that stay: full after an hour (the date: over the day). */
    private void growFill(Calendar c, long wall) {
        for (ClockText.Slot s : slots) {
            Long b = born.get(s.id);
            float f = s.part == 'd' ? minuteOfDay(c) / 1440f : b == null ? 0 : Math.min(1f, (wall - b) / 3_600_000f);
            for (int i : s.inner) fill[i] = 0.03f + 0.3f * f;
        }
    }

    private void drawText(long t) {
        for (int i : haloCells) px[i] = mix(px[i], 0xFF000000, 0.75f);
        int since = revealAt < 0 ? 1_000_000 : (int) (t - revealAt);
        int beat = (int) (t / 600);
        for (int i : textCells) {
            if (text[i] == 1) {
                if (fresh[i] > 0 && since < fresh[i]) { px[i] = mix(px[i], cText, 0.18f); continue; }
                px[i] = fresh[i] > 0 && since < fresh[i] + 500 ? flyCol[GLOWS - 1] : cText;
            } else {
                int h = hash(i);
                px[i] = (h & 255) < fill[i] * 255 ? ((h >> 8) + beat) % 5 == 0 ? cInner : mix(0xFF000000, cInner, 0.4f) : mix(px[i], 0xFF000000, 0.8f);
            }
        }
    }

    private void particle(float x, float y, float tx, float ty, float life) {
        if (nP >= MAX_P) return;
        pX[nP] = x; pY[nP] = y; pTx[nP] = tx; pTy[nP] = ty; pAge[nP] = 0; pLife[nP] = life;
        nP++;
    }

    private void drawParticles(float dt) {
        for (int k = 0; k < nP; k++) {
            pAge[k] += dt;
            if (pAge[k] >= pLife[k]) {
                nP--;
                pX[k] = pX[nP]; pY[k] = pY[nP]; pTx[k] = pTx[nP]; pTy[k] = pTy[nP]; pAge[k] = pAge[nP]; pLife[k] = pLife[nP];
                k--;
                continue;
            }
            float u = pAge[k] / pLife[k], e = u * u * (3 - 2 * u);
            float x = pX[k] + (pTx[k] - pX[k]) * e + (float) Math.sin(u * 8 + k) * 6 * (1 - u) * u * 4, y = pY[k] + (pTy[k] - pY[k]) * e + (float) Math.cos(u * 7 + k) * 4 * (1 - u) * u * 4;
            int i = Math.round(x), j = Math.round(y);
            glow(i, j, flyCol[12]); glow(i + 1, j, haloCol[12]); glow(i - 1, j, haloCol[12]); glow(i, j + 1, haloCol[12]);
        }
    }

    private final StatsNote statsNote = new StatsNote(5);

    /** The stats line: fireflies leave the trees, write it in the sky, glow a while, then go home. */
    private void drawNote(Calendar c, long t, boolean animate) {
        noteMoving = false;
        if (stats == null || !animate || rise >= 0) { noteStart = -1; return; }
        int pick;
        if (noteStart < 0 && (pick = statsNote.due(c)) >= 0) {
            String msg = stats.riverMessage(c, pick);
            if (msg == null) return;
            noteStart = t;
            gatherNote(msg);
        }
        if (noteStart < 0) return;
        float ms = t - noteStart;
        if (ms > NOTE_MS) { noteStart = -1; return; }
        noteMoving = ms < noteIn || ms > NOTE_MS - NOTE_OUT;
        for (int k = 0; k < nNote; k++) {
            float u = (ms - nGo[k]) / nDur[k], w = (ms - nOut[k]) / nDur[k], x, y, b, ph = nPh[k];
            if (u <= 0 || w >= 1) continue;                    // in its tree
            if (w > 0) {                                       // off sideways, then down into the leaves
                float ex = 1 - (1 - w) * (1 - w), ey = w * w, f = w * (1 - w) * 4;
                x = nTx[k] + (nEx[k] - nTx[k]) * ex + (float) Math.sin(w * 7 + ph * 40) * 6 * f;
                y = nTy[k] + (nEy[k] - nTy[k]) * ey + (float) Math.cos(w * 6 + ph * 30) * 4 * f;
                b = (0.55f + 0.25f * (float) Math.sin(ms / 170 + ph * 60)) * clamp01((1 - w) / 0.2f);
            } else if (u < 1) {                                // up out of the trees, then across to its place
                float ex = u * u * (3 - 2 * u), ey = 1 - (1 - u) * (1 - u), f = u * (1 - u) * 4;
                x = nSx[k] + (nTx[k] - nSx[k]) * ex + (float) Math.sin(u * 8 + ph * 40) * 6 * f;
                y = nSy[k] + (nTy[k] - nSy[k]) * ey + (float) Math.cos(u * 7 + ph * 30) * 4 * f;
                b = (0.55f + 0.25f * (float) Math.sin(ms / 170 + ph * 60)) * clamp01(u / 0.15f);
            } else {                                           // in its place: mostly lit, each its own slow blink
                x = nTx[k];
                y = nTy[k];
                float landed = ms - nGo[k] - nDur[k];
                float p = ms / 1000f * (0.2f + 0.13f * ph) + ph * 7;
                p -= (float) Math.floor(p);
                b = p < 0.07f ? 0.45f : 0.74f + 0.14f * (float) Math.sin(p * 6.2832f);
                if (landed < 500) b = Math.max(b, 1 - landed / 1700);   // a flash as it lands
            }
            noteFly(Math.round(x), Math.round(y), b);
        }
    }

    /** One firefly of the stats line: a font cell of light with a faint halo. */
    private void noteFly(int x, int y, float b) {
        if (b < 0.07f) return;
        int g = clampI((int) (b * GLOWS), 0, GLOWS - 1), c = flyCol[g], h = haloCol[g / 2], s = noteScale;
        for (int j = 0; j < s; j++) for (int i = 0; i < s; i++) glow(x + i, y + j, c);
        for (int i = 0; i < s; i++) { glow(x + i, y - 1, h); glow(x + i, y + s, h); glow(x - 1, y + i, h); glow(x + s, y + i, h); }
    }

    /** One firefly for each lit font cell of msg, high in the sky above the clock. */
    private void gatherNote(String msg) {
        int sc = Math.max(1, Math.round(rows / 135f)), top = Math.round(rows * 0.08f), len = msg.length();
        int cap = PixelFont.width(msg) * PixelFont.H;      // more than enough
        if (nTx.length < cap) {
            nSx = new float[cap]; nSy = new float[cap]; nTx = new float[cap]; nTy = new float[cap]; nEx = new float[cap];
            nEy = new float[cap]; nGo = new float[cap]; nDur = new float[cap]; nOut = new float[cap]; nPh = new float[cap];
        }
        noteScale = sc;
        noteIn = 0;
        int n = 0, left = TypedLine.centred(msg, sc, cols);
        for (int ch = 0; ch < len; ch++) {
            char a = msg.charAt(ch);
            float order = ch / (float) Math.max(1, len - 1);
            for (int i : PixelFont.cells(a, 0, 0, 1, 64, PixelFont.H)) {   // font cells, 64 to a row
                if (n >= cap) break;
                float tx = left + (i % 64) * sc, ty = top + (i / 64) * sc;
                nTx[n] = tx; nTy[n] = ty;
                // Mostly from the nearer bank's trees, and home to one (not always the same).
                boolean fromL = tx < mid ? rf() < 0.8f : rf() < 0.2f, toL = tx < mid ? rf() < 0.8f : rf() < 0.2f;
                nSx[n] = fromL ? rf() * cols * 0.16f : cols - 1 - rf() * cols * 0.16f;
                nSy[n] = hor - rows * (0.04f + 0.22f * rf());
                nEx[n] = toL ? rf() * cols * 0.16f : cols - 1 - rf() * cols * 0.16f;
                nEy[n] = hor - rows * (0.04f + 0.22f * rf());
                nGo[n] = order * 4500 + rf() * 2500;
                nDur[n] = 2600 + rf() * 1600;
                nOut[n] = NOTE_MS - NOTE_OUT + rf() * (NOTE_OUT - nDur[n]);
                nPh[n] = rf();
                noteIn = Math.max(noteIn, (long) (nGo[n] + nDur[n]) + 500);
                n++;
            }
            left += PixelFont.advance(a, sc);
        }
        nNote = n;
    }

    // =====================================================================================
    // Start and end of the day
    // =====================================================================================

    /** When the screensaver starts, the trees light one after another, away down the river. */
    void startWake(long t) { wakeStart = t; }

    void startQuick(long t) { if (quickStart < 0) quickStart = t; }
    boolean clearing(long t) { return quickStart >= 0 && t - quickStart < QUICK_MS; }
    /** The fireflies have all risen: the day is over. */
    boolean cleared() { return risen; }

    void startDemo(long t, Calendar c) { demoStart = t; }
    boolean demoOver(long t) { return demoStart >= 0 && t - demoStart > DEMO_MS + 3000; }

    /** Needs more than the usual 8 frames a second. */
    boolean busy() {
        if (nP > 0 || rise >= 0 || noteMoving) return true;
        for (int k = 0; k < things.size(); k++) if (things.get(k).kind == STAR) return true;
        return false;
    }

    private void updateDay(Calendar c, long t, float dt, boolean animate, boolean riseAllowed) {
        float sec = minuteOfDay(c) * 60f + c.get(Calendar.SECOND) + (animate ? c.get(Calendar.MILLISECOND) / 1000f : 0);
        if (quickStart >= 0) sec = 86_399;                   // still at the old day's end
        dayPos = sec / 86400f;
        rise = -1;
        if (demoStart >= 0) rise = clamp01((t - demoStart) / (float) DEMO_MS);
        else if (quickStart >= 0) rise = clamp01((t - quickStart) / (float) QUICK_MS);
        else {
            int vm = Prefs.VACUUM_MIN[prefs.riverRise];
            float from = 86400 - vm * 60f;
            if (vm > 0 && riseAllowed && sec >= from) rise = clamp01((sec - from) / (vm * 60f - 3));
        }
        if (rise >= 0.99f) risen = true;
        if (rise >= 0 && recording && !riseCounted && demoStart < 0) { riseCounted = true; stats.addRise(); }
        // Without drift the view stays put within the hour, but the journey still goes on.
        float v = SPEED[prefs.riverDrift];
        float at = v > 0 && animate ? sec * v : (float) Math.floor(sec / 3600) * 3600 * SPEED[Math.max(1, prefs.riverDrift)];
        if (quickStart >= 0 && v > 0) at += (t - quickStart) / 1000f * v;
        cam = at + 5;
        biome = 0;
        if (demoStart >= 0) { biome = 0.8f + 0.2f * rise; dayPos = Math.max(dayPos, 0.8f); }
        float place = Math.max(biome, placeAt(cam));
        width = widthAt(place);
        if (recording && animate && v > 0) {
            if (countedCam >= 0 && cam > countedCam && cam - countedCam < 100) stats.addDrift(cam - countedCam);
            countedCam = cam;
        }
        lit = 1.1f;
        if (wakeStart >= 0) {
            lit = (t - wakeStart) / (float) WAKE_MS;
            if (lit >= 1) wakeStart = -1;
            lit = lit * lit;
        }
    }

    private void buildExtras() {
        float g = stats == null ? 0 : stats.riverGrowth();
        int d = stats == null ? 0 : stats.riverDays();
        hasLamp = g > 0.08f && d >= 2;
        hasLotus = g > 0.25f && d >= 3;
        hasEgrets = g > 0.45f && d >= 4;
        hasCat = g > 0.7f && d >= 5;
    }

    // =====================================================================================
    // Per frame
    // =====================================================================================

    /** animate = false: a still river, the leader ticking. draw = false: only the text is kept. */
    void update(Calendar c, long t, boolean animate, boolean riseAllowed, boolean draw) {
        long wall = c.getTimeInMillis();
        float dt = lastT < 0 ? 0 : Math.min(0.25f, (t - lastT) / 1000f);
        lastT = t;
        boolean gap = lastWall == 0 || Math.abs(wall - lastWall) > 120_000;
        lastWall = wall;
        int minute = minuteOfDay(c);

        updateDay(c, t, dt, animate, riseAllowed);
        runWeather(c);
        boolean newMinute = minute != lastMinute, turned = newMinute && lastMinute >= 0 && !gap;
        if (newMinute) dayLight = SunMoon.daylight(prefs, c);
        boolean sky = updateColors() || newMinute;

        String key = ClockText.key(prefs, c);
        if (!key.equals(shownKey)) {
            layoutText(c, wall, t, shownKey.isEmpty() || gap || !animate);
            shownKey = key;
        }
        if (newMinute) {
            lastMinute = minute;
            buildExtras();
            growFill(c, wall);
            fest = Festivals.of(prefs, c);
            festOut = fest != Festivals.NONE;
        }
        if (!draw) { starStep = -2; things.clear(); nP = 0; noteMoving = false; return; }
        int step = rise < 0 ? -1 : (int) (rise * 60);
        if (step != starStep) { starStep = step; sky = true; }
        if (sky) composeSky(c);

        if (animate) {
            runBeat(dt);
            if (turned) startWave();
            spawn(c, t);
            runThings(dt);
        } else {
            things.clear();
            nP = 0;
            wakeStart = -1;
            lit = 1.1f;
        }
        long at = animate ? t : 0;
        drawGround(at);
        drawBanks(at, animate);
        drawMist(c, at);
        if (animate) {
            drawAir(t);
            drawRain(t);
        }
        drawText(at);
        drawLeader(c, at, animate);
        if (animate) drawParticles(dt);
        drawNote(c, t, animate);
        drawBow(at, animate);
        findDirty();
    }

    /** Tiles that differ from what is on screen, joined along each row. */
    private void findDirty() {
        nDirty = 0;
        if (fullDirty) { System.arraycopy(px, 0, shown, 0, px.length); return; }
        for (int ty = 0; ty < tr; ty++) {
            int y0 = ty * TS, y1 = Math.min(rows, y0 + TS), from = -1;
            for (int tx = 0; tx <= tc; tx++) {
                boolean diff = false;
                if (tx < tc) {
                    int x0 = tx * TS, x1 = Math.min(cols, x0 + TS);
                    for (int y = y0; y < y1 && !diff; y++) for (int i = y * cols + x0, e = y * cols + x1; i < e; i++) if (px[i] != shown[i]) { diff = true; break; }
                    if (diff) for (int y = y0; y < y1; y++) System.arraycopy(px, y * cols + x0, shown, y * cols + x0, x1 - x0);
                }
                if (diff && from < 0) from = tx;
                if (!diff && from >= 0) {
                    dirty[nDirty++] = from * TS; dirty[nDirty++] = y0;
                    dirty[nDirty++] = Math.min(cols, tx * TS) - from * TS; dirty[nDirty++] = y1 - y0;
                    from = -1;
                }
            }
        }
    }
}
