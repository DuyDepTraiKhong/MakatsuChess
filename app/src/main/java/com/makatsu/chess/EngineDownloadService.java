package com.makatsu.chess;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import java.io.File;

/**
 * Fallback service placeholder for ARMv7 devices.
 * On ARM64 builds with packaged nativeLibraryDir/libstockfish.so, immediately skips
 * any download and reports ready to avoid EACCES writes to nativeLibraryDir.
 */
public class EngineDownloadService extends Service {
    private static final String TAG = "EngineDL";
    public static final String ACTION_ENGINE_READY = "com.makatsu.chess.ACTION_ENGINE_READY";
    public static final String EXTRA_READY = "extra_ready";
    public static final String EXTRA_MESSAGE = "extra_message";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        File packaged = new File(getApplicationInfo().nativeLibraryDir, "libstockfish.so");
        Intent broadcast = new Intent(ACTION_ENGINE_READY);
        broadcast.setPackage(getPackageName());

        if (packaged.exists() && packaged.length() > 100_000L) {
            String msg = "Đã có libstockfish.so đóng gói sẵn (" + (packaged.length() / 1024)
                    + " KB), bỏ qua tải xuống.";
            AppLog.i(TAG, msg);
            broadcast.putExtra(EXTRA_READY, true);
            broadcast.putExtra(EXTRA_MESSAGE, msg);
        } else {
            String msg = "Chưa có libstockfish.so trong nativeLibraryDir (cần build ARM64 qua GitHub Actions).";
            AppLog.w(TAG, msg);
            broadcast.putExtra(EXTRA_READY, false);
            broadcast.putExtra(EXTRA_MESSAGE, msg);
        }

        sendBroadcast(broadcast);
        stopSelf(startId);
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
