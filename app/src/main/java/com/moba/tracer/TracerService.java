package com.moba.tracer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.core.app.RemoteInput;

import com.cgutman.adblib.AdbBase64;
import com.cgutman.adblib.AdbConnection;
import com.cgutman.adblib.AdbCrypto;
import com.cgutman.adblib.AdbStream;

import java.io.File;
import java.io.IOException;
import java.net.Socket;
import java.security.NoSuchAlgorithmException;

public class TracerService extends Service {
    private static final String TAG = "TracerService";
    private static final String CHANNEL_ID = "TracerChannel";
    private static final int NOTIFICATION_ID = 1;

    private WindowManager windowManager;
    private View overlayView;

    private AdbConnection adbConnection;
    private AdbCrypto adbCrypto;
    private AdbStream adbStream;

    // Load native library directly in Service (Target app would normally do this, but to fulfill JNI bindings required here)
    static {
        try {
            System.loadLibrary("tracer_engine");
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, "Native library not found. If running as standalone app, this is expected.");
        }
    }

    public native void setPairingCode(String code);
    public native void startUniversalScan();
    public native void stopAndSaveScan();

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForeground(NOTIFICATION_ID, buildInitialNotification());
        showOverlay();
        setupAdbCrypto();
    }

    private void setupAdbCrypto() {
        try {
            AdbBase64 base64 = new AdbBase64() {
                @Override
                public String encodeToString(byte[] data) {
                    return Base64.encodeToString(data, Base64.NO_WRAP);
                }
            };
            adbCrypto = AdbCrypto.generateAdbKeyPair(base64);
        } catch (NoSuchAlgorithmException e) {
            Log.e(TAG, "Failed to generate ADB Crypto", e);
        }
    }

    private void connectAdb(String pairingCode) {
        new Thread(() -> {
            try {
                // Localhost ADB connection (default port is usually 5555, but wireless debugging uses dynamic ports)
                // For simplicity assuming port 5555 or user needs to input port + code
                // This is a simplified example of using adblib
                Socket socket = new Socket("127.0.0.1", 5555);
                adbConnection = AdbConnection.create(socket, adbCrypto);
                adbConnection.connect();
                Log.i(TAG, "ADB Connected successfully");

                // We can open streams and run commands here if needed
                adbStream = adbConnection.open("shell:");

            } catch (IOException | InterruptedException e) {
                Log.e(TAG, "ADB Connection failed", e);
            }
        }).start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("PAIRING_CODE")) {
            String code = intent.getStringExtra("PAIRING_CODE");
            Log.i(TAG, "Received pairing code: " + code);

            // JNI Call
            try {
                setPairingCode(code);
            } catch (UnsatisfiedLinkError e) {
                Log.e(TAG, "JNI method missing.");
            }

            // Connect ADB
            connectAdb(code);

            // Update Notification
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            Notification updatedNotification = new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setContentTitle("Tracer Active")
                    .setContentText("SESSION ACTIVE - Code: " + code)
                    .setSmallIcon(R.drawable.ic_stat_name)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .build();
            nm.notify(NOTIFICATION_ID, updatedNotification);
        }
        return START_NOT_STICKY;
    }

    private Notification buildInitialNotification() {
        RemoteInput remoteInput = new RemoteInput.Builder("pairing_code_key")
                .setLabel("Enter 6-digit Handshake Code")
                .build();

        Intent replyIntent = new Intent(this, PairingReceiver.class);
        int pendingFlags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent replyPendingIntent = PendingIntent.getBroadcast(
                this, 0, replyIntent, pendingFlags);

        NotificationCompat.Action replyAction = new NotificationCompat.Action.Builder(
                R.drawable.ic_stat_name, "Input Code", replyPendingIntent)
                .addRemoteInput(remoteInput)
                .build();

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Tracer Diagnostics")
                .setContentText("Waiting for ADB Pairing Code")
                .setSmallIcon(R.drawable.ic_stat_name)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .addAction(replyAction)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Tracer Service Channel",
                    NotificationManager.IMPORTANCE_HIGH
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void showOverlay() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        LayoutInflater inflater = (LayoutInflater) getSystemService(LAYOUT_INFLATER_SERVICE);
        overlayView = inflater.inflate(R.layout.layout_overlay, null);

        int layoutFlag;
        if (Build.VERSION.SDK_INT >= 26) {
            layoutFlag = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        } else {
            layoutFlag = WindowManager.LayoutParams.TYPE_PHONE;
        }

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
        );

        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 0;
        params.y = 100;

        windowManager.addView(overlayView, params);

        Button btnInitiate = overlayView.findViewById(R.id.btnInitiate);
        Button btnFinalize = overlayView.findViewById(R.id.btnFinalize);

        btnInitiate.setOnClickListener(v -> {
            Toast.makeText(this, "Scan Initiated", Toast.LENGTH_SHORT).show();
            try {
                startUniversalScan();
            } catch (UnsatisfiedLinkError e) {
                Log.e(TAG, "JNI method missing.");
            }
        });

        btnFinalize.setOnClickListener(v -> {
            Toast.makeText(this, "Log Saved & Finished", Toast.LENGTH_SHORT).show();
            try {
                stopAndSaveScan();
            } catch (UnsatisfiedLinkError e) {
                Log.e(TAG, "JNI method missing.");
            }
            if (adbConnection != null) {
                try {
                    adbConnection.close();
                } catch (IOException e) {
                    Log.e(TAG, "Error closing ADB connection", e);
                }
            }
            stopSelf();
        });
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (windowManager != null && overlayView != null) {
            windowManager.removeView(overlayView);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
