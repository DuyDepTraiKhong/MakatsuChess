package com.makatsu.chess;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persistent user configuration stored in SharedPreferences.
 */
public final class AppPrefs {
    private static final String PREF_NAME = "chess_makatsu_prefs";
    private static final String KEY_THINK_TIME_MS = "think_time_ms";
    private static final String KEY_MULTI_PV = "multi_pv";
    private static final String KEY_SHOW_LABELS = "show_labels";
    private static final String KEY_SHOW_EVAL_BAR = "show_eval_bar";
    private static final String KEY_PIECE_SET = "piece_set";
    private static final String KEY_PLAYING_BLACK = "playing_black";
    private static final String KEY_BG_TOL_BIAS = "bg_tol_bias";

    public static final int MIN_THINK_MS = 250;
    public static final int MAX_THINK_MS = 3000;
    public static final int DEFAULT_THINK_MS = 900;

    public static final String[] PIECE_SETS = {"auto", "cburnett", "merida", "neo", "alpha"};

    private final SharedPreferences sp;

    public AppPrefs(Context ctx) {
        this.sp = ctx.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public int getThinkTimeMs() {
        int v = sp.getInt(KEY_THINK_TIME_MS, DEFAULT_THINK_MS);
        return Math.max(MIN_THINK_MS, Math.min(MAX_THINK_MS, v));
    }

    public void setThinkTimeMs(int ms) {
        int clamped = Math.max(MIN_THINK_MS, Math.min(MAX_THINK_MS, ms));
        sp.edit().putInt(KEY_THINK_TIME_MS, clamped).apply();
    }

    public int getMultiPv() {
        int v = sp.getInt(KEY_MULTI_PV, 2);
        return Math.max(1, Math.min(3, v));
    }

    public void setMultiPv(int multiPv) {
        sp.edit().putInt(KEY_MULTI_PV, Math.max(1, Math.min(3, multiPv))).apply();
    }

    public boolean isShowLabels() {
        return sp.getBoolean(KEY_SHOW_LABELS, true);
    }

    public void setShowLabels(boolean show) {
        sp.edit().putBoolean(KEY_SHOW_LABELS, show).apply();
    }

    public boolean isShowEvalBar() {
        return sp.getBoolean(KEY_SHOW_EVAL_BAR, true);
    }

    public void setShowEvalBar(boolean show) {
        sp.edit().putBoolean(KEY_SHOW_EVAL_BAR, show).apply();
    }

    public String getPieceSet() {
        return sp.getString(KEY_PIECE_SET, "auto");
    }

    public void setPieceSet(String set) {
        sp.edit().putString(KEY_PIECE_SET, set != null ? set : "auto").apply();
    }

    public boolean isPlayingBlack() {
        return sp.getBoolean(KEY_PLAYING_BLACK, false);
    }

    public void setPlayingBlack(boolean black) {
        sp.edit().putBoolean(KEY_PLAYING_BLACK, black).apply();
    }

    /** Optional calibration offset (-12..+12) for piece foreground sensitivity. */
    public int getBgTolBias() {
        return Math.max(-12, Math.min(12, sp.getInt(KEY_BG_TOL_BIAS, 0)));
    }

    public void setBgTolBias(int bias) {
        sp.edit().putInt(KEY_BG_TOL_BIAS, Math.max(-12, Math.min(12, bias))).apply();
    }
}
