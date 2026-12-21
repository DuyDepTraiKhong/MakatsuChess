package com.makatsu.chess;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Abstraction for a UCI chess engine so alternative engines can be swapped cleanly.
 */
public interface UciEngine {

    final class PvLine {
        public final int rank;          // 1..multiPv
        public final String bestMove;   // UCI move e.g. "e2e4", "e7e8q"
        public final int scoreCp;       // centipawns from side-to-move perspective (clamped if mate)
        public final boolean isMate;
        public final int mateMoves;     // >0 winning mate, <0 getting mated
        public final int depth;
        public final String pv;

        public PvLine(int rank, String bestMove, int scoreCp, boolean isMate,
                      int mateMoves, int depth, String pv) {
            this.rank = rank;
            this.bestMove = bestMove;
            this.scoreCp = scoreCp;
            this.isMate = isMate;
            this.mateMoves = mateMoves;
            this.depth = depth;
            this.pv = pv;
        }

        public String formatScore() {
            if (isMate) {
                return (mateMoves >= 0 ? "#+" : "#") + mateMoves;
            }
            float pawns = scoreCp / 100f;
            return String.format(java.util.Locale.US, "%+.2f", pawns);
        }

        public String formatArrowLabel() {
            if (bestMove == null || bestMove.length() < 4) return "";
            String from = bestMove.substring(0, 2);
            String to = bestMove.substring(2, 4);
            return from + "→" + to;
        }
    }

    final class EvalResult {
        public final boolean ok;
        public final String fen;
        public final int multiPv;
        public final List<PvLine> lines;
        public final int maxDepth;
        public final String errorMessage;
        public final boolean fromCache;

        public EvalResult(boolean ok, String fen, int multiPv, List<PvLine> lines,
                          int maxDepth, String errorMessage, boolean fromCache) {
            this.ok = ok;
            this.fen = fen;
            this.multiPv = multiPv;
            this.lines = lines != null ? Collections.unmodifiableList(new ArrayList<>(lines))
                    : Collections.<PvLine>emptyList();
            this.maxDepth = maxDepth;
            this.errorMessage = errorMessage;
            this.fromCache = fromCache;
        }

        public static EvalResult error(String fen, int multiPv, String message) {
            return new EvalResult(false, fen, multiPv, Collections.<PvLine>emptyList(), 0, message, false);
        }

        public PvLine primary() {
            return lines.isEmpty() ? null : lines.get(0);
        }
    }

    boolean isReady();
    String getLastError();
    void clearCache();
    boolean ensureStarted();
    EvalResult analyze(String fen, int moveTimeMs, int multiPv);
    void stopEngine();
}
