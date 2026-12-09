package com.opencode.voice;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Standard Android media controls exposed as a built-in tool. */
public final class MusicController {
    private static final String YANDEX_MUSIC = "ru.yandex.music";

    private MusicController() {
    }

    public static synchronized String control(Context context, String action,
                                              String query, int percent) {
        String value = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) return "TOOL_ERROR: аудиосервис недоступен";
        switch (value) {
            case "volume_up":
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                return volumeStatus(audio);
            case "volume_down":
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                return volumeStatus(audio);
            case "set_volume": {
                int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                int target = Math.round(max * Math.max(0, Math.min(100, percent)) / 100f);
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
                return volumeStatus(audio);
            }
            case "play_pause":
                mediaKey(audio, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                return "Отправил play/pause.";
            case "next":
                mediaKey(audio, KeyEvent.KEYCODE_MEDIA_NEXT);
                return "Следующий трек.";
            case "previous":
                mediaKey(audio, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                return "Предыдущий трек.";
            case "stop":
                mediaKey(audio, KeyEvent.KEYCODE_MEDIA_STOP);
                return "Остановил воспроизведение.";
            case "open_yandex_search":
                return openYandexSearch(context, query);
            default:
                return "TOOL_ERROR: неизвестное действие " + action;
        }
    }

    private static String volumeStatus(AudioManager audio) {
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        return "Громкость музыки: " + Math.round(current * 100f / max) + "%.";
    }

    private static void mediaKey(AudioManager audio, int code) {
        long now = SystemClock.uptimeMillis();
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now,
                KeyEvent.ACTION_DOWN, code, 0));
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now,
                KeyEvent.ACTION_UP, code, 0));
    }

    private static String openYandexSearch(Context context, String query) {
        String text = query == null ? "" : query.trim();
        if (text.isEmpty()) return "TOOL_ERROR: укажите query";
        try {
            String encoded = URLEncoder.encode(text, StandardCharsets.UTF_8.name());
            Intent intent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://music.yandex.ru/search?text=" + encoded));
            intent.setPackage(YANDEX_MUSIC);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return "Открыл поиск «" + text + "» в Яндекс Музыке.";
        } catch (Exception e) {
            try {
                Intent launch = context.getPackageManager()
                        .getLaunchIntentForPackage(YANDEX_MUSIC);
                if (launch == null) {
                    return "TOOL_ERROR: Яндекс Музыка не установлена";
                }
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launch);
                return "Открыл Яндекс Музыку. Поиск по ссылке не поддержан приложением.";
            } catch (Exception ignored) {
                return "TOOL_ERROR: не удалось открыть Яндекс Музыку";
            }
        }
    }
}
