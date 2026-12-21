package com.makatsu.chess;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Full-screen click-through overlay view rendering detected board outline,
 * live piece labels (always using a safe defensive copy of lastRawScreen even
 * when exactCanonBoard == null), MultiPV arrows, and eval bar.
 *
 * Translates Canvas by (-loc[0], -loc[1]) via getLocationOnScreen() so coordinates
 * ALWAYS match MediaProjection's physical (0,0) origin — eliminating the ~70px
 * status-bar / punch-hole cutout shift on Android 10-17+.
 */
public class OverlayView extends View {
    private final OverlayRenderer renderer = new OverlayRenderer();
    private final Object stateLock = new Object();
    private final int[] screenOrigin = new int[2];

    private Rect boardRect = null;
    private char[][] screenLabels = null;
    private boolean showLabels = true;
    private boolean showEvalBar = true;
    private boolean playingBlack = false;
    private int sideToMoveWhiteFlag = 1;
    private List<UciEngine.PvLine> pvLines = Collections.emptyList();

    public OverlayView(Context context) {
        super(context);
        setWillNotDraw(false);
    }

    public void updateState(Rect newBoardRect,
                            char[][] rawScreenCopy,
                            boolean showLabels,
                            boolean showEvalBar,
                            boolean playingBlack,
                            boolean whiteToMove,
                            List<UciEngine.PvLine> lines) {
        synchronized (stateLock) {
            this.boardRect = (newBoardRect == null) ? null : new Rect(newBoardRect);
            this.screenLabels = (rawScreenCopy == null) ? null : ChessRules.copyBoard(rawScreenCopy);
            this.showLabels = showLabels;
            this.showEvalBar = showEvalBar;
            this.playingBlack = playingBlack;
            this.sideToMoveWhiteFlag = whiteToMove ? 1 : 0;
            this.pvLines = (lines == null)
                    ? Collections.<UciEngine.PvLine>emptyList()
                    : new ArrayList<>(lines);
        }
        postInvalidate();
    }

    public List<PieceClassifier.ActiveArrow> getActiveArrowGeometry() {
        synchronized (stateLock) {
            return renderer.buildArrowGeometry(boardRect, pvLines, playingBlack);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Rect rectCopy;
        char[][] labelsCopy;
        boolean labelsOn;
        boolean evalOn;
        boolean black;
        int stm;
        List<UciEngine.PvLine> linesCopy;

        synchronized (stateLock) {
            rectCopy = (boardRect == null) ? null : new Rect(boardRect);
            labelsCopy = (screenLabels == null) ? null : ChessRules.copyBoard(screenLabels);
            labelsOn = showLabels;
            evalOn = showEvalBar;
            black = playingBlack;
            stm = sideToMoveWhiteFlag;
            linesCopy = pvLines;
        }

        if (rectCopy == null) return;

        // Compensate for any status-bar / display-cutout offset of the overlay window
        getLocationOnScreen(screenOrigin);
        int saved = canvas.save();
        if (screenOrigin[0] != 0 || screenOrigin[1] != 0) {
            canvas.translate(-screenOrigin[0], -screenOrigin[1]);
        }

        float density = getResources().getDisplayMetrics().density;
        renderer.render(canvas, rectCopy, density, labelsCopy, labelsOn,
                linesCopy, black, evalOn, stm);
        canvas.restoreToCount(saved);
    }
}
