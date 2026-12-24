package com.aegis.rpg;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;

public class AegisFirebaseMessagingService extends FirebaseMessagingService {

    public static final String PREFS_FCM = "aegis_fcm_prefs";
    public static final String KEY_FCM_TOKEN = "fcm_token";
    public static final String TOPIC_ALL_PLAYERS = "all_players";
    public static final String TOPIC_UPDATES = "updates";

    public static void initPush(Context context) {
        try {
            AegisUpdateCheckReceiver.ensureUpdateChannel(context);
            FirebaseMessaging fm = FirebaseMessaging.getInstance();
            fm.subscribeToTopic(TOPIC_ALL_PLAYERS);
            fm.subscribeToTopic(TOPIC_UPDATES);
            fm.getToken().addOnCompleteListener(task -> {
                if (task.isSuccessful() && task.getResult() != null && !task.getResult().isEmpty()) {
                    saveToken(context, task.getResult());
                    MainActivity.notifyFcmTokenReady();
                }
            });
        } catch (Exception ignored) {
        }
    }

    public static String getSavedToken(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_FCM, Context.MODE_PRIVATE);
        return prefs.getString(KEY_FCM_TOKEN, "");
    }

    private static void saveToken(Context context, String token) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_FCM, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_FCM_TOKEN, token).apply();
    }

    @Override
    public void onNewToken(@NonNull String token) {
        super.onNewToken(token);
        saveToken(getApplicationContext(), token);
        try {
            FirebaseMessaging.getInstance().subscribeToTopic(TOPIC_ALL_PLAYERS);
            FirebaseMessaging.getInstance().subscribeToTopic(TOPIC_UPDATES);
        } catch (Exception ignored) {
        }
        MainActivity.notifyFcmTokenReady();
    }

    @Override
    public void onMessageReceived(@NonNull RemoteMessage remoteMessage) {
        super.onMessageReceived(remoteMessage);
        String title = "Aegis System";
        String body = "";
        String targetTab = "tree";
        String owlMood = "celebrate";

        if (remoteMessage.getNotification() != null) {
            if (remoteMessage.getNotification().getTitle() != null) {
                title = remoteMessage.getNotification().getTitle();
            }
            if (remoteMessage.getNotification().getBody() != null) {
                body = remoteMessage.getNotification().getBody();
            }
        }

        Map<String, String> data = remoteMessage.getData();
        if (data != null && !data.isEmpty()) {
            if (data.containsKey("title") && data.get("title") != null && !data.get("title").isEmpty()) {
                title = data.get("title");
            }
            if (data.containsKey("body") && data.get("body") != null && !data.get("body").isEmpty()) {
                body = data.get("body");
            }
            if (data.containsKey("targetTab") && data.get("targetTab") != null) {
                targetTab = data.get("targetTab");
            } else if (data.containsKey("open_tab") && data.get("open_tab") != null) {
                targetTab = data.get("open_tab");
            }
            if (data.containsKey("owlMood") && data.get("owlMood") != null) {
                owlMood = data.get("owlMood");
            }
        }

        if (body == null || body.trim().isEmpty()) {
            body = "Abra o Aegis System para conferir as novidades!";
        }

        showPushNotification(getApplicationContext(), title, body, targetTab, owlMood);
    }

    private static void showPushNotification(Context context, String title, String body, String targetTab, String owlMood) {
        AegisUpdateCheckReceiver.ensureUpdateChannel(context);

        Intent intent = new Intent(context, MainActivity.class);
        intent.putExtra("open_tab", targetTab != null ? targetTab : "tree");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int notifId = (int) (System.currentTimeMillis() & 0x7fffffff);
        PendingIntent pi = PendingIntent.getActivity(
                context,
                notifId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, AegisUpdateCheckReceiver.CHANNEL_UPDATES)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi);

        try {
            int owlRes = AegisReminderReceiver.resolveOwlDrawable(owlMood);
            Bitmap bmp = BitmapFactory.decodeResource(context.getResources(), owlRes);
            if (bmp != null) builder.setLargeIcon(bmp);
        } catch (Exception ignored) {
        }

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(notifId, builder.build());
            } catch (SecurityException ignored) {
            }
        }
    }
}
