package com.google.android.gms.gcm;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

/** The service of Google Play services' that keeps the connection cloud messages come over, by its own name: says that it was started. */
public class GcmService extends Service {
    @Override public int onStartCommand(Intent intent, int flags, int id) {
        Log.i("GmsOwnTest", "messages' service started, for " + (intent == null ? null : intent.getAction()));
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
