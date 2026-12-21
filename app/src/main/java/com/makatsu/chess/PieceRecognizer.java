package com.makatsu.chess;

import android.graphics.Bitmap;
import android.graphics.Rect;

import java.util.List;

/**
 * Board-level piece recognizer wrapping a pluggable PieceClassifier.
 * Strictly enforces starting-position matching (topOcc == 16 && botOcc == 16 && midOcc == 0).
 */
public class PieceRecognizer {
    private final PieceClassifier classifier;

    public PieceRecognizer(PieceClassifier classifier) {
        this.classifier = classifier != null ? classifier : new HeuristicPieceClassifier();
    }

    public PieceClassifier getClassifier() {
        return classifier;
    }

    public void configure(String pieceSetProfile, int bgTolBias) {
        classifier.configure(pieceSetProfile, bgTolBias);
    }

    public char[][] recognizeScreenBoard(Bitmap bmp, Rect boardRect,
                                         boolean labelsVisible,
                                         List<PieceClassifier.ActiveArrow> activeArrows) {
        char[][] board = new char[8][8];
        if (bmp == null || boardRect == null || boardRect.width() < 120) return board;

        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                board[r][c] = classifier.classifySquare(bmp, boardRect, r, c, labelsVisible, activeArrows);
            }
        }
        return board;
    }

    /**
     * Strictly requires EXACTLY topOcc == 16 && botOcc == 16 && midOcc == 0.
     * Prevents misclassifying opened games like 1. d4 e5 2. dxe5 as the starting position.
     */
    public static boolean tryMatchStartingPosition(char[][] screenBoard, boolean playingBlack) {
        if (screenBoard == null) return false;
        int topOcc = 0, botOcc = 0, midOcc = 0;

        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                if (!ChessRules.isEmpty(screenBoard[r][c])) {
                    if (r <= 1) topOcc++;
                    else if (r >= 6) botOcc++;
                    else midOcc++;
                }
            }
        }

        if (topOcc != 16 || botOcc != 16 || midOcc != 0) {
            return false;
        }

        // Quick color sanity check: back ranks must match expected orientation
        int botWhite = 0, topBlack = 0;
        for (int r = 6; r <= 7; r++) {
            for (int c = 0; c < 8; c++) {
                if (ChessRules.isWhite(screenBoard[r][c])) botWhite++;
            }
        }
        for (int r = 0; r <= 1; r++) {
            for (int c = 0; c < 8; c++) {
                if (ChessRules.isBlack(screenBoard[r][c])) topBlack++;
            }
        }

        if (!playingBlack) {
            return botWhite >= 12 && topBlack >= 12;
        } else {
            return botWhite <= 4 && topBlack <= 4;
        }
    }
}
