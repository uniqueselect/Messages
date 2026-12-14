package com.uniqueselect.messages;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Telephony;
import android.provider.Settings;
import android.telephony.SmsManager;
import android.telephony.PhoneNumberUtils;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.util.Log;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {
    private static final String TAG = "UniqueSelectMessages";
    static final String PREFS = "messages_settings";
    private static final String PREF_THEME = "theme_color";
    static final String PREF_SELECTED_SUBSCRIPTION_ID = "selected_subscription_id";
    private static final int REQUEST_SMS_ROLE = 5101;
    private static final int REQUEST_SMS_PERMS = 5102;
    private static final int REQUEST_NOTIFICATIONS = 5103;
    private static final int REQUEST_PHONE_STATE = 5104;
    private static final String DEFAULT_THEME = "#FFB76B";

    private WebView webView;
    private boolean pageReady;
    private String pendingRecipient = "";
    private long pendingThreadId = -1;
    private final MessagesBridge bridge = new MessagesBridge();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setBars(DEFAULT_THEME);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.rgb(13, 16, 23)));
        webView = new WebView(this);
        webView.setBackgroundColor(Color.rgb(13, 16, 23));
        setContentView(webView);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setDatabaseEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        webView.addJavascriptInterface(bridge, "AndroidMessages");
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                pageReady = true;
                String initialTheme = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_THEME, DEFAULT_THEME);
                String script = "if(window.nativeReady) nativeReady(" + JSONObject.quote(initialTheme) + ");";
                if (!pendingRecipient.isEmpty()) {
                    script += "if(window.setExternalRecipient) setExternalRecipient(" + JSONObject.quote(pendingRecipient) + ");";
                    pendingRecipient = "";
                }
                if (pendingThreadId >= 0) {
                    script += "if(window.openThread) openThread(" + pendingThreadId + ", '');";
                    pendingThreadId = -1;
                }
                webView.evaluateJavascript(script, null);
            }
        });
        webView.loadUrl("file:///android_asset/webroot/index.html");
        handleComposeIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleComposeIntent(intent);
    }

    private void handleComposeIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        Uri data = intent.getData();
        String scheme = data.getScheme();
        if ("unique-messages".equals(scheme) && "thread".equals(data.getHost())) {
            try {
                long threadId = Long.parseLong(data.getLastPathSegment());
                if (pageReady) webView.evaluateJavascript("if(window.openThread) openThread(" + threadId + ", '');", null);
                else pendingThreadId = threadId;
            } catch (Exception ignored) {}
            return;
        }
        if (scheme == null || !(scheme.equals("sms") || scheme.equals("smsto") || scheme.equals("mms") || scheme.equals("mmsto"))) return;
        String recipient = data.getSchemeSpecificPart();
        if (recipient == null) return;
        int query = recipient.indexOf('?');
        if (query >= 0) recipient = recipient.substring(0, query);
        pendingRecipient = recipient;
        if (pageReady) {
            webView.evaluateJavascript("if(window.setExternalRecipient) setExternalRecipient(" + JSONObject.quote(recipient) + ");", null);
            pendingRecipient = "";
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (pageReady) webView.evaluateJavascript("if(window.refreshDashboard) refreshDashboard(); if(window.refreshSimSelectors) refreshSimSelectors();", null);
        maybeRequestNotifications();
    }

    @Override protected void onDestroy() {
        if (webView != null) {
            webView.removeJavascriptInterface("AndroidMessages");
            webView.destroy();
        }
        super.onDestroy();
    }

    private void setBars(String color) {
        try {
            int parsed = Color.parseColor(color);
            Window window = getWindow();
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            if (Build.VERSION.SDK_INT >= 21) {
                window.setStatusBarColor(parsed);
                window.setNavigationBarColor(Color.rgb(13, 16, 23));
            }
        } catch (Exception ignored) {}
    }

    private boolean isDefaultSmsApp() {
        return getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(this));
    }

    private boolean hasSmsPermissions() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasPhoneStatePermission() {
        return Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    }

    private String subscriptionsJson() {
        JSONObject result = new JSONObject();
        JSONArray sims = new JSONArray();
        boolean supported = Build.VERSION.SDK_INT >= 22;
        try {
            result.put("apiLevel", Build.VERSION.SDK_INT);
            result.put("supported", supported);
            result.put("needsPermission", supported && !hasPhoneStatePermission());
            result.put("sims", sims);
            if (!supported || !hasPhoneStatePermission()) return result.toString();
            SubscriptionManager manager = SubscriptionManager.from(this);
            List<SubscriptionInfo> active = manager.getActiveSubscriptionInfoList();
            if (active == null || active.isEmpty()) return result.toString();
            Collections.sort(active, new Comparator<SubscriptionInfo>() {
                @Override public int compare(SubscriptionInfo first, SubscriptionInfo second) {
                    int firstSlot = first.getSimSlotIndex() < 0 ? Integer.MAX_VALUE : first.getSimSlotIndex();
                    int secondSlot = second.getSimSlotIndex() < 0 ? Integer.MAX_VALUE : second.getSimSlotIndex();
                    return firstSlot < secondSlot ? -1 : (firstSlot == secondSlot ? 0 : 1);
                }
            });
            Set<Integer> usedSlots = new HashSet<>();
            for (SubscriptionInfo info : active) {
                int slot = info.getSimSlotIndex();
                if (slot < 0 || usedSlots.contains(slot)) {
                    slot = 0;
                    while (usedSlots.contains(slot)) slot++;
                }
                usedSlots.add(slot);
                CharSequence carrier = info.getCarrierName();
                JSONObject sim = new JSONObject();
                sim.put("subId", info.getSubscriptionId());
                sim.put("slot", slot);
                sim.put("label", "SIM " + (slot + 1));
                sim.put("carrier", carrier == null ? "" : carrier.toString());
                sims.put(sim);
            }
        } catch (Exception error) {
            Log.w(TAG, "Could not read active SIM subscriptions", error);
            try {
                if (error instanceof UnsupportedOperationException) result.put("supported", false);
                result.put("needsPermission", Build.VERSION.SDK_INT >= 23 && !hasPhoneStatePermission());
            }
            catch (JSONException ignored) {}
        }
        return result.toString();
    }

    private boolean isActiveSubscription(int subscriptionId) {
        if (Build.VERSION.SDK_INT < 22 || !hasPhoneStatePermission()) return false;
        try {
            List<SubscriptionInfo> active = SubscriptionManager.from(this).getActiveSubscriptionInfoList();
            if (active == null) return false;
            for (SubscriptionInfo info : active) {
                if (info.getSubscriptionId() == subscriptionId) return true;
            }
        } catch (Exception error) {
            Log.w(TAG, "Could not validate selected SIM", error);
        }
        return false;
    }

    private SmsManager smsManagerForSubscription(int subscriptionId) {
        if (subscriptionId < 0) throw new IllegalArgumentException("Choose an active SIM before sending.");
        if (Build.VERSION.SDK_INT < 22) throw new IllegalArgumentException("SIM selection is not supported on this Android version.");
        if (Build.VERSION.SDK_INT >= 31) {
            SmsManager base = getSystemService(SmsManager.class);
            if (base == null) throw new IllegalStateException("SMS service is unavailable.");
            return base.createForSubscriptionId(subscriptionId);
        }
        return SmsManager.getSmsManagerForSubscriptionId(subscriptionId);
    }

    private void requestPhoneStatePermission() {
        if (Build.VERSION.SDK_INT >= 23 && !hasPhoneStatePermission()) {
            requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE}, REQUEST_PHONE_STATE);
        }
    }

    private boolean requireDefaultAndPermissions() {
        if (!isDefaultSmsApp()) {
            Toast.makeText(this, "Set Messages as your default SMS app first.", Toast.LENGTH_LONG).show();
            requestSmsRole();
            return false;
        }
        if (!hasSmsPermissions()) {
            if (Build.VERSION.SDK_INT >= 23) {
                requestPermissions(new String[]{Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS}, REQUEST_SMS_PERMS);
            }
            return false;
        }
        return true;
    }

    private void requestSmsRole() {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                RoleManager roleManager = (RoleManager) getSystemService(Context.ROLE_SERVICE);
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_SMS)) {
                    startActivityForResult(roleManager.createRequestRoleIntent(RoleManager.ROLE_SMS), REQUEST_SMS_ROLE);
                } else {
                    Toast.makeText(this, "SMS role is not available on this device.", Toast.LENGTH_LONG).show();
                }
            } else {
                Intent change = new Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT);
                change.putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, getPackageName());
                startActivityForResult(change, REQUEST_SMS_ROLE);
            }
        } catch (Exception error) {
            Toast.makeText(this, "Open Settings to choose Messages as the default SMS app.", Toast.LENGTH_LONG).show();
        }
    }

    private void manageDefaultSmsApp() {
        if (!isDefaultSmsApp()) {
            requestSmsRole();
            return;
        }
        Intent settingsIntent;
        if (Build.VERSION.SDK_INT >= 24) {
            settingsIntent = new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS);
        } else {
            settingsIntent = new Intent(Settings.ACTION_SETTINGS);
            Toast.makeText(this, "Open Apps, then select the SMS app setting.", Toast.LENGTH_LONG).show();
        }
        try {
            startActivityForResult(settingsIntent, REQUEST_SMS_ROLE);
        } catch (Exception error) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
                Toast.makeText(this, "Choose Messages from Settings > Apps > Default apps > SMS app.", Toast.LENGTH_LONG).show();
            } catch (Exception ignored) {
                Toast.makeText(this, "Open Settings > Apps > Default apps > SMS app to change it.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void maybeRequestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && isDefaultSmsApp()
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !getPreferences(MODE_PRIVATE).getBoolean("notification_prompted", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("notification_prompted", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (pageReady) webView.evaluateJavascript("if(window.refreshDashboard) refreshDashboard(); if(window.refreshSimSelectors) refreshSimSelectors();", null);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_SMS_ROLE && isDefaultSmsApp() && Build.VERSION.SDK_INT >= 23 && !hasSmsPermissions()) {
            requestPermissions(new String[]{Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS}, REQUEST_SMS_PERMS);
        }
        if (pageReady) webView.evaluateJavascript("if(window.refreshDashboard) refreshDashboard(); if(window.refreshSimSelectors) refreshSimSelectors();", null);
    }

    private String snapshotJson() {
        JSONObject snapshot = new JSONObject();
        JSONArray conversations = new JSONArray();
        int unreadTotal = 0;
        try {
            snapshot.put("isDefault", isDefaultSmsApp());
            if (isDefaultSmsApp() && hasSmsPermissions()) {
                LinkedHashMap<Long, JSONObject> latestByThread = new LinkedHashMap<>();
                Uri uri = Telephony.Sms.CONTENT_URI;
                String[] columns = {Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
                        Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ};
                try (Cursor cursor = getContentResolver().query(uri, columns, null, null, Telephony.Sms.DATE + " DESC LIMIT 200")) {
                    if (cursor != null) {
                        int threadCol = cursor.getColumnIndex(Telephony.Sms.THREAD_ID);
                        int addressCol = cursor.getColumnIndex(Telephony.Sms.ADDRESS);
                        int bodyCol = cursor.getColumnIndex(Telephony.Sms.BODY);
                        int dateCol = cursor.getColumnIndex(Telephony.Sms.DATE);
                        int typeCol = cursor.getColumnIndex(Telephony.Sms.TYPE);
                        int readCol = cursor.getColumnIndex(Telephony.Sms.READ);
                        while (cursor.moveToNext()) {
                            long threadId = cursor.getLong(threadCol);
                            String address = cursor.getString(addressCol);
                            String body = cursor.getString(bodyCol);
                            long date = cursor.getLong(dateCol);
                            int type = cursor.getInt(typeCol);
                            boolean read = cursor.getInt(readCol) != 0;
                            JSONObject item = latestByThread.get(threadId);
                            if (item == null) {
                                item = new JSONObject();
                                item.put("threadId", threadId);
                                item.put("address", address == null ? "Unknown sender" : address);
                                item.put("body", body == null ? "" : body);
                                item.put("date", date);
                                item.put("type", type);
                                item.put("unread", 0);
                                latestByThread.put(threadId, item);
                            }
                            if (!read && (type == Telephony.Sms.MESSAGE_TYPE_INBOX || type == Telephony.Sms.MESSAGE_TYPE_ALL)) {
                                item.put("unread", item.optInt("unread") + 1);
                                unreadTotal++;
                            }
                        }
                    }
                }
                for (JSONObject item : latestByThread.values()) conversations.put(item);
            }
            snapshot.put("unread", unreadTotal);
            snapshot.put("conversations", conversations);
            snapshot.put("permissions", isDefaultSmsApp() && hasSmsPermissions());
        } catch (Exception error) {
            Log.w(TAG, "Could not read SMS provider", error);
            try {
                snapshot.put("unread", unreadTotal);
                snapshot.put("conversations", conversations);
                snapshot.put("permissions", false);
            } catch (JSONException ignored) {}
        }
        return snapshot.toString();
    }

    private String messagesJson(long threadId) {
        JSONArray messages = new JSONArray();
        if (!requireDefaultAndPermissions()) return messages.toString();
        String[] columns = {Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
                Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.STATUS};
        try (Cursor cursor = getContentResolver().query(Telephony.Sms.CONTENT_URI, columns,
                Telephony.Sms.THREAD_ID + "=?", new String[]{String.valueOf(threadId)}, Telephony.Sms.DATE + " DESC LIMIT 300")) {
            if (cursor != null) {
                int idCol = cursor.getColumnIndex(Telephony.Sms._ID);
                int addressCol = cursor.getColumnIndex(Telephony.Sms.ADDRESS);
                int bodyCol = cursor.getColumnIndex(Telephony.Sms.BODY);
                int dateCol = cursor.getColumnIndex(Telephony.Sms.DATE);
                int typeCol = cursor.getColumnIndex(Telephony.Sms.TYPE);
                int statusCol = cursor.getColumnIndex(Telephony.Sms.STATUS);
                while (cursor.moveToNext()) {
                    JSONObject item = new JSONObject();
                    item.put("id", cursor.getLong(idCol));
                    item.put("address", cursor.getString(addressCol));
                    item.put("body", cursor.getString(bodyCol));
                    item.put("date", cursor.getLong(dateCol));
                    item.put("type", cursor.getInt(typeCol));
                    item.put("status", cursor.getInt(statusCol));
                    messages.put(item);
                }
            }
        } catch (Exception error) {
            Log.w(TAG, "Could not read conversation", error);
        }
        JSONArray chronological = new JSONArray();
        for (int i = messages.length() - 1; i >= 0; i--) chronological.put(messages.opt(i));
        return chronological.toString();
    }

    private void markRead(long threadId) {
        if (!isDefaultSmsApp()) return;
        try {
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(Telephony.Sms.READ, 1);
            getContentResolver().update(Telephony.Sms.CONTENT_URI, values,
                    Telephony.Sms.THREAD_ID + "=?", new String[]{String.valueOf(threadId)});
        } catch (Exception error) {
            Log.w(TAG, "Could not mark conversation read", error);
        }
    }

    private boolean sendSms(String address, String body, int subscriptionId) {
        if (!isDefaultSmsApp()) {
            runOnUiThread(() -> {
                Toast.makeText(this, "Set Messages as your default SMS app first.", Toast.LENGTH_LONG).show();
                requestSmsRole();
            });
            return false;
        }
        if (!hasSmsPermissions()) {
            runOnUiThread(() -> requestPermissions(new String[]{Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS}, REQUEST_SMS_PERMS));
            return false;
        }
        if (subscriptionId < 0) {
            Toast.makeText(this, "Choose SIM 1, SIM 2, or another active SIM before sending.", Toast.LENGTH_LONG).show();
            return false;
        }
        if (Build.VERSION.SDK_INT < 22) {
            Toast.makeText(this, "SIM selection requires Android 5.1 or newer.", Toast.LENGTH_LONG).show();
            return false;
        }
        if (!hasPhoneStatePermission()) {
            runOnUiThread(() -> requestPhoneStatePermission());
            Toast.makeText(this, "Allow Phone permission to send from the selected SIM.", Toast.LENGTH_LONG).show();
            return false;
        }
        if (!isActiveSubscription(subscriptionId)) {
            Toast.makeText(this, "That SIM is no longer active. Choose an active SIM.", Toast.LENGTH_LONG).show();
            return false;
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt(PREF_SELECTED_SUBSCRIPTION_ID, subscriptionId).apply();
        String recipient = address == null ? "" : address.trim();
        String text = body == null ? "" : body.trim();
        if (recipient.isEmpty() || !PhoneNumberUtils.isGlobalPhoneNumber(recipient)) {
            Toast.makeText(this, "Enter a valid phone number.", Toast.LENGTH_SHORT).show();
            return false;
        }
        if (text.isEmpty()) {
            Toast.makeText(this, "Type a message first.", Toast.LENGTH_SHORT).show();
            return false;
        }
        Uri sentUri = null;
        try {
            Set<String> recipients = new HashSet<>();
            recipients.add(recipient);
            long threadId = Telephony.Threads.getOrCreateThreadId(this, recipients);
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(Telephony.Sms.ADDRESS, recipient);
            values.put(Telephony.Sms.BODY, text);
            values.put(Telephony.Sms.DATE, System.currentTimeMillis());
            values.put(Telephony.Sms.DATE_SENT, System.currentTimeMillis());
            values.put(Telephony.Sms.READ, 1);
            values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT);
            values.put(Telephony.Sms.THREAD_ID, threadId);
            values.put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_PENDING);
            sentUri = getContentResolver().insert(Telephony.Sms.Sent.CONTENT_URI, values);
            if (sentUri == null) throw new IllegalStateException("Could not save message");

            SmsManager smsManager = smsManagerForSubscription(subscriptionId);
            ArrayList<String> parts = smsManager.divideMessage(text);
            ArrayList<android.app.PendingIntent> sentIntents = new ArrayList<>();
            for (int i = 0; i < parts.size(); i++) {
                Intent callback = new Intent(this, SmsStatusReceiver.class);
                callback.setAction(SmsStatusReceiver.ACTION_SMS_SENT);
                callback.setData(Uri.parse("unique-messages://sent/" + sentUri.getLastPathSegment() + "/" + i));
                callback.putExtra(SmsStatusReceiver.EXTRA_MESSAGE_URI, sentUri.toString());
                int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 23) flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
                sentIntents.add(android.app.PendingIntent.getBroadcast(this, (int) (System.currentTimeMillis() + i), callback, flags));
            }
            smsManager.sendMultipartTextMessage(recipient, null, parts, sentIntents, null);
            return true;
        } catch (Exception error) {
            Log.e(TAG, "SMS send failed", error);
            if (sentUri != null) {
                try {
                    android.content.ContentValues failed = new android.content.ContentValues();
                    failed.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED);
                    failed.put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_FAILED);
                    getContentResolver().update(sentUri, failed, null, null);
                } catch (Exception ignored) {}
            }
            Toast.makeText(this, "Could not send using the selected SIM. Check SIM service and permissions.", Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private final class MessagesBridge {
        @JavascriptInterface public String getSnapshot() { return snapshotJson(); }
        @JavascriptInterface public String syncMessages() { return snapshotJson(); }
        @JavascriptInterface public String getSubscriptions() { return subscriptionsJson(); }
        @JavascriptInterface public int getSelectedSubscriptionId() {
            return getSharedPreferences(PREFS, MODE_PRIVATE).getInt(PREF_SELECTED_SUBSCRIPTION_ID, -1);
        }
        @JavascriptInterface public void saveSelectedSubscriptionId(int subscriptionId) {
            int selected = subscriptionId >= 0 && isActiveSubscription(subscriptionId) ? subscriptionId : -1;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putInt(PREF_SELECTED_SUBSCRIPTION_ID, selected).apply();
        }
        @JavascriptInterface public String getMessages(long threadId) { return messagesJson(threadId); }
        @JavascriptInterface public boolean isDefaultSmsApp() { return MainActivity.this.isDefaultSmsApp(); }
        @JavascriptInterface public boolean hasSmsPermissions() { return MainActivity.this.hasSmsPermissions(); }
        @JavascriptInterface public void requestDefaultSmsApp() { runOnUiThread(() -> MainActivity.this.manageDefaultSmsApp()); }
        @JavascriptInterface public void requestSmsPermissions() { runOnUiThread(() -> MainActivity.this.requireDefaultAndPermissions()); }
        @JavascriptInterface public void requestPhoneStatePermission() { runOnUiThread(() -> MainActivity.this.requestPhoneStatePermission()); }
        @JavascriptInterface public void markRead(long threadId) { MainActivity.this.markRead(threadId); }
        @JavascriptInterface public boolean sendSms(String address, String body, int subscriptionId) {
            return MainActivity.this.sendSms(address, body, subscriptionId);
        }
        @JavascriptInterface public String getThemeColor() {
            return getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_THEME, DEFAULT_THEME);
        }
        @JavascriptInterface public void saveThemeColor(String color) {
            if (color == null || !color.matches("#[0-9a-fA-F]{6}")) return;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_THEME, color.toUpperCase()).apply();
            runOnUiThread(() -> setBars(color));
        }
        @JavascriptInterface public void copyText(String text) {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Messages", text));
        }
        @JavascriptInterface public void openRepository() {
            runOnUiThread(() -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/uniqueselect/Messages/"))); }
                catch (Exception ignored) { Toast.makeText(MainActivity.this, "No browser is available.", Toast.LENGTH_SHORT).show(); }
            });
        }
    }
}
