package com.makatsu.chess;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Foreground MediaProjection service orchestrating BoardDetector, PieceRecognizer,
 * GameStateTracker, StockfishEngine (SF19), OverlayView, and FloatingPillView.
 */
public class ScreenCaptureService extends Service {
    private static final String TAG = "CaptureSvc";
    private static final String CHANNEL_ID = "chess_makatsu_capture";
    private static final int NOTIF_ID = 1001;
    private static final long SCAN_INTERVAL_MS = 450L;

    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String ACTION_STOP = "com.makatsu.chess.ACTION_STOP";
    public static final String ACTION_REFRESH_PREFS = "com.makatsu.chess.ACTION_REFRESH_PREFS";

    public static volatile boolean isRunning = false;

    private AppPrefs prefs;
    private WindowManager windowManager;
    private OverlayView overlayView;
    private FloatingPillView pillView;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int captureWidth, captureHeight, captureDpi;

    private HandlerThread scanThread;
    private Handler scanHandler;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService engineExecutor;

    private final BoardDetector boardDetector = new BoardDetector();
    private final PieceRecognizer pieceRecognizer = new PieceRecognizer(new HeuristicPieceClassifier());
    private final GameStateTracker gameTracker = new GameStateTracker();
    private UciEngine engine;

    private volatile boolean paused = false;
    private volatile boolean serviceStopping = false;
    private final AtomicBoolean engineBusy = new AtomicBoolean(false);

    private volatile char[][] lastRawScreen = null;
    private volatile Rect lastBoardRect = null;
    private volatile List<UciEngine.PvLine> lastPvLines = Collections.emptyList();
    private volatile String lastStatus = "Đang tìm bàn cờ...";
    private volatile boolean lastStatusIsError = false;

    private final Runnable scanRunnable = new Runnable() {
        @Override
        public void run() {
            if (serviceStopping) return;
            try {
                if (!paused) {
                    processSingleFrame();
                }
            } catch (Throwable t) {
                AppLog.e(TAG, "Lỗi vòng quét: " + t.getMessage(), t);
            }
            if (!serviceStopping && scanHandler != null) {
                scanHandler.postDelayed(this, SCAN_INTERVAL_MS);
            }
        }
    };

    private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
        @Override
        public void onStop() {
            AppLog.w(TAG, "MediaProjection đã bị dừng bởi hệ thống/người dùng");
            stopSelf();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new AppPrefs(this);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        engine = new StockfishEngine(this);
        engineExecutor = Executors.newSingleThreadExecutor();
        pieceRecognizer.configure(prefs.getPieceSet(), prefs.getBgTolBias());

        createNotificationChannel();
        startForegroundWithType();

        scanThread = new HandlerThread("MakatsuScanThread");
        scanThread.start();
        scanHandler = new Handler(scanThread.getLooper());

        initOverlays();
        isRunning = true;
        AppLog.i(TAG, "ScreenCaptureService đã khởi tạo");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_REFRESH_PREFS.equals(action)) {
            pieceRecognizer.configure(prefs.getPieceSet(), prefs.getBgTolBias());
            if (pillView != null) {
                pillView.updateButtonStyles(paused, prefs.isShowLabels(), prefs.isPlayingBlack());
            }
            pushOverlay(lastBoardRect, lastRawScreen, lastPvLines);
            return START_STICKY;
        }

        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        Intent resultData = intent.getParcelableExtra(EXTRA_RESULT_DATA);
        if (resultCode == Activity.RESULT_OK && resultData != null && mediaProjection == null) {
            setupMediaProjection(resultCode, resultData);
            engineExecutor.execute(() -> {
                boolean ok = engine.ensureStarted();
                if (!ok) {
                    setStatus("Lỗi SF19: " + safeErr(engine.getLastError()), true);
                }
            });
            scanHandler.removeCallbacks(scanRunnable);
            scanHandler.post(scanRunnable);
        }
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boardDetector.resetLock();
        lastBoardRect = null;
        if (mediaProjection != null) {
            AppLog.i(TAG, "Đổi hướng màn hình -> tạo lại VirtualDisplay");
            recreateVirtualDisplay();
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void startForegroundWithType() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        Notification notif = nb
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    private void initOverlays() {
        int overlayType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        // Full-screen click-through board overlay
        overlayView = new OverlayView(this);
        WindowManager.LayoutParams ovLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        ovLp.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ovLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ovLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        windowManager.addView(overlayView, ovLp);

        // Draggable Floating Pill
        WindowManager.LayoutParams pillLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        pillLp.gravity = Gravity.TOP | Gravity.START;
        pillLp.x = 24;
        pillLp.y = 110;

        pillView = new FloatingPillView(this, windowManager, pillLp, new FloatingPillView.Callback() {
            @Override
            public void onTogglePause() {
                paused = !paused;
                pillView.updateButtonStyles(paused, prefs.isShowLabels(), prefs.isPlayingBlack());
                if (paused) {
                    setStatus("Đã tạm dừng", false);
                } else {
                    setStatus("Đang quét lại...", false);
                }
            }

            @Override
            public void onToggleLabels() {
                boolean next = !prefs.isShowLabels();
                prefs.setShowLabels(next);
                pillView.updateButtonStyles(paused, next, prefs.isPlayingBlack());
                // Immediately show lastRawScreen labels even if exactCanonBoard == null
                pushOverlay(lastBoardRect, lastRawScreen, lastPvLines);
            }

            @Override
            public void onFlipSide() {
                boolean nextBlack = !prefs.isPlayingBlack();
                prefs.setPlayingBlack(nextBlack);
                gameTracker.forceResync();
                lastPvLines = Collections.emptyList();
                pillView.updateButtonStyles(paused, prefs.isShowLabels(), nextBlack);
                setStatus("Đã đảo bên -> " + (nextBlack ? "Đen" : "Trắng"), false);
                pushOverlay(lastBoardRect, lastRawScreen, lastPvLines);
            }

            @Override
            public void onResync() {
                boardDetector.resetLock();
                gameTracker.forceResync();
                lastPvLines = Collections.emptyList();
                setStatus("Đang đồng bộ lại...", false);
                pushOverlay(null, null, lastPvLines);
            }

            @Override
            public void onOpenMain() {
                Intent i = new Intent(ScreenCaptureService.this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(i);
            }

            @Override
            public void onCloseService() {
                stopSelf();
            }
        });
        pillView.updateButtonStyles(paused, prefs.isShowLabels(), prefs.isPlayingBlack());
        windowManager.addView(pillView, pillLp);
    }

    private void setupMediaProjection(int resultCode, Intent data) {
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            AppLog.e(TAG, "MediaProjectionManager is null");
            stopSelf();
            return;
        }
        mediaProjection = mpm.getMediaProjection(resultCode, data);
        mediaProjection.registerCallback(projectionCallback, mainHandler);
        recreateVirtualDisplay();
    }

    private void recreateVirtualDisplay() {
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }

        DisplayMetrics dm = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(dm);
        captureWidth = Math.max(360, dm.widthPixels);
        captureHeight = Math.max(360, dm.heightPixels);
        captureDpi = dm.densityDpi;

        imageReader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2);
        virtualDisplay = mediaProjection.createVirtualDisplay(
                "ChessMakatsuCapture",
                captureWidth, captureHeight, captureDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(), null, scanHandler);

        AppLog.i(TAG, "VirtualDisplay: " + captureWidth + "x" + captureHeight + " @" + captureDpi + "dpi");
    }

    private void processSingleFrame() {
        if (imageReader == null) return;
        Image image = imageReader.acquireLatestImage();
        if (image == null) return;

        Bitmap bmp = null;
        try {
            Image.Plane[] planes = image.getPlanes();
            ByteBuffer buffer = planes[0].getBuffer();
            int pixelStride = planes[0].getPixelStride();
            int rowStride = planes[0].getRowStride();
            int rowPadding = rowStride - pixelStride * captureWidth;

            bmp = Bitmap.createBitmap(
                    captureWidth + rowPadding / pixelStride,
                    captureHeight,
                    Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(buffer);
        } finally {
            image.close();
        }

        if (bmp == null) return;
        try {
            Rect boardRect = boardDetector.detect(bmp);
            if (boardRect == null) {
                lastBoardRect = null;
                setStatus("Đang tìm bàn cờ...", false);
                pushOverlay(null, lastRawScreen, Collections.<UciEngine.PvLine>emptyList());
                return;
            }
            lastBoardRect = new Rect(boardRect);

            boolean labelsVisible = prefs.isShowLabels();
            List<PieceClassifier.ActiveArrow> arrows = overlayView != null
                    ? overlayView.getActiveArrowGeometry()
                    : Collections.<PieceClassifier.ActiveArrow>emptyList();

            // Always recognize & save lastRawScreen copy so Labels toggle always works immediately
            char[][] raw = pieceRecognizer.recognizeScreenBoard(bmp, boardRect, labelsVisible, arrows);
            lastRawScreen = ChessRules.copyBoard(raw);

            // Always update overlay with raw labels even when exactCanonBoard == null
            pushOverlay(boardRect, lastRawScreen, lastPvLines);

            boolean playingBlack = prefs.isPlayingBlack();
            GameStateTracker.UpdateOutcome outcome = gameTracker.processFrame(
                    raw, playingBlack, engineBusy.get());

            if (outcome.statusText != null) {
                setStatus(outcome.statusText, outcome.isErrorState);
            }

            if (outcome.shouldAnalyze && outcome.fenToAnalyze != null) {
                triggerAnalysis(outcome.fenToAnalyze);
            }
        } finally {
            bmp.recycle();
        }
    }

    private void triggerAnalysis(final String fen) {
        if (!engineBusy.compareAndSet(false, true)) return;
        final int thinkMs = prefs.getThinkTimeMs();
        final int multiPv = prefs.getMultiPv();

        engineExecutor.execute(() -> {
            try {
                UciEngine.EvalResult res = engine.analyze(fen, thinkMs, multiPv);
                if (serviceStopping) return;

                if (res.ok && res.primary() != null) {
                    gameTracker.markAnalysisSuccess(fen);
                    lastPvLines = res.lines;
                    UciEngine.PvLine best = res.primary();
                    String msg = "SF19 • " + best.formatArrowLabel()
                            + " • " + best.formatScore()
                            + " • d" + res.maxDepth
                            + (res.fromCache ? " (cache)" : "");
                    setStatus(msg, false);
                    pushOverlay(lastBoardRect, lastRawScreen, lastPvLines);
                } else {
                    gameTracker.markAnalysisError();
                    String err = safeErr(res.errorMessage);
                    setStatus("Lỗi SF19: " + err, true);
                    AppLog.w(TAG, "Phân tích lỗi (cooldown 2.5s): " + err);
                }
            } finally {
                engineBusy.set(false);
            }
        });
    }

    private void pushOverlay(Rect rect, char[][] rawScreen, List<UciEngine.PvLine> lines) {
        if (overlayView == null) return;
        char[][] copy = (rawScreen == null) ? null : ChessRules.copyBoard(rawScreen);
        overlayView.updateState(
                rect,
                copy,
                prefs.isShowLabels(),
                prefs.isShowEvalBar(),
                prefs.isPlayingBlack(),
                !prefs.isPlayingBlack(),
                lines);
    }

    private void setStatus(String text, boolean isError) {
        if (text == null) return;
        if (text.equals(lastStatus) && isError == lastStatusIsError) return;
        lastStatus = text;
        lastStatusIsError = isError;
        if (pillView != null) {
            pillView.setStatus(text, isError);
        }
    }

    private static String safeErr(String s) {
        if (s == null || s.trim().isEmpty()) return "không xác định";
        String t = s.trim();
        return t.length() > 48 ? t.substring(0, 48) + "…" : t;
    }

    @Override
    public void onDestroy() {
        serviceStopping = true;
        isRunning = false;
        if (scanHandler != null) scanHandler.removeCallbacks(scanRunnable);
        if (scanThread != null) scanThread.quitSafely();
        if (engineExecutor != null) engineExecutor.shutdownNow();
        if (engine != null) engine.stopEngine();

        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }
        if (mediaProjection != null) {
            mediaProjection.unregisterCallback(projectionCallback);
            mediaProjection.stop();
            mediaProjection = null;
        }
        if (overlayView != null) {
            try { windowManager.removeView(overlayView); } catch (Throwable ignored) {}
            overlayView = null;
        }
        if (pillView != null) {
            try { windowManager.removeView(pillView); } catch (Throwable ignored) {}
            pillView = null;
        }
        AppLog.i(TAG, "ScreenCaptureService đã dừng");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
