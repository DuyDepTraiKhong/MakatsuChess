package com.makatsu.chess;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe in-memory ring-buffer diagnostic logger shared across services and UI.
 */
public final class AppLog {
    private static final String TAG = "ChessMakatsu";
    private static final int MAX_LINES = 300;
    private static final Deque<String> BUFFER = new ArrayDeque<>(MAX_LINES);
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final SimpleDateFormat TIME_FMT = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    public interface Listener {
        void onLogUpdated(String fullLog);
    }

    private AppLog() {}

    public static void addListener(Listener l) {
        if (l != null && !LISTENERS.contains(l)) {
            LISTENERS.add(l);
        }
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    public static void i(String tag, String msg) {
        Log.i(TAG, "[" + tag + "] " + msg);
        append("I", tag, msg);
    }

    public static void w(String tag, String msg) {
        Log.w(TAG, "[" + tag + "] " + msg);
        append("W", tag, msg);
    }

    public static void e(String tag, String msg) {
        Log.e(TAG, "[" + tag + "] " + msg);
        append("E", tag, msg);
    }

    public static void e(String tag, String msg, Throwable t) {
        Log.e(TAG, "[" + tag + "] " + msg, t);
        append("E", tag, msg + " :: " + (t != null ? t.getMessage() : "null"));
    }

    private static void append(String level, String tag, String msg) {
        String ts;
        synchronized (TIME_FMT) {
            ts = TIME_FMT.format(new Date());
        }
        String line = ts + " " + level + "/" + tag + ": " + msg;
        String snapshot;
        synchronized (BUFFER) {
            if (BUFFER.size() >= MAX_LINES) {
                BUFFER.removeFirst();
            }
            BUFFER.addLast(line);
            snapshot = buildSnapshotLocked();
        }
        for (Listener l : LISTENERS) {
            l.onLogUpdated(snapshot);
        }
    }

    public static String getAll() {
        synchronized (BUFFER) {
            return buildSnapshotLocked();
        }
    }

    public static void clear() {
        synchronized (BUFFER) {
            BUFFER.clear();
        }
        for (Listener l : LISTENERS) {
            l.onLogUpdated("");
        }
    }

    private static String buildSnapshotLocked() {
        StringBuilder sb = new StringBuilder(BUFFER.size() * 64);
        for (String s : BUFFER) {
            sb.append(s).append('\n');
        }
        return sb.toString();
    }
}
