package com.makatsu.chess;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure rendering helper that scales piece label badges, move arrows, arrowheads,
 * score tags, and evaluation bar proportionally to square size and screen density.
 */
public class OverlayRenderer {
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowHeadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint evalBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint evalWhitePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint evalBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path headPath = new Path();
    private final RectF tempRect = new RectF();

    public OverlayRenderer() {
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setColor(Color.argb(140, 34, 197, 94));

        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);

        arrowHeadPaint.setStyle(Paint.Style.FILL);

        labelBgPaint.setStyle(Paint.Style.FILL);
        labelStrokePaint.setStyle(Paint.Style.STROKE);

        labelTextPaint.setTextAlign(Paint.Align.CENTER);
        labelTextPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        badgeBgPaint.setStyle(Paint.Style.FILL);
        badgeTextPaint.setColor(Color.WHITE);
        badgeTextPaint.setTextAlign(Paint.Align.CENTER);
        badgeTextPaint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));

        evalBgPaint.setStyle(Paint.Style.FILL);
        evalBgPaint.setColor(Color.rgb(24, 24, 27));
        evalWhitePaint.setStyle(Paint.Style.FILL);
        evalWhitePaint.setColor(Color.rgb(248, 250, 252));
        evalBorderPaint.setStyle(Paint.Style.STROKE);
        evalBorderPaint.setColor(Color.argb(190, 148, 163, 184));
    }

    public List<PieceClassifier.ActiveArrow> buildArrowGeometry(
            Rect boardRect, List<UciEngine.PvLine> lines, boolean playingBlack) {
        List<PieceClassifier.ActiveArrow> list = new ArrayList<>();
        if (boardRect == null || lines == null || lines.isEmpty()) return list;

        float sqW = boardRect.width() / 8f;
        float sqH = boardRect.height() / 8f;
        float sqMin = Math.min(sqW, sqH);
        float strokeBase = Math.max(4f, sqMin * 0.145f);

        for (int i = 0; i < lines.size(); i++) {
            UciEngine.PvLine pv = lines.get(i);
            if (pv.bestMove == null || pv.bestMove.length() < 4) continue;
            float[] p1 = uciSquareCenter(boardRect, pv.bestMove.substring(0, 2), playingBlack);
            float[] p2 = uciSquareCenter(boardRect, pv.bestMove.substring(2, 4), playingBlack);
            float halfW = (i == 0 ? strokeBase : strokeBase * 0.72f) * 0.55f;
            list.add(new PieceClassifier.ActiveArrow(p1[0], p1[1], p2[0], p2[1], halfW));
        }
        return list;
    }

    public void render(Canvas canvas, Rect boardRect, float density,
                       char[][] screenLabels, boolean showLabels,
                       List<UciEngine.PvLine> pvLines, boolean playingBlack,
                       boolean showEvalBar, int sideToMoveWhiteFlag) {
        if (canvas == null || boardRect == null || boardRect.width() < 80) return;

        float sqW = boardRect.width() / 8f;
        float sqH = boardRect.height() / 8f;
        float sqMin = Math.min(sqW, sqH);

        // Board outline
        borderPaint.setStrokeWidth(Math.max(1.5f * density, sqMin * 0.025f));
        canvas.drawRect(boardRect, borderPaint);

        // 1. Optional Eval Bar on left edge (or right if no room on left)
        if (showEvalBar && pvLines != null && !pvLines.isEmpty()) {
            drawEvalBar(canvas, boardRect, density, pvLines.get(0), playingBlack, sideToMoveWhiteFlag == 1);
        }

        // 2. Piece Labels (drawn tucked cleanly into the top-left corner of each square)
        if (showLabels && screenLabels != null) {
            float radius = Math.max(6.5f * density, sqMin * 0.135f);
            float cxOff = radius * 1.15f;
            float cyOff = radius * 1.15f;
            labelStrokePaint.setStrokeWidth(Math.max(1f, density * 0.9f));
            labelTextPaint.setTextSize(radius * 1.32f);
            Paint.FontMetrics fm = labelTextPaint.getFontMetrics();
            float textCenterOffset = -(fm.ascent + fm.descent) * 0.5f;

            for (int r = 0; r < 8; r++) {
                for (int c = 0; c < 8; c++) {
                    char p = screenLabels[r][c];
                    if (ChessRules.isEmpty(p)) continue;

                    float cx = boardRect.left + c * sqW + cxOff;
                    float cy = boardRect.top + r * sqH + cyOff;
                    boolean white = ChessRules.isWhite(p);

                    labelBgPaint.setColor(white ? Color.argb(232, 248, 250, 252)
                            : Color.argb(232, 15, 23, 42));
                    labelStrokePaint.setColor(white ? Color.argb(230, 30, 41, 59)
                            : Color.argb(230, 226, 232, 240));
                    labelTextPaint.setColor(white ? Color.rgb(15, 23, 42)
                            : Color.rgb(248, 250, 252));

                    canvas.drawCircle(cx, cy, radius, labelBgPaint);
                    canvas.drawCircle(cx, cy, radius, labelStrokePaint);
                    canvas.drawText(String.valueOf(Character.toUpperCase(p)),
                            cx, cy + textCenterOffset, labelTextPaint);
                }
            }
        }

        // 3. MultiPV Move Arrows (draw secondary first so best move sits on top)
        if (pvLines != null && !pvLines.isEmpty()) {
            for (int i = pvLines.size() - 1; i >= 0; i--) {
                UciEngine.PvLine pv = pvLines.get(i);
                if (pv.bestMove == null || pv.bestMove.length() < 4) continue;
                int color;
                float scale;
                if (i == 0) {
                    color = Color.argb(215, 34, 197, 94);   // #1 Best: bright green
                    scale = 1.0f;
                } else if (i == 1) {
                    color = Color.argb(185, 59, 130, 246);  // #2: blue
                    scale = 0.78f;
                } else {
                    color = Color.argb(170, 245, 158, 11);  // #3: amber
                    scale = 0.68f;
                }
                drawArrow(canvas, boardRect, sqMin, density, pv, playingBlack, color, scale, i == 0);
            }
        }
    }

    private void drawArrow(Canvas canvas, Rect boardRect, float sqMin, float density,
                           UciEngine.PvLine pv, boolean playingBlack,
                           int color, float scale, boolean showBadge) {
        float[] start = uciSquareCenter(boardRect, pv.bestMove.substring(0, 2), playingBlack);
        float[] end = uciSquareCenter(boardRect, pv.bestMove.substring(2, 4), playingBlack);

        float dx = end[0] - start[0];
        float dy = end[1] - start[1];
        float len = (float) Math.hypot(dx, dy);
        if (len < 6f) return;

        float ux = dx / len;
        float uy = dy / len;
        float px = -uy;
        float py = ux;

        float strokeW = Math.max(4f * density * scale, sqMin * 0.145f * scale);
        float headLen = Math.max(10f * density * scale, sqMin * 0.34f * scale);
        float headHalfW = headLen * 0.56f;

        float sx = start[0] + ux * (sqMin * 0.12f);
        float sy = start[1] + uy * (sqMin * 0.12f);
        float ex = end[0] - ux * (headLen * 0.80f);
        float ey = end[1] - uy * (headLen * 0.80f);

        arrowPaint.setColor(color);
        arrowPaint.setStrokeWidth(strokeW);
        canvas.drawLine(sx, sy, ex, ey, arrowPaint);

        headPath.reset();
        headPath.moveTo(end[0], end[1]);
        headPath.lineTo(ex + px * headHalfW, ey + py * headHalfW);
        headPath.lineTo(ex - px * headHalfW, ey - py * headHalfW);
        headPath.close();

        arrowHeadPaint.setColor(color);
        canvas.drawPath(headPath, arrowHeadPaint);

        if (showBadge) {
            String txt = pv.formatScore();
            float textSize = Math.max(9.5f * density, sqMin * 0.17f);
            badgeTextPaint.setTextSize(textSize);
            float tw = badgeTextPaint.measureText(txt);
            float padX = Math.max(4f * density, sqMin * 0.06f);
            float padY = Math.max(2.5f * density, sqMin * 0.035f);
            float bh = textSize + padY * 2f;
            float bw = tw + padX * 2f;

            float bx = end[0];
            float by = Math.max(boardRect.top + bh * 0.6f, end[1] - sqMin * 0.28f);
            tempRect.set(bx - bw * 0.5f, by - bh * 0.5f, bx + bw * 0.5f, by + bh * 0.5f);
            badgeBgPaint.setColor(Color.argb(225, 15, 23, 42));
            canvas.drawRoundRect(tempRect, bh * 0.35f, bh * 0.35f, badgeBgPaint);

            Paint.FontMetrics fm = badgeTextPaint.getFontMetrics();
            canvas.drawText(txt, bx, by - (fm.ascent + fm.descent) * 0.5f, badgeTextPaint);
        }
    }

    private void drawEvalBar(Canvas canvas, Rect boardRect, float density,
                             UciEngine.PvLine primary, boolean playingBlack,
                             boolean whiteToMove) {
        float barW = Math.max(6f * density, boardRect.width() * 0.024f);
        float gap = Math.max(3f * density, barW * 0.35f);
        float left = boardRect.left - barW - gap;
        if (left < 2f) {
            left = boardRect.right + gap;
        }
        float top = boardRect.top;
        float bottom = boardRect.bottom;
        float totalH = bottom - top;

        // Convert side-to-move score to White's perspective
        float whiteScoreCp = whiteToMove ? primary.scoreCp : -primary.scoreCp;
        float ratioWhite = 0.5f + 0.5f * (float) Math.tanh(whiteScoreCp / 420.0);
        ratioWhite = Math.max(0.03f, Math.min(0.97f, ratioWhite));

        tempRect.set(left, top, left + barW, bottom);
        canvas.drawRect(tempRect, evalBgPaint);

        if (!playingBlack) {
            // White at bottom
            float whiteTop = bottom - totalH * ratioWhite;
            canvas.drawRect(left, whiteTop, left + barW, bottom, evalWhitePaint);
        } else {
            // White at top when board flipped
            float whiteBottom = top + totalH * ratioWhite;
            canvas.drawRect(left, top, left + barW, whiteBottom, evalWhitePaint);
        }

        evalBorderPaint.setStrokeWidth(Math.max(1f, density * 0.7f));
        canvas.drawRect(tempRect, evalBorderPaint);
    }

    private float[] uciSquareCenter(Rect boardRect, String sq, boolean playingBlack) {
        int file = sq.charAt(0) - 'a';     // 0..7 (a..h)
        int rank = sq.charAt(1) - '1';     // 0..7 (1..8)
        int col = playingBlack ? (7 - file) : file;
        int row = playingBlack ? rank : (7 - rank);
        float sqW = boardRect.width() / 8f;
        float sqH = boardRect.height() / 8f;
        return new float[]{
                boardRect.left + (col + 0.5f) * sqW,
                boardRect.top + (row + 0.5f) * sqH
        };
    }
}
