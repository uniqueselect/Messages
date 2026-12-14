package com.uniqueselect.messages;

import android.app.IntentService;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.Manifest;
import android.net.Uri;
import android.os.Build;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class RespondViaMessageService extends IntentService {
    public RespondViaMessageService() { super("MessagesRespondViaMessage"); }

    @Override protected void onHandleIntent(Intent intent) {
        if (intent == null || !getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(this))) return;
        Uri data = intent.getData();
        if (data == null) return;
        String address = data.getSchemeSpecificPart();
        if (address == null) return;
        int query = address.indexOf('?');
        if (query >= 0) address = address.substring(0, query);
        String body = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (body == null || body.trim().isEmpty()) return;
        int subscriptionId = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
                .getInt(MainActivity.PREF_SELECTED_SUBSCRIPTION_ID, -1);
        if (subscriptionId < 0 || Build.VERSION.SDK_INT < 22) {
            Log.w("UniqueSelectMessages", "Respond-via-message requires an explicitly selected active SIM");
            return;
        }
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            Log.w("UniqueSelectMessages", "Respond-via-message cannot validate SIM without Phone permission");
            return;
        }
        try {
            boolean active = false;
            List<SubscriptionInfo> subscriptions = SubscriptionManager.from(this).getActiveSubscriptionInfoList();
            if (subscriptions != null) {
                for (SubscriptionInfo info : subscriptions) {
                    if (info.getSubscriptionId() == subscriptionId) active = true;
                }
            }
            if (!active) {
                Log.w("UniqueSelectMessages", "The previously selected SIM is no longer active");
                return;
            }
        } catch (Exception error) {
            Log.e("UniqueSelectMessages", "Could not validate selected SIM", error);
            return;
        }
        Uri sentUri = null;
        try {
            Set<String> recipients = new HashSet<>();
            recipients.add(address);
            long threadId = Telephony.Threads.getOrCreateThreadId(this, recipients);
            ContentValues values = new ContentValues();
            values.put(Telephony.Sms.ADDRESS, address);
            values.put(Telephony.Sms.BODY, body);
            values.put(Telephony.Sms.DATE, System.currentTimeMillis());
            values.put(Telephony.Sms.DATE_SENT, System.currentTimeMillis());
            values.put(Telephony.Sms.READ, 1);
            values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT);
            values.put(Telephony.Sms.THREAD_ID, threadId);
            values.put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_PENDING);
            sentUri = getContentResolver().insert(Telephony.Sms.Sent.CONTENT_URI, values);
            if (sentUri == null) return;
            SmsManager smsManager;
            if (Build.VERSION.SDK_INT >= 31) {
                smsManager = getSystemService(SmsManager.class).createForSubscriptionId(subscriptionId);
            } else {
                smsManager = SmsManager.getSmsManagerForSubscriptionId(subscriptionId);
            }
            ArrayList<String> parts = smsManager.divideMessage(body);
            ArrayList<PendingIntent> callbacks = new ArrayList<>();
            for (int i = 0; i < parts.size(); i++) {
                Intent callback = new Intent(this, SmsStatusReceiver.class);
                callback.setAction(SmsStatusReceiver.ACTION_SMS_SENT);
                callback.setData(Uri.parse("unique-messages://respond/" + sentUri.getLastPathSegment() + "/" + i));
                callback.putExtra(SmsStatusReceiver.EXTRA_MESSAGE_URI, sentUri.toString());
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
                callbacks.add(PendingIntent.getBroadcast(this, (int) (System.currentTimeMillis() + i), callback, flags));
            }
            smsManager.sendMultipartTextMessage(address, null, parts, callbacks, null);
        } catch (Exception error) {
            Log.e("UniqueSelectMessages", "Respond-via-message failed", error);
            if (sentUri != null) {
                try {
                    ContentValues failed = new ContentValues();
                    failed.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED);
                    failed.put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_FAILED);
                    getContentResolver().update(sentUri, failed, null, null);
                } catch (Exception ignored) {}
            }
        }
    }
}
