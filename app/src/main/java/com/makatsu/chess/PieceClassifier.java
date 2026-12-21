package com.makatsu.chess;

import android.graphics.Bitmap;
import android.graphics.Rect;

import java.util.List;

/**
 * Pluggable interface for classifying a single square image into a FEN piece char
 * ('P','N','B','R','Q','K','p','n','b','r','q','k', or 0 for empty).
 *
 * Allows swapping HeuristicPieceClassifier with a template matcher or lightweight TFLite CNN.
 */
public interface PieceClassifier {

    final class ActiveArrow {
        public final float x1, y1, x2, y2;
        public final float halfWidthPx;

        public ActiveArrow(float x1, float y1, float x2, float y2, float halfWidthPx) {
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
            this.halfWidthPx = halfWidthPx;
        }
    }

    void configure(String pieceSetProfile, int bgTolBias);

    /**
     * Classifies square (row, col) inside boardRect.
     *
     * @param bmp             Captured full-screen bitmap
     * @param boardRect       Detected board bounding box in bitmap coordinates
     * @param row             Screen row (0 = top, 7 = bottom)
     * @param col             Screen col (0 = left, 7 = right)
     * @param labelsVisible   True if top-left overlay label badges are currently drawn
     * @param activeArrows    Active green suggestion arrows drawn on top of the board
     * @return FEN piece char or 0 if empty
     */
    char classifySquare(Bitmap bmp, Rect boardRect, int row, int col,
                        boolean labelsVisible, List<ActiveArrow> activeArrows);
}
