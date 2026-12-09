package com.opencode.voice;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.provider.AlarmClock;
import android.provider.CalendarContract;

import androidx.core.app.NotificationCompat;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Android actions exposed to the agent as built-in tools. */
public final class DeviceTools {
    private static final String CHANNEL_ID = "agent_actions";
    private static final int NOTIFICATION_ID = 4300;

    private DeviceTools() {
    }

    public static String openUrl(Context context, String url) {
        String value = url == null ? "" : url.trim();
        if (value.isEmpty()) return "TOOL_ERROR: укажите URL";
        if (!value.contains("://")) value = "https://" + value;
        Uri uri = Uri.parse(value);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return "TOOL_ERROR: поддерживаются только http/https ссылки";
        }
        Intent intent = new Intent(Intent.ACTION_VIEW, uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
        return "Открыта ссылка: " + value;
    }

    public static String openApp(Context context, String name) {
        String needle = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) return "TOOL_ERROR: укажите название приложения";
        Intent main = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = context.getPackageManager().queryIntentActivities(main, 0);
        ResolveInfo best = null;
        for (ResolveInfo info : apps) {
            if (info.activityInfo == null) continue;
            String label = info.loadLabel(context.getPackageManager()).toString()
                    .toLowerCase(Locale.ROOT);
            String pkg = info.activityInfo.packageName.toLowerCase(Locale.ROOT);
            if (label.equals(needle) || label.contains(needle) || pkg.contains(needle)) {
                best = info;
                if (label.equals(needle)) break;
            }
        }
        if (best == null) return "TOOL_ERROR: приложение не найдено: " + name;
        String pkg = best.activityInfo.packageName;
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) return "TOOL_ERROR: у приложения нет launch intent: " + pkg;
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(launch);
        return "Открыто приложение: " + best.loadLabel(context.getPackageManager());
    }

    public static String setAlarm(Context context, int hour, int minute, String message) {
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            return "TOOL_ERROR: время должно быть hour 0–23, minute 0–59";
        }
        Intent intent = new Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (message != null && !message.trim().isEmpty()) {
            intent.putExtra(AlarmClock.EXTRA_MESSAGE, message.trim());
        }
        context.startActivity(intent);
        return String.format(Locale.getDefault(), "Будильник установлен на %02d:%02d", hour, minute);
    }

    public static String setTimer(Context context, int seconds, String message) {
        int value = Math.max(1, Math.min(24 * 60 * 60, seconds));
        String text = message == null ? "" : message.trim();
        Intent base = new Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, value)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!text.isEmpty()) {
            base.putExtra(AlarmClock.EXTRA_MESSAGE, text);
        }

        // Samsung Clock handles SET_TIMER only through its CTS activity with
        // the VOICE category; the generic intent opens a resolver instead of
        // starting a timer.
        if (startTimerActivity(context, base,
                "com.sec.android.app.clockpackage",
                "com.sec.android.app.clockpackage.timer.ui.activity.TimerCTSHandleActivity",
                "android.intent.category.VOICE")) {
            return "Таймер установлен на " + value + " секунд в приложении Часы";
        }
        if (startTimerActivity(context, base,
                "com.google.android.deskclock",
                "com.android.deskclock.HandleSetApiCalls", null)) {
            return "Таймер установлен на " + value + " секунд в приложении Часы";
        }
        ResolveInfo resolved = context.getPackageManager()
                .resolveActivity(new Intent(base), 0);
        if (resolved != null && resolved.activityInfo != null
                && !"android".equals(resolved.activityInfo.packageName)) {
            try {
                context.startActivity(base);
                return "Таймер установлен на " + value + " секунд";
            } catch (Exception ignored) {
                // fall through to the notification fallback
            }
        }
        String fallback = setReminder(context,
                "Таймер", text.isEmpty() ? "Таймер на " + value + " секунд" : text,
                value, 0, "");
        return "Системный таймер недоступен. " + fallback;
    }

    private static boolean startTimerActivity(Context context, Intent base,
                                              String packageName, String className,
                                              String category) {
        try {
            Intent intent = new Intent(base);
            intent.setComponent(new ComponentName(packageName, className));
            if (category != null && !category.isEmpty()) {
                intent.addCategory(category);
            }
            context.startActivity(intent);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static String shareText(Context context, String text) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty()) return "TOOL_ERROR: укажите текст";
        Intent intent = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, value)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(Intent.createChooser(intent, "Поделиться")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return "Открыто окно «Поделиться»";
    }

    public static String notify(Context context, String title, String text) {
        String appName = title == null || title.trim().isEmpty()
                ? "Voice Assistant" : title.trim();
        String body = text == null ? "" : text.trim();
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return "TOOL_ERROR: нет менеджера уведомлений";
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Действия агента", NotificationManager.IMPORTANCE_DEFAULT);
            manager.createNotificationChannel(channel);
        }
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_mic)
                .setContentTitle(appName)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .build();
        manager.notify(NOTIFICATION_ID, notification);
        return "Уведомление отправлено: " + appName;
    }

    public static String batteryStatus(Context context) {
        Intent intent = context.registerReceiver(null,
                new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent == null) return "TOOL_ERROR: не удалось получить состояние батареи";
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int percent = level >= 0 && scale > 0 ? Math.round(level * 100f / scale) : -1;
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        String state;
        if (status == BatteryManager.BATTERY_STATUS_CHARGING) state = "заряжается";
        else if (status == BatteryManager.BATTERY_STATUS_FULL) state = "заряжена";
        else if (status == BatteryManager.BATTERY_STATUS_DISCHARGING) state = "разряжается";
        else state = "статус неизвестен";
        return "Батарея: " + (percent < 0 ? "?" : percent + "%") + ", " + state;
    }

    public static String networkStatus(Context context) {
        ConnectivityManager manager =
                (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) return "TOOL_ERROR: нет менеджера сети";
        Network network = manager.getActiveNetwork();
        NetworkCapabilities caps = network == null ? null
                : manager.getNetworkCapabilities(network);
        if (caps == null) return "Нет активной сети";
        StringBuilder out = new StringBuilder("Сеть: ");
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) out.append("Wi-Fi");
        else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) out.append("мобильная");
        else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) out.append("Ethernet");
        else out.append("другая");
        out.append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                ? " · интернет есть" : " · интернет не подтверждён");
        return out.toString();
    }

    public static String currentTime() {
        SimpleDateFormat format = new SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss z", Locale.getDefault());
        return "Сейчас: " + format.format(new Date()) + " (epoch "
                + System.currentTimeMillis() + ")";
    }

    public static String setReminder(Context context, String title, String text,
                                     int delaySeconds, int delayMinutes, String time) {
        String body = text == null ? "" : text.trim();
        if (body.isEmpty()) return "TOOL_ERROR: укажите text напоминания";
        long triggerAt;
        if (delaySeconds > 0) {
            triggerAt = System.currentTimeMillis() + delaySeconds * 1000L;
        } else if (delayMinutes > 0) {
            triggerAt = System.currentTimeMillis() + delayMinutes * 60_000L;
        } else if (time != null && !time.trim().isEmpty()) {
            try {
                SimpleDateFormat format = new SimpleDateFormat("HH:mm", Locale.getDefault());
                format.setLenient(false);
                Date parsed = format.parse(time.trim());
                if (parsed == null) throw new Exception("invalid");
                Calendar calendar = Calendar.getInstance();
                Calendar target = Calendar.getInstance();
                target.setTime(parsed);
                calendar.set(Calendar.HOUR_OF_DAY, target.get(Calendar.HOUR_OF_DAY));
                calendar.set(Calendar.MINUTE, target.get(Calendar.MINUTE));
                calendar.set(Calendar.SECOND, 0);
                calendar.set(Calendar.MILLISECOND, 0);
                if (calendar.getTimeInMillis() <= System.currentTimeMillis()) {
                    calendar.add(Calendar.DAY_OF_YEAR, 1);
                }
                triggerAt = calendar.getTimeInMillis();
            } catch (Exception e) {
                return "TOOL_ERROR: время должно быть в формате HH:mm";
            }
        } else {
            return "TOOL_ERROR: укажите delay_seconds, delay_minutes или time";
        }

        String heading = title == null || title.trim().isEmpty()
                ? "Напоминание" : title.trim();
        int requestCode = (int) (System.currentTimeMillis() & 0x7fffffff);
        Intent intent = new Intent(context, ReminderReceiver.class)
                .setAction(ReminderReceiver.ACTION_REMIND)
                .putExtra(ReminderReceiver.EXTRA_TITLE, heading)
                .putExtra(ReminderReceiver.EXTRA_TEXT, body)
                .putExtra(ReminderReceiver.EXTRA_ID, requestCode);
        PendingIntent pending = PendingIntent.getBroadcast(context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager alarmManager =
                (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) return "TOOL_ERROR: нет AlarmManager";
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending);
        SimpleDateFormat format = new SimpleDateFormat(
                "dd.MM.yyyy HH:mm", Locale.getDefault());
        return "Напоминание установлено на " + format.format(new Date(triggerAt))
                + ": " + body;
    }

    public static String addCalendarEvent(Context context, String title, String start,
                                          int durationMinutes, String description,
                                          String location) {
        String eventTitle = title == null ? "" : title.trim();
        String startValue = start == null ? "" : start.trim();
        if (eventTitle.isEmpty()) return "TOOL_ERROR: укажите title";
        if (startValue.isEmpty()) return "TOOL_ERROR: укажите start в формате yyyy-MM-dd HH:mm";
        long begin;
        try {
            SimpleDateFormat format = new SimpleDateFormat(
                    "yyyy-MM-dd HH:mm", Locale.getDefault());
            format.setLenient(false);
            Date date = format.parse(startValue);
            if (date == null) throw new Exception("invalid date");
            begin = date.getTime();
        } catch (Exception e) {
            return "TOOL_ERROR: не удалось разобрать start; нужен формат yyyy-MM-dd HH:mm";
        }
        int duration = Math.max(5, Math.min(24 * 60, durationMinutes));
        long end = begin + duration * 60_000L;
        Intent intent = new Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
                .putExtra(CalendarContract.Events.TITLE, eventTitle)
                .putExtra(CalendarContract.Events.DESCRIPTION,
                        description == null ? "" : description)
                .putExtra(CalendarContract.Events.EVENT_LOCATION,
                        location == null ? "" : location)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
        SimpleDateFormat format = new SimpleDateFormat(
                "yyyy-MM-dd HH:mm", Locale.getDefault());
        return "Открыто окно создания события: " + eventTitle
                + " · " + format.format(new Date(begin))
                + " · " + duration + " мин";
    }
}
