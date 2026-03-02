package com.moba.tracer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import androidx.core.app.RemoteInput;

public class PairingReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Bundle remoteInput = RemoteInput.getResultsFromIntent(intent);
        if (remoteInput != null) {
            CharSequence codeSequence = remoteInput.getCharSequence("pairing_code_key");
            if (codeSequence != null) {
                String code = codeSequence.toString();
                Intent serviceIntent = new Intent(context, TracerService.class);
                serviceIntent.putExtra("PAIRING_CODE", code);
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(serviceIntent);
                } else {
                    context.startService(serviceIntent);
                }
            }
        }
    }
}
