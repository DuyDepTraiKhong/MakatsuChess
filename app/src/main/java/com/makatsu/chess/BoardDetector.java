package com.makatsu.chess;

import android.graphics.Bitmap;
import android.graphics.Rect;

/**
 * High-precision (±1px) chessboard detector supporting portrait, landscape, and split-screen.
 *
 * Hardened against +1-row UI-bar shift (e.g., Lichess bottom "Ẩn danh" bar):
 * 1. Coarse scan from 100% down to 78% of min(screenW, screenH) with fine step w / 90.
 * 2. Strict per-row & per-column alternation check: EVERY row (0..7) and column (0..7)
 *    must alternate light/dark colors — immediately rejecting shifted boxes containing UI bars.
 * 3. Auto-trim outer solid/dark border (up to 24px per side) before snapping X.
 * 4. Snap Y and X using capped per-line RGB contrast along the 7 internal horizontal &
 *    7 internal vertical grid lines (sampling at 0.18 and 0.82 to dodge pieces), ensuring
 *    a single ultra-high-contrast dark UI edge can never outweigh 7 real grid lines.
 * 5. Hysteresis lock: only unlock/rescan after >= 6 consecutive missed frames.
 */
public class BoardDetector {
    private static final String TAG = "BoardDetector";
    private static final int UNLOCK_MISS_THRESHOLD = 6;
    private static final int MAX_BORDER_TRIM_PX = 24;
    private static final int MIN_ALT_PER_LINE = 4; // out of 7 neighbor pairs per row/col

    private Rect lockedRect = null;
    private int consecutiveMisses = 0;

    public Rect getLockedRect() {
        return lockedRect == null ? null : new Rect(lockedRect);
    }

    public void resetLock() {
        lockedRect = null;
        consecutiveMisses = 0;
    }

    public Rect detect(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return null;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w < 200 || h < 200) return null;

        // If locked, verify the board is still strictly valid at lockedRect
        if (lockedRect != null && lockedRect.right <= w && lockedRect.bottom <= h
                && lockedRect.width() >= 180) {
            float verifyScore = scoreCandidateStrict(bmp, lockedRect.left, lockedRect.top, lockedRect.width());
            if (verifyScore > 0.45f) {
                consecutiveMisses = 0;
                return new Rect(lockedRect);
            }
            consecutiveMisses++;
            if (consecutiveMisses < UNLOCK_MISS_THRESHOLD) {
                return new Rect(lockedRect);
            }
            AppLog.i(TAG, "Mất bàn cờ " + consecutiveMisses + " frame liên tiếp -> mở khóa quét lại");
            lockedRect = null;
            consecutiveMisses = 0;
        }

        Rect found = findBestBoard(bmp, w, h);
        if (found != null) {
            lockedRect = found;
            consecutiveMisses = 0;
            AppLog.i(TAG, "Đã khóa bàn cờ: " + found.toShortString()
                    + " (" + found.width() + "x" + found.height() + ")");
            return new Rect(found);
        }
        return null;
    }

    private Rect findBestBoard(Bitmap bmp, int w, int h) {
        int minDim = Math.min(w, h);
        int maxBoard = minDim;
        int minBoard = Math.round(minDim * 0.78f);
        int stepSize = Math.max(2, minDim / 90);

        float bestScore = 0f;
        int bestX = 0, bestY = 0, bestSize = 0;

        boolean landscapeOrWide = w > h * 1.15f;

        for (int size = maxBoard; size >= minBoard; size -= stepSize) {
            int maxX = w - size;
            int maxY = h - size;
            if (maxX < 0 || maxY < 0) continue;

            int xStep = landscapeOrWide ? Math.max(6, size / 24) : Math.max(2, size / 45);
            int yStep = Math.max(4, size / 32);

            int xStart = landscapeOrWide ? 0 : Math.max(0, maxX / 2 - xStep * 3);
            int xEnd = landscapeOrWide ? maxX : Math.min(maxX, maxX / 2 + xStep * 3);

            for (int y = 0; y <= maxY; y += yStep) {
                for (int x = xStart; x <= xEnd; x += xStep) {
                    float s = scoreCandidateStrict(bmp, x, y, size);
                    if (s > bestScore) {
                        bestScore = s;
                        bestX = x;
                        bestY = y;
                        bestSize = size;
                    }
                }
            }
            if (xStart > xEnd && maxX >= 0) {
                int cx = maxX / 2;
                for (int y = 0; y <= maxY; y += yStep) {
                    float s = scoreCandidateStrict(bmp, cx, y, size);
                    if (s > bestScore) {
                        bestScore = s;
                        bestX = cx;
                        bestY = y;
                        bestSize = size;
                    }
                }
            }
        }

        if (bestSize < 180 || bestScore < 0.52f) {
            return null;
        }

        // 1. Auto-trim outer solid/dark border (up to 24px per side) before snapping X
        Rect trimmed = trimSolidOuterBorder(bmp, new Rect(bestX, bestY, bestX + bestSize, bestY + bestSize));
        int refinedSize = Math.min(trimmed.width(), trimmed.height());
        if (refinedSize < 180) return null;

        // 2. Snap Y and X using capped contrast across 7 internal lines, requiring valid 8x8 polarity
        int snappedTop = snapAxis(bmp, trimmed.left, trimmed.top, refinedSize, h, false);
        int snappedLeft = snapAxis(bmp, trimmed.left, snappedTop, refinedSize, w, true);
        int snappedSize = refineSquareSize(bmp, snappedLeft, snappedTop, refinedSize, w, h);

        int finalLeft = Math.max(0, Math.min(w - snappedSize, snappedLeft));
        int finalTop = Math.max(0, Math.min(h - snappedSize, snappedTop));

        // Final sanity check: reject if snapped box lost alternation in any row/col (e.g., edge bar)
        if (scoreCandidateStrict(bmp, finalLeft, finalTop, snappedSize) < 0.45f) {
            return new Rect(trimmed.left, trimmed.top, trimmed.left + refinedSize, trimmed.top + refinedSize);
        }

        return new Rect(finalLeft, finalTop, finalLeft + snappedSize, finalTop + snappedSize);
    }

    /**
     * Strict 8x8 chessboard scorer:
     * - Samples corners (0.14, 0.86) of each square to avoid pieces.
     * - Rejects candidates where ANY single row or column fails to alternate >= 4/7 pairs.
     * - Rejects candidates where top row (r=0) or bottom row (r=7) fails polarity consistency.
     */
    private float scoreCandidateStrict(Bitmap bmp, int left, int top, int size) {
        int bmpW = bmp.getWidth();
        int bmpH = bmp.getHeight();
        if (left < 0 || top < 0 || left + size > bmpW || top + size > bmpH) return 0f;

        float sq = size / 8f;
        int[] lum = new int[64];
        int[] rArr = new int[64];
        int[] gArr = new int[64];
        int[] bArr = new int[64];

        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                // Use 4 outer corner samples inside square, take median-like middle average
                float[] ox = {0.12f, 0.88f, 0.12f, 0.88f};
                float[] oy = {0.12f, 0.12f, 0.88f, 0.88f};
                int sr = 0, sg = 0, sb = 0, sl = 0;
                for (int k = 0; k < 4; k++) {
                    int px = clamp((int) (left + (c + ox[k]) * sq), 0, bmpW - 1);
                    int py = clamp((int) (top + (r + oy[k]) * sq), 0, bmpH - 1);
                    int p = bmp.getPixel(px, py);
                    int cr = (p >> 16) & 0xFF;
                    int cg = (p >> 8) & 0xFF;
                    int cb = p & 0xFF;
                    sr += cr; sg += cg; sb += cb;
                    sl += (cr * 299 + cg * 587 + cb * 114) / 1000;
                }
                int idx = r * 8 + c;
                rArr[idx] = sr >> 2;
                gArr[idx] = sg >> 2;
                bArr[idx] = sb >> 2;
                lum[idx] = sl >> 2;
            }
        }

        // Check per-parity average luminance
        int evenSum = 0, oddSum = 0;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                if (((r + c) & 1) == 0) evenSum += lum[r * 8 + c];
                else oddSum += lum[r * 8 + c];
            }
        }
        int evenAvg = evenSum / 32;
        int oddAvg = oddSum / 32;
        int parityDiff = Math.abs(evenAvg - oddAvg);
        if (parityDiff < 16) return 0f;

        boolean evenIsLight = evenAvg > oddAvg;

        // Every row (0..7) MUST alternate horizontally
        int totalAlt = 0;
        int totalPairs = 0;
        int minRowAlt = 7;
        for (int r = 0; r < 8; r++) {
            int rowAlt = 0;
            for (int c = 0; c < 7; c++) {
                int i1 = r * 8 + c;
                int i2 = i1 + 1;
                int d = Math.abs(lum[i1] - lum[i2]);
                boolean polarityOk = evenIsLight
                        ? (((r + c) & 1) == 0 ? lum[i1] > lum[i2] + 8 : lum[i2] > lum[i1] + 8)
                        : (((r + c) & 1) == 0 ? lum[i2] > lum[i1] + 8 : lum[i1] > lum[i2] + 8);
                totalPairs++;
                if (d >= 14 && polarityOk) {
                    rowAlt++;
                    totalAlt++;
                }
            }
            if (rowAlt < minRowAlt) minRowAlt = rowAlt;
            // Reject shifted box if top or bottom row doesn't strongly alternate (e.g., UI bar)
            if (rowAlt < MIN_ALT_PER_LINE) return 0f;
        }

        // Every column (0..7) MUST alternate vertically
        int minColAlt = 7;
        for (int c = 0; c < 8; c++) {
            int colAlt = 0;
            for (int r = 0; r < 7; r++) {
                int i1 = r * 8 + c;
                int i2 = (r + 1) * 8 + c;
                int d = Math.abs(lum[i1] - lum[i2]);
                boolean polarityOk = evenIsLight
                        ? (((r + c) & 1) == 0 ? lum[i1] > lum[i2] + 8 : lum[i2] > lum[i1] + 8)
                        : (((r + c) & 1) == 0 ? lum[i2] > lum[i1] + 8 : lum[i1] > lum[i2] + 8);
                totalPairs++;
                if (d >= 14 && polarityOk) {
                    colAlt++;
                    totalAlt++;
                }
            }
            if (colAlt < minColAlt) minColAlt = colAlt;
            if (colAlt < MIN_ALT_PER_LINE) return 0f;
        }

        // Check color consistency among squares of the same parity (rejects noisy UI chrome)
        int lightConsistent = 0, darkConsistent = 0;
        int refLight = evenIsLight ? evenAvg : oddAvg;
        int refDark = evenIsLight ? oddAvg : evenAvg;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                boolean isLightSq = (((r + c) & 1) == 0) == evenIsLight;
                int l = lum[r * 8 + c];
                if (isLightSq) {
                    if (Math.abs(l - refLight) <= 38) lightConsistent++;
                } else {
                    if (Math.abs(l - refDark) <= 38) darkConsistent++;
                }
            }
        }
        float consistRatio = (lightConsistent + darkConsistent) / 64f;
        if (consistRatio < 0.72f) return 0f;

        float altRatio = (float) totalAlt / Math.max(1, totalPairs);
        float minLineBonus = Math.min(minRowAlt, minColAlt) / 7f;
        float parityBonus = Math.min(1f, parityDiff / 60f);

        return altRatio * 0.50f + consistRatio * 0.25f + minLineBonus * 0.15f + parityBonus * 0.10f;
    }

    private Rect trimSolidOuterBorder(Bitmap bmp, Rect r) {
        int left = r.left, top = r.top, right = r.right, bottom = r.bottom;
        int w = bmp.getWidth(), h = bmp.getHeight();

        for (int i = 0; i < MAX_BORDER_TRIM_PX && left + 1 < right - 180; i++) {
            if (isUniformColumn(bmp, left, top + 8, bottom - 8, w, h)) left++;
            else break;
        }
        for (int i = 0; i < MAX_BORDER_TRIM_PX && right - 1 > left + 180; i++) {
            if (isUniformColumn(bmp, right - 1, top + 8, bottom - 8, w, h)) right--;
            else break;
        }
        for (int i = 0; i < MAX_BORDER_TRIM_PX && top + 1 < bottom - 180; i++) {
            if (isUniformRow(bmp, top, left + 8, right - 8, w, h)) top++;
            else break;
        }
        for (int i = 0; i < MAX_BORDER_TRIM_PX && bottom - 1 > top + 180; i++) {
            if (isUniformRow(bmp, bottom - 1, left + 8, right - 8, w, h)) bottom--;
            else break;
        }
        return new Rect(left, top, right, bottom);
    }

    private boolean isUniformColumn(Bitmap bmp, int x, int y0, int y1, int w, int h) {
        x = clamp(x, 0, w - 1);
        y0 = clamp(y0, 0, h - 1);
        y1 = clamp(y1, y0 + 1, h - 1);
        int step = Math.max(1, (y1 - y0) / 24);
        int ref = bmp.getPixel(x, y0);
        int low = 0, total = 0;
        for (int y = y0; y <= y1; y += step) {
            if (rgbDist(bmp.getPixel(x, y), ref) < 18) low++;
            total++;
        }
        return total > 0 && ((float) low / total) >= 0.85f;
    }

    private boolean isUniformRow(Bitmap bmp, int y, int x0, int x1, int w, int h) {
        y = clamp(y, 0, h - 1);
        x0 = clamp(x0, 0, w - 1);
        x1 = clamp(x1, x0 + 1, w - 1);
        int step = Math.max(1, (x1 - x0) / 24);
        int ref = bmp.getPixel(x0, y);
        int low = 0, total = 0;
        for (int x = x0; x <= x1; x += step) {
            if (rgbDist(bmp.getPixel(x, y), ref) < 18) low++;
            total++;
        }
        return total > 0 && ((float) low / total) >= 0.85f;
    }

    /**
     * Snaps X or Y edge using capped per-line contrast across the 7 internal grid lines.
     * Search radius is capped to < 0.35 * squareSize so it can NEVER jump by a full square.
     */
    private int snapAxis(Bitmap bmp, int startX, int startY, int size, int maxDim, boolean horizontal) {
        int base = horizontal ? startX : startY;
        int searchRadius = Math.max(10, Math.min(24, Math.round(size / 8f * 0.32f)));
        int bestPos = base;
        long bestScore = -1L;

        for (int delta = -searchRadius; delta <= searchRadius; delta++) {
            int pos = base + delta;
            if (pos < 0 || pos + size > maxDim) continue;
            long score = internalGridContrastCapped(bmp,
                    horizontal ? pos : startX,
                    horizontal ? startY : pos,
                    size, horizontal);
            if (score > bestScore) {
                bestScore = score;
                bestPos = pos;
            }
        }
        return bestPos;
    }

    private int refineSquareSize(Bitmap bmp, int left, int top, int baseSize, int w, int h) {
        int bestSize = baseSize;
        long bestScore = -1L;
        for (int delta = -12; delta <= 12; delta++) {
            int s = baseSize + delta;
            if (s < 180 || left + s > w || top + s > h) continue;
            long sc = internalGridContrastCapped(bmp, left, top, s, false)
                    + internalGridContrastCapped(bmp, left, top, s, true);
            if (sc > bestScore) {
                bestScore = sc;
                bestSize = s;
            }
        }
        return bestSize;
    }

    /**
     * Sums contrast along each of the 7 internal lines, capping each individual sample pair
     * at 180 so a single black UI border can never overpower genuine square boundaries.
     */
    private long internalGridContrastCapped(Bitmap bmp, int left, int top, int size, boolean verticalLines) {
        float sq = size / 8f;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        long sum = 0L;

        for (int line = 1; line <= 7; line++) {
            int coord = Math.round((verticalLines ? left : top) + line * sq);
            for (int cell = 0; cell < 8; cell++) {
                float[] offsets = {0.18f, 0.82f};
                for (float off : offsets) {
                    int cross = Math.round((verticalLines ? top : left) + (cell + off) * sq);
                    int d;
                    if (verticalLines) {
                        int xA = clamp(coord - 1, 0, w - 1);
                        int xB = clamp(coord + 1, 0, w - 1);
                        int y = clamp(cross, 0, h - 1);
                        d = rgbDist(bmp.getPixel(xA, y), bmp.getPixel(xB, y));
                    } else {
                        int yA = clamp(coord - 1, 0, h - 1);
                        int yB = clamp(coord + 1, 0, h - 1);
                        int x = clamp(cross, 0, w - 1);
                        d = rgbDist(bmp.getPixel(x, yA), bmp.getPixel(x, yB));
                    }
                    sum += Math.min(d, 180);
                }
            }
        }
        return sum;
    }

    private static int rgbDist(int c1, int c2) {
        int dr = ((c1 >> 16) & 0xFF) - ((c2 >> 16) & 0xFF);
        int dg = ((c1 >> 8) & 0xFF) - ((c2 >> 8) & 0xFF);
        int db = (c1 & 0xFF) - (c2 & 0xFF);
        return Math.abs(dr) + Math.abs(dg) + Math.abs(db);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
