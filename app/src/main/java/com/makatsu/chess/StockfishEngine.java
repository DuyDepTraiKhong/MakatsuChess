package com.makatsu.chess;

import android.content.Context;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Stockfish 19 UCI wrapper hardened for Android 10-17+ (SELinux W^X).
 *
 * Key guarantees:
 * 1. Always executes from nativeLibraryDir/libstockfish.so (never filesDir).
 * 2. Working directory is ctx.getFilesDir() (writable).
 * 3. Does NOT call setExecutable() when canExecute() is already true.
 * 4. Does NOT override EvalFile (Stockfish 19 embeds SFNNv16 NNUE directly).
 * 5. Detects "info string CRITICAL ERROR", logs fully, calls destroyForcibly(), saves lastError.
 * 6. Uses non-blocking readLineWithTimeout() polling reader.ready() with Thread.sleep(10).
 * 7. Caches evaluations by key: multiPv + "|" + fen.
 */
public class StockfishEngine implements UciEngine {
    private static final String TAG = "SF19";
    private static final int MAX_CACHE_SIZE = 128;
    private static final long STARTUP_TIMEOUT_MS = 10_000L;
    private static final long READY_TIMEOUT_MS = 6_000L;

    private final Context appCtx;
    private final Object ioLock = new Object();
    private final Map<String, EvalResult> cache = Collections.synchronizedMap(
            new LinkedHashMap<String, EvalResult>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, EvalResult> eldest) {
                    return size() > MAX_CACHE_SIZE;
                }
            });

    private Process process;
    private BufferedReader reader;
    private BufferedWriter writer;
    private volatile boolean ready = false;
    private volatile String lastError = null;
    private int currentMultiPv = -1;

    // Scratch buffer for partial reads inside readLineWithTimeout
    private final StringBuilder lineBuf = new StringBuilder(256);

    public StockfishEngine(Context context) {
        this.appCtx = context.getApplicationContext();
    }

    public File getBundledBinary() {
        return new File(appCtx.getApplicationInfo().nativeLibraryDir, "libstockfish.so");
    }

    public boolean hasBundledBinary() {
        File bin = getBundledBinary();
        return bin.exists() && bin.length() > 100_000L;
    }

    @Override
    public boolean isReady() {
        return ready && process != null && isProcessAlive(process);
    }

    @Override
    public String getLastError() {
        return lastError;
    }

    @Override
    public void clearCache() {
        cache.clear();
    }

    @Override
    public boolean ensureStarted() {
        synchronized (ioLock) {
            if (isReady()) return true;
            closeProcessLocked();

            File bin = getBundledBinary();
            if (!bin.exists()) {
                lastError = "Không tìm thấy libstockfish.so tại " + bin.getAbsolutePath();
                AppLog.e(TAG, lastError);
                return false;
            }

            if (!bin.canExecute()) {
                boolean ok = bin.setExecutable(true, false);
                AppLog.i(TAG, "bin.setExecutable(true) -> " + ok + " (" + bin.getAbsolutePath() + ")");
            } else {
                AppLog.i(TAG, "Binary đã có quyền thực thi: " + bin.getAbsolutePath()
                        + " (" + (bin.length() / 1024) + " KB)");
            }

            try {
                File workDir = appCtx.getFilesDir();
                if (!workDir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    workDir.mkdirs();
                }

                ProcessBuilder pb = new ProcessBuilder(bin.getAbsolutePath());
                pb.directory(workDir);
                pb.redirectErrorStream(true);
                process = pb.start();

                reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
                writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream()));
                lineBuf.setLength(0);

                sendCommandLocked("uci");
                boolean uciOk = waitForTokenLocked("uciok", System.currentTimeMillis() + STARTUP_TIMEOUT_MS);
                if (!uciOk) {
                    if (lastError == null) lastError = "Hết thời gian chờ uciok từ SF19";
                    AppLog.e(TAG, lastError);
                    closeProcessLocked();
                    return false;
                }

                // Do NOT send setoption name EvalFile — Stockfish 19 embeds SFNNv16 NNUE inside the binary.
                int cores = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
                sendCommandLocked("setoption name Threads value " + cores);
                sendCommandLocked("setoption name Hash value 32");
                currentMultiPv = -1;

                sendCommandLocked("isready");
                boolean isReadyOk = waitForTokenLocked("readyok", System.currentTimeMillis() + READY_TIMEOUT_MS);
                if (!isReadyOk) {
                    if (lastError == null) lastError = "Hết thời gian chờ readyok từ SF19";
                    AppLog.e(TAG, lastError);
                    closeProcessLocked();
                    return false;
                }

                ready = true;
                lastError = null;
                AppLog.i(TAG, "Stockfish 19 sẵn sàng (Threads=" + cores + ", Hash=32MB, built-in SFNNv16)");
                return true;
            } catch (Throwable t) {
                lastError = "Lỗi khởi chạy SF19: " + t.getMessage();
                AppLog.e(TAG, lastError, t);
                closeProcessLocked();
                return false;
            }
        }
    }

    @Override
    public EvalResult analyze(String fen, int moveTimeMs, int multiPv) {
        if (fen == null || fen.trim().isEmpty()) {
            return EvalResult.error(fen, multiPv, "FEN rỗng");
        }
        final int clampedPv = Math.max(1, Math.min(3, multiPv));
        final int clampedTime = Math.max(AppPrefs.MIN_THINK_MS, Math.min(AppPrefs.MAX_THINK_MS, moveTimeMs));
        final String cacheKey = clampedPv + "|" + fen;

        EvalResult cached = cache.get(cacheKey);
        if (cached != null && cached.ok && !cached.lines.isEmpty()) {
            return new EvalResult(true, cached.fen, cached.multiPv, cached.lines,
                    cached.maxDepth, null, true);
        }

        synchronized (ioLock) {
            if (!ensureStarted()) {
                return EvalResult.error(fen, clampedPv, lastError != null ? lastError : "SF19 chưa sẵn sàng");
            }

            try {
                if (currentMultiPv != clampedPv) {
                    sendCommandLocked("setoption name MultiPV value " + clampedPv);
                    currentMultiPv = clampedPv;
                }

                sendCommandLocked("position fen " + fen);
                sendCommandLocked("go movetime " + clampedTime);

                long deadline = System.currentTimeMillis() + clampedTime + 4_500L;
                Map<Integer, PvLine> pvMap = new ConcurrentHashMap<>();
                int maxDepth = 0;
                boolean gotBestMove = false;

                while (System.currentTimeMillis() < deadline) {
                    if (!isProcessAlive(process)) {
                        if (lastError == null) {
                            lastError = "Tiến trình SF19 đã tự tắt khi phân tích FEN";
                        }
                        AppLog.e(TAG, lastError + " | FEN=" + fen);
                        closeProcessLocked();
                        return EvalResult.error(fen, clampedPv, lastError);
                    }

                    String line = readLineWithTimeout(deadline);
                    if (line == null) {
                        break;
                    }
                    if (line.isEmpty()) {
                        continue;
                    }

                    if (line.contains("info string CRITICAL ERROR")) {
                        lastError = line.trim();
                        AppLog.e(TAG, "Phát hiện CRITICAL ERROR từ SF19: " + lastError + " | FEN=" + fen);
                        closeProcessLocked();
                        return EvalResult.error(fen, clampedPv, lastError);
                    }

                    if (line.startsWith("info ") && line.contains(" pv ")) {
                        PvLine parsed = parseInfoLine(line);
                        if (parsed != null && parsed.rank >= 1 && parsed.rank <= clampedPv) {
                            PvLine prev = pvMap.get(parsed.rank);
                            if (prev == null || parsed.depth >= prev.depth) {
                                pvMap.put(parsed.rank, parsed);
                            }
                            if (parsed.depth > maxDepth) {
                                maxDepth = parsed.depth;
                            }
                        }
                    } else if (line.startsWith("bestmove ")) {
                        String[] parts = line.trim().split("\\s+");
                        if (parts.length >= 2 && !"none".equals(parts[1]) && !"(none)".equals(parts[1])) {
                            String bm = parts[1];
                            if (!pvMap.containsKey(1)) {
                                pvMap.put(1, new PvLine(1, bm, 0, false, 0, maxDepth, bm));
                            }
                        }
                        gotBestMove = true;
                        break;
                    }
                }

                if (!gotBestMove) {
                    // Ask engine to stop cleanly and wait briefly
                    try {
                        sendCommandLocked("stop");
                        waitForTokenLocked("bestmove", System.currentTimeMillis() + 1_200L);
                    } catch (Throwable ignored) {}
                    if (pvMap.isEmpty()) {
                        lastError = "Timeout SF19 (" + clampedTime + "ms)";
                        AppLog.w(TAG, lastError + " | FEN=" + fen);
                        return EvalResult.error(fen, clampedPv, lastError);
                    }
                }

                List<PvLine> sorted = new ArrayList<>(pvMap.values());
                Collections.sort(sorted, new Comparator<PvLine>() {
                    @Override
                    public int compare(PvLine a, PvLine b) {
                        return Integer.compare(a.rank, b.rank);
                    }
                });

                if (sorted.isEmpty()) {
                    lastError = "SF19 không trả về nước đi (có thể chiếu hết/hết nước)";
                    return EvalResult.error(fen, clampedPv, lastError);
                }

                lastError = null;
                EvalResult result = new EvalResult(true, fen, clampedPv, sorted, maxDepth, null, false);
                cache.put(cacheKey, result);
                return result;

            } catch (Throwable t) {
                lastError = "Lỗi giao tiếp SF19: " + t.getMessage();
                AppLog.e(TAG, lastError, t);
                closeProcessLocked();
                return EvalResult.error(fen, clampedPv, lastError);
            }
        }
    }

    @Override
    public void stopEngine() {
        synchronized (ioLock) {
            closeProcessLocked();
        }
    }

    private void sendCommandLocked(String cmd) throws IOException {
        if (writer == null) throw new IOException("Writer is null");
        writer.write(cmd);
        writer.newLine();
        writer.flush();
    }

    private boolean waitForTokenLocked(String token, long deadlineMs) throws IOException {
        while (System.currentTimeMillis() < deadlineMs) {
            if (!isProcessAlive(process)) {
                if (lastError == null) {
                    lastError = "Tiến trình SF19 thoát đột ngột khi chờ " + token;
                }
                return false;
            }
            String line = readLineWithTimeout(deadlineMs);
            if (line == null) return false;
            if (line.contains("info string CRITICAL ERROR")) {
                lastError = line.trim();
                AppLog.e(TAG, "CRITICAL ERROR khi khởi tạo: " + lastError);
                return false;
            }
            if (line.startsWith(token)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Non-blocking line reader: polls reader.ready() and sleeps 10ms between checks
     * so timeouts always fire reliably even if Stockfish stalls.
     */
    private String readLineWithTimeout(long deadlineMs) throws IOException {
        while (System.currentTimeMillis() < deadlineMs) {
            if (reader == null) return null;

            while (reader.ready()) {
                int ch = reader.read();
                if (ch == -1) {
                    if (lineBuf.length() > 0) {
                        String tail = lineBuf.toString();
                        lineBuf.setLength(0);
                        return tail;
                    }
                    return null;
                }
                if (ch == '\n') {
                    String line = lineBuf.toString();
                    lineBuf.setLength(0);
                    return line;
                }
                if (ch != '\r') {
                    lineBuf.append((char) ch);
                }
            }

            if (!isProcessAlive(process)) {
                if (lineBuf.length() > 0) {
                    String tail = lineBuf.toString();
                    lineBuf.setLength(0);
                    return tail;
                }
                return null;
            }

            try {
                Thread.sleep(10L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }

    private PvLine parseInfoLine(String line) {
        try {
            String[] tokens = line.trim().split("\\s+");
            int depth = 0;
            int rank = 1;
            int scoreCp = 0;
            boolean isMate = false;
            int mateMoves = 0;
            String bestMove = null;
            StringBuilder pvBuilder = new StringBuilder();

            for (int i = 0; i < tokens.length; i++) {
                String tok = tokens[i];
                if ("depth".equals(tok) && i + 1 < tokens.length) {
                    depth = Integer.parseInt(tokens[++i]);
                } else if ("multipv".equals(tok) && i + 1 < tokens.length) {
                    rank = Integer.parseInt(tokens[++i]);
                } else if ("score".equals(tok) && i + 2 < tokens.length) {
                    String type = tokens[++i];
                    int val = Integer.parseInt(tokens[++i]);
                    if ("cp".equals(type)) {
                        scoreCp = val;
                        isMate = false;
                    } else if ("mate".equals(type)) {
                        isMate = true;
                        mateMoves = val;
                        scoreCp = val > 0 ? 10000 - val : -10000 - val;
                    }
                } else if ("pv".equals(tok) && i + 1 < tokens.length) {
                    bestMove = tokens[i + 1];
                    for (int j = i + 1; j < tokens.length && j < i + 7; j++) {
                        if (pvBuilder.length() > 0) pvBuilder.append(' ');
                        pvBuilder.append(tokens[j]);
                    }
                    break;
                }
            }

            if (bestMove == null || bestMove.length() < 4) return null;
            return new PvLine(rank, bestMove, scoreCp, isMate, mateMoves, depth, pvBuilder.toString());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void closeProcessLocked() {
        ready = false;
        currentMultiPv = -1;
        lineBuf.setLength(0);
        if (writer != null) {
            try {
                writer.write("quit\n");
                writer.flush();
            } catch (Throwable ignored) {}
            try { writer.close(); } catch (Throwable ignored) {}
            writer = null;
        }
        if (reader != null) {
            try { reader.close(); } catch (Throwable ignored) {}
            reader = null;
        }
        if (process != null) {
            try {
                if (!process.waitFor(120, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                }
            } catch (Throwable t) {
                try { process.destroyForcibly(); } catch (Throwable ignored) {}
            }
            process = null;
        }
    }

    private static boolean isProcessAlive(Process p) {
        if (p == null) return false;
        try {
            p.exitValue();
            return false;
        } catch (IllegalThreadStateException e) {
            return true;
        }
    }
}
