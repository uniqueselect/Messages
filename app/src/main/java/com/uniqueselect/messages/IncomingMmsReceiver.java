package com.uniqueselect.messages;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.util.Log;

public class IncomingMmsReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION.equals(intent.getAction())) return;
        if (!context.getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(context))) return;
        Log.i("UniqueSelectMessages", "Received MMS push; MMS media is not supported by this SMS-only version.");
        MessageNotifications.show(context, "Multimedia message", "MMS media is not supported in this SMS-only app.", -1, true);
    }
}
