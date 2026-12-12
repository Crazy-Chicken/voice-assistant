package com.opencode.voice;

import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Constructor;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@RunWith(AndroidJUnit4.class)
public class PermissionNotificationTest {
    @Test
    public void backgroundPermissionRequestPostsNotificationAndResolves() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        Assume.assumeTrue(NotificationManagerCompat.from(context).areNotificationsEnabled());
        if (Build.VERSION.SDK_INT >= 33) {
            Assume.assumeTrue(ContextCompat.checkSelfPermission(context,
                    Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED);
        }

        Constructor<PermissionManager.Request> constructor =
                PermissionManager.Request.class.getDeclaredConstructor(
                        String.class, String.class, String.class, String.class,
                        String.class, String.class, JSONObject.class);
        constructor.setAccessible(true);
        PermissionManager.Request request = constructor.newInstance(
                "device_open_app", PermissionManager.RISK_CONFIRM,
                "Открытие приложения", "Проверка фонового разрешения",
                "device.open", "com.test", new JSONObject());

        AtomicBoolean resolved = new AtomicBoolean(false);
        CountDownLatch latch = new CountDownLatch(1);
        PermissionManager.Callback callback = new PermissionManager.Callback() {
            @Override
            public void resolve(boolean allow, boolean remember) {
                resolved.set(allow);
                latch.countDown();
            }
        };

        try (ActivityScenario<MainActivity> scenario =
                     ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> activity.ask(request, callback));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.moveToState(Lifecycle.State.CREATED);

            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            boolean posted = false;
            for (android.service.notification.StatusBarNotification item
                    : manager.getActiveNotifications()) {
                if (PermissionNotifications.CHANNEL_ID.equals(
                        item.getNotification().getChannelId())) {
                    posted = true;
                    break;
                }
            }
            assertTrue("permission notification was not posted", posted);

            PermissionManager.resolve(request.id, true, false);
            assertTrue("permission callback was not resolved",
                    latch.await(5, TimeUnit.SECONDS));
            assertTrue("permission was not allowed", resolved.get());
            PermissionNotifications.cancel(context, request.id);
        }
    }
}
