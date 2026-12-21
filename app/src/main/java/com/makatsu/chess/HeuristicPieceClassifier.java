package com.makatsu.chess;

import android.graphics.Bitmap;
import android.graphics.Rect;

import java.util.Arrays;
import java.util.List;

/**
 * Hardened heuristic piece classifier calibrated on real Lichess (cburnett) and
 * Checkmate! app screenshots.
 *
 * Measured clean silhouette signatures (on aligned [0.08..0.92] 28x28 grid):
 * - Knight: asymClean ~0.16-0.24 (all other pieces are 0.02-0.10!)
 * - Queen:  wide crown at tier 1 (avgW[1] >= 0.76) tapering toward waist
 * - King:   highest fill (~0.58-0.65), narrow cross tip (avgW[0]), broad shoulders (avgW[2] >= 0.72)
 * - Rook:   flat crenellated crown (avgW[0]/avgW[1] >= 0.48), narrower waist (avgW[2]/avgW[3])
 * - Bishop: sharp pointed top (avgW[0] < 0.30, avgW[1] < 0.45), slender waist
 * - Pawn:   compact lower fill (< 0.44) & narrow upper body
 */
public class HeuristicPieceClassifier implements PieceClassifier {
    private static final int GRID = 28;
    private static final float SAMPLE_MIN = 0.08f;
    private static final float SAMPLE_MAX = 0.92f;

    private String profile = "auto";
    private int bgTolBias = 0;

    @Override
    public void configure(String pieceSetProfile, int bgTolBias) {
        this.profile = (pieceSetProfile != null) ? pieceSetProfile : "auto";
        this.bgTolBias = Math.max(-12, Math.min(12, bgTolBias));
    }

    @Override
    public char classifySquare(Bitmap bmp, Rect boardRect, int row, int col,
                               boolean labelsVisible, List<ActiveArrow> activeArrows) {
        float sqW = boardRect.width() / 8f;
        float sqH = boardRect.height() / 8f;
        float sqLeft = boardRect.left + col * sqW;
        float sqTop = boardRect.top + row * sqH;
        float sqMin = Math.min(sqW, sqH);

        int bmpW = bmp.getWidth();
        int bmpH = bmp.getHeight();

        // 1. Sample background color via median of safe left/right border strips
        int[] bgSamplesR = new int[26];
        int[] bgSamplesG = new int[26];
        int[] bgSamplesB = new int[26];
        int bgCount = 0;
        float[] stripXs = {0.08f, 0.92f};
        for (float sx : stripXs) {
            for (int i = 0; i < 13; i++) {
                float sy = 0.20f + i * (0.60f / 12f);
                int px = clamp(Math.round(sqLeft + sx * sqW), 0, bmpW - 1);
                int py = clamp(Math.round(sqTop + sy * sqH), 0, bmpH - 1);
                int c = bmp.getPixel(px, py);
                bgSamplesR[bgCount] = (c >> 16) & 0xFF;
                bgSamplesG[bgCount] = (c >> 8) & 0xFF;
                bgSamplesB[bgCount] = c & 0xFF;
                bgCount++;
            }
        }
        int bgR = median(bgSamplesR, bgCount);
        int bgG = median(bgSamplesG, bgCount);
        int bgB = median(bgSamplesB, bgCount);

        // Label badge exclusion circle (exact match to OverlayRenderer radius ~0.135 * sqMin tucked top-left)
        float labelCx = sqLeft + sqMin * 0.165f;
        float labelCy = sqTop + sqMin * 0.165f;
        float labelRadSq = (sqMin * 0.165f) * (sqMin * 0.165f);

        int baseTol = 44 + bgTolBias;
        if ("alpha".equals(profile)) baseTol -= 4;
        if ("neo".equals(profile)) baseTol += 4;

        boolean[][] fg = new boolean[GRID][GRID];
        boolean[][] skipped = new boolean[GRID][GRID];
        int[] fgLums = new int[GRID * GRID];
        int fgCount = 0;
        int unskippedCount = 0;
        long lumSum = 0L;

        for (int gy = 0; gy < GRID; gy++) {
            float ny = SAMPLE_MIN + (SAMPLE_MAX - SAMPLE_MIN) * (gy / (float) (GRID - 1));
            float pyF = sqTop + ny * sqH;
            int py = clamp(Math.round(pyF), 0, bmpH - 1);

            for (int gx = 0; gx < GRID; gx++) {
                float nx = SAMPLE_MIN + (SAMPLE_MAX - SAMPLE_MIN) * (gx / (float) (GRID - 1));
                float pxF = sqLeft + nx * sqW;
                int px = clamp(Math.round(pxF), 0, bmpW - 1);

                boolean skip = false;
                if (labelsVisible) {
                    float dx = pxF - labelCx;
                    float dy = pyF - labelCy;
                    if (dx * dx + dy * dy <= labelRadSq) {
                        skip = true;
                    }
                }
                if (!skip && activeArrows != null && !activeArrows.isEmpty()) {
                    for (ActiveArrow arrow : activeArrows) {
                        if (distToSegment(pxF, pyF, arrow.x1, arrow.y1, arrow.x2, arrow.y2)
                                <= arrow.halfWidthPx + 2.5f) {
                            skip = true;
                            break;
                        }
                    }
                }

                if (skip) {
                    skipped[gy][gx] = true;
                    continue;
                }
                unskippedCount++;

                int c = bmp.getPixel(px, py);
                int r = (c >> 16) & 0xFF;
                int g = (c >> 8) & 0xFF;
                int b = c & 0xFF;

                int dist = Math.abs(r - bgR) + Math.abs(g - bgG) + Math.abs(b - bgB);
                if (dist >= baseTol) {
                    fg[gy][gx] = true;
                    int l = (r * 299 + g * 587 + b * 114) / 1000;
                    fgLums[fgCount++] = l;
                    lumSum += l;
                }
            }
        }

        // Empty square check
        float rawOcc = (float) fgCount / Math.max(1, unskippedCount);
        if (fgCount < 28 || rawOcc < 0.085f) {
            return 0;
        }

        // Robust bounding box ignoring 1px stray edge specks (require >= 2 fg pixels per row/col)
        int pMinX = GRID, pMaxX = -1, pMinY = GRID, pMaxY = -1;
        for (int gy = 0; gy < GRID; gy++) {
            int rowSum = 0;
            for (int gx = 0; gx < GRID; gx++) if (fg[gy][gx]) rowSum++;
            if (rowSum >= 2) {
                if (gy < pMinY) pMinY = gy;
                if (gy > pMaxY) pMaxY = gy;
            }
        }
        for (int gx = 0; gx < GRID; gx++) {
            int colSum = 0;
            for (int gy = 0; gy < GRID; gy++) if (fg[gy][gx]) colSum++;
            if (colSum >= 2) {
                if (gx < pMinX) pMinX = gx;
                if (gx > pMaxX) pMaxX = gx;
            }
        }
        if (pMaxX <= pMinX || pMaxY <= pMinY) {
            return 0;
        }

        // 2. White vs Black piece color using 70th luminance percentile + avgLum
        Arrays.sort(fgLums, 0, fgCount);
        int lum70 = fgLums[Math.min(fgCount - 1, (int) (fgCount * 0.70f))];
        float avgLum = (float) lumSum / fgCount;
        boolean isWhite = (lum70 >= 165 && avgLum > 140f) || lum70 >= 195;

        // 3. Measure asymClean ONLY on unskipped left-right pairs around piece's own horizontal center
        int centerX2 = pMinX + pMaxX;
        int asymMismatch = 0;
        int asymPairs = 0;

        for (int gy = pMinY; gy <= pMaxY; gy++) {
            for (int gx = pMinX; gx <= pMaxX; gx++) {
                int mx = centerX2 - gx;
                if (mx <= gx || mx < 0 || mx >= GRID) continue;
                if (skipped[gy][gx] || skipped[gy][mx]) continue;
                asymPairs++;
                if (fg[gy][gx] != fg[gy][mx]) {
                    asymMismatch++;
                }
            }
        }
        float asymClean = asymPairs > 0 ? (float) asymMismatch / asymPairs : 0f;

        // 4. Mirror the right half into any occluded top-left region before fill & avgW[]
        for (int gy = pMinY; gy <= Math.min(GRID - 1, pMinY + (pMaxY - pMinY) * 2 / 3); gy++) {
            for (int gx = 0; gx < GRID / 2; gx++) {
                if (skipped[gy][gx]) {
                    int mx = centerX2 - gx;
                    if (mx >= 0 && mx < GRID && !skipped[gy][mx]) {
                        fg[gy][gx] = fg[gy][mx];
                    }
                }
            }
        }

        // Recompute 6-tier width profile avgW[0..5]
        int boxW = Math.max(1, pMaxX - pMinX + 1);
        int boxH = Math.max(1, pMaxY - pMinY + 1);
        int totalFill = 0;
        float[] avgW = new float[6];
        int[] tierCount = new int[6];

        for (int gy = pMinY; gy <= pMaxY; gy++) {
            int rowMin = GRID, rowMax = -1, rowFg = 0;
            for (int gx = pMinX; gx <= pMaxX; gx++) {
                if (fg[gy][gx]) {
                    rowFg++;
                    if (gx < rowMin) rowMin = gx;
                    if (gx > rowMax) rowMax = gx;
                }
            }
            totalFill += rowFg;
            int tier = Math.min(5, ((gy - pMinY) * 6) / boxH);
            float span = (rowMax >= rowMin) ? (float) (rowMax - rowMin + 1) / boxW : 0f;
            avgW[tier] += span;
            tierCount[tier]++;
        }
        for (int t = 0; t < 6; t++) {
            if (tierCount[t] > 0) avgW[t] /= tierCount[t];
        }

        float fill = (float) totalFill / (boxW * boxH);
        char piece = classifyShape(fill, asymClean, avgW);
        return isWhite ? Character.toUpperCase(piece) : Character.toLowerCase(piece);
    }

    private char classifyShape(float fill, float asymClean, float[] avgW) {
        float knightAsym = "merida".equals(profile) ? 0.135f : 0.145f;

        // 1. Knight: strongly asymmetric silhouette (measured ~0.17 vs 0.02-0.10 for others)
        if (asymClean >= knightAsym && avgW[2] > 0.50f) {
            return 'n';
        }

        // 2. Pawn: compact low fill & narrow upper/mid body
        if (fill < 0.44f && avgW[2] < 0.48f && avgW[3] < 0.52f) {
            return 'p';
        }

        // 3. Queen: very wide crown at tier 1 tapering toward waist
        if (avgW[1] >= 0.74f && avgW[1] >= avgW[3] + 0.06f) {
            return 'q';
        }

        // 4. King: broadest shoulders at tier 2-3 with narrower cross tip at tier 0
        if (avgW[2] >= 0.72f && avgW[3] >= 0.68f && fill >= 0.54f && avgW[0] < 0.45f) {
            return 'k';
        }

        // 5. Rook: flat wide crenellated crown (tier 0-1) above narrower waist (tier 2-3)
        if (avgW[0] >= 0.45f && avgW[1] >= 0.48f && avgW[2] < 0.62f && avgW[3] < 0.62f) {
            return 'r';
        }

        // 6. Bishop: sharp pointed top (tier 0-1 narrow), slender mid-body
        if (avgW[0] < 0.34f && avgW[1] < 0.46f && avgW[2] < 0.66f) {
            return 'b';
        }

        // Fallbacks
        if (fill >= 0.57f && avgW[2] >= 0.65f) return 'k';
        if (avgW[1] >= 0.68f) return 'q';
        if (avgW[0] >= 0.44f && avgW[1] >= 0.48f) return 'r';
        if (fill < 0.46f) return 'p';
        return 'b';
    }

    private static int median(int[] arr, int count) {
        if (count <= 0) return 128;
        int[] copy = Arrays.copyOf(arr, count);
        Arrays.sort(copy);
        return copy[count / 2];
    }

    private static float distToSegment(float px, float py, float x1, float y1, float x2, float y2) {
        float vx = x2 - x1;
        float vy = y2 - y1;
        float wx = px - x1;
        float wy = py - y1;
        float c1 = vx * wx + vy * wy;
        if (c1 <= 0) return (float) Math.hypot(px - x1, py - y1);
        float c2 = vx * vx + vy * vy;
        if (c2 <= c1) return (float) Math.hypot(px - x2, py - y2);
        float b = c1 / c2;
        float pbx = x1 + b * vx;
        float pby = y1 + b * vy;
        return (float) Math.hypot(px - pbx, py - pby);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
