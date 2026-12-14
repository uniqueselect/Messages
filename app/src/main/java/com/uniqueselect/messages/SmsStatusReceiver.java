package com.uniqueselect.messages;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.util.Log;

public class SmsStatusReceiver extends BroadcastReceiver {
    static final String ACTION_SMS_SENT = "com.uniqueselect.messages.SMS_SENT";
    static final String EXTRA_MESSAGE_URI = "message_uri";

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_SMS_SENT.equals(intent.getAction())) return;
        String uriText = intent.getStringExtra(EXTRA_MESSAGE_URI);
        if (uriText == null) return;
        boolean success = getResultCode() == Activity.RESULT_OK;
        ContentValues values = new ContentValues();
        values.put(Telephony.Sms.STATUS, success ? Telephony.Sms.STATUS_COMPLETE : Telephony.Sms.STATUS_FAILED);
        if (!success) values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED);
        try {
            context.getContentResolver().update(Uri.parse(uriText), values, null, null);
        } catch (Exception error) {
            Log.w("UniqueSelectMessages", "Could not update SMS delivery state", error);
        }
        if (!success) Log.w("UniqueSelectMessages", "Carrier did not accept the SMS; result code " + getResultCode());
    }
}
