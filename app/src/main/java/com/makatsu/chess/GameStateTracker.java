package com.makatsu.chess;

/**
 * Two-state game tracker (MY_TURN / WAIT_OPPONENT) with legal-move matching,
 * exactCanonBoard stabilization, new-game watchdog, anti-spam SYNC protection,
 * and 2.5s error cooldown.
 */
public class GameStateTracker {
    private static final String TAG = "GameTracker";
    public static final long ERROR_COOLDOWN_MS = 2_500L;
    private static final int WATCHDOG_DIFF_THRESHOLD = 4;
    private static final int WATCHDOG_CONSECUTIVE_FRAMES = 4;

    public enum TurnState {
        MY_TURN,
        WAIT_OPPONENT
    }

    public static final class UpdateOutcome {
        public final boolean shouldAnalyze;
        public final String fenToAnalyze;
        public final String statusText;
        public final boolean isErrorState;
        public final char[][] exactCanonCopy;

        public UpdateOutcome(boolean shouldAnalyze, String fenToAnalyze, String statusText,
                             boolean isErrorState, char[][] exactCanonCopy) {
            this.shouldAnalyze = shouldAnalyze;
            this.fenToAnalyze = fenToAnalyze;
            this.statusText = statusText;
            this.isErrorState = isErrorState;
            this.exactCanonCopy = exactCanonCopy;
        }
    }

    private TurnState state = TurnState.MY_TURN;
    private char[][] exactCanonBoard = null;
    private String exactPlacement = null;
    private String lastAnalyzedFen = null;
    private long lastErrorAtMs = 0L;
    private int watchdogFrames = 0;

    public synchronized TurnState getState() {
        return state;
    }

    public synchronized char[][] getExactCanonCopy() {
        return exactCanonBoard == null ? null : ChessRules.copyBoard(exactCanonBoard);
    }

    public synchronized void reset() {
        state = TurnState.MY_TURN;
        exactCanonBoard = null;
        exactPlacement = null;
        lastAnalyzedFen = null;
        lastErrorAtMs = 0L;
        watchdogFrames = 0;
    }

    public synchronized void markAnalysisError() {
        lastErrorAtMs = System.currentTimeMillis();
    }

    public synchronized void markAnalysisSuccess(String fen) {
        lastAnalyzedFen = fen;
    }

    public synchronized void forceResync() {
        exactCanonBoard = null;
        exactPlacement = null;
        lastAnalyzedFen = null;
        watchdogFrames = 0;
        state = TurnState.MY_TURN;
        AppLog.i(TAG, "Người dùng/Watchdog yêu cầu đồng bộ lại (forceResync)");
    }

    public synchronized UpdateOutcome processFrame(char[][] rawScreenBoard, boolean playingBlack,
                                                   boolean engineBusy) {
        boolean myColorIsWhite = !playingBlack;
        long now = System.currentTimeMillis();

        // Detect strict starting position reset
        boolean isStrictStart = PieceRecognizer.tryMatchStartingPosition(rawScreenBoard, playingBlack);
        char[][] observedCanon = isStrictStart
                ? ChessRules.startingBoard()
                : (playingBlack ? ChessRules.flipBoard(rawScreenBoard) : ChessRules.copyBoard(rawScreenBoard));

        // Watchdog: if board resets to starting position mid-game, resync immediately
        if (isStrictStart && exactCanonBoard != null && !ChessRules.isStartingPosition(exactCanonBoard)) {
            AppLog.i(TAG, "Phát hiện ván mới (starting position) -> đồng bộ lại");
            exactCanonBoard = ChessRules.startingBoard();
            exactPlacement = ChessRules.boardPlacement(exactCanonBoard);
            lastAnalyzedFen = null;
            watchdogFrames = 0;
            state = myColorIsWhite ? TurnState.MY_TURN : TurnState.WAIT_OPPONENT;
            if (state == TurnState.MY_TURN) {
                return new UpdateOutcome(true, ChessRules.toFen(exactCanonBoard, true),
                        "SF19 • Đang phân tích ván mới...", false, ChessRules.copyBoard(exactCanonBoard));
            }
            return new UpdateOutcome(false, null, "Đợi đối thủ...", false,
                    ChessRules.copyBoard(exactCanonBoard));
        }

        // First-time sync when exactCanonBoard is null
        if (exactCanonBoard == null) {
            boolean sideToMove = myColorIsWhite;
            ChessRules.ValidationResult vr = ChessRules.validatePosition(observedCanon, sideToMove);
            if (!vr.valid) {
                return new UpdateOutcome(false, null,
                        "Đang đọc quân: " + vr.reason, true, null);
            }

            if (now - lastErrorAtMs < ERROR_COOLDOWN_MS) {
                return new UpdateOutcome(false, null,
                        "Tạm nghỉ sau lỗi SF19...", true, ChessRules.copyBoard(observedCanon));
            }

            exactCanonBoard = ChessRules.copyBoard(observedCanon);
            exactPlacement = ChessRules.boardPlacement(exactCanonBoard);
            state = isStrictStart && !myColorIsWhite ? TurnState.WAIT_OPPONENT : TurnState.MY_TURN;

            if (state == TurnState.WAIT_OPPONENT) {
                return new UpdateOutcome(false, null, "Đợi đối thủ...", false,
                        ChessRules.copyBoard(exactCanonBoard));
            }

            String fen = ChessRules.toFen(exactCanonBoard, myColorIsWhite);
            AppLog.i(TAG, "SYNC ban đầu: " + fen);
            return new UpdateOutcome(true, fen, "SF19 • Đang phân tích...", false,
                    ChessRules.copyBoard(exactCanonBoard));
        }

        // Exact same placement as current canonical board -> DO NOT spam SYNC!
        String obsPlacement = ChessRules.boardPlacement(observedCanon);
        if (obsPlacement.equals(exactPlacement)) {
            watchdogFrames = 0;
            if (state == TurnState.WAIT_OPPONENT) {
                return new UpdateOutcome(false, null, "Đợi đối thủ...", false,
                        ChessRules.copyBoard(exactCanonBoard));
            }
            String fen = ChessRules.toFen(exactCanonBoard, myColorIsWhite);
            if (!engineBusy && !fen.equals(lastAnalyzedFen) && (now - lastErrorAtMs >= ERROR_COOLDOWN_MS)) {
                return new UpdateOutcome(true, fen, "SF19 • Đang phân tích...", false,
                        ChessRules.copyBoard(exactCanonBoard));
            }
            return new UpdateOutcome(false, null, null, false,
                    ChessRules.copyBoard(exactCanonBoard));
        }

        // Try matching a legal move for the side expected to move
        if (state == TurnState.MY_TURN) {
            ChessRules.MoveMatch myMove = ChessRules.matchLegalMove(
                    exactCanonBoard, observedCanon, myColorIsWhite, 0);
            if (myMove != null) {
                exactCanonBoard = myMove.afterBoard;
                exactPlacement = ChessRules.boardPlacement(exactCanonBoard);
                state = TurnState.WAIT_OPPONENT;
                watchdogFrames = 0;
                AppLog.i(TAG, "Đã đi: " + myMove.uci + " -> WAIT_OPPONENT");
                return new UpdateOutcome(false, null, "Đợi đối thủ...", false,
                        ChessRules.copyBoard(exactCanonBoard));
            }
        } else {
            // WAIT_OPPONENT: look for opponent's legal move
            boolean oppColorIsWhite = !myColorIsWhite;
            ChessRules.MoveMatch oppMove = ChessRules.matchLegalMove(
                    exactCanonBoard, observedCanon, oppColorIsWhite, 0);
            if (oppMove != null) {
                exactCanonBoard = oppMove.afterBoard;
                exactPlacement = ChessRules.boardPlacement(exactCanonBoard);
                state = TurnState.MY_TURN;
                watchdogFrames = 0;
                String fen = ChessRules.toFen(exactCanonBoard, myColorIsWhite);
                AppLog.i(TAG, "Đối thủ đi: " + oppMove.uci + " -> MY_TURN");
                if (now - lastErrorAtMs < ERROR_COOLDOWN_MS) {
                    return new UpdateOutcome(false, null, "Tạm nghỉ sau lỗi SF19...", true,
                            ChessRules.copyBoard(exactCanonBoard));
                }
                return new UpdateOutcome(true, fen, "SF19 • Đang phân tích...", false,
                        ChessRules.copyBoard(exactCanonBoard));
            }
        }

        // No exact legal move matched — check watchdog for major board change (new game / jump)
        int diff = ChessRules.diffSquares(exactCanonBoard, observedCanon);
        if (diff >= WATCHDOG_DIFF_THRESHOLD) {
            ChessRules.ValidationResult vr = ChessRules.validatePosition(observedCanon, myColorIsWhite);
            if (vr.valid) {
                watchdogFrames++;
                if (watchdogFrames >= WATCHDOG_CONSECUTIVE_FRAMES) {
                    // Guard: never spam SYNC if placement somehow equals exactPlacement
                    if (!obsPlacement.equals(exactPlacement) && (now - lastErrorAtMs >= ERROR_COOLDOWN_MS)) {
                        exactCanonBoard = ChessRules.copyBoard(observedCanon);
                        exactPlacement = obsPlacement;
                        state = TurnState.MY_TURN;
                        watchdogFrames = 0;
                        String fen = ChessRules.toFen(exactCanonBoard, myColorIsWhite);
                        AppLog.i(TAG, "Watchdog SYNC (diff=" + diff + "): " + fen);
                        return new UpdateOutcome(true, fen, "SF19 • Đồng bộ lại...", false,
                                ChessRules.copyBoard(exactCanonBoard));
                    }
                }
            } else {
                watchdogFrames = 0;
                return new UpdateOutcome(false, null, "Đang đọc quân: " + vr.reason, true,
                        ChessRules.copyBoard(exactCanonBoard));
            }
        } else {
            watchdogFrames = 0;
        }

        // Keep exactCanonBoard steady against transient flicker
        return new UpdateOutcome(false, null,
                state == TurnState.WAIT_OPPONENT ? "Đợi đối thủ..." : null,
                false, ChessRules.copyBoard(exactCanonBoard));
    }
}
