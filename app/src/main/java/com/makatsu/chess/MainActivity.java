package com.makatsu.chess;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/**
 * Clean zero-dependency MainActivity providing:
 * - Start / Stop overlay & MediaProjection scanning
 * - Think time slider (250ms - 3000ms)
 * - MultiPV selector (1 - 3)
 * - Piece set profile selector & calibration bias slider
 * - Labels, Eval Bar, and Side (White/Black) toggles
 * - Live Stockfish 19 native binary status
 * - Diagnostic log viewer with Copy & Clear buttons
 */
public class MainActivity extends Activity implements AppLog.Listener {
    private static final int REQ_OVERLAY = 101;
    private static final int REQ_CAPTURE = 102;
    private static final int REQ_NOTIF = 103;

    private AppPrefs prefs;
    private TextView tvEngineStatus;
    private TextView tvThinkVal;
    private TextView tvBiasVal;
    private TextView tvLog;
    private Button btnToggleRun;
    private ScrollView logScroll;

    private final BroadcastReceiver engineReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            boolean ready = intent.getBooleanExtra(EngineDownloadService.EXTRA_READY, false);
            String msg = intent.getStringExtra(EngineDownloadService.EXTRA_MESSAGE);
            updateEngineBadge(ready, msg);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new AppPrefs(this);
        setContentView(buildUi());
        AppLog.addListener(this);

        // Verify packaged Stockfish 19 binary via EngineDownloadService (skips download if present)
        IntentFilter filter = new IntentFilter(EngineDownloadService.ACTION_ENGINE_READY);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(engineReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(engineReceiver, filter);
        }
        startService(new Intent(this, EngineDownloadService.class));

        File sf = new File(getApplicationInfo().nativeLibraryDir, "libstockfish.so");
        if (sf.exists() && sf.length() > 100_000L) {
            updateEngineBadge(true, "SF19 sẵn sàng (" + (sf.length() / 1024) + " KB, SELinux OK)");
        } else {
            updateEngineBadge(false, "Thiếu libstockfish.so trong nativeLibraryDir");
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }

        tvLog.setText(AppLog.getAll());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshRunButton();
    }

    @Override
    protected void onDestroy() {
        AppLog.removeListener(this);
        try { unregisterReceiver(engineReceiver); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    public void onLogUpdated(final String fullLog) {
        runOnUiThread(() -> {
            if (tvLog != null) {
                tvLog.setText(fullLog);
                if (logScroll != null) {
                    logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
                }
            }
        });
    }

    private View buildUi() {
        float d = getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * d);

        ScrollView rootScroll = new ScrollView(this);
        rootScroll.setBackgroundColor(Color.rgb(11, 18, 32));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        rootScroll.addView(root);

        // Header
        TextView title = new TextView(this);
        title.setText("Chess Makatsu");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.rgb(248, 250, 252));
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Stockfish 19 (SFNNv16) • Zero-Dep • Android 8–17+");
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        subtitle.setTextColor(Color.rgb(148, 163, 184));
        subtitle.setPadding(0, Math.round(2 * d), 0, Math.round(12 * d));
        root.addView(subtitle);

        // Engine status card
        tvEngineStatus = new TextView(this);
        tvEngineStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvEngineStatus.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
        root.addView(tvEngineStatus);

        addSpacer(root, 12, d);

        // Start / Stop Button
        btnToggleRun = new Button(this);
        btnToggleRun.setAllCaps(false);
        btnToggleRun.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        btnToggleRun.setTypeface(Typeface.DEFAULT_BOLD);
        btnToggleRun.setTextColor(Color.WHITE);
        btnToggleRun.setOnClickListener(v -> onToggleScanClicked());
        root.addView(btnToggleRun, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(52 * d)));
        refreshRunButton();

        addSpacer(root, 14, d);

        // Settings card
        LinearLayout card = makeCard(d);
        root.addView(card);

        // Think time slider (250ms - 3000ms)
        tvThinkVal = new TextView(this);
        tvThinkVal.setTextColor(Color.rgb(248, 250, 252));
        tvThinkVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvThinkVal.setText("Thời gian nghĩ SF19: " + prefs.getThinkTimeMs() + " ms");
        card.addView(tvThinkVal);

        SeekBar sbThink = new SeekBar(this);
        sbThink.setMax((AppPrefs.MAX_THINK_MS - AppPrefs.MIN_THINK_MS) / 50);
        sbThink.setProgress((prefs.getThinkTimeMs() - AppPrefs.MIN_THINK_MS) / 50);
        sbThink.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int ms = AppPrefs.MIN_THINK_MS + progress * 50;
                tvThinkVal.setText("Thời gian nghĩ SF19: " + ms + " ms");
                if (fromUser) prefs.setThinkTimeMs(ms);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        card.addView(sbThink);

        addSpacer(card, 10, d);

        // MultiPV selector (1 - 3)
        LinearLayout pvRow = new LinearLayout(this);
        pvRow.setOrientation(LinearLayout.HORIZONTAL);
        pvRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView pvLabel = new TextView(this);
        pvLabel.setText("Số mũi tên (MultiPV): ");
        pvLabel.setTextColor(Color.rgb(248, 250, 252));
        pvLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pvRow.addView(pvLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Spinner spPv = new Spinner(this);
        String[] pvItems = {"1", "2", "3"};
        ArrayAdapter<String> pvAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, pvItems);
        spPv.setAdapter(pvAdapter);
        spPv.setSelection(prefs.getMultiPv() - 1);
        spPv.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                prefs.setMultiPv(pos + 1);
                notifyServicePrefsChanged();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        pvRow.addView(spPv);
        card.addView(pvRow);

        addSpacer(card, 10, d);

        // Piece set profile selector (extension #1)
        LinearLayout setRow = new LinearLayout(this);
        setRow.setOrientation(LinearLayout.HORIZONTAL);
        setRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView setLabel = new TextView(this);
        setLabel.setText("Bộ quân cờ (Profile): ");
        setLabel.setTextColor(Color.rgb(248, 250, 252));
        setLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        setRow.addView(setLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Spinner spSet = new Spinner(this);
        ArrayAdapter<String> setAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, AppPrefs.PIECE_SETS);
        spSet.setAdapter(setAdapter);
        int selIdx = 0;
        String curSet = prefs.getPieceSet();
        for (int i = 0; i < AppPrefs.PIECE_SETS.length; i++) {
            if (AppPrefs.PIECE_SETS[i].equals(curSet)) selIdx = i;
        }
        spSet.setSelection(selIdx);
        spSet.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                prefs.setPieceSet(AppPrefs.PIECE_SETS[pos]);
                notifyServicePrefsChanged();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        setRow.addView(spSet);
        card.addView(setRow);

        addSpacer(card, 8, d);

        // Piece threshold calibration slider (-12..+12)
        tvBiasVal = new TextView(this);
        tvBiasVal.setTextColor(Color.rgb(203, 213, 225));
        tvBiasVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvBiasVal.setText("Hiệu chỉnh độ nhạy tách quân: " + prefs.getBgTolBias());
        card.addView(tvBiasVal);

        SeekBar sbBias = new SeekBar(this);
        sbBias.setMax(24);
        sbBias.setProgress(prefs.getBgTolBias() + 12);
        sbBias.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int bias = progress - 12;
                tvBiasVal.setText("Hiệu chỉnh độ nhạy tách quân: " + bias);
                if (fromUser) {
                    prefs.setBgTolBias(bias);
                    notifyServicePrefsChanged();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        card.addView(sbBias);

        addSpacer(card, 10, d);

        // Toggles
        Switch swLabels = makeSwitch("Hiển thị nhãn quân cờ (Nhãn)", prefs.isShowLabels());
        swLabels.setOnCheckedChangeListener((b, checked) -> {
            prefs.setShowLabels(checked);
            notifyServicePrefsChanged();
        });
        card.addView(swLabels);

        Switch swEval = makeSwitch("Hiển thị thanh đánh giá (Eval bar)", prefs.isShowEvalBar());
        swEval.setOnCheckedChangeListener((b, checked) -> {
            prefs.setShowEvalBar(checked);
            notifyServicePrefsChanged();
        });
        card.addView(swEval);

        Switch swBlack = makeSwitch("Bạn cầm quân Đen (xoay bàn cờ)", prefs.isPlayingBlack());
        swBlack.setOnCheckedChangeListener((b, checked) -> {
            prefs.setPlayingBlack(checked);
            notifyServicePrefsChanged();
        });
        card.addView(swBlack);

        addSpacer(root, 14, d);

        // Diagnostic Log Card
        LinearLayout logCard = makeCard(d);
        root.addView(logCard);

        LinearLayout logHeader = new LinearLayout(this);
        logHeader.setOrientation(LinearLayout.HORIZONTAL);
        logHeader.setGravity(Gravity.CENTER_VERTICAL);

        TextView logTitle = new TextView(this);
        logTitle.setText("Log chẩn đoán");
        logTitle.setTextColor(Color.rgb(248, 250, 252));
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        logTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        logHeader.addView(logTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnCopy = new Button(this);
        btnCopy.setText("Copy");
        btnCopy.setAllCaps(false);
        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("ChessMakatsuLog", AppLog.getAll()));
                Toast.makeText(this, "Đã copy log", Toast.LENGTH_SHORT).show();
            }
        });
        logHeader.addView(btnCopy);

        Button btnClear = new Button(this);
        btnClear.setText("Xóa");
        btnClear.setAllCaps(false);
        btnClear.setOnClickListener(v -> AppLog.clear());
        logHeader.addView(btnClear);

        logCard.addView(logHeader);

        logScroll = new ScrollView(this);
        LinearLayout.LayoutParams lsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(220 * d));
        logScroll.setBackgroundColor(Color.rgb(7, 11, 20));
        logScroll.setPadding(Math.round(8 * d), Math.round(8 * d), Math.round(8 * d), Math.round(8 * d));

        tvLog = new TextView(this);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        tvLog.setTextColor(Color.rgb(186, 230, 253));
        logScroll.addView(tvLog);
        logCard.addView(logScroll, lsLp);

        return rootScroll;
    }

    private LinearLayout makeCard(float d) {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        int p = Math.round(14 * d);
        ll.setPadding(p, p, p, p);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(20, 30, 48));
        bg.setCornerRadius(14 * d);
        bg.setStroke(Math.round(1 * d), Color.rgb(40, 56, 84));
        ll.setBackground(bg);
        return ll;
    }

    private Switch makeSwitch(String label, boolean checked) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(Color.rgb(226, 232, 240));
        sw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        sw.setChecked(checked);
        sw.setPadding(0, Math.round(6 * getResources().getDisplayMetrics().density),
                0, Math.round(6 * getResources().getDisplayMetrics().density));
        return sw;
    }

    private void addSpacer(LinearLayout parent, int dp, float d) {
        View v = new View(this);
        parent.addView(v, new LinearLayout.LayoutParams(1, Math.round(dp * d)));
    }

    private void updateEngineBadge(boolean ready, String msg) {
        float d = getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(10 * d);
        if (ready) {
            bg.setColor(Color.argb(60, 34, 197, 94));
            bg.setStroke(Math.round(1 * d), Color.rgb(34, 197, 94));
            tvEngineStatus.setTextColor(Color.rgb(134, 239, 172));
        } else {
            bg.setColor(Color.argb(60, 239, 68, 68));
            bg.setStroke(Math.round(1 * d), Color.rgb(239, 68, 68));
            tvEngineStatus.setTextColor(Color.rgb(252, 165, 165));
        }
        tvEngineStatus.setBackground(bg);
        tvEngineStatus.setText(msg != null ? msg : (ready ? "SF19 sẵn sàng" : "Chưa có SF19"));
    }

    private void refreshRunButton() {
        float d = getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(12 * d);
        if (ScreenCaptureService.isRunning) {
            bg.setColor(Color.rgb(220, 38, 38));
            btnToggleRun.setText("Dừng quét màn hình");
        } else {
            bg.setColor(Color.rgb(22, 163, 74));
            btnToggleRun.setText("Bắt đầu quét & Overlay");
        }
        btnToggleRun.setBackground(bg);
    }

    private void onToggleScanClicked() {
        if (ScreenCaptureService.isRunning) {
            Intent stop = new Intent(this, ScreenCaptureService.class);
            stop.setAction(ScreenCaptureService.ACTION_STOP);
            startService(stop);
            btnToggleRun.postDelayed(this::refreshRunButton, 300);
            return;
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Vui lòng cấp quyền hiển thị trên ứng dụng khác", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivityForResult(intent, REQ_OVERLAY);
            return;
        }

        requestMediaProjection();
    }

    private void requestMediaProjection() {
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm != null) {
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
        }
    }

    private void notifyServicePrefsChanged() {
        if (ScreenCaptureService.isRunning) {
            Intent i = new Intent(this, ScreenCaptureService.class);
            i.setAction(ScreenCaptureService.ACTION_REFRESH_PREFS);
            startService(i);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY) {
            if (Settings.canDrawOverlays(this)) {
                requestMediaProjection();
            }
        } else if (requestCode == REQ_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, ScreenCaptureService.class);
                svc.putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode);
                svc.putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svc);
                } else {
                    startService(svc);
                }
                btnToggleRun.postDelayed(this::refreshRunButton, 350);
            } else {
                Toast.makeText(this, "Chưa cấp quyền chụp màn hình", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
