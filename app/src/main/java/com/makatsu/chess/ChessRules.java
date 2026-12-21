package com.makatsu.chess;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java chess rules engine for validation, FEN export, check detection,
 * and legal-move matching between consecutive detected board frames.
 */
public final class ChessRules {

    public static final class ValidationResult {
        public final boolean valid;
        public final String reason;

        public ValidationResult(boolean valid, String reason) {
            this.valid = valid;
            this.reason = reason;
        }
    }

    public static final class MoveMatch {
        public final String uci;
        public final char[][] afterBoard;
        public final int diffCount;

        public MoveMatch(String uci, char[][] afterBoard, int diffCount) {
            this.uci = uci;
            this.afterBoard = afterBoard;
            this.diffCount = diffCount;
        }
    }

    private ChessRules() {}

    public static char[][] copyBoard(char[][] src) {
        char[][] out = new char[8][8];
        if (src == null) return out;
        for (int r = 0; r < 8; r++) {
            if (src[r] != null) {
                System.arraycopy(src[r], 0, out[r], 0, 8);
            }
        }
        return out;
    }

    public static char[][] startingBoard() {
        String[] rows = {
                "rnbqkbnr",
                "pppppppp",
                "........",
                "........",
                "........",
                "........",
                "PPPPPPPP",
                "RNBQKBNR"
        };
        char[][] b = new char[8][8];
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                char ch = rows[r].charAt(c);
                b[r][c] = (ch == '.') ? 0 : ch;
            }
        }
        return b;
    }

    public static char[][] flipBoard(char[][] screenBoard) {
        char[][] out = new char[8][8];
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                out[7 - r][7 - c] = screenBoard[r][c];
            }
        }
        return out;
    }

    public static String boardPlacement(char[][] b) {
        StringBuilder sb = new StringBuilder(80);
        for (int r = 0; r < 8; r++) {
            int empty = 0;
            for (int c = 0; c < 8; c++) {
                char p = b[r][c];
                if (p == 0 || p == '.') {
                    empty++;
                } else {
                    if (empty > 0) {
                        sb.append(empty);
                        empty = 0;
                    }
                    sb.append(p);
                }
            }
            if (empty > 0) sb.append(empty);
            if (r < 7) sb.append('/');
        }
        return sb.toString();
    }

    public static String inferCastlingRights(char[][] b) {
        StringBuilder sb = new StringBuilder(4);
        if (b[7][4] == 'K') {
            if (b[7][7] == 'R') sb.append('K');
            if (b[7][0] == 'R') sb.append('Q');
        }
        if (b[0][4] == 'k') {
            if (b[0][7] == 'r') sb.append('k');
            if (b[0][0] == 'r') sb.append('q');
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    public static String toFen(char[][] canonBoard, boolean whiteToMove) {
        return boardPlacement(canonBoard) + " " + (whiteToMove ? "w" : "b")
                + " " + inferCastlingRights(canonBoard) + " - 0 1";
    }

    public static boolean isWhite(char p) {
        return p >= 'A' && p <= 'Z';
    }

    public static boolean isBlack(char p) {
        return p >= 'a' && p <= 'z';
    }

    public static boolean isEmpty(char p) {
        return p == 0 || p == '.';
    }

    public static boolean isStartingPosition(char[][] b) {
        if (b == null) return false;
        char[][] start = startingBoard();
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                char a = isEmpty(b[r][c]) ? 0 : b[r][c];
                if (a != start[r][c]) return false;
            }
        }
        return true;
    }

    public static int diffSquares(char[][] a, char[][] b) {
        if (a == null || b == null) return 64;
        int d = 0;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                char x = isEmpty(a[r][c]) ? 0 : a[r][c];
                char y = isEmpty(b[r][c]) ? 0 : b[r][c];
                if (x != y) d++;
            }
        }
        return d;
    }

    /**
     * Strict validation required by Stockfish 19:
     * wK == 1, bK == 1, wTot <= 16, bTot <= 16, wP <= 8, bP <= 8,
     * no pawns on rank 1/8, and the non-moving side must not be in check.
     */
    public static ValidationResult validatePosition(char[][] b, boolean whiteToMove) {
        if (b == null) return new ValidationResult(false, "bàn cờ null");
        int wK = 0, bK = 0, wP = 0, bP = 0, wTot = 0, bTot = 0;

        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                char p = b[r][c];
                if (isEmpty(p)) continue;
                if (isWhite(p)) {
                    wTot++;
                    if (p == 'K') wK++;
                    if (p == 'P') {
                        wP++;
                        if (r == 0 || r == 7) {
                            return new ValidationResult(false, "tốt Trắng ở hàng 1/8");
                        }
                    }
                } else if (isBlack(p)) {
                    bTot++;
                    if (p == 'k') bK++;
                    if (p == 'p') {
                        bP++;
                        if (r == 0 || r == 7) {
                            return new ValidationResult(false, "tốt Đen ở hàng 1/8");
                        }
                    }
                } else {
                    return new ValidationResult(false, "ký tự quân lạ: " + p);
                }
            }
        }

        if (wK != 1 || bK != 1) {
            return new ValidationResult(false, "chưa rõ Vua (wK=" + wK + ", bK=" + bK + ")");
        }
        if (wP > 8 || bP > 8) {
            return new ValidationResult(false, "dư tốt (wP=" + wP + ", bP=" + bP + ")");
        }
        if (wTot > 16 || bTot > 16) {
            return new ValidationResult(false, "quá số quân (w=" + wTot + ", b=" + bTot + ")");
        }

        // Promotion budget check (prevents SF19 CRITICAL ERROR: Too many pieces)
        int wQ = 0, wR = 0, wB = 0, wN = 0, bQ = 0, bR = 0, bB = 0, bN = 0;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                switch (b[r][c]) {
                    case 'Q': wQ++; break;
                    case 'R': wR++; break;
                    case 'B': wB++; break;
                    case 'N': wN++; break;
                    case 'q': bQ++; break;
                    case 'r': bR++; break;
                    case 'b': bB++; break;
                    case 'n': bN++; break;
                    default: break;
                }
            }
        }
        int wExtra = Math.max(0, wQ - 1) + Math.max(0, wR - 2) + Math.max(0, wB - 2) + Math.max(0, wN - 2);
        int bExtra = Math.max(0, bQ - 1) + Math.max(0, bR - 2) + Math.max(0, bB - 2) + Math.max(0, bN - 2);
        if (wExtra > (8 - wP)) {
            return new ValidationResult(false, "nhầm quân Trắng (dư " + wExtra + " so với tốt thiếu)");
        }
        if (bExtra > (8 - bP)) {
            return new ValidationResult(false, "nhầm quân Đen (dư " + bExtra + " so với tốt thiếu)");
        }

        // The side NOT to move cannot currently be in check
        boolean nonMoverIsWhite = !whiteToMove;
        if (isKingInCheck(b, nonMoverIsWhite)) {
            return new ValidationResult(false,
                    (nonMoverIsWhite ? "Vua Trắng" : "Vua Đen") + " (bên không đi) đang bị chiếu");
        }

        return new ValidationResult(true, "OK");
    }

    public static boolean isKingInCheck(char[][] b, boolean whiteKing) {
        char target = whiteKing ? 'K' : 'k';
        int kr = -1, kc = -1;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                if (b[r][c] == target) {
                    kr = r;
                    kc = c;
                    break;
                }
            }
        }
        if (kr == -1) return true;
        return isSquareAttacked(b, kr, kc, !whiteKing);
    }

    public static boolean isSquareAttacked(char[][] b, int tr, int tc, boolean byWhite) {
        // Pawns
        int pawnDir = byWhite ? 1 : -1; // attacking pawn sits at tr + pawnDir
        char pawn = byWhite ? 'P' : 'p';
        int pr = tr + pawnDir;
        if (pr >= 0 && pr < 8) {
            if (tc - 1 >= 0 && b[pr][tc - 1] == pawn) return true;
            if (tc + 1 < 8 && b[pr][tc + 1] == pawn) return true;
        }

        // Knights
        char knight = byWhite ? 'N' : 'n';
        int[][] kn = {{-2, -1}, {-2, 1}, {-1, -2}, {-1, 2}, {1, -2}, {1, 2}, {2, -1}, {2, 1}};
        for (int[] d : kn) {
            int nr = tr + d[0], nc = tc + d[1];
            if (nr >= 0 && nr < 8 && nc >= 0 && nc < 8 && b[nr][nc] == knight) return true;
        }

        // Kings
        char king = byWhite ? 'K' : 'k';
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                if (dr == 0 && dc == 0) continue;
                int nr = tr + dr, nc = tc + dc;
                if (nr >= 0 && nr < 8 && nc >= 0 && nc < 8 && b[nr][nc] == king) return true;
            }
        }

        // Bishops / Queens (diagonal)
        char bishop = byWhite ? 'B' : 'b';
        char queen = byWhite ? 'Q' : 'q';
        int[][] diag = {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}};
        for (int[] d : diag) {
            int nr = tr + d[0], nc = tc + d[1];
            while (nr >= 0 && nr < 8 && nc >= 0 && nc < 8) {
                char p = b[nr][nc];
                if (!isEmpty(p)) {
                    if (p == bishop || p == queen) return true;
                    break;
                }
                nr += d[0];
                nc += d[1];
            }
        }

        // Rooks / Queens (orthogonal)
        char rook = byWhite ? 'R' : 'r';
        int[][] ortho = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
        for (int[] d : ortho) {
            int nr = tr + d[0], nc = tc + d[1];
            while (nr >= 0 && nr < 8 && nc >= 0 && nc < 8) {
                char p = b[nr][nc];
                if (!isEmpty(p)) {
                    if (p == rook || p == queen) return true;
                    break;
                }
                nr += d[0];
                nc += d[1];
            }
        }

        return false;
    }

    public static List<String> generateLegalMoves(char[][] b, boolean whiteToMove) {
        List<String> moves = new ArrayList<>(48);
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                char p = b[r][c];
                if (isEmpty(p)) continue;
                if (whiteToMove && !isWhite(p)) continue;
                if (!whiteToMove && !isBlack(p)) continue;

                char lower = Character.toLowerCase(p);
                if (lower == 'p') {
                    genPawnMoves(b, r, c, whiteToMove, moves);
                } else if (lower == 'n') {
                    int[][] kn = {{-2, -1}, {-2, 1}, {-1, -2}, {-1, 2}, {1, -2}, {1, 2}, {2, -1}, {2, 1}};
                    for (int[] d : kn) {
                        tryAddMove(b, r, c, r + d[0], c + d[1], whiteToMove, moves);
                    }
                } else if (lower == 'b') {
                    int[][] diag = {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}};
                    genSlidingMoves(b, r, c, diag, whiteToMove, moves);
                } else if (lower == 'r') {
                    int[][] ortho = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
                    genSlidingMoves(b, r, c, ortho, whiteToMove, moves);
                } else if (lower == 'q') {
                    int[][] all = {{-1, -1}, {-1, 1}, {1, -1}, {1, 1}, {-1, 0}, {1, 0}, {0, -1}, {0, 1}};
                    genSlidingMoves(b, r, c, all, whiteToMove, moves);
                } else if (lower == 'k') {
                    for (int dr = -1; dr <= 1; dr++) {
                        for (int dc = -1; dc <= 1; dc++) {
                            if (dr == 0 && dc == 0) continue;
                            tryAddMove(b, r, c, r + dr, c + dc, whiteToMove, moves);
                        }
                    }
                    // Castling (basic check when king/rook on home squares and path empty)
                    int hr = whiteToMove ? 7 : 0;
                    if (r == hr && c == 4 && !isKingInCheck(b, whiteToMove)) {
                        char rook = whiteToMove ? 'R' : 'r';
                        if (b[hr][7] == rook && isEmpty(b[hr][5]) && isEmpty(b[hr][6])
                                && !isSquareAttacked(b, hr, 5, !whiteToMove)
                                && !isSquareAttacked(b, hr, 6, !whiteToMove)) {
                            moves.add(toUci(hr, 4, hr, 6, '\0'));
                        }
                        if (b[hr][0] == rook && isEmpty(b[hr][1]) && isEmpty(b[hr][2]) && isEmpty(b[hr][3])
                                && !isSquareAttacked(b, hr, 3, !whiteToMove)
                                && !isSquareAttacked(b, hr, 2, !whiteToMove)) {
                            moves.add(toUci(hr, 4, hr, 2, '\0'));
                        }
                    }
                }
            }
        }
        return moves;
    }

    private static void genPawnMoves(char[][] b, int r, int c, boolean white, List<String> moves) {
        int dir = white ? -1 : 1;
        int startRank = white ? 6 : 1;
        int promoRank = white ? 0 : 7;

        int nr = r + dir;
        if (nr >= 0 && nr < 8) {
            if (isEmpty(b[nr][c])) {
                addPawnMove(b, r, c, nr, c, white, nr == promoRank, moves);
                int nr2 = r + 2 * dir;
                if (r == startRank && nr2 >= 0 && nr2 < 8 && isEmpty(b[nr2][c])) {
                    addPawnMove(b, r, c, nr2, c, white, false, moves);
                }
            }
            for (int dc = -1; dc <= 1; dc += 2) {
                int nc = c + dc;
                if (nc >= 0 && nc < 8) {
                    char target = b[nr][nc];
                    if (!isEmpty(target) && (white ? isBlack(target) : isWhite(target))) {
                        addPawnMove(b, r, c, nr, nc, white, nr == promoRank, moves);
                    }
                }
            }
        }
    }

    private static void addPawnMove(char[][] b, int r, int c, int nr, int nc,
                                    boolean white, boolean promo, List<String> moves) {
        if (promo) {
            char[] promos = {'q', 'r', 'b', 'n'};
            for (char pr : promos) {
                String uci = toUci(r, c, nr, nc, pr);
                char[][] next = applyMove(b, uci);
                if (!isKingInCheck(next, white)) moves.add(uci);
            }
        } else {
            String uci = toUci(r, c, nr, nc, '\0');
            char[][] next = applyMove(b, uci);
            if (!isKingInCheck(next, white)) moves.add(uci);
        }
    }

    private static void genSlidingMoves(char[][] b, int r, int c, int[][] dirs,
                                        boolean white, List<String> moves) {
        for (int[] d : dirs) {
            int nr = r + d[0], nc = c + d[1];
            while (nr >= 0 && nr < 8 && nc >= 0 && nc < 8) {
                char p = b[nr][nc];
                if (isEmpty(p)) {
                    tryAddMove(b, r, c, nr, nc, white, moves);
                } else {
                    if (white ? isBlack(p) : isWhite(p)) {
                        tryAddMove(b, r, c, nr, nc, white, moves);
                    }
                    break;
                }
                nr += d[0];
                nc += d[1];
            }
        }
    }

    private static void tryAddMove(char[][] b, int r, int c, int nr, int nc,
                                   boolean white, List<String> moves) {
        if (nr < 0 || nr >= 8 || nc < 0 || nc >= 8) return;
        char target = b[nr][nc];
        if (!isEmpty(target) && (white ? isWhite(target) : isBlack(target))) return;
        String uci = toUci(r, c, nr, nc, '\0');
        char[][] next = applyMove(b, uci);
        if (!isKingInCheck(next, white)) {
            moves.add(uci);
        }
    }

    public static char[][] applyMove(char[][] board, String uci) {
        char[][] b = copyBoard(board);
        if (uci == null || uci.length() < 4) return b;
        int fc = uci.charAt(0) - 'a';
        int fr = 8 - (uci.charAt(1) - '0');
        int tc = uci.charAt(2) - 'a';
        int tr = 8 - (uci.charAt(3) - '0');
        if (fr < 0 || fr > 7 || fc < 0 || fc > 7 || tr < 0 || tr > 7 || tc < 0 || tc > 7) return b;

        char piece = b[fr][fc];
        b[fr][fc] = 0;

        // Handle castling rook move
        if ((piece == 'K' || piece == 'k') && Math.abs(tc - fc) == 2) {
            if (tc == 6) {
                b[tr][5] = b[tr][7];
                b[tr][7] = 0;
            } else if (tc == 2) {
                b[tr][3] = b[tr][0];
                b[tr][0] = 0;
            }
        }

        // Handle en-passant capture heuristically
        if ((piece == 'P' || piece == 'p') && fc != tc && isEmpty(b[tr][tc])) {
            b[fr][tc] = 0;
        }

        if (uci.length() >= 5) {
            char pr = uci.charAt(4);
            piece = isWhite(piece) ? Character.toUpperCase(pr) : Character.toLowerCase(pr);
        }

        b[tr][tc] = piece;
        return b;
    }

    /**
     * Finds the legal move from prevCanon (side = whiteToMove) whose resulting board
     * matches observedCanon best (exact match preferred, tolerating up to maxDiff noisy squares).
     */
    public static MoveMatch matchLegalMove(char[][] prevCanon, char[][] observedCanon,
                                           boolean whiteToMove, int maxDiff) {
        if (prevCanon == null || observedCanon == null) return null;
        List<String> legal = generateLegalMoves(prevCanon, whiteToMove);
        MoveMatch best = null;

        for (String uci : legal) {
            char[][] after = applyMove(prevCanon, uci);
            int d = diffSquares(after, observedCanon);
            if (d <= maxDiff && (best == null || d < best.diffCount)) {
                best = new MoveMatch(uci, after, d);
                if (d == 0) return best;
            }
        }
        return best;
    }

    public static String toUci(int fr, int fc, int tr, int tc, char promo) {
        String base = "" + (char) ('a' + fc) + (char) ('8' - fr)
                + (char) ('a' + tc) + (char) ('8' - tr);
        return promo != 0 ? base + promo : base;
    }
}
