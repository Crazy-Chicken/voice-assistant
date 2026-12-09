package com.opencode.voice;

import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.KeyEvent;

import java.util.Locale;

/** Standard Android media controls exposed as a built-in tool. */
public final class MusicController {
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
            case "search":
                return openMusicSearch(context, query);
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

    private static String openMusicSearch(Context context, String query) {
        String text = query == null ? "" : query.trim();
        if (text.isEmpty()) return "TOOL_ERROR: укажите query";
        Intent intent = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
        intent.putExtra(SearchManager.QUERY, text);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
            return "Открыл поиск «" + text + "» в музыкальном приложении.";
        } catch (Exception e) {
            return "TOOL_ERROR: не найдено приложение, поддерживающее поиск музыки. "
                    + "Установите или выберите музыкальное приложение вручную.";
        }
    }
}
