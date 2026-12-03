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
 * The glowing bay as pixels (plain Java, no Android, so it can be tested on a desktop): a beach
 * at night, seen from the dune, looking out to sea, with the water full of bioluminescent plankton
 * (the "blue tears" of the Malaysian coast). The picture everyone knows: waves that break in a
 * line of blue light and run up the sand glowing.
 *
 * The sky (stars, the moon, the clock) takes the top; then the horizon, the sea and the beach.
 * Things on the water live in metres (x across, z out from the eye) and are put on screen by
 * perspective: far out they are small and close to the horizon, a ring is a flat ellipse.
 *
 * A bloom spreads through the water over the day and is eaten by a whale shark before midnight. A
 * sampan is the seconds hand: it crosses the bay each minute and casts its net at :00.
 *
 * How the light behaves (after real dinoflagellates):
 *  - nothing moving, nothing glowing: only water sheared harder than a threshold lights up;
 *  - each cell gives a short flash, so a wake is made of sparkles, with a soft glow under them
 *    from the cells too small to see, and it dies away as the turbulence does;
 *  - every flash spends some of a cell's reserve: water stirred again and again dims, and
 *    recovers when left alone (a minute or so here; much longer in the sea);
 *  - they keep a body clock: brighter from dusk than by day. A bright moon drowns some of it.
 * Now and then a line at the top says so, for anyone who has never seen it. The stats lines are
 * traced in the wet sand instead, glowing as the stick stirs it, until a wave washes them away.
 *
 * Power: sky and sea are black. The still things are composed once a minute into `base`; only
 * 16 x 16 tiles that glow or have something moving on them are worked out, drawn and uploaded.
 */
final class GlowScene {
    static final int DAY_MS = 86_400_000;
    static final long DEMO_MS = 100_000;
    static final int SWEEP_MS = 3500, QUICK_MS = 7000;

    // ---- how the plankton behaves ----
    private static final float THRESHOLD = 0.07f;  // weaker stirring gives no light at all
    private static final float CALM_S = 2.4f;      // turbulence dies away
    private static final float SURF_CALM_S = 1.3f; // faster in the surf, where the next wave stirs it again
    private static final float FLASH_S = 0.16f;    // one flash fades
    private static final float RECOVER_S = 75f;    // a spent cell is full again
    private static final float SPEND = 0.05f;      // share of the reserve one flash uses

    // ---- the view (metres) ----
    private static final float CAM = 4f;           // the eye over the water: standing on the dune
    private static final float WET_M = 2.4f;       // wet sand above the still waterline
    private static final float SAMP_Z = 42f;       // the sampan's line
    private static final float SHARK_L = 9f;

    private static final int TS = 16;
    private static final float TAU = (float) (2 * Math.PI);

    final int cols, rows, day;
    /** The horizon's row, and the lowest row of still water (the beach starts under it). */
    final int hor, beach;
    final int[] px;
    final int[] textPx;
    private final int[] base;
    private final int[] shown;         // what was last handed over for upload
    private final boolean[] surf;      // water in the surf zone: it settles faster
    private final Prefs prefs;
    private final Random rnd;
    private int rs = 0x2545F491;
    private final float focal;

    // ---- the water, per cell ----
    private final float[] turb, flash, energy, light, dens;
    private final float[] rank;        // 0..1: when the bloom reaches this cell (2: never)
    private final boolean[] eaten;
    private final byte[] land;         // 0 sea, 1 wet sand, 2 dry sand or something solid, 3 sky
    private final int[] thing;         // rgb of what stands there (0 = nothing)
    private final int[] sh, dryAt;     // per column: first sand row, first dry sand row
    private final float[] zsh;         // per column: how far away the still waterline is
    private float frac;                // the bloom's share of the water

    // ---- tiles ----
    private final int tc, tr;
    private final boolean[] live, touched, wasTouched, upload;
    private final long[] tileAt;
    final int[] dirty;
    int nDirty;
    boolean fullDirty = true;

    // ---- text ----
    private List<ClockText.Slot> slots = new ArrayList<>();
    private final byte[] text;         // 1 wall, 2 inside
    private final float[] fill;        // plankton gathered inside a letter
    private final Map<String, Long> born = new HashMap<>();
    private String shownKey = "";
    boolean textChanged = true;

    // ---- particles and rings, in metres on the water ----
    private static final int MAX_P = 600, MAX_R = 140;
    private final float[] pX = new float[MAX_P], pZ = new float[MAX_P], pVx = new float[MAX_P], pVz = new float[MAX_P],
            pAge = new float[MAX_P], pLife = new float[MAX_P], pAmp = new float[MAX_P];
    private int nP;
    private final float[] rX = new float[MAX_R], rZ = new float[MAX_R], rR = new float[MAX_R], rMax = new float[MAX_R],
            rV = new float[MAX_R], rAmp = new float[MAX_R];
    private int nR;

    // ---- waves ----
    private static final int MAX_W = 6;
    private final boolean[] wOn = new boolean[MAX_W];
    private final long[] wT0 = new long[MAX_W];
    private final float[] wD0 = new float[MAX_W], wV = new float[MAX_W], wH = new float[MAX_W], wBd = new float[MAX_W];
    private final float[][] wBend, wLoc;
    private final int[][] wLast;
    private long nextWaveAt;
    private int waveCount;

    // ---- moving things ----
    private final List<Mover> movers = new ArrayList<>();
    private long nextBoatAt, nextAnimalAt, nextJumpAt, nextWalkAt;
    private float sampX, lastSampX = Float.NaN;
    private boolean sampRight;
    private int lastStroke = -1;
    private long netAt = -1;
    private float netX, netZ;
    private float walkX = Float.NaN, walkZ, walkDist;
    private int walkDir = 1, lastStep;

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

    private Stats stats;
    private boolean recording;
    private long noteStart = -1, explainAt = 0;
    private int noteHour = -1, noteVisBefore;
    private static final int NOTE_MS = 45_000;
    private int[][] noteChars = new int[0][];
    private static final String[] EXPLAIN = {
            "PLANKTON GLOW WHEN THE WATER MOVES",
            "STILL WATER STAYS DARK",
            "EACH SPARK IS ONE TINY CELL",
            "STIRRED TOO OFTEN, THEY DIM AND REST",
            "BRIGHTEST IN THE HOURS AFTER DUSK",
            "WAVES, OARS AND FEET ALL LIGHT IT"};

    // ---- a stats line traced in the wet sand, then washed away ----
    private static final int CHAR_MS = 260, HOLD_MS = 6000, FLASH_MS = 350, GONE_MS = 900, GIVE_UP_MS = 40_000;
    private boolean writing;                 // the note in hand is in the sand, not the sky
    private boolean wrProtect, washDue;      // waves stop short of it; the next wave is to wash it
    private int[] wrCell = new int[0], wrAt = new int[0];   // cells in the order the stick reaches them, and when (ms)
    private long[] wrHit = new long[0];      // when a wave ran over each (0: not yet)
    private int wrTop, wrBot, wrDoneMs;
    private long wrPrev;
    private final int[] swashY;              // per column: the lowest row a run-up reached this frame
    private final boolean[] wWash = new boolean[MAX_W];

    private final int kelongX, mangroveX;
    private final int[] flies = new int[18];
    private boolean hasKelong, hasFlies, hasCalf;
    private int[] moonCells = new int[0], moonColors = new int[0];
    private int nMoon;
    private float moonX = -1, moonA;

    private final int[] ramp = new int[64];
    private int cText, cSea, cSky, cHorizon, cEmber0, cEmber1, cEdge, cInner, cNote, cStar0, cStar1, cGlint, cWalker;

    GlowScene(int cols, int rows, int day, Prefs prefs) {
        this.cols = cols;
        this.rows = rows;
        this.day = day;
        this.prefs = prefs;
        int n = cols * rows;
        px = new int[n];
        textPx = new int[n];
        base = new int[n];
        shown = new int[n];
        surf = new boolean[n];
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
        fill = new float[n];
        sh = new int[cols];
        dryAt = new int[cols];
        zsh = new float[cols];
        wBend = new float[MAX_W][cols];
        wLoc = new float[MAX_W][cols];
        wLast = new int[MAX_W][cols];
        swashY = new int[cols];
        tc = (cols + TS - 1) / TS;
        tr = (rows + TS - 1) / TS;
        live = new boolean[tc * tr];
        touched = new boolean[tc * tr];
        wasTouched = new boolean[tc * tr];
        upload = new boolean[tc * tr];
        tileAt = new long[tc * tr];
        dirty = new int[4 * tc * tr];
        rnd = new Random(day * 31L + System.nanoTime());
        storm = KampungScene.stormFor(day);
        Random r = new Random(day * 7919L + 5);
        focal = cols * 0.5f;
        hor = Math.round(rows * 0.46f);

        double p1 = r.nextDouble() * 7, p2 = r.nextDouble() * 7, l1 = 150 + r.nextInt(120), l2 = 34 + r.nextInt(25);
        int low = 0;
        for (int x = 0; x < cols; x++) {
            sh[x] = (int) Math.round(rows * 0.80 + rows * 0.012 * Math.sin(x / l1 * TAU + p1) + rows * 0.005 * Math.sin(x / l2 * TAU + p2));
            zsh[x] = zAt(sh[x]);
            dryAt[x] = Math.min(rows, (int) Math.ceil(ys(zsh[x] - WET_M)));
            for (int y = 0; y < rows; y++) land[y * cols + x] = (byte) (y < hor ? 3 : y < sh[x] ? 0 : y < dryAt[x] ? 1 : 2);
            low = Math.max(low, sh[x]);
        }
        beach = low;
        for (int x = 0; x < cols; x++) {
            int top = (int) ys(zsh[x] + 20);
            for (int y = Math.max(hor + 1, top); y < dryAt[x]; y++) surf[y * cols + x] = true;
        }
        kelongX = Math.round(cols * (0.2f + 0.06f * r.nextFloat()));
        mangroveX = Math.round(cols * 0.93f);
        buildLand(r);
        rank = bloomOrder(r);
        int nf = 0;
        for (int k = 0; k < 4000 && nf < flies.length; k++) {
            int fx = mangroveX + r.nextInt(Math.max(1, cols - mangroveX)), fy = hor - Math.round(rows * 0.12f) + r.nextInt(Math.max(1, Math.round(rows * 0.13f)));
            if (fx < cols && fy >= 0 && fy < rows && thing[fy * cols + fx] != 0) flies[nf++] = fy * cols + fx;
        }
        for (int k = nf; k < flies.length; k++) flies[k] = nf == 0 ? -1 : flies[k % nf];   // -1: none
    }

    void setStats(Stats s, boolean record) {
        stats = s;
        recording = record && s != null;
    }

    // =====================================================================================
    // Where things are
    // =====================================================================================

    /** Screen row (as a float) of a point on the water this far away. */
    private float ys(float z) { return hor + CAM * focal / z; }
    private float xs(float x, float z) { return cols / 2f + x * focal / z; }
    /** How far away the water is at this screen row (a float row: row y's middle is y + 0.5). */
    private float zAt(float y) { return CAM * focal / Math.max(0.05f, y - hor); }
    private float xAt(float sx, float z) { return (sx - cols / 2f) * z / focal; }
    /** Half the width of the view this far away, in metres. */
    private float halfView(float z) { return cols / 2f * z / focal; }

    private void stirW(float x, float z, float a) {
        if (z < 0.5f) return;
        stir((int) Math.floor(xs(x, z)), (int) Math.floor(ys(z)), a);
    }

    private void sparkW(float x, float z, float a) {
        if (z < 0.5f) return;
        spark((int) Math.floor(xs(x, z)), (int) Math.floor(ys(z)), a);
    }

    // =====================================================================================
    // The still things
    // =====================================================================================

    /** Smooth noise turned into an even 0..1 order over the water, so the bloom's share is exact. */
    private float[] bloomOrder(Random r) {
        int n = cols * rows;
        float[] v = new float[n];
        int[] size = {90, 40, 17};
        float[] amp = {1f, 0.5f, 0.22f};
        for (int o = 0; o < 3; o++) {
            int gw = cols / size[o] + 3, gh = rows / size[o] + 3;
            float[] g = new float[gw * gh];
            for (int k = 0; k < g.length; k++) g[k] = r.nextFloat();
            for (int y = hor; y < rows; y++) for (int x = 0; x < cols; x++) {
                float fx = x / (float) size[o], fy = y / (float) size[o];
                int ix = (int) fx, iy = (int) fy;
                fx -= ix; fy -= iy;
                fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy);
                float a = g[iy * gw + ix] * (1 - fx) + g[iy * gw + ix + 1] * fx;
                float b = g[(iy + 1) * gw + ix] * (1 - fx) + g[(iy + 1) * gw + ix + 1] * fx;
                v[y * cols + x] += amp[o] * (a * (1 - fy) + b * fy);
            }
        }
        // Blooms gather along the shore first, then out to sea.
        int m = 0;
        for (int y = hor; y < rows; y++) for (int x = 0; x < cols; x++) {
            int i = y * cols + x;
            v[i] += 0.5f * (1 - (y - hor) / (float) (rows - hor));
            if (land[i] < 2) m++;
        }
        float[] sorted = new float[Math.max(1, m)];
        m = 0;
        for (int i = 0; i < n; i++) if (land[i] < 2) sorted[m++] = v[i];
        Arrays.sort(sorted, 0, m);
        int[] at = new int[1024];
        float lo = sorted[0], span = Math.max(1e-6f, sorted[Math.max(0, m - 1)] - lo);
        for (int k = 0; k < m; k++) at[Math.min(1023, Math.max(0, (int) ((sorted[k] - lo) / span * 1024)))]++;
        for (int k = 1; k < 1024; k++) at[k] += at[k - 1];
        for (int i = 0; i < n; i++) {
            v[i] = land[i] < 2 ? at[Math.min(1023, Math.max(0, (int) ((v[i] - lo) / span * 1024)))] / (float) Math.max(1, m) : 2f;
        }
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

    private void disc(float cx, float cy, float rad, int rgb, int rgb2) {
        for (int b = (int) -rad - 1; b <= rad + 1; b++) for (int a = (int) -rad - 1; a <= rad + 1; a++) {
            if (a * a + b * b <= rad * rad) {
                int x = Math.round(cx) + a, y = Math.round(cy) + b;
                put(x, y, hash(x * 31 + y * 7) % 3 == 0 ? rgb2 : rgb);
            }
        }
    }

    private void buildLand(Random r) {
        // A coconut palm leaning in from the left, its fronds against the stars.
        float bx = cols * 0.03f, by = rows + 2, tx = cols * (0.075f + 0.02f * r.nextFloat()), ty = hor - rows * 0.13f;
        float cx = bx + (tx - bx) * 0.15f, cy = by - (by - ty) * 0.55f;
        for (int k = 0; k <= 200; k++) {
            float u = k / 200f, w = 1 - u;
            float x = w * w * bx + 2 * w * u * cx + u * u * tx, y = w * w * by + 2 * w * u * cy + u * u * ty;
            float th = 3.2f - 1.4f * u;
            for (int a = (int) -th; a <= th; a++) put(Math.round(x) + a, Math.round(y), (Math.round(y) / 3) % 2 == 0 ? 0x1E1810 : 0x16120C);
        }
        for (int f = 0; f < 9; f++) {
            float a = (float) (-Math.PI * 0.95 + f * Math.PI * 1.15 / 8) + 0.15f * (r.nextFloat() - 0.5f);
            float len = rows * (0.075f + 0.03f * r.nextFloat());
            for (int d = 1; d <= len; d++) {
                float u = d / len;
                float x = tx + (float) Math.cos(a) * d, y = ty + (float) Math.sin(a) * d * 0.7f + u * u * len * 0.55f;
                put(Math.round(x), Math.round(y), u > 0.7f ? 0x0E2216 : 0x15301E);
                if (u > 0.2f && d % 2 == 0) put(Math.round(x), Math.round(y) + 1, 0x0E2216);
            }
        }
        disc(tx, ty + 1, 2.2f, 0x2A2014, 0x1E1810);
        // Mangroves on the point across the bay, where the fireflies live.
        int foot = hor + Math.max(2, Math.round(rows * 0.015f));
        for (int k = 0; k < 34; k++) {
            int x = mangroveX - 6 + r.nextInt(Math.max(1, cols - mangroveX + 16));
            float rad = 3 + r.nextInt(5), y = foot - rad - 2 - r.nextFloat() * rows * 0.07f * (x - mangroveX + 10) / (cols - mangroveX + 10f);
            disc(x, y, rad, 0x0E2414, 0x16361E);
        }
        for (int x = mangroveX - 6; x < cols; x += 2 + r.nextInt(2)) {   // their stilt roots, down to the water
            for (int y = foot - 3; y <= foot; y++) put(x + (y == foot && x % 2 == 0 ? 1 : 0), y, 0x1A140C);
        }
        // Channel buoys far out.
        for (int k = 0; k < 2; k++) {
            int bxx = buoyX(k), byy = buoyY();
            put(bxx, byy - 1, 0x303030); put(bxx, byy, 0x303030);
        }
    }

    private int buoyX(int k) { return Math.round(cols * (k == 0 ? 0.3f : 0.7f)); }
    private int buoyY() { return (int) ys(110); }

    /** Things that arrive over two weeks of use: a kelong, its lamp, fireflies, a boat on the sand, a calf. */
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
        if (hasKelong) { // a fishing platform on stilts, far out
            float z = 80, s = focal / z;
            int w = Math.round(12 * s), water = (int) ys(z), deck = water - Math.round(2.4f * s);
            int x0 = kelongX - w / 2;
            for (int a = 0; a < w; a += Math.max(2, Math.round(1.6f * s))) for (int y = deck; y <= water; y++) put(x0 + a, y, 0x1E160E);
            box(x0 - 1, deck - 1, w + 2, 2, 0x3A2A1A);
            int hw = Math.round(4 * s), hh = Math.round(2.2f * s);
            box(x0 + 2, deck - 1 - hh, hw, hh, 0x2A2018);
            for (int a = -1; a <= hw; a++) put(x0 + 2 + a, deck - 2 - hh, 0x3A2A20);
            put(x0 + 2 + hw - 2, deck - 1 - hh / 2, 0xFFD890);
            put(x0 + 2 + hw - 3, deck - 1 - hh / 2, 0xFFD890);
        }
        if ((key & 4) != 0) { // a sampan pulled up on the dry sand
            int len = Math.round(cols * 0.14f), x0 = Math.round(cols * 0.15f), keel = rows - 3;
            for (int a = 0; a < len; a++) {
                float u = a / (float) (len - 1);
                int sheer = Math.round(rows * 0.012f * (float) Math.pow(Math.abs(u - 0.5f) * 2, 3));
                int depth = Math.round(rows * 0.028f * (1 - (float) Math.pow(Math.abs(u - 0.5f) * 2, 4)));
                int top = keel - depth - Math.round(rows * 0.01f) - sheer;
                for (int y = top; y <= keel - (depth == 0 ? Math.round(rows * 0.01f) : 0); y++) {
                    put(x0 + a, y, y == top ? 0x4A3420 : y > keel - 2 ? 0x1A120A : 0x2E2014);
                }
            }
        }
    }

    private static int hash(int i) {
        int h = i * 0x9E3779B1;
        h ^= h >>> 15;
        h *= 0x85EBCA6B;
        h ^= h >>> 13;
        return h & 0x7FFFFFFF;
    }

    private static float clamp01(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }

    private float rf() { // quick random 0..1 for the per-cell work
        rs ^= rs << 13; rs ^= rs >>> 17; rs ^= rs << 5;
        return (rs >>> 8) / 16777216f;
    }

    // =====================================================================================
    // Colours
    // =====================================================================================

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
        cSky = prefs.style == 0 ? 0xFF000000 : prefs.color(prefs.style == 1 ? 0x03060C : 0x081022, 1f);
        cHorizon = prefs.color(prefs.style == 2 ? 0x16283A : 0x0C141C, 1f);
        // The default theme's letters are plankton blue; the others keep their own colour.
        cText = prefs.theme == 0 ? glowColor(0x8CD8F0, 1f) : prefs.textColor(1f);
        cInner = prefs.theme == 0 ? glowColor(0x1478C0, 1f) : prefs.textColor(0.5f);
        cEmber0 = glowColor(0x062C48, 1f);
        cEmber1 = glowColor(0x0A4468, 1f);
        cEdge = glowColor(0x0E5A84, 1f);
        cNote = glowColor(0x58C4EC, 1f);
        cStar0 = prefs.color(0x4A5266, 1f);
        cStar1 = prefs.color(0x9098B0, 1f);
        cGlint = prefs.color(0x8A8C80, 1f);
        cWalker = prefs.color(0x0C0F14, 1f);
        Arrays.fill(textPx, 0);
        for (int i = 0; i < textPx.length; i++) if (text[i] == 1) textPx[i] = cText;
        textChanged = true;
        return true;
    }

    private int baseColor(int i) {
        if (text[i] == 1) return cText;
        if (text[i] == 2) return (hash(i) & 255) < fill[i] * 255 ? mix(cSky, cInner, 0.45f) : cSky;
        if (thing[i] != 0) return prefs.color(thing[i], 1f);
        int h = hash(i);
        switch (land[i]) {
            case 3: return cSky;
            case 2: return prefs.color(h % 4 == 0 ? 0x2A2218 : 0x221C13, 1f);
            case 1: return glint(i, prefs.color(h % 3 == 0 ? 0x15130E : 0x100F0B, 1f), 0.35f);
            default: break;
        }
        int y = i / cols;
        if (y == hor) return cHorizon;
        if (!eaten[i]) {
            float in = frac - rank[i];
            if (in > 0) {
                if (in < 0.012f && h % 5 == 0) return cEdge;   // it gathers along its edge
                if (h % 71 == 0) return (h >> 8) % 3 == 0 ? cEmber1 : cEmber0;
            }
        }
        return glint(i, cSea, 1f);
    }

    /** The moon's path on the water: a few broken glints under it, wider towards the shore. */
    private int glint(int i, int c, float strength) {
        if (moonX < 0) return c;
        int y = i / cols, x = i % cols;
        float d = (y - hor) / (float) Math.max(1, beach - hor);
        int spread = 1 + Math.round((y - hor) * 0.3f);
        if (Math.abs(x - moonX) > spread) return c;
        for (int k = 0; k < 3; k++) {
            int h = hash(y * 977 + k * 131 + day);
            if (h % 3 == 0) continue;
            int gx = Math.round(moonX) + h % (2 * spread + 1) - spread;
            if (gx == x || (k == 0 && gx + 1 == x)) return mix(c, cGlint, moonA * strength * (0.55f - 0.35f * Math.min(1f, d)));
        }
        return c;
    }

    private float densAt(int i) {
        if (land[i] == 2) return 0;
        if (land[i] == 3) return text[i] != 0 ? 0.8f : 0.6f;   // only letters coming and going light up here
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
        composeSky();
        fullDirty = true;
    }

    private Calendar skyCal;

    private void composeSky() {
        // A little of the real day lingers at the horizon: dusk colours, never bright.
        float dusk = 0;
        if (skyCal != null) {
            int[] st = SunMoon.times(prefs, skyCal);
            int m = minuteOfDay(skyCal);
            dusk = Math.max(clamp01(1 - Math.abs(m - st[1]) / 50f), clamp01(1 - Math.abs(m - st[0]) / 50f));
        }
        int glowRgb = mix(mix(0x060B12, 0x12262E, dayLight), 0x5A2A1C, dusk * 0.8f) & 0xFFFFFF;
        int band = Math.round(rows * 0.12f);
        for (int y = Math.max(0, hor - band); y < hor; y++) {
            float f = (y - (hor - band)) / (float) band;
            int col = prefs.color(glowRgb, f * f * (prefs.style == 0 ? 0.85f : 1f) * (raining ? 0.5f : 1f));
            for (int x = 0; x < cols; x++) {
                int i = y * cols + x;
                if (land[i] == 3 && text[i] == 0 && (hash(i) & 255) < 40 + 215 * f) base[i] = mix(cSky, col, 0.35f + 0.65f * f);
            }
        }
        // Stars, fewer by day and none through rain.
        int n = raining ? 0 : (int) (60 + 70 * (1 - dayLight));
        for (int k = 0; k < n; k++) {
            int x = hash(k * 3 + day) % cols, y = hash(k * 3 + 1 + day) % Math.max(1, hor - 6);
            int i = y * cols + x;
            if (land[i] == 3 && text[i] == 0) base[i] = hash(k) % 5 == 0 ? cStar1 : cStar0;
        }
        for (int k = 0; k < nMoon; k++) {
            int i = moonCells[k];
            if (land[i] == 3 && text[i] == 0) base[i] = moonColors[k];
        }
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
        float kt0 = (float) Math.exp(-dt / CALM_S), ks = (float) Math.exp(-dt / SURF_CALM_S), kf = (float) Math.exp(-dt / FLASH_S), rec = dt / RECOVER_S;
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
                    tb *= surf[i] ? ks : kt0;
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
        if (text[i] == 2) l *= 0.5f;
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

    /** Takes a finished tile; true if it differs from what was last uploaded. */
    private boolean settle(int k) {
        int x0 = k % tc * TS, y0 = k / tc * TS, x1 = Math.min(cols, x0 + TS), y1 = Math.min(rows, y0 + TS);
        boolean diff = false;
        for (int y = y0; y < y1; y++) for (int i = y * cols + x0, e = y * cols + x1; i < e; i++) {
            if (px[i] != shown[i]) { shown[i] = px[i]; diff = true; }
        }
        return diff;
    }

    // ---- particles (bow waves, swirls) and rings, in metres ----

    private void particle(float x, float z, float vx, float vz, float life, float amp) {
        if (nP >= MAX_P) return;
        pX[nP] = x; pZ[nP] = z; pVx[nP] = vx; pVz[nP] = vz; pAge[nP] = 0; pLife[nP] = life; pAmp[nP] = amp;
        nP++;
    }

    private void ring(float x, float z, float max, float v, float amp) {
        if (nR >= MAX_R) return;
        rX[nR] = x; rZ[nR] = z; rR[nR] = 0.05f; rMax[nR] = max; rV[nR] = v; rAmp[nR] = amp;
        nR++;
    }

    private void runParticles(float dt) {
        float slow = (float) Math.exp(-dt / 1.6f);
        for (int k = 0; k < nP; k++) {
            pAge[k] += dt;
            if (pAge[k] >= pLife[k]) {
                nP--;
                pX[k] = pX[nP]; pZ[k] = pZ[nP]; pVx[k] = pVx[nP]; pVz[k] = pVz[nP]; pAge[k] = pAge[nP]; pLife[k] = pLife[nP]; pAmp[k] = pAmp[nP];
                k--;
                continue;
            }
            pX[k] += pVx[k] * dt; pZ[k] += pVz[k] * dt;
            pVx[k] *= slow; pVz[k] *= slow;
            stirW(pX[k], pZ[k], pAmp[k] * (1 - pAge[k] / pLife[k]));
        }
        for (int k = 0; k < nR; k++) {
            rR[k] += rV[k] * dt;
            if (rR[k] > rMax[k]) {
                nR--;
                rX[k] = rX[nR]; rZ[k] = rZ[nR]; rR[k] = rR[nR]; rMax[k] = rMax[nR]; rV[k] = rV[nR]; rAmp[k] = rAmp[nR];
                k--;
                continue;
            }
            int n = Math.max(6, (int) (TAU * rR[k] * focal / rZ[k]));
            float a = rAmp[k] * (1 - 0.6f * rR[k] / rMax[k]);
            for (int j = 0; j < n; j++) {
                double an = j * TAU / n;
                stirW(rX[k] + (float) Math.cos(an) * rR[k], rZ[k] + (float) Math.sin(an) * rR[k], a);
            }
        }
    }

    /** Churned water between two points on the water; w: half its width in metres. */
    private void trail(float x0, float z0, float x1, float z1, float w, float amp) {
        float sx0 = xs(x0, z0), sy0 = ys(z0), sx1 = xs(x1, z1), sy1 = ys(z1);
        float d = (float) Math.hypot(sx1 - sx0, sy1 - sy0);
        if (d < 0.01f) return;
        int n = Math.max(1, Math.round(d));
        for (int k = 1; k <= n; k++) {
            float u = k / (float) n, z = z0 + (z1 - z0) * u, x = x0 + (x1 - x0) * u;
            int cx = (int) Math.floor(sx0 + (sx1 - sx0) * u), cy = (int) Math.floor(sy0 + (sy1 - sy0) * u);
            int rw = Math.round(w * CAM * focal / (z * z));          // across the track, as rows
            for (int j = -rw; j <= rw; j++) {
                float edge = 1 - Math.abs(j) / (rw + 1f);
                stir(cx, cy + j, amp * (0.45f + 0.55f * edge) * (0.6f + 0.4f * rf()));
            }
            if (w > 0.15f && rf() < 0.3f) { // swirls widen the wake as it ages
                float side = rf() < 0.5f ? 1 : -1;
                particle(x, z + w * side, (rf() - 0.5f) * 0.4f, side * (0.3f + 0.5f * rf()), 2.5f + 2 * rf(), amp * 0.5f);
            }
        }
    }

    // =====================================================================================
    // The waves
    // =====================================================================================

    private void newWave(long t) {
        int k = 0;
        while (k < MAX_W && wOn[k]) k++;
        if (k == MAX_W) return;
        waveCount++;
        boolean set = waveCount % 6 == 0 || waveCount % 6 == 1;     // now and then a bigger pair
        float h = (set ? 1.05f : 0.6f) + 0.35f * rnd.nextFloat();
        if (raining) h *= 1.35f;
        wWash[k] = washDue;                  // the one that runs up over the writing in the sand
        if (washDue) { washDue = false; wrProtect = false; h = Math.max(h, 1.1f); }
        wOn[k] = true;
        wT0[k] = t;
        wH[k] = h;
        wV[k] = 2.6f + 0.7f * h;
        wBd[k] = 3.5f + 4.5f * h + rnd.nextFloat() * 1.5f;
        wD0[k] = wBd[k] + 9;
        float s1 = rnd.nextFloat() * 7, s2 = rnd.nextFloat() * 7, s3 = rnd.nextFloat() * 7;
        float l1 = 0.5f + 0.6f * rnd.nextFloat(), l2 = 1.8f + 1.2f * rnd.nextFloat();
        for (int x = 0; x < cols; x++) {
            float u = x / (float) cols;
            // The crest isn't straight: it breaks first where it is ahead, and peels along.
            wBend[k][x] = 1.8f * (float) Math.sin(u * TAU * l1 + s1) + 0.8f * (float) Math.sin(u * TAU * l2 + s2);
            wLoc[k][x] = 0.7f + 0.5f * (0.5f + 0.5f * (float) Math.sin(u * TAU * 3.1f + s3));
            wLast[k][x] = -1;
        }
    }

    private void runWaves(long t) {
        if (t >= nextWaveAt) {
            newWave(t);
            nextWaveAt = t + (raining ? 5000 : 6500) + rnd.nextInt(3500);
        }
        Arrays.fill(swashY, -1);
        for (int k = 0; k < MAX_W; k++) {
            if (!wOn[k]) continue;
            float H = wH[k], v = wV[k], bd = wBd[k];
            float d = wD0[k] - v * (t - wT0[k]) / 1000f;
            float swashT = 3.2f + 1.6f * H;
            if (d < -3f - v * swashT) { wOn[k] = false; continue; }
            float[] bend = wBend[k], loc = wLoc[k];
            int[] last = wLast[k];
            for (int x = 0; x < cols; x++) {
                float dd = d + bend[x], f0 = H * loc[x];
                if (dd > bd + 4) continue;                           // a swell: dark until it steepens
                if (dd > bd) {                                       // steepening: a few cells go off in the crest
                    if (rf() < 0.05f * f0) spark(x, (int) ys(zsh[x] + dd), 0.55f * f0);
                    continue;
                }
                if (dd > 0) {                                        // broken: a line of light rolling in
                    float z = zsh[x] + dd, force = f0 * (0.55f + 0.65f * dd / bd);
                    int y = (int) ys(z);
                    int th = Math.max(1, Math.round(0.22f * CAM * focal / (z * z)));
                    // The crest itself: a solid line of light, every cell of it flashing.
                    // Its brightness comes from the flashes; the water behind is stirred only
                    // gently, so the foam fades in a few seconds and the surf zone can rest
                    // between waves (tiles that stop changing are not uploaded).
                    for (int j = 0; j < th; j++) { stir(x, y + j, Math.min(0.5f, force)); spark(x, y + j, Math.min(1.3f, force * (j == 0 ? 1.1f : 0.8f))); }
                    int from = last[x] < 0 ? y - 1 : last[x];
                    for (int yy = from; yy < y; yy++) stir(x, yy, force * 0.22f);
                    // Foam tumbling behind it.
                    int y2 = (int) ys(z + Math.min(1.6f, (bd - dd) * 0.4f + 0.3f));
                    for (int yy = y2; yy < y; yy++) if (rf() < 0.12f) stir(x, yy, force * 0.35f * rf());
                    if (bd - dd < 1.2f && rf() < 0.25f * f0) spark(x, y - 1, Math.min(1.4f, force * 1.3f)); // the lip plunges
                    else if (rf() < 0.03f * f0) spark(x, y, force);
                    last[x] = y;
                    continue;
                }
                // On the sand: it runs up, slows, and slides back.
                float tau = -dd / v, swash = swashT * (0.8f + 0.25f * loc[x]);
                if (tau > swash) continue;
                float p = tau / swash, run = (0.8f + 1.1f * H) * loc[x];
                if (writing && wWash[k]) run = Math.max(run, zsh[x] - zAt(wrBot + 2.5f));       // over the writing
                else if (writing && wrProtect) run = Math.min(run, Math.max(0.05f, zsh[x] - zAt(wrTop - 1.2f)));
                float r = p < 0.45f ? run * (float) Math.sin(p / 0.45f * Math.PI / 2)
                        : run * (float) Math.cos((p - 0.45f) / 0.55f * Math.PI / 2);
                int y = (int) ys(zsh[x] - r);
                if (p < 0.45f) {
                    float force = f0 * 0.9f * (1 - p);
                    int from = last[x] < 0 ? y - 1 : last[x];
                    for (int yy = Math.min(from, y); yy <= Math.max(from, y); yy++) stir(x, yy, Math.min(0.4f, force * 0.6f));
                    spark(x, y, Math.min(1.2f, force));
                    int top = (int) ys(zsh[x] + 0.3f);
                    for (int yy = top; yy < y; yy++) if (rf() < 0.06f) stir(x, yy, 0.2f * f0);   // the sheet of water behind it
                    if (y > swashY[x]) swashY[x] = y;
                } else if (rf() < 0.25f) {
                    stir(x, y, 0.16f * f0);                         // the backwash, nearly dark
                }
                last[x] = y;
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
        float x, z, vx, px, end;        // metres, m/s; gone at `end`
        float delay;                    // seconds before it sets off (a pod, a group)
        float wash, washW, arm;         // how hard the propeller and the bow stir
        float off, beat, scare, s, len;
        float[] fx, fz;
        boolean placed;
        boolean boat() { return kind <= SAIL; }
        boolean right() { return vx >= 0; }
    }

    private Mover make(int kind, Sprite sp, float z, float speed, boolean right, float margin) {
        Mover m = new Mover();
        m.kind = kind; m.sp = sp; m.z = z;
        float edge = halfView(z) + margin;
        m.x = right ? -edge : edge;
        m.end = right ? edge : -edge;
        m.vx = right ? speed : -speed;
        m.px = m.x;
        m.beat = rnd.nextFloat() * 5;
        m.lane = -1;
        return m;
    }

    private float spriteHalf(Mover m) { return m.sp == null ? 1 : m.sp.w / 2f * m.z / focal; }

    private boolean laneFree(int lane) {
        for (Mover m : movers) if (m.boat() && m.lane == lane) return false;
        return true;
    }

    private void spawn(Calendar c, long t) {
        if (!prefs.glowLife || feedP >= 0) return;
        int hour = c.get(Calendar.HOUR_OF_DAY);
        if (nextBoatAt == 0) { nextBoatAt = t + 2500; nextAnimalAt = t + 9000; nextJumpAt = t + 5000; nextWalkAt = t + 25_000; }
        if (t >= nextBoatAt) {
            nextBoatAt = t + 12_000 + rnd.nextInt(22_000);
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
                        : roll < 30 ? DOLPHIN : roll < 52 ? SCHOOL : roll < 68 ? TURTLE : roll < 84 ? MANTA : JELLY;
                addAnimal(kind);
            }
        }
        if (t >= nextJumpAt) { // a fish jumps
            nextJumpAt = t + 4000 + rnd.nextInt(9000);
            float z = 12 + 60 * rnd.nextFloat() * rnd.nextFloat(), x = (rnd.nextFloat() * 2 - 1) * halfView(z) * 0.9f;
            ring(x, z, 0.5f, 0.6f, 0.9f);
            float a = rnd.nextFloat() * TAU;
            ring(x + (float) Math.cos(a) * 1.1f, z + (float) Math.sin(a) * 0.6f, 0.7f, 0.6f, 1f);
        }
    }

    private int pickBoat(int hour) {
        int r = rnd.nextInt(100);
        boolean rush = hour >= 5 && hour < 9 || hour >= 17 && hour < 20; // fishermen out and home
        if (hour >= 19 && r < 35) return KAYAK;                          // blue-tears tours
        if (rush && r < 50) return FISHER;
        if (r < 25) return FISHER;
        if (r < 46) return SPEED;
        if (r < 62) return FERRY;
        if (r < 74) return SHIP;
        return r < 88 ? KAYAK : SAIL;
    }

    void addBoat(int kind, long t) {
        int lane = kind == SHIP || kind == FERRY || kind == SAIL ? 0 : kind == KAYAK ? 2 : 1;
        if (!laneFree(lane) || movers.size() > 9) return;
        boolean right = rnd.nextBoolean();
        int n = kind == KAYAK ? 3 : 1;
        for (int k = 0; k < n; k++) {
            Mover m;
            switch (kind) {
                case SPEED: m = make(kind, SPEEDBOAT, 50 + 25 * rnd.nextFloat(), 10, right, 6); m.wash = 2.2f; m.washW = 0.5f; m.arm = 1.1f; break;
                case FERRY: m = make(kind, FERRYBOAT, 150 + 40 * rnd.nextFloat(), 6, right, 25); m.wash = 2.6f; m.washW = 1.5f; m.arm = 1.2f; break;
                case SHIP: m = make(kind, CARGO, 330 + 50 * rnd.nextFloat(), 7, right, 60); m.wash = 3f; m.washW = 3f; m.arm = 1.3f; break;
                case KAYAK: m = make(kind, KAYAKS, 22 + 8 * rnd.nextFloat() + k * 1.2f, 1.3f, right, 3); break;
                case SAIL: m = make(kind, YACHT, 110 + 30 * rnd.nextFloat(), 3, right, 10); m.wash = 0.4f; m.arm = 0.5f; break;
                default: m = make(kind, FISHBOAT, 60 + 30 * rnd.nextFloat(), 4, right, 8); m.wash = 2.4f; m.washW = 0.6f; m.arm = 1.1f; break;
            }
            m.lane = lane;
            m.delay = k * 1.9f;
            movers.add(m);
        }
        if (recording) stats.addBoat();
    }

    void addAnimal(int kind) {
        boolean right = rnd.nextBoolean();
        float zMid = zsh[cols / 2];
        int n = kind == DOLPHIN ? 3 + (hasCalf ? 1 : 0) : kind == JELLY ? 4 : kind == OSTRACOD ? 7 : 1;
        float z0 = kind == DOLPHIN ? 24 + 30 * rnd.nextFloat()
                : kind == SCHOOL ? zMid + 2 + 4 * rnd.nextFloat()
                : kind == TURTLE ? 13 + 15 * rnd.nextFloat()
                : kind == MANTA ? 15 + 22 * rnd.nextFloat()
                : zMid + 2 + 7 * rnd.nextFloat();
        for (int k = 0; k < n; k++) {
            Mover m;
            switch (kind) {
                case DOLPHIN:
                    m = make(kind, k == 3 ? CALF : DOLPHINS, z0 + (k % 2) * 1.6f - 0.8f, 5.5f, right, 4);
                    m.x -= (right ? 1 : -1) * k * 2.4f;
                    break;
                case TURTLE: m = make(kind, null, z0, 0.6f, right, 2); break;
                case MANTA: m = make(kind, null, z0, 1.3f, right, 4); break;
                case SCHOOL:
                    m = make(kind, null, z0, 1.4f, right, 3);
                    m.fx = new float[16]; m.fz = new float[16];
                    for (int j = 0; j < 16; j++) { m.fx[j] = (float) rnd.nextGaussian() * 1.0f; m.fz[j] = (float) rnd.nextGaussian() * 0.45f; }
                    break;
                default: { // already in the water, near the shore
                    m = make(kind, null, z0, 0, right, 0);
                    float hv = halfView(z0);
                    m.x = (right ? -0.7f : 0.45f) * hv + rnd.nextFloat() * hv * 0.25f;
                    if (kind == OSTRACOD) { m.x = (right ? -0.75f : 0.35f) * hv + k * 0.9f; m.z = z0 + (k % 3) * 0.5f; }
                    else m.z = z0 + k * 1.3f;
                    m.off = rnd.nextFloat() * TAU;
                    m.len = kind == JELLY ? 80 : 26;  // seconds
                    m.end = Float.NaN;
                    break;
                }
            }
            m.delay = kind == DOLPHIN ? k * 0.4f + rnd.nextFloat() * 0.3f : 0;
            if (kind != JELLY && kind != OSTRACOD) m.off = k;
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
            float sp = m.vx * (1 + m.scare * 2.5f);
            if (m.kind == KAYAK || m.kind == TURTLE) sp *= 0.75f + 0.25f * (float) Math.sin(m.beat * 4.5f);
            m.px = m.x;
            m.x += sp * dt;
            m.placed = true;
            if (m.right() ? m.x >= m.end : m.x <= m.end) { it.remove(); continue; }
            float dir = m.right() ? 1 : -1;
            switch (m.kind) {
                case SCHOOL: runSchool(m, dt); continue;
                case DOLPHIN: runDolphin(m, dt); continue;
                case TURTLE: {
                    boolean stroke = (m.beat % 1.8f) < 0.6f;
                    plan(SH_TURTLE, m.x, m.z, dir, -0.8f, 0.8f, 0.8f, stroke ? 0.85f : 0.12f, (m.beat % 1.8f) / 0.6f, false);
                    continue;
                }
                case MANTA: {
                    float b = (float) Math.sin(m.beat * 2.4f);
                    plan(SH_MANTA, m.x, m.z, dir, -2.4f, 1.1f, 2f, 0.5f + 0.6f * Math.max(0, b), m.beat * 2.4f, false);
                    continue;
                }
                default: break;
            }
            // A boat.
            float half = spriteHalf(m);
            if (m.wash > 0) trail(m.px - dir * half, m.z, m.x - dir * half, m.z, m.washW, m.wash);
            hull(m.x, m.z, half, m.kind == KAYAK ? 0.25f : m.kind == SAIL ? 0.4f : 0.9f, dir);
            if (m.arm > 0) {
                // Bow waves: two arms spreading at the Kelvin angle behind it.
                int n = (int) (Math.abs(m.x - m.end) / 1.2f) - (int) (Math.abs(m.px - m.end) / 1.2f);
                float v = Math.abs(sp) * 0.354f + 0.3f;
                for (int k = 0; k < Math.min(Math.abs(n), 8); k++) {
                    float life = (m.kind == SHIP || m.kind == FERRY ? 5f : 3f) * (0.8f + 0.4f * rf());
                    float bx = m.x + dir * half * 0.6f, jv = v * (0.85f + 0.3f * rf()), hw = 0.6f + m.washW * 0.5f;
                    particle(bx, m.z - hw, 0, -jv, life, m.arm);
                    particle(bx, m.z + hw, 0, jv, life, m.arm);
                }
            }
            if (m.kind == KAYAK) { // paddles, one side then the other
                int st = (int) (m.beat * 1.4f);
                if (st != (int) ((m.beat - dt) * 1.4f)) {
                    float side = st % 2 == 0 ? 0.7f : -0.7f;
                    ring(m.x + dir * 0.3f, m.z + side, 0.35f, 0.5f, 1.1f);
                    sparkW(m.x + dir * 0.3f, m.z + side, 1f);
                }
                trail(m.px - dir * half, m.z, m.x - dir * half, m.z, 0, 0.35f);
            }
        }
        // Fish scatter from anything big that comes near, and from feet.
        for (Mover f : movers) {
            if (f.kind != SCHOOL) continue;
            for (Mover m : movers) {
                if ((m.boat() || m.kind == DOLPHIN) && m.delay <= 0 && Math.abs(m.x - f.x) < 5 && Math.abs(m.z - f.z) < 5) f.scare = Math.max(f.scare, 1f);
            }
            if (!Float.isNaN(walkX) && Math.abs(walkX - f.x) < 3) f.scare = 1f;
        }
    }

    /** The water along a hull lights where it touches. */
    private void hull(float x, float z, float half, float amp, float dir) {
        int y = (int) ys(z) + 1, x0 = (int) xs(x - half, z), x1 = (int) xs(x + half, z);
        for (int a = x0; a <= x1; a++) {
            float u = (a - x0) / (float) Math.max(1, x1 - x0);
            float bow = dir > 0 ? u : 1 - u;
            stir(a, y, amp * (0.5f + 0.6f * bow) * (0.7f + 0.3f * rf()));
        }
    }

    private void runSchool(Mover m, float dt) {
        m.scare = Math.max(0, m.scare - dt * 0.5f);
        if (rf() < dt * 0.12f) m.scare = 1f;                    // something startles them
        float spread = 1 + m.scare * 1.2f;
        for (int k = 0; k < m.fx.length; k++) {
            float wob = (float) Math.sin(m.beat * 2 + k) * 0.15f;
            float x = m.x + m.fx[k] * spread + wob, z = m.z + m.fz[k] * spread + wob * 0.5f;
            // Cruising they barely show; darting, each draws a streak.
            stirW(x, z, 0.3f + m.scare);
            if (m.scare > 0.3f) {
                trail(m.px + m.fx[k] * spread, z, x, z, 0, m.scare);
                sparkW(x, z, 0.9f * m.scare);
            }
        }
    }

    /** Under water a dolphin is a streak of light; every few seconds it leaps. */
    private void runDolphin(Mover m, float dt) {
        float dir = m.right() ? 1 : -1;
        float cyc = (m.beat + m.off * 0.9f) % 3.2f, was = (m.beat - dt + m.off * 0.9f) % 3.2f;
        float scale = m.sp == CALF ? 0.6f : 1f;
        if (cyc < 1f) {
            if (was >= 1f || was > cyc) splash(m.x, m.z, scale);          // out
        } else {
            if (was < 1f) splash(m.x, m.z, scale);                         // back in
            plan(SH_DOLPHIN, m.x, m.z, dir, -1.4f * scale, 0.4f, 0.4f, 0.95f, scale, false);
            trail(m.px - dir * 1.1f * scale, m.z, m.x - dir * 1.1f * scale, m.z, 0.1f, 0.8f);
        }
    }

    private void splash(float x, float z, float s) {
        ring(x, z, 0.9f * s, 1.4f, 1.1f);
        for (int k = 0; k < 14; k++) sparkW(x + (rf() - 0.5f) * 1.4f * s, z + (rf() - 0.5f) * 0.6f * s, 1.2f);
    }

    /** Jellyfish make their own light: a ring that pulses as they swim. */
    private void runJelly(Mover m, float dt) {
        float beat = (float) Math.sin(m.beat * 2.2f + m.off);
        float sp = 0.06f + Math.max(0, beat) * 0.12f;
        m.off += (rf() - 0.5f) * dt * 0.3f;
        m.x += Math.cos(m.off) * sp * dt; m.z += Math.sin(m.off) * sp * dt * 0.5f;
        float fade = Math.min(1, Math.min(m.s / 4, (m.len - m.s) / 4));
        float r = 0.22f - 0.05f * beat;
        int n = Math.max(8, (int) (TAU * r * focal / m.z));
        for (int k = 0; k < n; k++) {
            double a = k * TAU / n;
            sparkW(m.x + (float) Math.cos(a) * r, m.z + (float) Math.sin(a) * r, fade * (0.95f + 0.45f * beat));
        }
        sparkW(m.x, m.z, fade * 1.3f);
    }

    /** Sea fireflies: each strings a line of dots through the water, one after another. */
    private void runOstracod(Mover m) {
        int dot = (int) ((m.s - (m.z * 3 % 4)) / 0.45f);
        if (dot < 0 || dot >= 16 || m.scare == dot + 1) return;
        m.scare = dot + 1;
        float x = m.x + dot * 0.3f, z = m.z + (float) Math.sin(dot * 0.5f) * 0.15f;
        sparkW(x, z, 1.6f);
        stirW(x, z, 2.4f);
        stirW(x + 0.1f, z, 1.2f);
    }

    // ---- shapes seen through the water, from above, in metres ----

    private static final int SH_SHARK = 0, SH_DOLPHIN = 1, SH_TURTLE = 2, SH_MANTA = 3;

    /**
     * What the shape covers at (u along the body, forwards from its origin; v across): 0 nothing,
     * 1 body, 2 fin, 3 a pale spot, -1 water pushed ahead of it.
     */
    private int shape(int kind, float u, float v, float ph) {
        float av = Math.abs(v);
        switch (kind) {
            case SH_SHARK: {
                float q = -u / SHARK_L, m = SHARK_L / 92f;
                if (q < 0) return q > -0.07f && av < 0.9f ? -1 : 0;
                if (q > 1) return 0;
                float vv = v - (float) Math.sin(ph - q * 3.6f) * 1.0f * q * q;
                av = Math.abs(vv);
                float w = q < 0.1f ? 9 + 3.5f * q / 0.1f : q < 0.34f ? 12.5f : 12.5f - 11 * Math.min(1f, (q - 0.34f) / 0.5f);
                if (q > 0.84f) w = 1.4f;
                w *= m;
                float f = (av / m - 11) / 15f, lead = 0.28f + 0.13f * f, back = 0.38f + 0.07f * f;
                if (av <= w) {
                    int h = hash((int) (q * SHARK_L / 0.35f) * 131 + (int) ((vv + 4) / 0.35f) * 7);
                    return av < w - 0.2f && q > 0.06f && h % 5 == 0 ? 3 : 1;
                }
                return f > 0 && f < 1 && q > lead && q < back ? 2 : 0;
            }
            case SH_DOLPHIN: {   // ph: size
                float L = 1.1f * ph, W = 0.22f * ph, uu = u + L * 0.1f;
                if (uu * uu / (L * L) + v * v / (W * W) < 1) return 1;
                return u < -L * 0.95f && u > -L * 1.25f && av < 0.3f * ph ? 1 : 0;
            }
            case SH_TURTLE: {    // ph: 0..1 through a stroke
                if ((u / 0.45f) * (u / 0.45f) + (v / 0.36f) * (v / 0.36f) < 1) return 1;
                if (u > 0.42f && u < 0.62f && av < 0.09f) return 1;
                float sw = 0.18f * (float) Math.sin(Math.min(1f, ph) * Math.PI);
                if (av > 0.28f && av < 0.62f && u > 0.02f - sw && u < 0.2f - sw - (av - 0.28f) * 0.3f) return 2;
                return av > 0.18f && av < 0.34f && u > -0.44f && u < -0.3f ? 2 : 0;
            }
            default: {           // manta; ph: wingbeat
                float span = 1.6f * (0.85f + 0.15f * (float) Math.cos(ph));
                if (av > span) return 0;
                float sweep = av / span, front = 0.75f * (1 - sweep) - 0.25f * sweep * sweep, rear = -0.75f * (1 - sweep) - 0.1f * sweep;
                if (u < front && u > rear) return 1;
                if (u > 0.6f && u < 0.9f && av > 0.12f && av < 0.28f) return 2;
                return u < -0.7f && u > -2.3f && av < 0.03f + 0.02f * (u + 2.3f) ? 2 : 0;
            }
        }
    }

    /**
     * A shape under the surface at (cx, cz) heading dir (+1 right, -1 left): its edge stirs the
     * water so it shows as an outline of light; body: the shark's dark back is drawn too.
     */
    private void plan(int kind, float cx, float cz, float dir, float uMin, float uMax, float vR, float rim, float ph, boolean body) {
        int y0 = Math.max(hor + 1, (int) ys(cz + vR)), y1 = Math.min(rows - 1, (int) ys(Math.max(0.6f, cz - vR)));
        for (int y = y0; y <= y1; y++) {
            float z = zAt(y + 0.5f);
            float eu = Math.max(0.08f, 1.3f * z / focal), ev = Math.max(0.06f, 1.3f * z * z / (CAM * focal));
            float xa = dir > 0 ? cx + uMin : cx - uMax, xb = dir > 0 ? cx + uMax : cx - uMin;
            int x0 = Math.max(0, (int) xs(xa, z)), x1 = Math.min(cols - 1, (int) xs(xb, z));
            float v = z - cz;
            for (int x = x0; x <= x1; x++) {
                int i = y * cols + x;
                if (land[i] == 2) continue;
                float u = (xAt(x + 0.5f, z) - cx) * dir;
                int in = shape(kind, u, v, ph);
                if (in > 0) {
                    if (body) {
                        int c = in == 3 ? 0x2A4250 : in == 2 ? 0x060E14 : v > 0 ? 0x0A1620 : 0x0C1A26;
                        plot(x, y, prefs.color(c, 1f), true);
                    }
                } else if (in < 0) {
                    if (rf() < 0.35f) stir(x, y, 1.1f);
                } else if (shape(kind, u + eu, v, ph) > 0 || shape(kind, u - eu, v, ph) > 0
                        || shape(kind, u, v + ev, ph) > 0 || shape(kind, u, v - ev, ph) > 0) {
                    stir(x, y, rim);
                }
            }
        }
    }

    // ---- the seconds hand ----

    private void runSampan(Calendar c, long t, float dt, boolean animate) {
        int sec = c.get(Calendar.SECOND), minute = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        float s = (sec + (animate ? c.get(Calendar.MILLISECOND) / 1000f : 0)) / 60f;
        sampRight = minute % 2 == 0;
        float edge = halfView(SAMP_Z) - 16 * SAMP_Z / focal;
        sampX = sampRight ? -edge + s * 2 * edge : edge - s * 2 * edge;
        if (!animate) { lastSampX = Float.NaN; return; }
        float dir = sampRight ? 1 : -1, half = SAMPAN.w / 2f * SAMP_Z / focal;
        if (!Float.isNaN(lastSampX) && Math.abs(sampX - lastSampX) < 3) {
            trail(lastSampX - dir * half, SAMP_Z, sampX - dir * half, SAMP_Z, 0.3f, 2f);
            hull(sampX, SAMP_Z, half, 0.8f, dir);
            int step = (int) (t / 1100);
            if (step != lastStroke) {   // the oar at the stern
                lastStroke = step;
                ring(sampX - dir * half * 0.8f, SAMP_Z + (step % 2 == 0 ? 0.5f : -0.5f), 0.4f, 0.6f, 1.2f);
            }
        }
        lastSampX = sampX;
        if (netAt >= 0 && t - netAt < 2600) {
            // The net flies open, lands as a ring, and sinks through the plankton.
            float p = (t - netAt) / 2600f;
            float r = 2.2f * Math.min(1f, p * 4);
            int n = Math.max(12, (int) (TAU * r * focal / netZ) + 6);
            if (p < 0.5f) for (int k = 0; k < n; k++) {
                double a = k * TAU / n;
                stirW(netX + (float) Math.cos(a) * r, netZ + (float) Math.sin(a) * r, 1.6f);
            }
            if (p > 0.22f && p < 0.6f) for (int k = 0; k < 40; k++) {
                double a = rf() * TAU;
                float d = (float) Math.sqrt(rf()) * r;
                stirW(netX + (float) Math.cos(a) * d, netZ + (float) Math.sin(a) * d, 0.9f);
            }
        }
    }

    private void castNet(long t) {
        netAt = t;
        netX = sampX + (sampX < 0 ? 4 : -4);
        netZ = SAMP_Z - 3;
        if (recording) stats.addCast();
    }

    // ---- the shore ----

    /** Someone walking along the edge of the water: each footprint lights. */
    private void runWalker(float dt, long t) {
        if (!prefs.glowLife || feedP >= 0) { walkX = Float.NaN; return; }
        float zMid = zsh[cols / 2];
        if (Float.isNaN(walkX) && nextWalkAt > 0 && t >= nextWalkAt) {
            walkDir = rnd.nextBoolean() ? 1 : -1;
            walkZ = zMid - 0.7f - 0.4f * rnd.nextFloat();
            walkX = -walkDir * (halfView(walkZ) + 1);
            walkDist = 0;
        }
        if (Float.isNaN(walkX)) return;
        walkX += walkDir * 1.1f * dt;
        walkDist += 1.1f * dt;
        if (Math.abs(walkX) > halfView(walkZ) + 1.5f) { walkX = Float.NaN; nextWalkAt = t + 120_000 + rnd.nextInt(180_000); return; }
        int step = (int) (walkDist / 0.75f);
        if (step != lastStep) {
            lastStep = step;
            float fz = walkZ + (step % 2 == 0 ? 0.09f : -0.09f);
            int cx = (int) xs(walkX, fz), cy = (int) ys(fz);
            int w = Math.max(2, Math.round(0.26f * focal / fz)), h = Math.max(1, Math.round(0.1f * CAM * focal / (fz * fz)));
            for (int b = 0; b < h; b++) for (int a = -w / 2; a <= w / 2; a++) {
                stir(cx + a, cy + b, 2f);
                if (rf() < 0.4f) spark(cx + a, cy + b, 1f);
            }
        }
    }

    private void runRain(Calendar c, float dt) {
        boolean was = raining;
        raining = false;
        if (!prefs.kampungWeather || storm == null || demoStart >= 0) { if (was) stale = true; return; }
        int into = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) - storm[0];
        raining = into >= 0 && into < Math.min(8, storm[1]);   // a shower: every drop sets off a spark
        if (raining != was) stale = true;
        if (!raining) return;
        int n = (int) (dt * 60 + rf());
        for (int k = 0; k < n; k++) {
            int x = rnd.nextInt(cols), y = hor + 1 + rnd.nextInt(rows - hor - 1);
            if (land[y * cols + x] >= 2) continue;
            spark(x, y, 0.9f);
            if (rf() < 0.35f) { float z = zAt(y + 0.5f); ring(xAt(x, z), z, 0.15f, 0.3f, 0.6f); }
        }
    }

    // =====================================================================================
    // Start and end of the day
    // =====================================================================================

    /** When the screensaver starts, a swell runs out from the beach and lights the whole bay. */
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
        return noteStart < 0 && Float.isNaN(walkX);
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

    // The whale shark feeds a band at a time, from far out in to the shore.
    private int laneTop(int k) { return k >= LANES ? rows : hor + Math.round(k * (beach - hor) / (float) LANES); }
    private float laneZ(int k) { return zAt((laneTop(k) + Math.min(beach, laneTop(k + 1))) / 2f); }

    private float mouthX(int k, float p) {
        float hv = halfView(laneZ(k)) + 2, m = -hv + p * (2 * hv + SHARK_L);
        return k % 2 == 0 ? m : -m;
    }

    /** Everything the shark has swum over so far is eaten (also after starting part-way). */
    private void eatUpTo(float p) {
        if (p <= eatenP) return;
        float from = Math.max(0, eatenP) * LANES, to = p * LANES;
        eatenP = p;
        for (int k = (int) from; k < LANES && k < to; k++) {
            float a = Math.max(0, from - k), b = Math.min(1, to - k), dir = k % 2 == 0 ? 1 : -1;
            // Cleared once it has passed, so its own wake still lights.
            float xa = mouthX(k, a) - dir * SHARK_L, xb = mouthX(k, b) - dir * SHARK_L;
            if (a == 0) xa = -dir * 1e4f;
            for (int y = laneTop(k); y < laneTop(k + 1); y++) {
                float z = zAt(y + 0.5f);
                int s0 = (int) xs(Math.min(xa, xb), z), s1 = (int) Math.ceil(xs(Math.max(xa, xb), z));
                for (int x = Math.max(0, s0); x < Math.min(cols, s1 + 1); x++) eat(x, y);
            }
        }
    }

    private void eat(int x, int y) {
        int i = y * cols + x;
        if (eaten[i] || land[i] >= 2) return;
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
                float q = 1 - (1 - p) * (1 - p);
                float f = dryAt[x] - (dryAt[x] - hor) * q + (float) Math.sin(x / 47f + day) * 2 * (1 - q);
                int th = 1 + Math.round(4 * (f - hor) / (beach - hor));
                for (int b = 0; b < th; b++) if (rf() < 0.75f) stir(x, (int) f + b, 1.1f - b * 0.12f);
            }
        }
        if (quickStart >= 0) {
            float p = Math.min(1f, (t - quickStart) / (float) QUICK_MS);
            eatenP = Math.max(eatenP, p);
            for (int y = hor; y < rows; y++) {
                int f = (int) (p * (cols + 30) + Math.sin(y / 31f) * 8);
                for (int b = 0; b < 4; b++) stir(f + b, y, 1.2f);
                for (int x = Math.max(0, f - 60); x < Math.min(cols, f); x++) eat(x, y);
            }
        }
    }

    // =====================================================================================
    // Text
    // =====================================================================================

    /** The clock sits in the sky, above the horizon. */
    private List<ClockText.Slot> layout(Calendar c) {
        int st = Math.max(1, Math.round(rows * 0.2f / PixelFont.H)), sd = Math.max(1, Math.round(rows * 0.075f / PixelFont.H));
        return ClockText.layoutAt(prefs, c, cols, rows, Math.round(rows * 0.30f), st, sd);
    }

    private void layoutText(Calendar c, long wall, boolean fresh) {
        List<ClockText.Slot> next = layout(c);
        HashSet<String> ids = new HashSet<>();
        for (ClockText.Slot s : next) ids.add(s.id);
        if (!fresh) for (ClockText.Slot s : slots) {   // a letter that goes drifts apart as sparks
            if (ids.contains(s.id)) continue;
            for (int k = 0; k < s.cells.length; k += 3) {
                int i = s.cells[k];
                float a = rf() * TAU, v = 3 + 4 * rf();
                drift(i % cols, i / cols, (float) Math.cos(a) * v, (float) Math.sin(a) * v, 1.2f + 1.5f * rf());
            }
            born.remove(s.id);
        }
        Arrays.fill(text, (byte) 0);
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
        Arrays.fill(textPx, 0);
        for (int i = 0; i < textPx.length; i++) if (text[i] == 1) textPx[i] = cText;
        textChanged = true;
    }

    // Sparks in the sky, from a letter that went: in screen cells (the sky has no metres).
    private static final int MAX_D = 300;
    private final float[] dX = new float[MAX_D], dY = new float[MAX_D], dVx = new float[MAX_D], dVy = new float[MAX_D], dLife = new float[MAX_D];
    private int nD;

    private void drift(float x, float y, float vx, float vy, float life) {
        if (nD >= MAX_D) return;
        dX[nD] = x; dY[nD] = y; dVx[nD] = vx; dVy[nD] = vy; dLife[nD] = life;
        nD++;
    }

    private void runDrift(float dt) {
        for (int k = 0; k < nD; k++) {
            dLife[k] -= dt;
            if (dLife[k] <= 0) {
                nD--;
                dX[k] = dX[nD]; dY[k] = dY[nD]; dVx[k] = dVx[nD]; dVy[k] = dVy[nD]; dLife[k] = dLife[nD];
                k--;
                continue;
            }
            dX[k] += dVx[k] * dt; dY[k] += dVy[k] * dt;
            stir((int) dX[k], (int) dY[k], Math.min(1f, dLife[k]));
        }
    }

    /** Starting up: how long each character has already been showing (up to an hour). */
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

    /** Plankton gathers inside letters that stay: full after an hour (the date: over the day). */
    private void growFill(Calendar c, long wall) {
        for (ClockText.Slot s : slots) {
            Long b = born.get(s.id);
            float f = s.part == 'd' ? minuteOfDay(c) / 1440f : b == null ? 0 : Math.min(1f, (wall - b) / 3_600_000f);
            for (int i : s.inner) fill[i] = 0.08f + 0.8f * f;
        }
    }

    /**
     * A word on what the light is, typed in the sky over the clock soon after starting and at :42
     * each hour; a count from the stats soon after that and every quarter of an hour, traced in
     * the wet sand (see write()).
     */
    private final StatsNote statsNote = new StatsNote(5);

    private void note(Calendar c, long t, boolean animate) {
        int h = c.get(Calendar.HOUR_OF_DAY);
        if (!animate || feedP >= 0) { noteStart = -1; writing = wrProtect = washDue = false; return; }
        if (explainAt == 0) explainAt = t + 12_000;
        if (noteStart < 0) {
            String msg = null;
            boolean sand = false;
            if (explainAt > 0 && t >= explainAt) {
                explainAt = -1;
                msg = EXPLAIN[0];
            } else if (c.get(Calendar.MINUTE) == 42 && c.get(Calendar.SECOND) < 30 && noteHour != h) {
                noteHour = h;
                msg = EXPLAIN[h % EXPLAIN.length];
            } else if (stats != null) {
                int pick = statsNote.due(c);
                if (pick >= 0) msg = stats.glowMessage(c, pick);
                sand = true;
            }
            if (msg == null) return;
            noteStart = t;
            noteVisBefore = 0;
            writing = sand;
            if (sand) startWriting(msg);
            else {
                int sc = Math.max(1, Math.round(rows / 135f));
                noteChars = TypedLine.cells(msg, TypedLine.centred(msg, sc, cols), Math.round(rows * 0.03f), sc, cols, rows);
            }
        }
        if (writing) { write(t); return; }
        if (t - noteStart > NOTE_MS) { noteStart = -1; return; }
        int vis = TypedLine.visible(noteChars.length, t - noteStart, NOTE_MS);
        for (int k = 0; k < vis; k++) for (int i : noteChars[k]) {
            if (k >= noteVisBefore) spark(i % cols, i / cols, 1f);
            plot(i % cols, i / cols, cNote, false);
        }
        noteVisBefore = Math.max(vis, noteVisBefore);
    }

    /** Lays the stats line out flat on the wet sand, centred, as big as the strip allows. */
    private void startWriting(String msg) {
        int sc = Math.max(1, Math.round(rows / 135f)), left, w, top0, bot0;
        while (true) {
            w = PixelFont.width(msg) * sc;
            left = Math.max(0, (cols - w) / 2);
            top0 = 0;
            bot0 = rows - 1;
            for (int x = left; x < Math.min(cols, left + w); x++) {
                top0 = Math.max(top0, sh[x] + 2);
                bot0 = Math.min(bot0, dryAt[x] - 2);
            }
            if (sc == 1 || (w <= cols - 4 && PixelFont.H * sc <= bot0 - top0 + 1)) break;
            sc--;
        }
        // Up by the dry edge, so the waves keep room to run up short of it.
        wrTop = Math.max(top0, bot0 - PixelFont.H * sc + 1);
        wrBot = wrTop + PixelFont.H * sc - 1;
        int[][] chars = new int[msg.length()][];
        int total = 0, x = left;
        for (int k = 0; k < msg.length(); k++) {
            char ch = msg.charAt(k);
            chars[k] = ch == ' ' ? new int[0] : PixelFont.cells(ch, x, wrTop, sc, cols, rows);
            x += PixelFont.advance(ch, sc);
            total += chars[k].length;
        }
        wrCell = new int[total];
        wrAt = new int[total];
        wrHit = new long[total];
        int j = 0, start = 0;
        for (int[] cs : chars) {
            // The stick goes down each column of a letter, left to right.
            long[] key = new long[cs.length];
            for (int m = 0; m < cs.length; m++) key[m] = (long) (cs[m] % cols) * rows + cs[m] / cols;
            Arrays.sort(key);
            for (int m = 0; m < cs.length; m++) {
                wrCell[j] = (int) (key[m] % rows) * cols + (int) (key[m] / rows);
                wrAt[j++] = start + m * CHAR_MS * 4 / (5 * cs.length);
            }
            start += cs.length == 0 ? CHAR_MS / 2 : CHAR_MS;
        }
        wrDoneMs = start;
        wrPrev = -1;
        wrProtect = true;
        washDue = false;
    }

    /**
     * The stats line traced in the wet sand as by a stick: each stroke stirs the plankton there, so
     * it flashes and dims to a steady glow. Waves stop short of it until it has been read; then
     * one runs up over it, it flashes once more and is gone. Drawn over the tiles each frame, so
     * only the tiles where it changes are uploaded.
     */
    private void write(long t) {
        long el = t - noteStart;
        if (wrProtect && !washDue && el >= wrDoneMs + HOLD_MS) {
            washDue = true;
            nextWaveAt = Math.min(nextWaveAt, t + 800);
        }
        boolean late = el > wrDoneMs + HOLD_MS + GIVE_UP_MS, left = false;
        for (int j = 0; j < wrCell.length && wrAt[j] <= el; j++) {
            int i = wrCell[j], x = i % cols, y = i / cols;
            if (wrAt[j] > wrPrev) {                          // the stick is here now
                stir(x, y, 1.5f);
                if (rf() < 0.5f) spark(x + (rf() < 0.5f ? -1 : 1), y + (rf() < 0.5f ? -1 : 1), 1f);
            }
            if (wrHit[j] == 0 && (swashY[x] >= y || late)) { wrHit[j] = t; spark(x, y, 1.3f); }
            float l;
            if (wrHit[j] > 0) {                              // the wave stirs it once more, then wipes it
                long h = t - wrHit[j];
                if (h >= GONE_MS) continue;
                l = h < FLASH_MS ? 1f : 1f - (h - FLASH_MS) / (float) (GONE_MS - FLASH_MS);
            } else {
                float age = (el - wrAt[j]) / 1000f;
                l = Math.max(0.34f, 0.44f - 0.006f * age) + 0.42f * (float) Math.exp(-age / 1.6f) + (age < 0.15f ? 0.14f : 0);
            }
            left = true;
            plot(x, y, glowOver(i, l), true);
        }
        wrPrev = el;
        if (!left && el > wrDoneMs) { noteStart = -1; writing = wrProtect = washDue = false; }
    }

    /** The plankton's light at this strength (0..1) added to what lies there. */
    private int glowOver(int i, float l) {
        int b = base[i], c = ramp[Math.min(63, Math.max(0, Math.round(l * 63)))];
        int r = Math.min(255, ((b >> 16) & 255) + ((c >> 16) & 255));
        int g = Math.min(255, ((b >> 8) & 255) + ((c >> 8) & 255));
        int bl = Math.min(255, (b & 255) + (c & 255));
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================

    /** behind: hidden by the palm, the mangroves and anything else standing nearer. */
    private void plot(int x, int y, int argb, boolean behind) {
        if (x < 0 || y < 0 || x >= cols || y >= rows) return;
        int i = y * cols + x;
        if (behind && (text[i] == 1 || thing[i] != 0)) return;
        px[i] = argb;
        touched[(y / TS) * tc + x / TS] = true;
    }

    private int rgbOf(char ch) {
        switch (ch) {
            case 'h': return 0x2A1E14; // hull, dark
            case 'w': return 0x5A422C; // wood
            case 'g': return 0x3A3E46; // grey steel
            case 'd': return 0x1E2228; // dark steel
            case 'l': return 0x6A6E74; // light deck
            case 'r': return 0x5A2420; // rust red box
            case 'b': return 0x1C3C54; // blue box
            case 'y': return 0x5A4E20; // yellow box
            case 'e': return 0x224E38; // green box
            case 'm': return 0xC08A48; // a straw hat in lamplight
            case 'p': return 0x22262E; // a person, dark
            case 's': return 0x7A786E; // sail
            case 'W': return 0xFFE8B0; // white light
            case 'R': return 0xFF3020; // port light
            case 'G': return 0x20E060; // starboard light
            case 'k': return 0x0E1A24; // an animal's dark back
            case 'K': return 0x1A2C3A;
            case 'o': return 0x8A3C20; // kayak
            default: return 0;
        }
    }

    /**
     * A side-on sprite (bow to the right; flipped going left) standing at (cx, bottom row), turned
     * by pitch (nose up). Seen from this side a boat going right shows its green light, going left
     * its red.
     */
    private void draw(Sprite s, float cx, float bottom, boolean flip, float pitch) {
        if (pitch == 0) {
            int x0 = Math.round(cx - s.w / 2f), y0 = Math.round(bottom) - s.h + 1;
            for (int b = 0; b < s.h; b++) for (int a = 0; a < s.w; a++) {
                char ch = s.r[b].charAt(flip ? s.w - 1 - a : a);
                if (ch == '.') continue;
                if (flip && ch == 'G') ch = 'R';
                plot(x0 + a, y0 + b, prefs.color(rgbOf(ch), 1f), true);
            }
            return;
        }
        float co = (float) Math.cos(pitch), si = (float) Math.sin(pitch);
        float fx = flip ? -co : co, fy = -si, nx = flip ? -si : si, ny = co;
        float cy = bottom - s.h / 2f;
        int R = (int) Math.ceil(Math.hypot(s.w, s.h) / 2) + 1;
        for (int dy = -R; dy <= R; dy++) for (int dx = -R; dx <= R; dx++) {
            float u = dx * fx + dy * fy, v = dx * nx + dy * ny;
            int a = (int) Math.floor(u + s.w / 2f), b = (int) Math.floor(v + s.h / 2f);
            if (a < 0 || b < 0 || a >= s.w || b >= s.h) continue;
            char ch = s.r[b].charAt(a);
            if (ch != '.') plot(Math.round(cx) + dx, Math.round(cy) + dy, prefs.color(rgbOf(ch), 1f), true);
        }
    }

    private void drawMovers(long t) {
        // Far ones first, so nearer boats pass in front.
        for (int k = 1; k < movers.size(); k++) {          // insertion sort: few movers, nearly in order
            Mover m = movers.get(k);
            int j = k - 1;
            while (j >= 0 && movers.get(j).z < m.z) { movers.set(j + 1, movers.get(j)); j--; }
            movers.set(j + 1, m);
        }
        boolean sampDrawn = false;
        for (Mover m : movers) {
            if (!sampDrawn && m.z < SAMP_Z) { drawSampan(); sampDrawn = true; }
            if (m.delay > 0 || m.sp == null || !m.placed) continue;
            float sx = xs(m.x, m.z), wy = (int) ys(m.z);
            if (m.kind == DOLPHIN) {
                float cyc = (m.beat + m.off * 0.9f) % 3.2f;
                if (cyc >= 1f) continue;                     // under water: only its light shows
                float h = 1.3f * (float) Math.sin(Math.PI * cyc) * (m.sp == CALF ? 0.7f : 1f);
                draw(m.sp, sx, wy - h * focal / m.z + 1, !m.right(), 0.9f * (float) Math.cos(Math.PI * cyc));
            } else {
                draw(m.sp, sx, wy + 1, !m.right(), 0);
            }
        }
        if (!sampDrawn) drawSampan();
    }

    private void drawSampan() {
        draw(SAMPAN, xs(sampX, SAMP_Z), (int) ys(SAMP_Z) + 1, !sampRight, 0);
    }

    /** Someone on the wet sand: a dark figure against the glowing surf. */
    private void drawWalker() {
        if (Float.isNaN(walkX)) return;
        float s = focal / walkZ, fx = xs(walkX, walkZ), fy = (int) ys(walkZ);
        float ph = walkDist / 0.75f * (float) Math.PI, sw = (float) Math.sin(ph), dir = walkDir;
        float hipY = fy - 0.86f * s, shY = fy - 1.38f * s;
        limb(fx, hipY, fx + dir * 0.24f * sw * s, fy, 0.11f * s);
        limb(fx, hipY, fx - dir * 0.24f * sw * s, fy, 0.11f * s);
        limb(fx, shY, fx - dir * 0.2f * sw * s, shY + 0.6f * s, 0.08f * s);
        limb(fx, shY, fx + dir * 0.2f * sw * s, shY + 0.6f * s, 0.08f * s);
        for (float y = shY - 0.04f * s; y <= hipY + 0.05f * s; y++) {
            float w = 0.17f * s - 0.03f * s * (y - shY) / Math.max(1, hipY - shY);
            for (int x = Math.round(fx - w); x <= Math.round(fx + w); x++) plot(x, Math.round(y), cWalker, true);
        }
        float hr = 0.11f * s, hy = fy - 1.56f * s;
        for (int b = Math.round(-hr); b <= hr; b++) for (int a = Math.round(-hr); a <= hr; a++) {
            if (a * a + b * b <= hr * hr + 0.5f) plot(Math.round(fx) + a, Math.round(hy) + b, cWalker, true);
        }
    }

    private void limb(float x0, float y0, float x1, float y1, float w) {
        int n = Math.max(1, Math.round(Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0))));
        float r = Math.max(0.5f, w);
        for (int k = 0; k <= n; k++) {
            float x = x0 + (x1 - x0) * k / n, y = y0 + (y1 - y0) * k / n;
            for (int a = Math.round(-r); a <= r; a++) plot(Math.round(x + a), Math.round(y), cWalker, true);
        }
    }

    /** The whale shark: mouth open, a band at a time across the bay. */
    private void drawShark(long t) {
        if (feedP < 0 || feedP >= 1f) return;
        float q = feedP * LANES;
        int k = Math.min(LANES - 1, (int) q);
        float p = q - k, dir = k % 2 == 0 ? 1 : -1;
        float mouth = mouthX(k, p), z = laneZ(k), ph = t / 420f;
        plan(SH_SHARK, mouth, z, dir, -SHARK_L - 0.5f, 0.8f, 3.6f, 1.6f, ph, true);
        // Its dorsal fin and the top of its tail break the surface: the sign anyone would know.
        fin(mouth - dir * SHARK_L * 0.5f, z, 1.0f, 0.9f, dir, 0.55f);
        float sway = (float) Math.sin(ph - 3.4f) * 0.8f;
        fin(mouth - dir * SHARK_L * 0.93f, z + sway, 0.7f, 1.4f, dir, 0.9f);
    }

    /** A fin standing out of the water (metres), swept back; the water round its foot lights. */
    private void fin(float x, float z, float base, float height, float dir, float sweep) {
        float s = focal / z;
        int wy = (int) ys(z), h = Math.max(2, Math.round(height * s)), bw = Math.max(2, Math.round(base * s));
        int x0 = Math.round(xs(x, z));
        for (int r = 0; r < h; r++) {
            float u = r / (float) h;
            int back = Math.round(sweep * u * bw), w = Math.max(1, Math.round(bw * (1 - u)));
            for (int a = 0; a < w; a++) {
                int xx = x0 + (int) dir * (bw / 2 - back - a);
                plot(xx, wy - r, prefs.color(a < 2 || r < 1 ? 0x182A38 : 0x0C1A26, 1f), true);
            }
        }
        for (int a = -bw / 2 - 2; a <= bw / 2 + 2; a++) { stir(x0 + a, wy + 1, 1.5f); if (rf() < 0.3f) spark(x0 + a, wy + 1, 1.1f); }
    }

    private int lampColor(int fest, int k) {
        switch (fest) {
            case Festivals.CNY: return 0xF03020;
            case Festivals.RAYA: return k % 2 == 0 ? 0xFFC050 : 0x60D060;
            case Festivals.DEEPAVALI: return k % 2 == 0 ? 0xFFA030 : 0xE050A0;
            case Festivals.MERDEKA: case Festivals.MSIA: return FLAG[k % 4];
            case Festivals.XMAS: return k % 2 == 0 ? 0xE03028 : 0x30C050;
            default: return LAMPS[k % 3];
        }
    }

    private static final int[] FLAG = {0xF03028, 0xF0F0F0, 0x4060F0, 0xF8D030}, LAMPS = {0xF8D060, 0xE060C0, 0x60D0E0};

    /** Festival days: little lamps set afloat, one more each quarter of an hour from 07:00. */
    private void drawLamps(Calendar c, long t) {
        int fest = Festivals.of(prefs, c);
        if (fest == Festivals.NONE || feedP >= 0) return;
        int n = Math.max(0, Math.min(8, (minuteOfDay(c) - 420) / 15 + 1));
        for (int k = 0; k < n; k++) {
            double ph = t / 9000.0 + k * 1.7;
            float z = 16 + (k % 3) * 5 + (float) Math.cos(ph * 0.8) * 0.6f;
            float x = halfView(z) * (-0.8f + 0.22f * k) + (float) Math.sin(ph) * 0.8f;
            int sx = Math.round(xs(x, z)), sy = (int) ys(z) - 1;
            int col = lampColor(fest, k);
            boolean hi = (t / 400 + k) % 3 != 0;
            for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) {
                plot(sx + a, sy + b, prefs.color(col, a == 0 && b == 0 ? 1f : a * b != 0 ? 0.25f : hi ? 0.6f : 0.45f), true);
            }
            plot(sx, sy + 3, prefs.color(col, 0.2f), true);     // its light on the water
        }
    }

    private void drawSmall(Calendar c, long t, boolean animate) {
        // Channel buoys blink, red to port and green to starboard.
        for (int k = 0; k < 2; k++) {
            boolean on = animate && (t + k * 2000) % 4000 < 600;
            plot(buoyX(k), buoyY() - 2, prefs.color(k == 0 ? 0xFF3020 : 0x20E060, on ? 1f : 0.18f), false);
        }
        // Fireflies in the mangroves, nearly in step (like the kelip-kelip of Kuala Selangor).
        if (hasFlies && animate) for (int k = 0; k < flies.length; k++) {
            if (flies[k] >= 0 && (t + (k % 5) * 70) % 1500 < 420) plot(flies[k] % cols, flies[k] / cols, prefs.color(0xB8E850, 0.9f), false);
        }
        // The kelong's lamp on the water below it.
        if (hasKelong && animate) {
            int y = (int) ys(80) + 2;
            for (int b = 0; b < 3; b++) if ((t / 300 + b) % 4 != 0) plot(kelongX + (b % 2), y + b * 2, prefs.color(0xFFD890, 0.22f), true);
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
            skyCal = (Calendar) c.clone();
            dayLight = SunMoon.daylight(prefs, c);
            boolean night = !SunMoon.isDay(prefs, c);
            moonLit = night ? (float) (1 - Math.cos(TAU * Sun.moonPhase(wall))) / 2 : 0;
            nMoon = 0;
            moonX = -1;
            if (night) {
                int max = SunMoon.maxCells(rows);
                if (moonCells.length < max) { moonCells = new int[max]; moonColors = new int[max]; }
                nMoon = SunMoon.draw(prefs, c, cols, rows, hor - 2, Math.round(rows * 0.06f), moonCells, moonColors);
                if (nMoon > 0) {
                    float sx = 0;
                    for (int k = 0; k < nMoon; k++) sx += moonCells[k] % cols;
                    moonX = sx / nMoon;
                    moonA = 0.3f + 0.7f * moonLit;
                }
            }
            buildExtras();
            growFill(c, wall);
            recompose = true;
        }
        if (!draw) { stale = true; movers.clear(); nP = nR = nD = 0; return; }
        if (animate) runRain(c, dt);
        if (recompose || stale) { stale = false; composeAll(); }

        if (animate) {
            runSampan(c, t, dt, true);
            if (turned) castNet(t);
            spawn(c, t);
            runMovers(dt, t);
            runWaves(t);
            runWalker(dt, t);
            runSweeps(t);
            runParticles(dt);
            runDrift(dt);
            // At rest a cell goes off by itself now and then.
            int n = (int) (dt * 10 * frac + rf()), from = hor * cols;
            for (int k = 0; k < n; k++) {
                int i = from + (int) (rf() * (px.length - from - 1));
                if (land[i] == 0 && !eaten[i] && frac > rank[i]) spark(i % cols, i / cols, 0.25f + 0.5f * rf());
            }
            runWater(dt, t);
        } else {
            runSampan(c, t, dt, false);
            movers.clear();
            nP = nR = nD = 0;
            Arrays.fill(wOn, false);
            walkX = Float.NaN;
            raining = false;
            sweepStart = -1;
            if (quickStart >= 0) runSweeps(t);
            Arrays.fill(light, 0); Arrays.fill(turb, 0); Arrays.fill(flash, 0); Arrays.fill(live, false);
        }

        boolean[] redo = wasTouched;
        for (int k = 0; k < touched.length; k++) {
            redo[k] = fullDirty || touched[k] || wasTouched[k];
            if (redo[k]) shadeTile(k);
        }
        // Only what is drawn now has to be put back next time: remember that apart.
        Arrays.fill(touched, false);
        drawShark(t);
        drawLamps(c, t);
        note(c, t, animate);
        drawMovers(t);
        drawWalker();
        drawSmall(c, t, animate);
        // Upload only tiles that really differ from what is on screen: the line in the sky and
        // anything standing still are drawn again each frame but don't change.
        for (int k = 0; k < touched.length; k++) upload[k] = (fullDirty || redo[k] || touched[k]) && settle(k);
        nDirty = 0;
        if (!fullDirty) for (int ty = 0; ty < tr; ty++) {
            for (int tx = 0; tx < tc; tx++) {
                if (!upload[ty * tc + tx]) continue;
                int from = tx;
                while (tx + 1 < tc && upload[ty * tc + tx + 1]) tx++;
                int x = from * TS, y = ty * TS;
                dirty[nDirty++] = x; dirty[nDirty++] = y;
                dirty[nDirty++] = Math.min(cols, (tx + 1) * TS) - x; dirty[nDirty++] = Math.min(rows, y + TS) - y;
            }
        }
    }

    // =====================================================================================
    // Sprites (original pixel art, side on, bow to the right; the bottom row sits in the water)
    // =====================================================================================

    static final class Sprite {
        final String[] r;
        final int w, h;
        Sprite(String... r) {
            this.r = r;
            w = r[0].length();
            h = r.length;
            for (String row : r) if (row.length() != w) throw new IllegalArgumentException("sprite row " + row);
        }
    }

    private static final Sprite SAMPAN = new Sprite(
            "..W...............",
            "..d.........mm....",
            "..d........mmmm...",
            "..d.........pp....",
            "..d.........pp....",
            "..d........p..p...",
            "hwwwwwwwwwwwwwwwwh",
            ".hhhhhhhhhhhhhhhh.",
            "...hhhhhhhhhhhh...");
    private static final Sprite FISHBOAT = new Sprite(
            "...........W..............",
            "...........d..............",
            "...........d..............",
            "..llll.....d..............",
            "..lWWl.....d..............",
            "..llll.....d.......G......",
            "hhhhhhhhhhhhhhhhhhhhhhhhhh",
            ".bbbbbbbbbbbbbbbbbbbbbbbb.",
            "..bbbbbbbbbbbbbbbbbbbbb...");
    private static final Sprite SPEEDBOAT = new Sprite(
            "......ddd.......",
            ".....dllld......",
            "lllllllllllllG..",
            ".gggggggggggggg.",
            "..ggggggggggg...");
    private static final Sprite FERRYBOAT = new Sprite(
            "...........d............................",
            "..........llllllllllllllll..............",
            "........llWlWlWlWlWlWlWlWlll............",
            "....llllllllllllllllllllllllllll........",
            "..lWlWlWlWlWlWlWlWlWlWlWlWlWlWlWllG.....",
            "gggggggggggggggggggggggggggggggggggggggg",
            ".ggggggggggggggggggggggggggggggggggggggg",
            "..dddddddddddddddddddddddddddddddddddd..");
    private static final Sprite CARGO = cargo();

    private static Sprite cargo() {
        int w = 64, h = 8;
        char[] box = {'r', 'b', 'y', 'e', 'g', 'r', 'b'};
        String[] out = new String[h];
        for (int y = 0; y < h; y++) {
            StringBuilder b = new StringBuilder();
            for (int x = 0; x < w; x++) {
                char ch = '.';
                if (y >= 5) ch = x >= (y - 5) && x < w - (y - 5) * 2 ? 'd' : '.';            // hull, a raked bow
                else if (x >= 3 && x < 10 && y >= 0) ch = y == 0 ? (x == 6 ? 'W' : '.') : (x % 2 == 1 && y == 2 ? 'W' : 'l');  // the bridge
                else if (x >= 12 && x < 56 && y >= 2) ch = (x - 12) % 6 == 5 ? '.' : box[((x - 12) / 6 * 3 + y * 5) % 7];
                if (y == 4 && x == 58) ch = 'G';
                b.append(ch);
            }
            out[y] = b.toString();
        }
        return new Sprite(out);
    }

    private static final Sprite KAYAKS = new Sprite(
            "...m......m...",
            "..mpm....mpm..",
            "...p......p...",
            "oooooooooooooo",
            ".oooooooooooo.");
    private static final Sprite YACHT = new Sprite(
            "......W.........",
            "......d.........",
            "......ds........",
            "......dss.......",
            "......dsss......",
            "......dssss.....",
            "......dsssss....",
            "......dssssss...",
            "......dsssssss..",
            "......d.........",
            "llllllllllllllG.",
            ".llllllllllllll.",
            "...llllllllll...");
    private static final Sprite DOLPHINS = new Sprite(
            "......k.....",
            "..kkkkkkkk..",
            "kkkKKKKkkkkk",
            "k......k....");
    private static final Sprite CALF = new Sprite(
            "....k...",
            "kkkKKkkk",
            "k...k...");
}
