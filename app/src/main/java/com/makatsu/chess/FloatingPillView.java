package com.makatsu.chess;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Draggable floating control pill with clear live status text and highlighted state buttons:
 * - Nhãn✓ in vibrant blue (#2563EB)
 * - Tiếp tục (when paused) in warm yellow (#F59E0B)
 */
@SuppressLint("ViewConstructor")
public class FloatingPillView extends LinearLayout {

    public interface Callback {
        void onTogglePause();
        void onToggleLabels();
        void onFlipSide();
        void onResync();
        void onOpenMain();
        void onCloseService();
    }

    private final Callback callback;
    private final WindowManager windowManager;
    private final WindowManager.LayoutParams layoutParams;

    private final TextView statusText;
    private final TextView btnPause;
    private final TextView btnLabels;
    private final TextView btnFlip;
    private final TextView btnSync;
    private final TextView btnOpen;
    private final TextView btnClose;

    private int startX, startY;
    private float touchX, touchY;
    private boolean dragging = false;

    public FloatingPillView(Context context, WindowManager wm,
                            WindowManager.LayoutParams lp, Callback cb) {
        super(context);
        this.windowManager = wm;
        this.layoutParams = lp;
        this.callback = cb;

        setOrientation(VERTICAL);
        float d = getResources().getDisplayMetrics().density;
        int padH = Math.round(10 * d);
        int padV = Math.round(6 * d);
        setPadding(padH, padV, padH, padV);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(232, 11, 18, 32));
        bg.setCornerRadius(16 * d);
        bg.setStroke(Math.round(1 * d), Color.argb(170, 51, 65, 85));
        setBackground(bg);

        // Status line (drag handle)
        statusText = new TextView(context);
        statusText.setText("Đang tìm bàn cờ...");
        statusText.setTextColor(Color.rgb(248, 250, 252));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        statusText.setMaxLines(1);
        statusText.setPadding(Math.round(4 * d), 0, Math.round(4 * d), Math.round(4 * d));
        addView(statusText, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        // Button row
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        btnPause = makeChip(context, "Tạm dừng");
        btnLabels = makeChip(context, "Nhãn✓");
        btnFlip = makeChip(context, "Trắng");
        btnSync = makeChip(context, "Sync");
        btnOpen = makeChip(context, "App");
        btnClose = makeChip(context, "✕");

        btnPause.setOnClickListener(v -> callback.onTogglePause());
        btnLabels.setOnClickListener(v -> callback.onToggleLabels());
        btnFlip.setOnClickListener(v -> callback.onFlipSide());
        btnSync.setOnClickListener(v -> callback.onResync());
        btnOpen.setOnClickListener(v -> callback.onOpenMain());
        btnClose.setOnClickListener(v -> callback.onCloseService());

        row.addView(btnPause);
        row.addView(btnLabels);
        row.addView(btnFlip);
        row.addView(btnSync);
        row.addView(btnOpen);
        row.addView(btnClose);
        addView(row);

        setupDrag(statusText);
        updateButtonStyles(false, true, false);
    }

    private TextView makeChip(Context ctx, String label) {
        float d = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setTextColor(Color.WHITE);
        tv.setPadding(Math.round(7 * d), Math.round(4 * d), Math.round(7 * d), Math.round(4 * d));
        LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, Math.round(4 * d), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void setChipBg(TextView tv, int fillColor, int textColor) {
        float d = getResources().getDisplayMetrics().density;
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(10 * d);
        tv.setBackground(gd);
        tv.setTextColor(textColor);
    }

    public void setStatus(String text, boolean isError) {
        post(() -> {
            statusText.setText(text != null ? text : "");
            statusText.setTextColor(isError ? Color.rgb(252, 165, 165) : Color.rgb(248, 250, 252));
        });
    }

    public void updateButtonStyles(boolean paused, boolean labelsOn, boolean playingBlack) {
        post(() -> {
            if (paused) {
                btnPause.setText("Tiếp tục");
                setChipBg(btnPause, Color.rgb(245, 158, 11), Color.rgb(15, 23, 42)); // Yellow
            } else {
                btnPause.setText("Tạm dừng");
                setChipBg(btnPause, Color.rgb(51, 65, 85), Color.WHITE);
            }

            if (labelsOn) {
                btnLabels.setText("Nhãn✓");
                setChipBg(btnLabels, Color.rgb(37, 99, 235), Color.WHITE); // Blue
            } else {
                btnLabels.setText("Nhãn");
                setChipBg(btnLabels, Color.rgb(51, 65, 85), Color.rgb(203, 213, 225));
            }

            btnFlip.setText(playingBlack ? "Đen" : "Trắng");
            setChipBg(btnFlip, playingBlack ? Color.rgb(15, 23, 42) : Color.rgb(226, 232, 240),
                    playingBlack ? Color.WHITE : Color.rgb(15, 23, 42));

            setChipBg(btnSync, Color.rgb(30, 41, 59), Color.rgb(134, 239, 172));
            setChipBg(btnOpen, Color.rgb(30, 41, 59), Color.rgb(147, 197, 253));
            setChipBg(btnClose, Color.rgb(127, 29, 29), Color.WHITE);
        });
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupDrag(View handle) {
        handle.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = layoutParams.x;
                    startY = layoutParams.y;
                    touchX = event.getRawX();
                    touchY = event.getRawY();
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = Math.round(event.getRawX() - touchX);
                    int dy = Math.round(event.getRawY() - touchY);
                    if (Math.abs(dx) > 4 || Math.abs(dy) > 4) dragging = true;
                    if (dragging) {
                        layoutParams.x = startX + dx;
                        layoutParams.y = startY + dy;
                        try {
                            windowManager.updateViewLayout(FloatingPillView.this, layoutParams);
                        } catch (Throwable ignored) {}
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    return dragging;
            }
            return false;
        });
    }
}
