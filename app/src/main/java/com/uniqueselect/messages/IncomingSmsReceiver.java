package com.uniqueselect.messages;

import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.util.Log;

import java.util.HashSet;
import java.util.Set;

public class IncomingSmsReceiver extends BroadcastReceiver {
    private static final String TAG = "UniqueSelectMessages";

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(intent.getAction())) return;
        if (!context.getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(context))) return;
        try {
            SmsMessage[] segments = Telephony.Sms.Intents.getMessagesFromIntent(intent);
            if (segments == null || segments.length == 0) return;
            String address = segments[0].getOriginatingAddress();
            StringBuilder body = new StringBuilder();
            long timestamp = segments[0].getTimestampMillis();
            for (SmsMessage segment : segments) if (segment != null && segment.getMessageBody() != null) body.append(segment.getMessageBody());
            if (address == null || body.length() == 0) return;
            Set<String> recipients = new HashSet<>();
            recipients.add(address);
            long threadId = Telephony.Threads.getOrCreateThreadId(context, recipients);
            ContentValues values = new ContentValues();
            values.put(Telephony.Sms.ADDRESS, address);
            values.put(Telephony.Sms.BODY, body.toString());
            values.put(Telephony.Sms.DATE, timestamp);
            values.put(Telephony.Sms.READ, 0);
            values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX);
            values.put(Telephony.Sms.THREAD_ID, threadId);
            Uri inserted = context.getContentResolver().insert(Telephony.Sms.Inbox.CONTENT_URI, values);
            if (inserted != null) MessageNotifications.show(context, address, body.toString(), threadId, false);
        } catch (Exception error) {
            Log.e(TAG, "Could not store received SMS", error);
        }
    }
}
