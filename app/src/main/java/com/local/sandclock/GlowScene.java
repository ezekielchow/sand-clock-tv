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
 * The glowing bay as pixels (plain Java, no Android, so it can be tested on a desktop): a bay
 * seen from above at night, full of bioluminescent plankton (the "blue tears" of Kuala Selangor).
 *
 * A bloom spreads over the bay through the day and is eaten by a whale shark before midnight. A
 * sampan is the seconds hand: it crosses the bay each minute and casts its net at :00.
 *
 * How the light behaves (after real dinoflagellates):
 *  - nothing moving, nothing glowing: only water sheared harder than a threshold lights up;
 *  - each cell gives a short flash, so a wake is made of sparkles, with a soft glow under them
 *    from the cells too small to see, and it dies away as the turbulence does;
 *  - every flash spends some of a cell's reserve: water stirred again and again dims, and
 *    recovers when left alone (a minute or so here; much longer in the sea);
 *  - they keep a body clock: brighter from dusk than by day. A bright moon drowns some of it.
 *
 * Power: the water is black. The still things are composed once a minute into `base`; only 16 x 16
 * tiles that glow or have something moving on them are worked out, drawn and uploaded.
 */
final class GlowScene {
    static final int DAY_MS = 86_400_000;
    static final long DEMO_MS = 100_000;
    static final int SWEEP_MS = 3500, QUICK_MS = 7000;

    // ---- how the plankton behaves ----
    private static final float THRESHOLD = 0.07f;  // weaker stirring gives no light at all
    private static final float CALM_S = 2.4f;      // turbulence dies away
    private static final float FLASH_S = 0.16f;    // one flash fades
    private static final float RECOVER_S = 75f;    // a spent cell is full again
    private static final float SPEND = 0.05f;      // share of the reserve one flash uses

    private static final int TS = 16;
    private static final float TAU = (float) (2 * Math.PI);

    final int cols, rows, day;
    final int[] px;
    final int[] textPx;
    private final int[] base;
    private final Prefs prefs;
    private final Random rnd;
    private int rs = 0x2545F491;

    // ---- the water, per cell ----
    private final float[] turb, flash, energy, light, dens;
    private final float[] rank;        // 0..1: when the bloom reaches this cell
    private final boolean[] eaten;
    private final byte[] land;         // 0 water, 1 wet sand, 2 dry land or something built
    private final int[] thing;         // rgb of what stands there (0 = nothing)
    private final int[] shore;         // first sand row, per column
    private float frac;                // the bloom's share of the bay

    // ---- tiles ----
    private final int tc, tr;
    private final boolean[] live, touched, wasTouched;
    private final long[] tileAt;
    final int[] dirty;
    int nDirty;
    boolean fullDirty = true;

    // ---- text ----
    private List<ClockText.Slot> slots = new ArrayList<>();
    private final byte[] text;         // 1 wall, 2 inside
    private final boolean[] halo;      // calm, darker water round the letters
    private final float[] fill;        // plankton gathered inside a letter
    private final Map<String, Long> born = new HashMap<>();
    private String shownKey = "";
    boolean textChanged = true;

    // ---- moving things ----
    private static final int MAX_P = 500, MAX_R = 120;
    private final float[] pX = new float[MAX_P], pY = new float[MAX_P], pVx = new float[MAX_P], pVy = new float[MAX_P],
            pAge = new float[MAX_P], pLife = new float[MAX_P], pAmp = new float[MAX_P];
    private int nP;
    private final float[] rX = new float[MAX_R], rY = new float[MAX_R], rR = new float[MAX_R], rMax = new float[MAX_R],
            rV = new float[MAX_R], rAmp = new float[MAX_R];
    private int nR;
    private final List<Mover> movers = new ArrayList<>();
    private long nextBoatAt, nextAnimalAt, nextJumpAt, nextWalkAt;
    private float sampX, sampY, sampHd, lastSampX = -1, lastSampY;
    private int lastStroke = -1;
    private long netAt = -1;
    private float netX, netY;
    private float walkX = -1;
    private int walkDir = 1, lastStep;
    private long waveAt = -1, nextWaveAt;
    private int waveSeed;

    private long lastT = -1, lastWall;
    private int lastMinute = -1, colorKey = Integer.MIN_VALUE, extrasKey = -1;
    private float dayLight, moonLit;
    private boolean raining, stale;
    private final int[] storm;

    // ---- start and end of the day ----
    private long sweepStart = -1, quickStart = -1, demoStart = -1;
    private float demoFrom, feedP = -1, eatenP = -1;
    private boolean feedCounted;
    private static final int LANES = 5;
    private static final int SHARK = 92;

    private Stats stats;
    private boolean recording;
    private long noteStart = -1;
    private int noteHour = -1, noteVisBefore;
    private static final int NOTE_MS = 45_000;
    private int[][] noteChars = new int[0][];

    private final int kelongX, kelongY, jettyX, mangroveX;
    private final int[] flies = new int[18];
    private boolean hasKelong, hasFlies, hasCalf;
    private int[] moonCells = new int[0], moonColors = new int[0];
    private int nMoon;

    GlowScene(int cols, int rows, int day, Prefs prefs) {
        this.cols = cols;
        this.rows = rows;
        this.day = day;
        this.prefs = prefs;
        int n = cols * rows;
        px = new int[n];
        textPx = new int[n];
        base = new int[n];
        turb = new float[n];
        flash = new float[n];
        energy = new float[n];
        Arrays.fill(energy, 1f);
        light = new float[n];
        dens = new float[n];
        eaten = new boolean[n];
        land = new byte[n];
        thing = new int[n];
        text = new byte[n];
        halo = new boolean[n];
        fill = new float[n];
        shore = new int[cols];
        tc = (cols + TS - 1) / TS;
        tr = (rows + TS - 1) / TS;
        live = new boolean[tc * tr];
        touched = new boolean[tc * tr];
        wasTouched = new boolean[tc * tr];
        tileAt = new long[tc * tr];
        dirty = new int[4 * tc * tr];
        rnd = new Random(day * 31L + System.nanoTime());
        storm = KampungScene.stormFor(day);
        Random r = new Random(day * 7919L + 5);

        double p1 = r.nextDouble() * 7, p2 = r.nextDouble() * 7, l1 = 150 + r.nextInt(120), l2 = 34 + r.nextInt(25);
        for (int x = 0; x < cols; x++) {
            shore[x] = (int) Math.round(rows * 0.895 + rows * 0.016 * Math.sin(x / l1 * TAU + p1) + rows * 0.006 * Math.sin(x / l2 * TAU + p2));
            for (int y = Math.max(0, shore[x]); y < rows; y++) land[y * cols + x] = (byte) (y < shore[x] + 5 ? 1 : 2);
        }
        rank = bloomOrder(r);
        kelongX = Math.round(cols * 0.10f);
        kelongY = Math.round(rows * 0.60f);
        jettyX = Math.round(cols * (0.2f + 0.15f * r.nextFloat()));
        mangroveX = Math.round(cols * (0.86f + 0.06f * r.nextFloat()));
        buildLand(r);
        for (int k = 0; k < flies.length; k++) {
            int fx = clampI(mangroveX - 24 + r.nextInt(48), 0, cols - 1);
            flies[k] = clampI(shore[fx] + 4 + r.nextInt(12), 0, rows - 1) * cols + fx;
        }
    }

    void setStats(Stats s, boolean record) {
        stats = s;
        recording = record && s != null;
    }

    // =====================================================================================
    // The still things
    // =====================================================================================

    /** Smooth noise turned into an even 0..1 order, so the bloom's share of the bay is exact. */
    private float[] bloomOrder(Random r) {
        int n = cols * rows;
        float[] v = new float[n];
        int[] size = {90, 40, 17};
        float[] amp = {1f, 0.5f, 0.22f};
        for (int o = 0; o < 3; o++) {
            int gw = cols / size[o] + 3, gh = rows / size[o] + 3;
            float[] g = new float[gw * gh];
            for (int k = 0; k < g.length; k++) g[k] = r.nextFloat();
            for (int y = 0; y < rows; y++) for (int x = 0; x < cols; x++) {
                float fx = x / (float) size[o], fy = y / (float) size[o];
                int ix = (int) fx, iy = (int) fy;
                fx -= ix; fy -= iy;
                fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy);
                float a = g[iy * gw + ix] * (1 - fx) + g[iy * gw + ix + 1] * fx;
                float b = g[(iy + 1) * gw + ix] * (1 - fx) + g[(iy + 1) * gw + ix + 1] * fx;
                v[y * cols + x] += amp[o] * (a * (1 - fy) + b * fy);
            }
        }
        // Blooms gather from the shore outwards.
        for (int y = 0; y < rows; y++) for (int x = 0; x < cols; x++) v[y * cols + x] += 0.5f * (1 - y / (float) rows);
        float[] sorted = v.clone();
        Arrays.sort(sorted);
        int[] at = new int[1024];
        float lo = sorted[0], span = Math.max(1e-6f, sorted[n - 1] - lo);
        for (float f : sorted) at[Math.min(1023, (int) ((f - lo) / span * 1024))]++;
        for (int k = 1; k < 1024; k++) at[k] += at[k - 1];
        for (int i = 0; i < n; i++) v[i] = at[Math.min(1023, (int) ((v[i] - lo) / span * 1024))] / (float) n;
        return v;
    }

    private void put(int x, int y, int rgb) {
        if (x < 0 || y < 0 || x >= cols || y >= rows) return;
        int i = y * cols + x;
        thing[i] = rgb;
        land[i] = 2;
    }

    private void box(int x, int y, int w, int h, int rgb) {
        for (int b = 0; b < h; b++) for (int a = 0; a < w; a++) put(x + a, y + b, rgb);
    }

    private void buildLand(Random r) {
        // The jetty: planks on posts, a lamp at its end.
        int jt = Math.round(rows * 0.80f);
        for (int y = jt; y < rows; y++) for (int a = 0; a < 5; a++) put(jettyX + a, y, y % 3 == 0 ? 0x2A1C10 : 0x4A3420);
        box(jettyX - 4, jt, 13, 5, 0x4A3420);
        put(jettyX + 2, jt + 2, 0xFFD890);
        put(jettyX + 1, jt + 2, 0xB07830); put(jettyX + 3, jt + 2, 0xB07830);
        put(jettyX + 2, jt + 1, 0xB07830); put(jettyX + 2, jt + 3, 0xB07830);
        // Houses with a lit window or two, seen as roofs.
        for (int k = 0; k < 4; k++) {
            int w = 15 + r.nextInt(7), hx = Math.round(cols * (0.06f + 0.22f * k)) + r.nextInt(24);
            if (Math.abs(hx + w / 2 - jettyX) < w || Math.abs(hx - mangroveX) < 40) continue;
            int hy = shore[clampI(hx + w / 2, 0, cols - 1)] + 8;
            for (int b = 0; b < 11; b++) for (int a = 0; a < w; a++) put(hx + a, hy + b, b == 5 ? 0x50382A : b < 5 ? 0x2E2018 : 0x3C2A1E);
            put(hx + w / 2, hy - 1, 0xF0B050); put(hx + w / 2 + 1, hy - 1, 0xF0B050);
            put(hx + w / 2, hy - 2, 0x6A4820); put(hx + w / 2 + 1, hy - 2, 0x6A4820);
        }
        // Coconut palms: stars of fronds.
        for (int k = 0; k < 9; k++) {
            int x = r.nextInt(cols);
            if (Math.abs(x - jettyX) < 14) continue;
            int y = shore[x] + 9 + r.nextInt(10);
            float turn = r.nextFloat() * TAU;
            for (int f = 0; f < 7; f++) {
                double a = turn + f * TAU / 7;
                for (int d = 1; d <= 6; d++) {
                    put(x + (int) Math.round(Math.cos(a) * d), y + (int) Math.round(Math.sin(a) * d * 0.9), d > 4 ? 0x12301A : 0x1A4424);
                }
            }
            put(x, y, 0x3A2A18);
        }
        // Mangroves in the corner, where the fireflies live.
        for (int k = 0; k < 26; k++) {
            int x = clampI(mangroveX - 28 + r.nextInt(56), 0, cols - 1), y = shore[x] + 3 + r.nextInt(16), rad = 2 + r.nextInt(3);
            for (int b = -rad; b <= rad; b++) for (int a = -rad; a <= rad; a++) {
                if (a * a + b * b <= rad * rad) put(x + a, y + b, hash(x * 31 + b * 7 + a) % 3 == 0 ? 0x16361E : 0x0E2414);
            }
        }
        // Channel buoys.
        for (int k = 0; k < 2; k++) {
            int bx = buoyX(k), by = buoyY();
            put(bx, by, 0x303030); put(bx + 1, by, 0x303030); put(bx, by + 1, 0x303030); put(bx + 1, by + 1, 0x303030);
        }
    }

    private int buoyX(int k) { return Math.round(cols * (k == 0 ? 0.2f : 0.8f)); }
    private int buoyY() { return Math.round(rows * 0.31f); }

    /** Things that arrive over two weeks of use: a kelong, its lamp, fireflies, more boats, a calf. */
    private void buildExtras() {
        float g = stats == null ? 0 : stats.glowGrowth();
        int d = stats == null ? 0 : stats.glowDays();
        int key = (g > 0.08f && d >= 2 ? 1 : 0) | (g > 0.25f && d >= 3 ? 2 : 0) | (g > 0.45f && d >= 4 ? 4 : 0)
                | (g > 0.7f && d >= 5 ? 8 : 0);
        if (key == extrasKey) return;
        extrasKey = key;
        hasKelong = (key & 1) != 0;
        hasFlies = (key & 2) != 0;
        hasCalf = (key & 8) != 0;
        if (hasKelong) { // a fishing platform on stilts: decks round a net
            int w = 30, h = 22, x = kelongX - w / 2, y = kelongY - h / 2;
            for (int b = 0; b < h; b++) for (int a = 0; a < w; a++) {
                boolean deck = a < 3 || b < 3 || a >= w - 3 || b >= h - 3 || (a >= 14 && a < 16);
                if (deck) put(x + a, y + b, (a + b) % 4 == 0 ? 0x2A1C10 : 0x423020);
                else if (a % 3 == 0 && b % 3 == 0) put(x + a, y + b, 0x16242C);
            }
            box(x + w - 10, y - 2, 10, 9, 0x3A2A20);
            put(x + w - 6, y + 7, 0xFFD890); put(x + w - 5, y + 7, 0xFFD890);
        }
        if ((key & 4) != 0) { // two sampans tied up at the jetty
            int jt = Math.round(rows * 0.80f);
            stamp(SAMPAN, jettyX - 13, jt + 9);
            stamp(SAMPAN, jettyX + 14, jt + 13);
        }
    }

    private void stamp(Sprite s, int cx, int cy) {
        for (int y = 0; y < s.h; y++) for (int x = 0; x < s.w; x++) {
            int c = rgbOf(s.r[y].charAt(x));
            if (c != 0) put(cx - s.h / 2 + y, cy - s.w / 2 + x, dim(c, 0.6f));
        }
    }

    private static int dim(int c, float f) {
        return ((int) (((c >> 16) & 255) * f) << 16) | ((int) (((c >> 8) & 255) * f) << 8) | (int) ((c & 255) * f);
    }

    private static int hash(int i) {
        int h = i * 0x9E3779B1;
        h ^= h >>> 15;
        h *= 0x85EBCA6B;
        return (h ^ (h >>> 13)) & 0x7FFFFFFF;
    }

    private static int clampI(int v, int lo, int hi) { return v < lo ? lo : v > hi ? hi : v; }

    private float rf() { // quick random 0..1 for the per-cell work
        rs ^= rs << 13; rs ^= rs >>> 17; rs ^= rs << 5;
        return (rs >>> 8) / 16777216f;
    }

    // =====================================================================================
    // Colours
    // =====================================================================================

    private final int[] ramp = new int[64];
    private int cText, cSea, cEmber0, cEmber1, cEdge, cInner, cNote;

    /**
     * The glow's own scaling: brightness and evening dimming as everywhere, but only part of the
     * evening's shift away from blue, or the plankton would turn green.
     */
    private int glowColor(int rgb, float extra) {
        float f = Prefs.BRIGHTNESS_FACTOR[prefs.brightness] * extra * (1f - 0.3f * prefs.warmth);
        int r = (int) Math.min(255, ((rgb >> 16) & 255) * f), g = (int) Math.min(255, ((rgb >> 8) & 255) * f * (1 - 0.05f * prefs.warmth));
        int b = (int) Math.min(255, (rgb & 255) * f * (1 - 0.15f * prefs.warmth));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int mix(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private boolean updateColors() {
        int key = prefs.style * 1000 + prefs.theme * 100 + prefs.brightness * 10000 + Math.round(prefs.warmth * 20);
        if (key == colorKey) return false;
        colorKey = key;
        // The plankton's light: deep blue, blue (about 475 nm), cyan, almost white where it is thick.
        int[] stop = {0x000000, 0x04204A, 0x0A58B8, 0x22A8F0, 0x78E0FF, 0xD8FAFF};
        for (int k = 0; k < 64; k++) {
            float f = k / 63f * 5;
            int s = Math.min(4, (int) f);
            ramp[k] = glowColor(mix(stop[s], stop[s + 1], f - s), 1f);
        }
        cSea = prefs.style == 0 ? 0xFF000000 : glowColor(prefs.style == 1 ? 0x020A14 : 0x06182C, 1f);
        // The default theme's letters are plankton blue; the others keep their own colour.
        cText = prefs.theme == 0 ? glowColor(0x8CD8F0, 1f) : prefs.textColor(1f);
        cInner = prefs.theme == 0 ? glowColor(0x1478C0, 1f) : prefs.textColor(0.5f);
        cEmber0 = glowColor(0x062C48, 1f);
        cEmber1 = glowColor(0x0A4468, 1f);
        cEdge = glowColor(0x0E5A84, 1f);
        cNote = glowColor(0x58C4EC, 1f);
        Arrays.fill(textPx, 0);
        for (int i = 0; i < textPx.length; i++) if (text[i] == 1) textPx[i] = cText;
        textChanged = true;
        return true;
    }

    private int baseColor(int i) {
        if (text[i] == 1) return cText;
        if (text[i] == 2) return (hash(i) & 255) < fill[i] * 255 ? mix(cSea, cInner, 0.45f) : cSea;
        if (thing[i] != 0) return prefs.color(thing[i], 1f);
        int h = hash(i);
        if (land[i] == 1) return prefs.color(h % 3 == 0 ? 0x1C1810 : 0x16130D, 1f);
        if (land[i] == 2) return prefs.color(h % 4 == 0 ? 0x2A2218 : 0x221C13, 1f);
        if (halo[i] || eaten[i]) return cSea;
        float in = frac - rank[i];
        if (in > 0) {
            if (in < 0.012f && h % 5 == 0) return cEdge;   // it gathers along its edge
            if (h % 19 == 0) return (h >> 8) % 3 == 0 ? cEmber1 : cEmber0;
        }
        return cSea;
    }

    private float densAt(int i) {
        if (land[i] == 2) return 0;
        float d = eaten[i] ? 0.1f : 0.5f + 0.5f * Math.max(0, Math.min(1, (frac - rank[i]) * 12 + 0.3f));
        if (land[i] == 1) d *= 0.7f;
        // Body clock: not dark by day (or there would be nothing to see), but at its best after dusk.
        return d * (0.75f + 0.25f * (1 - dayLight)) * (1 - 0.2f * moonLit);
    }

    private void composeAll() {
        for (int i = 0; i < base.length; i++) {
            base[i] = baseColor(i);
            dens[i] = densAt(i);
        }
        for (int k = 0; k < nMoon; k++) {
            int i = moonCells[k];
            if (land[i] == 0 && text[i] == 0 && i / cols % 3 != 2) base[i] = moonColors[k];
        }
        fullDirty = true;
    }

    // =====================================================================================
    // The water
    // =====================================================================================

    /** Disturbs a cell. 1 = a boat's wake; more lasts longer. */
    private void stir(int x, int y, float amount) {
        if (x < 0 || y < 0 || x >= cols || y >= rows) return;
        int i = y * cols + x;
        if (land[i] == 2 || amount <= turb[i]) return;
        turb[i] = amount;
        wake(x, y);
    }

    private void wake(int x, int y) {
        int k = (y / TS) * tc + x / TS;
        if (!live[k]) {
            live[k] = true;
            // Rested since it last glowed.
            float back = tileAt[k] == 0 ? 1f : (lastT - tileAt[k]) / 1000f / RECOVER_S;
            int x0 = x / TS * TS, y0 = y / TS * TS;
            for (int b = y0; b < Math.min(rows, y0 + TS); b++) for (int a = x0; a < Math.min(cols, x0 + TS); a++) {
                int i = b * cols + a;
                energy[i] = Math.min(1f, energy[i] + back);
            }
        }
    }

    private void spark(int x, int y, float amount) {
        if (x < 0 || y < 0 || x >= cols || y >= rows) return;
        int i = y * cols + x;
        if (land[i] == 2) return;
        wake(x, y);
        if (amount > flash[i]) flash[i] = amount;
    }

    private void runWater(float dt, long t) {
        float kt = (float) Math.exp(-dt / CALM_S), kf = (float) Math.exp(-dt / FLASH_S), rec = dt / RECOVER_S;
        for (int ty = 0; ty < tr; ty++) for (int tx = 0; tx < tc; tx++) {
            int k = ty * tc + tx;
            if (!live[k]) continue;
            boolean on = false;
            int x1 = Math.min(cols, tx * TS + TS), y1 = Math.min(rows, ty * TS + TS);
            for (int y = ty * TS; y < y1; y++) {
                int i = y * cols + tx * TS;
                for (int x = tx * TS; x < x1; x++, i++) {
                    float tb = turb[i], fl = flash[i];
                    if (energy[i] < 1f) energy[i] = Math.min(1f, energy[i] + rec);
                    if (tb == 0 && fl == 0) { light[i] = 0; continue; }
                    tb *= kt;
                    fl *= kf;
                    float soft = 0;
                    if (tb > THRESHOLD) {
                        float s = Math.min(1f, tb), e = energy[i] * dens[i];
                        if (rf() < s * s * dt * 5f) {           // this cell fires
                            fl = Math.max(fl, (0.45f + 0.75f * rf()) * e);
                            energy[i] = Math.max(0.08f, energy[i] - SPEND);
                        }
                        soft = s * e * 0.46f;
                    } else if (tb < 0.01f) tb = 0;
                    if (fl < 0.02f) fl = 0;
                    turb[i] = tb;
                    flash[i] = fl;
                    light[i] = soft + fl;
                    if (tb > THRESHOLD || fl > 0) on = true;
                }
            }
            live[k] = on;
            touched[k] = true;
            if (!on) tileAt[k] = t;
        }
    }

    private int shade(int i) {
        float l = light[i];
        int b = base[i];
        if (l < 0.03f || land[i] == 2) return b;
        if (text[i] == 1) return mix(b, ramp[63], Math.min(0.85f, l * 0.6f));
        if (halo[i]) l *= 0.3f;
        else if (text[i] == 2) l *= 0.5f;
        int c = ramp[Math.min(63, (int) (l * 56))];
        int r = Math.min(255, ((b >> 16) & 255) + ((c >> 16) & 255));
        int g = Math.min(255, ((b >> 8) & 255) + ((c >> 8) & 255));
        int bl = Math.min(255, (b & 255) + (c & 255));
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private void shadeTile(int k) {
        int x0 = k % tc * TS, y0 = k / tc * TS, x1 = Math.min(cols, x0 + TS), y1 = Math.min(rows, y0 + TS);
        for (int y = y0; y < y1; y++) for (int i = y * cols + x0, e = y * cols + x1; i < e; i++) px[i] = shade(i);
    }

    // ---- particles (bow waves, swirls) and rings ----

    private void particle(float x, float y, float vx, float vy, float life, float amp) {
        if (nP >= MAX_P) return;
        pX[nP] = x; pY[nP] = y; pVx[nP] = vx; pVy[nP] = vy; pAge[nP] = 0; pLife[nP] = life; pAmp[nP] = amp;
        nP++;
    }

    private void ring(float x, float y, float max, float v, float amp) {
        if (nR >= MAX_R) return;
        rX[nR] = x; rY[nR] = y; rR[nR] = 0.5f; rMax[nR] = max; rV[nR] = v; rAmp[nR] = amp;
        nR++;
    }

    private void runParticles(float dt) {
        float slow = (float) Math.exp(-dt / 1.6f);
        for (int k = 0; k < nP; k++) {
            pAge[k] += dt;
            if (pAge[k] >= pLife[k]) {
                nP--;
                pX[k] = pX[nP]; pY[k] = pY[nP]; pVx[k] = pVx[nP]; pVy[k] = pVy[nP]; pAge[k] = pAge[nP]; pLife[k] = pLife[nP]; pAmp[k] = pAmp[nP];
                k--;
                continue;
            }
            pX[k] += pVx[k] * dt; pY[k] += pVy[k] * dt;
            pVx[k] *= slow; pVy[k] *= slow;
            stir((int) pX[k], (int) pY[k], pAmp[k] * (1 - pAge[k] / pLife[k]));
        }
        for (int k = 0; k < nR; k++) {
            rR[k] += rV[k] * dt;
            if (rR[k] > rMax[k]) {
                nR--;
                rX[k] = rX[nR]; rY[k] = rY[nR]; rR[k] = rR[nR]; rMax[k] = rMax[nR]; rV[k] = rV[nR]; rAmp[k] = rAmp[nR];
                k--;
                continue;
            }
            int n = Math.max(4, (int) (TAU * rR[k]));
            float a = rAmp[k] * (1 - 0.6f * rR[k] / rMax[k]);
            for (int j = 0; j < n; j++) {
                double an = j * TAU / n;
                stir((int) (rX[k] + Math.cos(an) * rR[k]), (int) (rY[k] + Math.sin(an) * rR[k]), a);
            }
        }
    }

    // =====================================================================================
    // Boats and animals
    // =====================================================================================

    private static final int FISHER = 0, SPEED = 1, FERRY = 2, SHIP = 3, KAYAK = 4, SAIL = 5,
            DOLPHIN = 6, TURTLE = 7, MANTA = 8, SCHOOL = 9, JELLY = 10, OSTRACOD = 11;

    private static final class Mover {
        int kind, lane;
        Sprite sp;
        float ax, ay, bx, by, cx, cy;   // a curve from a to c, pulled towards b
        float len, speed, s, x, y, hd, px, py;
        float delay;                    // seconds before it sets off (a pod, a group)
        float wash, arm;                // how hard the propeller and the bow stir
        int washW;
        float off, beat, scare;
        float[] fx, fy;
        boolean placed;
        boolean boat() { return kind <= SAIL; }
    }

    private Mover make(int kind, Sprite sp, float speed, float wash, int washW, float arm) {
        Mover m = new Mover();
        m.kind = kind; m.sp = sp; m.speed = speed; m.wash = wash; m.washW = washW; m.arm = arm;
        m.beat = rnd.nextFloat() * 5;
        return m;
    }

    private void path(Mover m, float y0, float y1, float bend, boolean right, int margin) {
        m.ax = right ? -margin : cols + margin;
        m.cx = right ? cols + margin : -margin;
        m.ay = y0; m.cy = y1;
        m.bx = cols / 2f; m.by = (y0 + y1) / 2 + bend;
        float l = 0, qx = m.ax, qy = m.ay;
        for (int k = 1; k <= 20; k++) {
            float u = k / 20f, w = 1 - u;
            float x = w * w * m.ax + 2 * w * u * m.bx + u * u * m.cx, y = w * w * m.ay + 2 * w * u * m.by + u * u * m.cy;
            l += Math.hypot(x - qx, y - qy);
            qx = x; qy = y;
        }
        m.len = l;
        m.lane = -1;
    }

    private boolean laneFree(int lane) {
        for (Mover m : movers) if (m.boat() && m.lane == lane) return false;
        return true;
    }

    private void spawn(Calendar c, long t) {
        if (!prefs.glowLife || feedP >= 0) return;
        int hour = c.get(Calendar.HOUR_OF_DAY);
        if (nextBoatAt == 0) { nextBoatAt = t + 2500; nextAnimalAt = t + 9000; nextJumpAt = t + 5000; nextWalkAt = t + 30_000; }
        if (t >= nextBoatAt) {
            nextBoatAt = t + 14_000 + rnd.nextInt(26_000);
            addBoat(pickBoat(hour), t);
        }
        if (t >= nextAnimalAt) {
            nextAnimalAt = t + 25_000 + rnd.nextInt(35_000);
            boolean any = false;
            for (Mover m : movers) if (!m.boat()) any = true;
            if (!any) {
                int[] set = SunMoon.times(prefs, c);
                int since = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) - set[1];
                int roll = rnd.nextInt(100);
                // Sea fireflies only show in the hour or so after dusk.
                int kind = since > 20 && since < 100 && roll < 40 ? OSTRACOD
                        : roll < 28 ? DOLPHIN : roll < 48 ? SCHOOL : roll < 66 ? TURTLE : roll < 84 ? MANTA : JELLY;
                addAnimal(kind);
            }
        }
        if (t >= nextJumpAt) { // a fish jumps
            nextJumpAt = t + 4000 + rnd.nextInt(9000);
            int x = rnd.nextInt(cols), y = rnd.nextInt(Math.max(1, Math.round(rows * 0.86f)));
            if (!halo[y * cols + x] && text[y * cols + x] == 0) {
                ring(x, y, 5, 5, 0.9f);
                float a = rnd.nextFloat() * TAU;
                int nx = x + Math.round((float) Math.cos(a) * 9), ny = y + Math.round((float) Math.sin(a) * 9);
                ring(nx, ny, 7, 5, 1f);
            }
        }
    }

    private int pickBoat(int hour) {
        int r = rnd.nextInt(100);
        boolean rush = hour >= 5 && hour < 9 || hour >= 17 && hour < 20; // fishermen out and home
        if (hour >= 19 && r < 35) return KAYAK;                          // blue-tears tours
        if (rush && r < 50) return FISHER;
        if (r < 25) return FISHER;
        if (r < 48) return SPEED;
        if (r < 66) return FERRY;
        if (r < 76) return SHIP;
        return r < 88 ? KAYAK : SAIL;
    }

    void addBoat(int kind, long t) {
        int lane = -1;
        if (kind == SPEED && laneFree(2)) lane = 2;                      // across the clock's side
        else if (laneFree(0)) lane = 0;
        else if (laneFree(1)) lane = 1;
        if (lane < 0 || movers.size() > 8) return;
        if (kind == SHIP && lane == 1) kind = FISHER;
        boolean right = rnd.nextBoolean();
        float y = rows * (lane == 0 ? 0.08f + 0.04f * rnd.nextFloat() : 0.20f + 0.04f * rnd.nextFloat());
        int n = kind == KAYAK ? 3 : 1;
        for (int k = 0; k < n; k++) {
            Mover m;
            switch (kind) {
                case SPEED: m = make(kind, SPEEDBOAT, 46, 2.2f, 2, 1.1f); break;
                case FERRY: m = make(kind, FERRYBOAT, 17, 3.2f, 4, 1.2f); break;
                case SHIP: m = make(kind, CARGO, 9, 5f, 6, 1.3f); break;
                case KAYAK: m = make(kind, KAYAKS, 6.5f, 0, 0, 0); break;
                case SAIL: m = make(kind, YACHT, 8, 0.4f, 1, 0.5f); break;
                default: m = make(kind, FISHBOAT, 14, 2.6f, 2, 1.1f); break;
            }
            if (kind == SPEED && lane == 2) {
                // Down past one side of the clock, or the other way (never towards the kelong).
                float yy = rows * (0.06f + 0.1f * rnd.nextFloat()), y2 = rows * (0.45f + 0.2f * rnd.nextFloat());
                path(m, right ? yy : y2, right ? y2 : yy, rows * (0.1f - 0.3f * rnd.nextFloat()), right, 20);
            } else {
                path(m, y + k * 9 - (n - 1) * 4, y + k * 9 - (n - 1) * 4, rows * 0.03f * (rnd.nextFloat() - 0.5f), right, m.sp.w / 2 + 4);
            }
            m.lane = lane;
            m.delay = k * 1.7f;
            movers.add(m);
        }
        if (recording) stats.addBoat();
    }

    void addAnimal(int kind) {
        boolean right = rnd.nextBoolean();
        float y = rows * (0.1f + 0.6f * rnd.nextFloat());
        int n = kind == DOLPHIN ? 3 + (hasCalf ? 1 : 0) : kind == JELLY ? 4 : kind == OSTRACOD ? 7 : 1;
        float y1 = rows * (0.1f + 0.6f * rnd.nextFloat()), bend = rows * (rnd.nextFloat() - 0.5f) * 0.4f;
        for (int k = 0; k < n; k++) {
            Mover m;
            switch (kind) {
                case DOLPHIN: m = make(kind, k == 3 ? CALF : DOLPHINS, 25, 0.8f, 1, 0.35f); break;
                case TURTLE: m = make(kind, TURTLES, 5.5f, 0, 0, 0); break;
                case MANTA: m = make(kind, MANTAS, 9, 0, 0, 0); break;
                case SCHOOL: m = make(kind, null, 9, 0, 0, 0);
                    m.fx = new float[16]; m.fy = new float[16];
                    for (int j = 0; j < 16; j++) { m.fx[j] = (float) rnd.nextGaussian() * 7; m.fy[j] = (float) rnd.nextGaussian() * 4; }
                    break;
                case JELLY: m = make(kind, null, 2.2f, 0, 0, 0); break;
                default: m = make(kind, null, 0, 0, 0, 0); break;
            }
            path(m, y + (k % 3) * 10 - 10, y1 + (k % 3) * 10 - 10, bend, right, 22);
            m.delay = kind == DOLPHIN ? k * 0.5f + rnd.nextFloat() * 0.3f : 0;
            m.off = k;
            if (kind == JELLY || kind == OSTRACOD) { // already in the bay, beside the clock
                m.x = Math.round(cols * (right ? 0.84f : 0.04f) + rnd.nextInt(Math.max(1, cols / 9)));
                m.y = rows * (kind == JELLY ? 0.35f + 0.35f * rnd.nextFloat() : 0.66f);
                if (kind == OSTRACOD) m.x = cols * (right ? 0.82f : 0.05f) + k * cols * 0.018f;
                m.hd = rnd.nextFloat() * TAU;
                m.len = kind == JELLY ? 80 : 26;  // seconds
            }
            movers.add(m);
        }
        if (recording && kind == DOLPHIN) stats.addDolphins();
    }

    private void runMovers(float dt, long t) {
        for (Iterator<Mover> it = movers.iterator(); it.hasNext(); ) {
            Mover m = it.next();
            if (m.delay > 0) { m.delay -= dt; continue; }
            m.beat += dt;
            if (m.kind == JELLY || m.kind == OSTRACOD) {
                m.s += dt;
                if (m.s > m.len) { it.remove(); continue; }
                if (m.kind == JELLY) runJelly(m, dt); else runOstracod(m);
                continue;
            }
            float before = m.s;
            float sp = m.speed * (1 + m.scare * 1.5f);
            if (m.kind == KAYAK || m.kind == TURTLE) sp *= 0.75f + 0.25f * (float) Math.sin(m.beat * 4.5f);
            m.s += sp * dt;
            if (m.s >= m.len) { it.remove(); continue; }
            float u = m.s / m.len, w = 1 - u;
            m.px = m.x; m.py = m.y;
            m.x = w * w * m.ax + 2 * w * u * m.bx + u * u * m.cx;
            m.y = w * w * m.ay + 2 * w * u * m.by + u * u * m.cy;
            float dx = w * (m.bx - m.ax) + u * (m.cx - m.bx), dy = w * (m.by - m.ay) + u * (m.cy - m.by);
            m.hd = (float) Math.atan2(dy, dx);
            if (!m.placed) { m.placed = true; m.px = m.x; m.py = m.y; }
            float co = (float) Math.cos(m.hd), si = (float) Math.sin(m.hd);
            if (m.kind == SCHOOL) { runSchool(m, dt); continue; }
            float half = m.sp.w / 2f;
            if (m.wash > 0) trail(m.px - co * half, m.py - si * half, m.x - co * half, m.y - si * half, m.washW, m.wash);
            if (m.arm > 0) {
                // Bow waves: two arms spreading at the Kelvin angle (about 19.5 degrees).
                int n = (int) (m.s / 1.5f) - (int) (before / 1.5f);
                float v = Math.min(8.5f, sp * 0.354f) + 0.5f;
                for (int k = 0; k < Math.min(n, 8); k++) {
                    float back = half * 0.8f - k * 1.5f, life = (m.kind == SHIP || m.kind == FERRY ? 5f : 3f) * (0.8f + 0.4f * rf());
                    float bx = m.x + co * back, by = m.y + si * back;
                    float jv = v * (0.85f + 0.3f * rf()), hw = m.sp.h * 0.3f;
                    particle(bx - si * hw, by + co * hw, -si * jv, co * jv, life, m.arm);
                    particle(bx + si * hw, by - co * hw, si * jv, -co * jv, life, m.arm);
                }
            }
            if (m.kind == KAYAK) { // paddles, left then right
                int st = (int) (m.beat * 1.4f);
                if (st != (int) ((m.beat - dt) * 1.4f)) {
                    float side = st % 2 == 0 ? 4 : -4;
                    ring(m.x - si * side, m.y + co * side, 2.5f, 4, 1.1f);
                }
                trail(m.px - co * half, m.py - si * half, m.x - co * half, m.y - si * half, 0, 0.35f);
            } else if (m.kind == DOLPHIN) {
                // Up for a breath now and then.
                if ((int) ((m.beat + m.off) / 2.6f) != (int) ((m.beat - dt + m.off) / 2.6f)) {
                    ring(m.x, m.y, 6, 8, 1.1f);
                    for (int k = 0; k < 12; k++) spark((int) (m.x + rnd.nextInt(9) - 4), (int) (m.y + rnd.nextInt(9) - 4), 1.1f);
                }
            }
        }
        // Fish scatter from anything big that comes near.
        for (Mover f : movers) {
            if (f.kind != SCHOOL) continue;
            for (Mover m : movers) {
                if ((m.boat() || m.kind == DOLPHIN) && m.delay <= 0 && Math.abs(m.x - f.x) < 34 && Math.abs(m.y - f.y) < 26) f.scare = Math.max(f.scare, 1f);
            }
        }
    }

    /** Churned water between two points. */
    private void trail(float x0, float y0, float x1, float y1, int w, float amp) {
        float dx = x1 - x0, dy = y1 - y0, d = (float) Math.hypot(dx, dy);
        int n = Math.max(1, Math.round(d));
        if (d < 0.01f) return;
        float nx = -dy / d, ny = dx / d;
        for (int k = 1; k <= n; k++) {
            float x = x0 + dx * k / n, y = y0 + dy * k / n;
            for (int j = -w; j <= w; j++) {
                float edge = 1 - Math.abs(j) / (w + 1f);
                stir(Math.round(x + nx * j), Math.round(y + ny * j), amp * (0.45f + 0.55f * edge) * (0.6f + 0.4f * rf()));
            }
            if (w > 0 && rf() < 0.3f) { // swirls widen the wake as it ages
                float side = rf() < 0.5f ? 1 : -1;
                particle(x + nx * w * side, y + ny * w * side, nx * side * (0.6f + rf()), ny * side * (0.6f + rf()), 2.5f + 2 * rf(), amp * 0.5f);
            }
        }
    }

    private void runSchool(Mover m, float dt) {
        m.scare = Math.max(0, m.scare - dt * 0.5f);
        if (rf() < dt * 0.12f) m.scare = 1f;                    // something startles them
        float spread = 1 + m.scare * 1.2f;
        for (int k = 0; k < m.fx.length; k++) {
            float wob = (float) Math.sin(m.beat * 2 + k);
            int x = Math.round(m.x + m.fx[k] * spread + wob), y = Math.round(m.y + m.fy[k] * spread + wob * 0.7f);
            // Cruising they barely show; darting, each draws a streak.
            stir(x, y, 0.3f + m.scare);
            if (m.scare > 0.3f) {
                stir(x - Math.round((float) Math.cos(m.hd)), y - Math.round((float) Math.sin(m.hd)), m.scare);
                spark(x, y, 0.9f * m.scare);
            }
        }
    }

    /** Jellyfish make their own light: a ring that pulses as they swim. */
    private void runJelly(Mover m, float dt) {
        float beat = (float) Math.sin(m.beat * 2.2f + m.off * 1.3f);
        float sp = 1.2f + Math.max(0, beat) * 2;
        m.hd += (rf() - 0.5f) * dt;
        m.x += Math.cos(m.hd) * sp * dt; m.y += Math.sin(m.hd) * sp * dt;
        float fade = Math.min(1, Math.min(m.s / 4, (m.len - m.s) / 4));
        float r = 3.2f - 0.7f * beat;
        for (int k = 0; k < 18; k++) {
            double a = k * TAU / 18;
            spark((int) (m.x + Math.cos(a) * r), (int) (m.y + Math.sin(a) * r), fade * (0.95f + 0.45f * beat));
        }
        spark((int) m.x, (int) m.y, fade * 1.3f);
    }

    /** Sea fireflies: each hangs a string of dots in the water, one after the other. */
    private void runOstracod(Mover m) {
        int dot = (int) ((m.s - m.off * 1.4f) / 0.45f);
        if (dot < 0 || dot >= 16 || m.scare == dot + 1) return;
        m.scare = dot + 1;
        int x = Math.round(m.x + (float) Math.sin(dot * 0.5f) * 2), y = Math.round(m.y - dot * rows * 0.018f);
        spark(x, y, 1.6f);
        stir(x, y, 2.4f);
        stir(x + 1, y, 1.2f);
    }

    // ---- the seconds hand ----

    private void runSampan(Calendar c, long t, float dt, boolean animate) {
        int sec = c.get(Calendar.SECOND), minute = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        float s = (sec + (animate ? c.get(Calendar.MILLISECOND) / 1000f : 0)) / 60f;
        boolean right = minute % 2 == 0;
        float x0 = 16, x1 = cols - 16;
        sampX = right ? x0 + s * (x1 - x0) : x1 - s * (x1 - x0);
        sampY = rows * 0.725f + (float) Math.sin(sampX / cols * 11 + day) * rows * 0.012f;
        float want = right ? 0 : (float) Math.PI;
        float turn = Math.min(1f, s * 60 / 2.5f);             // comes about in the first seconds
        sampHd = animate ? want + (1 - turn) * (float) Math.PI : want;
        if (!animate) { lastSampX = -1; return; }
        if (lastSampX >= 0 && Math.abs(sampX - lastSampX) < 12) {
            float co = (float) Math.cos(sampHd), si = (float) Math.sin(sampHd);
            float h = SAMPAN.w / 2f;
            trail(lastSampX - co * h, lastSampY - si * h, sampX - co * h, sampY - si * h, 1, 2f);
            int step = (int) (t / 190);
            if (step != lastStroke) {
                lastStroke = step;
                float v = 3f;
                particle(sampX + co * h - si * 2, sampY + si * h + co * 2, -si * v, co * v, 2.6f, 1f);
                particle(sampX + co * h + si * 2, sampY + si * h - co * 2, si * v, -co * v, 2.6f, 1f);
            }
        }
        lastSampX = sampX; lastSampY = sampY;
        if (netAt >= 0 && t - netAt < 2600) {
            // The net flies open, lands as a ring, and sinks through the plankton.
            float p = (t - netAt) / 2600f;
            float r = 11 * Math.min(1f, p * 4);
            int n = (int) (TAU * r) + 6;
            if (p < 0.5f) for (int k = 0; k < n; k++) {
                double a = k * TAU / n;
                stir((int) (netX + Math.cos(a) * r), (int) (netY + Math.sin(a) * r), 1.6f);
            }
            if (p > 0.22f && p < 0.6f) for (int k = 0; k < 40; k++) {
                double a = rf() * TAU;
                float d = (float) Math.sqrt(rf()) * r;
                stir((int) (netX + Math.cos(a) * d), (int) (netY + Math.sin(a) * d), 0.9f);
            }
        }
    }

    private void castNet(long t) {
        netAt = t;
        netX = sampX + (sampX < cols / 2f ? 18 : -18);
        netY = sampY - 12;
        if (recording) stats.addCast();
    }

    // ---- the shore ----

    private void runShore(float dt, long t) {
        if (t >= nextWaveAt) {
            waveAt = t;
            nextWaveAt = t + 8500 + rnd.nextInt(3500);
            waveSeed = rnd.nextInt(1000);
        }
        if (waveAt >= 0) {
            float age = (t - waveAt) / 1000f;
            if (age > 9) waveAt = -1;
            for (int x = 0; x < cols && waveAt >= 0; x++) {
                // Each stretch arrives in its own time and with its own force; it peels along.
                float late = 1.5f + 1.4f * (float) Math.sin(x / 61f + waveSeed) ;
                float force = 0.6f + 0.6f * (float) Math.sin(x / 37f + waveSeed * 1.7f);
                if (force < 0.2f) continue;
                float d = 14 - (age - late) * 5.2f + (float) Math.sin(x / 9f + waveSeed) * 0.8f; // cells from the shore
                if (d > 9 || d < -6) continue;            // a swell that hasn't broken stays dark
                float run = d > 0 ? d : d * 0.75f;        // it runs up the sand, slowing
                int y = shore[x] - Math.round(run);
                stir(x, y, force * (d > 0 ? 1f : 0.8f));
                if (d < 6) stir(x, y - 1, force * 0.8f);
                if (d < 3 && rf() < 0.5f) stir(x, y - 2, force * 0.6f);
                if (d < 6 && rf() < 0.06f) spark(x, y, force);
            }
        }
        // Someone walking on the wet sand: each footprint lights.
        if (!prefs.glowLife) { walkX = -1; return; }
        if (walkX < 0 && nextWalkAt > 0 && t >= nextWalkAt) {
            walkDir = rnd.nextBoolean() ? 1 : -1;
            walkX = walkDir > 0 ? 1 : cols - 2;
        }
        if (walkX >= 0) {
            walkX += walkDir * 4.5f * dt;
            if (walkX < 1 || walkX > cols - 2) { walkX = -1; nextWalkAt = t + 120_000 + rnd.nextInt(180_000); return; }
            int step = (int) (walkX / 3);
            if (step != lastStep) {
                lastStep = step;
                int x = (int) walkX, y = walkY() + (step % 2 == 0 ? 1 : -1);
                stir(x, y, 2f); stir(x + 1, y, 2f);
                spark(x, y, 1f);
            }
        }
    }

    private int walkY() { return shore[clampI((int) walkX, 0, cols - 1)] + 2; }

    private void runRain(Calendar c, float dt) {
        raining = false;
        if (!prefs.kampungWeather || storm == null || demoStart >= 0) return;
        int into = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) - storm[0];
        if (into < 0 || into >= Math.min(8, storm[1])) return;   // a shower: every drop sets off a spark
        raining = true;
        int n = (int) (dt * 40 + rf());
        for (int k = 0; k < n; k++) {
            int x = rnd.nextInt(cols), y = rnd.nextInt(rows);
            spark(x, y, 0.9f);
            if (rf() < 0.35f) ring(x, y, 2.5f, 6, 0.6f);
        }
    }

    // =====================================================================================
    // Start and end of the day
    // =====================================================================================

    /** When the screensaver starts, a swell runs out from the shore and lights the whole bay. */
    void startSweep(long t) { sweepStart = t; }

    void startQuick(long t) { if (quickStart < 0) quickStart = t; }
    /** The quick sweep at midnight is crossing the bay. */
    boolean clearing(long t) { return quickStart >= 0 && t - quickStart < QUICK_MS; }
    /** The bloom has been eaten: the day is over. */
    boolean cleared() { return eatenP >= 0.97f; }

    void startDemo(long t, Calendar c) {
        demoStart = t;
        demoFrom = Math.max(0.6f, minuteOfDay(c) / 1440f);
    }
    boolean demoOver(long t) { return demoStart >= 0 && t - demoStart > DEMO_MS + 3000; }

    boolean busy() {
        if (sweepStart >= 0 || quickStart >= 0 || feedP >= 0 || raining) return true;
        for (Mover m : movers) if (m.delay <= 0 && (m.kind == SPEED || m.kind == DOLPHIN)) return true;
        return false;
    }

    /** Only the sampan, the waves and slow swimmers: a few frames a second less will do. */
    boolean quiet() {
        for (int k = 0; k < movers.size(); k++) {
            Mover m = movers.get(k);
            if (m.boat() && m.kind != KAYAK && m.kind != SAIL && m.kind != SHIP) return false;
        }
        return noteStart < 0;
    }

    /** The shark and the rain are fine at a calmer rate than a speedboat. */
    boolean slowBusy() {
        if (sweepStart >= 0 || quickStart >= 0) return false;
        for (Mover m : movers) if (m.delay <= 0 && m.kind == SPEED) return false;
        return true;
    }

    private static int minuteOfDay(Calendar c) { return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE); }

    private void updateDay(Calendar c, long t, boolean allowed) {
        frac = Math.max(0.02f, minuteOfDay(c) / 1440f);
        feedP = -1;
        if (demoStart >= 0) {
            frac = demoFrom;
            feedP = Math.min(1f, (t - demoStart) / (float) DEMO_MS);
        } else if (quickStart < 0) {
            int vm = Prefs.VACUUM_MIN[prefs.glowFeed];
            long ms = (minuteOfDay(c) * 60L + c.get(Calendar.SECOND)) * 1000 + c.get(Calendar.MILLISECOND);
            long from = DAY_MS - vm * 60_000L;
            // It is done a few seconds early, so the bay is empty when the day turns.
            if (vm > 0 && allowed && ms >= from) feedP = Math.min(1f, (ms - from) / (vm * 60_000f - 3000f));
        } else {
            frac = 1f; // the old day's bloom, until the sweep has cleared it
        }
        if (feedP >= 0) {
            if (!feedCounted && recording && demoStart < 0) { feedCounted = true; stats.addShark(); }
            eatUpTo(feedP);
        }
    }

    private int laneH() { return (int) Math.ceil(rows * 0.93f / LANES); }

    /** Everything the shark has swum over so far is eaten (also after starting part-way). */
    private void eatUpTo(float p) {
        if (p <= eatenP) return;
        float from = Math.max(0, eatenP) * LANES, to = p * LANES;
        eatenP = p;
        int lh = laneH(), run = cols + SHARK * 2;
        for (int k = (int) from; k < LANES && k < to; k++) {
            float a = Math.max(0, from - k), b = Math.min(1, to - k);
            // Cleared once it has passed, so its own wake still lights.
            int x0 = (int) (a * run) - SHARK, x1 = (int) (b * run) - SHARK + 2;
            for (int s = Math.max(0, x0); s < Math.min(cols, x1); s++) {
                int x = k % 2 == 0 ? s : cols - 1 - s;
                int wob = (int) (4 * Math.sin(x / 17f + k) + 2 * Math.sin(x / 5f)) + hash(x * 7 + k) % 4;
                for (int y = Math.max(0, k * lh - 6); y < Math.min(rows, (k + 1) * lh + wob + (k == LANES - 1 ? rows : 0)); y++) eat(x, y);
            }
        }
    }

    private void eat(int x, int y) {
        int i = y * cols + x;
        if (eaten[i]) return;
        eaten[i] = true;
        base[i] = baseColor(i);
        dens[i] = densAt(i);
        touched[(y / TS) * tc + x / TS] = true;
    }

    private void runSweeps(long t) {
        if (sweepStart >= 0) {
            float p = (t - sweepStart) / (float) SWEEP_MS;
            if (p >= 1) sweepStart = -1;
            else for (int x = 0; x < cols; x++) {
                float f = rows * 0.93f * (1 - p) + (float) Math.sin(x / 47f + day) * 9;
                for (int b = 0; b < 5; b++) if (rf() < 0.75f) stir(x, (int) f + b, 1.1f - b * 0.12f);
            }
        }
        if (quickStart >= 0) {
            float p = Math.min(1f, (t - quickStart) / (float) QUICK_MS);
            eatenP = Math.max(eatenP, p);
            for (int y = 0; y < rows; y++) {
                int f = (int) (p * (cols + 30) + Math.sin(y / 31f) * 8);
                for (int b = 0; b < 4; b++) stir(f + b, y, 1.2f);
                for (int x = Math.max(0, f - 60); x < Math.min(cols, f); x++) eat(x, y);
            }
        }
    }

    // =====================================================================================
    // Text
    // =====================================================================================

    private void layoutText(Calendar c, long wall, boolean fresh) {
        List<ClockText.Slot> next = ClockText.layout(prefs, c, cols, rows);
        HashSet<String> ids = new HashSet<>();
        for (ClockText.Slot s : next) ids.add(s.id);
        if (!fresh) for (ClockText.Slot s : slots) {   // a letter that goes drifts apart as sparks
            if (ids.contains(s.id)) continue;
            for (int k = 0; k < s.cells.length; k += 3) {
                int i = s.cells[k];
                particle(i % cols, i / cols, (rf() - 0.5f) * 7, (rf() - 0.5f) * 7, 1.2f + 1.5f * rf(), 1f);
            }
            born.remove(s.id);
        }
        Arrays.fill(text, (byte) 0);
        Arrays.fill(halo, false);
        slots = next;
        if (fresh) ages(c, wall);
        for (ClockText.Slot s : slots) {
            boolean isNew = !born.containsKey(s.id);
            if (isNew) born.put(s.id, wall);
            for (int[] part : new int[][]{s.cells, s.lids}) for (int i : part) {
                text[i] = 1;
                if (isNew && !fresh) { stir(i % cols, i / cols, 1.8f); spark(i % cols, i / cols, 1.2f); }
            }
            for (int i : s.inner) text[i] = 2;
        }
        for (ClockText.Slot s : slots) for (int[] part : new int[][]{s.cells, s.lids}) for (int i : part) {
            int x = i % cols, y = i / cols;
            for (int b = -2; b <= 2; b++) for (int a = -2; a <= 2; a++) {
                int xx = x + a, yy = y + b;
                if (xx >= 0 && yy >= 0 && xx < cols && yy < rows && text[yy * cols + xx] == 0) halo[yy * cols + xx] = true;
            }
        }
        Arrays.fill(textPx, 0);
        for (int i = 0; i < textPx.length; i++) if (text[i] == 1) textPx[i] = cText;
        textChanged = true;
    }

    /** Starting up: how long each character has already been showing (up to an hour). */
    private void ages(Calendar c, long wall) {
        born.clear();
        HashSet<String> alive = new HashSet<>();
        for (ClockText.Slot s : slots) alive.add(s.id);
        for (int back = 1; back <= 60 && !alive.isEmpty(); back++) {
            Calendar b = (Calendar) c.clone();
            b.add(Calendar.MINUTE, -back);
            HashSet<String> then = ClockText.ids(prefs, b, cols, rows);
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

    /** Plankton gathers inside letters that stay: full after an hour (the date: over the day). */
    private void growFill(Calendar c, long wall) {
        for (ClockText.Slot s : slots) {
            Long b = born.get(s.id);
            float f = s.part == 'd' ? minuteOfDay(c) / 1440f : b == null ? 0 : Math.min(1f, (wall - b) / 3_600_000f);
            for (int i : s.inner) fill[i] = 0.08f + 0.8f * f;
        }
    }

    private void note(Calendar c, long t, boolean animate) {
        int h = c.get(Calendar.HOUR_OF_DAY);
        if (stats == null || !animate || feedP >= 0) { noteStart = -1; return; }
        if (noteStart < 0 && h % 2 == 0 && c.get(Calendar.MINUTE) == 20 && c.get(Calendar.SECOND) < 30 && noteHour != h) {
            noteHour = h;
            String msg = stats.glowMessage(c, h / 2);
            if (msg == null) return;
            noteStart = t;
            noteVisBefore = 0;
            int sc = Math.max(1, Math.round(rows / 135f));
            noteChars = TypedLine.cells(msg, TypedLine.centred(msg, sc, cols), Math.round(rows * 0.155f), sc, cols, rows);
        }
        if (noteStart < 0) return;
        if (t - noteStart > NOTE_MS) { noteStart = -1; return; }
        int vis = TypedLine.visible(noteChars.length, t - noteStart, NOTE_MS);
        for (int k = 0; k < vis; k++) for (int i : noteChars[k]) {
            if (k >= noteVisBefore) spark(i % cols, i / cols, 1f);
            plot(i % cols, i / cols, cNote, false);
        }
        noteVisBefore = Math.max(vis, noteVisBefore);
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================

    /** under: in the water, so letters and built things cover it. */
    private void plot(int x, int y, int argb, boolean under) {
        if (x < 0 || y < 0 || x >= cols || y >= rows) return;
        int i = y * cols + x;
        if (under && (text[i] == 1 || land[i] == 2)) return;
        px[i] = argb;
        touched[(y / TS) * tc + x / TS] = true;
    }

    private int rgbOf(char ch) {
        switch (ch) {
            case 'h': return 0x3A2A1C; // hull, dark
            case 'w': return 0x6E5236; // wood
            case 'g': return 0x50565E; // grey steel
            case 'd': return 0x262A30; // dark steel
            case 'l': return 0x8A8E94; // light deck
            case 'r': return 0x7A2E24; // rust red box
            case 'b': return 0x24506E; // blue box
            case 'y': return 0x7A6A28; // yellow box
            case 'e': return 0x2E6A4A; // green box
            case 'm': return 0xE0A860; // skin, hat
            case 's': return 0xB8B4A8; // sail
            case 'W': return 0xFFE8B0; // white light
            case 'R': return 0xFF3020; // port light
            case 'G': return 0x20E060; // starboard light
            case 'k': return 0x0A141C; // an animal's dark back
            case 'K': return 0x142430;
            case 't': return 0x1C2E1E; // turtle shell
            case 'T': return 0x2A4430;
            case 'o': return 0xB8502A; // kayak
            default: return 0;
        }
    }

    /**
     * A sprite (bow to the right) turned to its heading. rim > 0: the water along its edge is
     * stirred, so it is outlined in light. bend: sways like a swimming body, by that many cells.
     */
    private void draw(Sprite s, float cx, float cy, float hd, boolean under, float rim, float bend, float phase) {
        float co = (float) Math.cos(hd), si = (float) Math.sin(hd);
        int R = (int) Math.ceil(Math.hypot(s.w, s.h) / 2) + 2;
        int x0 = Math.round(cx), y0 = Math.round(cy);
        for (int dy = -R; dy <= R; dy++) for (int dx = -R; dx <= R; dx++) {
            float u = dx * co + dy * si, v = -dx * si + dy * co;
            if (bend != 0) v -= bend * (0.5f - u / s.w) * (float) Math.sin(phase + u * 0.35f);
            int c = at(s, u, v);
            if (c != 0) plot(x0 + dx, y0 + dy, prefs.color(c, 1f), under);
            else if (rim > 0 && (at(s, u + 1, v) != 0 || at(s, u - 1, v) != 0 || at(s, u, v + 1) != 0 || at(s, u, v - 1) != 0)) {
                stir(x0 + dx, y0 + dy, rim * (0.7f + 0.3f * (u / s.w + 0.5f)));
            }
        }
    }

    private int at(Sprite s, float u, float v) {
        int x = (int) Math.floor(u + s.w / 2f + 0.001f), y = (int) Math.floor(v + s.h / 2f + 0.001f);
        if (x < 0 || y < 0 || x >= s.w || y >= s.h) return 0;
        return rgbOf(s.r[y].charAt(x));
    }

    private void drawMovers(long t) {
        for (int pass = 0; pass < 2; pass++) for (Mover m : movers) {
            if (m.delay > 0 || m.sp == null || m.boat() != (pass == 1) || !m.placed) continue;
            switch (m.kind) {
                case DOLPHIN: draw(m.sp, m.x, m.y, m.hd, true, 0.75f + 0.25f * (float) Math.sin(m.beat * 7), 0, 0); break;
                case TURTLE: {
                    boolean stroke = (m.beat % 1.5f) < 0.5f;
                    draw(stroke ? TURTLES2 : TURTLES, m.x, m.y, m.hd, true, stroke ? 0.85f : 0.1f, 0, 0);
                    break;
                }
                case MANTA: {
                    float b = (float) Math.sin(m.beat * 2.4f);
                    draw(b > 0 ? MANTAS : MANTAS2, m.x, m.y, m.hd, true, 0.5f + 0.6f * Math.max(0, b), 0, 0);
                    break;
                }
                case KAYAK: draw(m.sp, m.x, m.y, m.hd, false, 0.2f, 0, 0); break;
                case SAIL: draw(m.sp, m.x, m.y, m.hd, false, 0.3f, 0, 0); break;
                default: draw(m.sp, m.x, m.y, m.hd, false, 0.85f, 0, 0);
            }
        }
    }

    /** The whale shark: mouth open, a lane at a time across the bay. */
    private void drawShark(long t) {
        if (feedP < 0 || feedP >= 1f) return;
        float q = feedP * LANES;
        int k = Math.min(LANES - 1, (int) q);
        float p = q - k;
        int run = cols + SHARK * 2;
        boolean right = k % 2 == 0;
        float mouth = p * run;            // along the lane
        float dir = right ? 1 : -1;
        float mx = right ? mouth : cols - 1 - mouth;
        float cy = Math.min((k + 0.5f) * laneH() + 2, rows * 0.84f);
        float ph = t / 420f;
        int half = 28;
        for (int a = -6; a <= SHARK + 2; a++) {        // cells back from the mouth
            float u = a / (float) SHARK;
            float bendY = (float) Math.sin(ph - u * 3.6f) * 10 * u * u;
            float w = u < 0 || u > 1 ? -1 : u < 0.1f ? 9 + 3.5f * u / 0.1f : u < 0.34f ? 12.5f : 12.5f - 11 * Math.min(1f, (u - 0.34f) / 0.5f);
            if (u > 0.84f && u <= 1) w = 1.4f;
            int x = Math.round(mx - dir * a);
            for (int b = -half; b <= half; b++) {
                float v = b;
                int y = Math.round(cy + bendY + b);
                float av = Math.abs(v);
                // Side fins, swept back.
                float f = (av - 11) / 15f, lead = 0.28f + 0.13f * f, back = 0.38f + 0.07f * f;
                boolean fin = f > 0 && f < 1 && u > lead && u < back;
                if (av <= w || fin) {
                    int h = hash((a / 4) * 131 + ((b + 64) / 4) * 7);
                    boolean spot = av < w - 1.5f && a > 5 && (a & 3) == 0 && (b & 3) == 0 && h % 4 != 0;
                    int c = a < 3 && a >= 0 && av < 7 ? 0x04080C : spot ? 0x6A94A8 : fin && av > w ? 0x0A1620 : b < 0 ? 0x0E1E2C : 0x0C1A26;
                    plot(x, y, prefs.color(c, 1f), true);
                } else if ((w > 0 && av <= w + 1.8f) || (f > 0 && f < 1.1f && u > lead - 0.02f && u < back + 0.02f)) {
                    stir(x, y, 1.6f);
                } else if (a < 0 && av < 9 + a * -0.3f && rf() < 0.35f) {
                    stir(x, y, 1.1f);                    // pushed ahead of the mouth
                }
            }
            if (a > SHARK - 6) for (int b = -3; b <= 3; b++) stir(x, Math.round(cy + bendY + b), 1.5f);
        }
    }

    private int lampColor(int fest, int k) {
        switch (fest) {
            case Festivals.CNY: return 0xF03020;
            case Festivals.RAYA: return k % 2 == 0 ? 0xFFC050 : 0x60D060;
            case Festivals.DEEPAVALI: return k % 2 == 0 ? 0xFFA030 : 0xE050A0;
            case Festivals.MERDEKA: case Festivals.MSIA: return new int[]{0xF03028, 0xF0F0F0, 0x4060F0, 0xF8D030}[k % 4];
            case Festivals.XMAS: return k % 2 == 0 ? 0xE03028 : 0x30C050;
            default: return new int[]{0xF8D060, 0xE060C0, 0x60D0E0}[k % 3];
        }
    }

    /** Festival days: little lamps set afloat, one more each quarter of an hour from 07:00. */
    private void drawLamps(Calendar c, long t) {
        int fest = Festivals.of(prefs, c);
        if (fest == Festivals.NONE || feedP >= 0) return;
        int n = Math.max(0, Math.min(8, (minuteOfDay(c) - 420) / 15 + 1));
        for (int k = 0; k < n; k++) {
            double ph = t / 9000.0 + k * 1.7;
            int x = Math.round(cols * (0.08f + 0.12f * k)) + (int) Math.round(Math.sin(ph) * 5);
            int y = Math.round(rows * 0.785f) + (int) Math.round(Math.cos(ph * 0.8) * 3) + (k % 2) * 6;
            int col = lampColor(fest, k);
            boolean hi = (t / 400 + k) % 3 != 0;
            for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) {
                plot(x + a, y + b, prefs.color(col, a == 0 && b == 0 ? 1f : a * b != 0 ? 0.25f : hi ? 0.6f : 0.45f), true);
            }
        }
    }

    private void drawSmall(Calendar c, long t, boolean animate) {
        // Channel buoys blink, red to port and green to starboard.
        for (int k = 0; k < 2; k++) {
            boolean on = animate && (t + k * 2000) % 4000 < 600;
            int bx = buoyX(k), by = buoyY();
            int col = prefs.color(k == 0 ? 0xFF3020 : 0x20E060, on ? 1f : 0.18f);
            plot(bx, by, col, false); plot(bx + 1, by, col, false);
            plot(bx, by + 1, col, false); plot(bx + 1, by + 1, col, false);
        }
        // Fireflies in the mangroves, nearly in step (like the kelip-kelip of Kuala Selangor).
        if (hasFlies && animate) for (int k = 0; k < flies.length; k++) {
            if ((t + (k % 5) * 70) % 1500 < 420) plot(flies[k] % cols, flies[k] / cols, prefs.color(0xB8E850, 0.9f), false);
        }
        if (walkX >= 0 && animate) {
            int x = (int) walkX, y = walkY();
            plot(x, y, prefs.color(0x8A7050, 1f), false);
            plot(x, y + 1, prefs.color(0x5A4A60, 1f), false);
            plot(x + 1, y, prefs.color(0x5A4A60, 1f), false);
        }
    }

    // =====================================================================================
    // Per frame
    // =====================================================================================

    /** animate = false: no light show, just the sampan ticking. draw = false: only the text is kept. */
    void update(Calendar c, long t, boolean animate, boolean feedAllowed, boolean draw) {
        long wall = c.getTimeInMillis();
        float dt = lastT < 0 ? 0 : Math.min(0.25f, (t - lastT) / 1000f);
        lastT = t;
        boolean gap = lastWall == 0 || Math.abs(wall - lastWall) > 120_000;
        lastWall = wall;
        int minute = minuteOfDay(c);
        boolean recompose = updateColors();

        System.arraycopy(touched, 0, wasTouched, 0, touched.length);
        Arrays.fill(touched, false);
        updateDay(c, t, feedAllowed);

        String key = ClockText.key(prefs, c);
        if (!key.equals(shownKey)) {
            layoutText(c, wall, shownKey.isEmpty() || gap);
            shownKey = key;
            recompose = true;
        }
        boolean turned = minute != lastMinute && lastMinute >= 0 && !gap;
        if (minute != lastMinute) {
            lastMinute = minute;
            dayLight = SunMoon.daylight(prefs, c);
            boolean night = !SunMoon.isDay(prefs, c);
            moonLit = night ? (float) (1 - Math.cos(TAU * Sun.moonPhase(wall))) / 2 : 0;
            nMoon = 0;
            if (night) {
                int max = SunMoon.maxCells(rows);
                if (moonCells.length < max) { moonCells = new int[max]; moonColors = new int[max]; }
                nMoon = SunMoon.draw(prefs, c, cols, rows, Math.round(rows * 0.28f), Math.round(rows * 0.09f), moonCells, moonColors);
                for (int k = 0; k < nMoon; k++) moonColors[k] = mix(0xFF000000, moonColors[k], 0.45f); // a reflection
            }
            buildExtras();
            growFill(c, wall);
            recompose = true;
        }
        if (!draw) { stale = true; movers.clear(); nP = nR = 0; return; }
        if (recompose || stale) { stale = false; composeAll(); }

        if (animate) {
            runSampan(c, t, dt, true);
            if (turned) castNet(t);
            spawn(c, t);
            runMovers(dt, t);
            runShore(dt, t);
            runRain(c, dt);
            runSweeps(t);
            runParticles(dt);
            // At rest a cell goes off by itself now and then.
            int n = (int) (dt * 12 * frac + rf());
            for (int k = 0; k < n; k++) {
                int i = (int) (rf() * (px.length - 1));
                if (land[i] == 0 && text[i] == 0 && !eaten[i] && frac > rank[i]) spark(i % cols, i / cols, 0.25f + 0.5f * rf());
            }
            runWater(dt, t);
        } else {
            runSampan(c, t, dt, false);
            movers.clear();
            nP = nR = 0;
            walkX = -1;
            raining = false;
            sweepStart = -1;
            if (quickStart >= 0) runSweeps(t);
            Arrays.fill(light, 0); Arrays.fill(turb, 0); Arrays.fill(flash, 0); Arrays.fill(live, false);
        }

        for (int k = 0; k < touched.length; k++) {
            if (wasTouched[k]) touched[k] = true;
            if (fullDirty || touched[k]) shadeTile(k);
        }
        // Only what is drawn now has to be put back next time: remember that apart.
        boolean[] changed = wasTouched;
        System.arraycopy(touched, 0, changed, 0, touched.length);
        Arrays.fill(touched, false);
        drawShark(t);
        drawLamps(c, t);
        note(c, t, animate);
        drawMovers(t);
        draw(SAMPAN, sampX, sampY, sampHd, false, animate ? 0.8f : 0, 0, 0);
        drawSmall(c, t, animate);
        for (int k = 0; k < touched.length; k++) if (touched[k]) changed[k] = true;
        nDirty = 0;
        if (!fullDirty) for (int ty = 0; ty < tr; ty++) {
            for (int tx = 0; tx < tc; tx++) {
                if (!changed[ty * tc + tx]) continue;
                int from = tx;
                while (tx + 1 < tc && changed[ty * tc + tx + 1]) tx++;
                int x = from * TS, y = ty * TS;
                dirty[nDirty++] = x; dirty[nDirty++] = y;
                dirty[nDirty++] = Math.min(cols, (tx + 1) * TS) - x; dirty[nDirty++] = Math.min(rows, y + TS) - y;
            }
        }
    }

    // =====================================================================================
    // Sprites (original pixel art, bow to the right, seen from above)
    // =====================================================================================

    static final class Sprite {
        final String[] r;
        final int w, h;
        Sprite(String... r) { this.r = r; w = r[0].length(); h = r.length; }
    }

    private static final Sprite SAMPAN = new Sprite(
            "..hhhhhhhh....",
            "hhwwwwwwwwhh..",
            "Wwmmwwhwwwwwhh",
            "hhwwwwwwwwhh..",
            "..hhhhhhhh....");
    private static final Sprite FISHBOAT = new Sprite(
            "..bbbbbbbbbbbbRbb.....",
            ".bwwwwwwllllwwwwwbb...",
            ".bwyywwwlddlwwwwwwwbb.",
            "Wbwyywwwlddlwwrwwwwwwb",
            ".bwyywwwlddlwwwwwwwbb.",
            ".bwwwwwwllllwwwwwbb...",
            "..bbbbbbbbbbbbGbb.....");
    private static final Sprite SPEEDBOAT = new Sprite(
            "lllllllllR....",
            "ldmlddllllll..",
            "Wlllddlllllll.",
            "ldmlddllllll..",
            "lllllllllG....");
    private static final Sprite FERRYBOAT = new Sprite(
            "...llllllllllllllllllllllllllRll........",
            ".llllllllllllllllllllllllllllllllll.....",
            ".lgggggggggggggggggggggggggllllllllll...",
            "llgWgggWgggWgggWgggWgggWggglddlllllllll.",
            "llgggggggggggggggggggggggggldWllllllllll",
            "WlgrrrrrrrrrrrrrrrrrrrrrrrgldWllllllllll",
            "llgggggggggggggggggggggggggldWllllllllll",
            "llgWgggWgggWgggWgggWgggWggglddlllllllll.",
            ".lgggggggggggggggggggggggggllllllllll...",
            ".llllllllllllllllllllllllllllllllll.....",
            "...llllllllllllllllllllllllllGll........");
    private static final Sprite CARGO = cargo();

    private static Sprite cargo() {
        int w = 92, h = 17;
        String[] out = new String[h];
        char[] box = {'r', 'b', 'y', 'e', 'g', 'r', 'b'};
        for (int y = 0; y < h; y++) {
            StringBuilder b = new StringBuilder();
            for (int x = 0; x < w; x++) {
                float bow = Math.max(0, (x - 76) / 15f), half = 8.4f * (1 - bow * bow);
                float d = Math.abs(y - 8);
                char ch = '.';
                if (d <= half) ch = d > half - 1 || x == 0 ? 'd' : 'g';
                if (ch == 'g' && x >= 16 && x < 78 && d < 7 && (x - 16) % 9 != 8 && y % 3 != 0) ch = box[((x - 16) / 9 * 3 + y / 3 * 5) % 7];
                if (ch == 'g' && x >= 4 && x < 12) ch = x == 11 && d < 7 ? 'W' : 'l';
                if (x == 0 && y == 8) ch = 'W';
                if (x == 12 && y == 0) ch = 'R';
                if (x == 12 && y == h - 1) ch = 'G';
                b.append(ch);
            }
            out[y] = b.toString();
        }
        return new Sprite(out);
    }

    private static final Sprite KAYAKS = new Sprite(
            "..ooooo...",
            "ooommooooo",
            "..ooooo...");
    private static final Sprite YACHT = new Sprite(
            "..llllllRll.....",
            ".lwwwwwwwwwlll..",
            "Wlssssssssswwlll",
            ".lwwsssssswlll..",
            "..llllllGll.....");
    private static final Sprite DOLPHINS = new Sprite(
            "k......kk......",
            "kk..kkkkkkkk...",
            ".kkkkkKKKKkkkkk",
            "kk..kkkkkkkk...",
            "k......kk......");
    private static final Sprite CALF = new Sprite(
            "k..k....",
            ".kkkkkkk",
            "k..k....");
    private static final Sprite TURTLES = new Sprite(
            "......T...",
            "..tttTT...",
            ".ttTttt...",
            ".tTttTtTT.",
            ".ttTttt...",
            "..tttTT...",
            "......T...");
    private static final Sprite TURTLES2 = new Sprite(
            "...TT.....",
            "..tttT....",
            ".ttTttt...",
            ".tTttTtTT.",
            ".ttTttt...",
            "..tttT....",
            "...TT.....");
    private static final Sprite MANTAS = new Sprite(
            "......k......",
            ".....kk......",
            ".....kkk.....",
            "....kkkkk....",
            "....kkkkkkk..",
            "...kkkKkkk.k.",
            "kkkkkKKKkk...",
            "...kkkKkkk.k.",
            "....kkkkkkk..",
            "....kkkkk....",
            ".....kkk.....",
            ".....kk......",
            "......k......");
    private static final Sprite MANTAS2 = new Sprite(
            ".............",
            "......k......",
            ".....kkk.....",
            "....kkkkk....",
            "....kkkkkkk..",
            "...kkkKkkk.k.",
            "kkkkkKKKkk...",
            "...kkkKkkk.k.",
            "....kkkkkkk..",
            "....kkkkk....",
            ".....kkk.....",
            "......k......",
            ".............");
}
