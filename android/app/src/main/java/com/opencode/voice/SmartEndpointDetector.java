package com.opencode.voice;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Adaptive end-of-speech detector shared by local Vosk and cloud speech input.
 *
 * It combines an RMS speech-activity signal with Vosk's own recognizer
 * endpointing and a small Russian "incomplete phrase" heuristic. Complete
 * phrases finish after roughly one second of silence (or shortly after Vosk
 * reports an endpoint); phrases ending in a conjunction/preposition/particle
 * get a longer thinking window. The old fixed silence value is still used
 * when smart endpointing is disabled in settings.
 */
public final class SmartEndpointDetector {
    public static final long BASE_SILENCE_MS = 1_100L;
    public static final long EXTENDED_SILENCE_MS = 2_400L;
    public static final long ENDPOINT_GRACE_MS = 350L;
    public static final long ENDPOINT_EXTENDED_GRACE_MS = 900L;
    public static final long NO_SPEECH_MS = 9_000L;
    public static final long MAX_SILENCE_MS = 4_000L;

    private static final double MIN_THRESHOLD = 260.0;
    private static final double MAX_THRESHOLD = 2_000.0;
    private static final int CALIBRATION_FRAMES = 2;

    private static final Set<String> INCOMPLETE_ENDINGS = new HashSet<>(Arrays.asList(
            "и", "а", "но", "или", "либо", "что", "чтобы", "чтоб", "как", "если",
            "когда", "пока", "потому", "поскольку", "так", "тоже", "также", "же",
            "ли", "не", "ни", "то", "этот", "эта", "эти", "тот",
            "та", "те", "мой", "моя", "моё", "мое", "мои", "твой", "твоя", "твоё",
            "твое", "твои", "наш", "наша", "наше", "наши", "ваш", "ваша", "ваше",
            "ваши", "его", "её", "ее", "их", "свой", "своя", "своё", "свое", "свои",
            "который", "которая", "которое", "которые", "которого", "которой",
            "в", "во", "на", "над", "под", "к", "ко", "с", "со", "из", "от", "до",
            "по", "о", "об", "обо", "у", "за", "про", "для", "без", "при", "через",
            "между", "перед", "после", "около", "возле", "вокруг", "ради", "сквозь",
            "очень", "более", "менее", "слишком", "уже", "ещё", "еще", "только",
            "даже", "именно", "просто", "почти", "сейчас", "потом", "затем", "тут",
            "здесь", "там", "где", "куда", "откуда", "почему", "зачем",
            "ну", "вот", "эм", "э", "мм", "хм"));

    private final long startedAt;
    private final int calibrationFrames;
    private double calibrationSum;
    private int calibrationCount;
    private double noiseFloor = 150.0;
    private boolean calibrated;
    private boolean speechStarted;
    private long speechStartedAt;
    private long lastVoiceAt;
    private long lastTextAt;
    private long endpointAt = -1L;
    private String lastText = "";

    public SmartEndpointDetector(long startedAt) {
        this(startedAt, true);
    }

    /**
     * @param calibrate when false the detector starts with the default low
     *                  noise floor instead of averaging the first frames. Used
     *                  for hold-to-record voice notes, where the user may start
     *                  speaking immediately and must not be mistaken for
     *                  background noise.
     */
    SmartEndpointDetector(long startedAt, boolean calibrate) {
        this.startedAt = startedAt;
        this.calibrationFrames = calibrate ? CALIBRATION_FRAMES : 0;
        this.calibrated = !calibrate;
        this.lastVoiceAt = startedAt;
        this.lastTextAt = startedAt;
    }

    /**
     * Feeds one 100 ms audio frame RMS value (16-bit PCM scale) and returns
     * whether this frame looked like active voice.
     */
    public boolean onFrame(long nowMs, double rms) {
        if (!calibrated) {
            calibrationSum += rms;
            calibrationCount++;
            if (calibrationCount >= calibrationFrames) {
                noiseFloor = calibrationSum / calibrationCount;
                calibrated = true;
            }
            return false;
        }
        double threshold = thresholdFor(noiseFloor);
        boolean voice = rms >= threshold;
        if (voice) {
            if (!speechStarted) {
                speechStarted = true;
                speechStartedAt = nowMs;
            }
            lastVoiceAt = nowMs;
            if (endpointAt > 0L) endpointAt = -1L;
        } else if (!speechStarted) {
            noiseFloor = noiseFloor * 0.92 + Math.min(rms, threshold) * 0.08;
        }
        return voice;
    }

    /**
     * Feeds updated recognition text. For Vosk pass the combined transcript
     * (or partial) and whether AcceptWaveForm reported an endpoint.
     */
    public void onText(long nowMs, String text, boolean recognizerEndpoint) {
        String value = text == null ? "" : text.trim();
        if (recognizerEndpoint) {
            if (value.isEmpty()) return;
            lastText = value;
            speechStarted = true;
            if (speechStartedAt == 0L) speechStartedAt = nowMs;
            endpointAt = nowMs;
            return;
        }
        if (value.isEmpty()) return;
        if (!value.equals(lastText)) {
            lastText = value;
            lastTextAt = nowMs;
            speechStarted = true;
            if (speechStartedAt == 0L) speechStartedAt = nowMs;
            endpointAt = -1L;
        }
    }

    public boolean shouldFinish(long nowMs, boolean smart, long manualSilenceMs) {
        if (!speechStarted) {
            long noSpeechLimit = smart
                    ? NO_SPEECH_MS : Math.max(NO_SPEECH_MS, manualSilenceMs + 3_000L);
            return nowMs - startedAt >= noSpeechLimit;
        }
        long evidenceAt = Math.max(lastVoiceAt, lastTextAt);
        if (!smart) {
            return nowMs - evidenceAt >= manualSilenceMs;
        }
        if (endpointAt > 0L) {
            long grace = looksIncomplete(lastText)
                    ? ENDPOINT_EXTENDED_GRACE_MS : ENDPOINT_GRACE_MS;
            if (nowMs - endpointAt >= grace) return true;
        }
        long silence = looksIncomplete(lastText)
                ? EXTENDED_SILENCE_MS : BASE_SILENCE_MS;
        return nowMs - evidenceAt >= silence || nowMs - evidenceAt >= MAX_SILENCE_MS;
    }

    public boolean isSpeechStarted() {
        return speechStarted;
    }

    public long getSpeechStartedAt() {
        return speechStartedAt;
    }

    public long getLastVoiceAt() {
        return lastVoiceAt;
    }

    public String getLastText() {
        return lastText;
    }

    public double getNoiseFloor() {
        return noiseFloor;
    }

    public static double thresholdFor(double noiseFloor) {
        return Math.max(MIN_THRESHOLD,
                Math.min(MAX_THRESHOLD, noiseFloor * 2.6 + 100.0));
    }

    public static boolean looksIncomplete(String text) {
        if (text == null) return false;
        String value = text.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) return false;
        char last = value.charAt(value.length() - 1);
        if (last == ',' || last == ';' || last == ':' || last == '-' || last == '—') {
            return true;
        }
        String[] words = value.replaceAll("[^a-zа-яё0-9\\- ]", " ")
                .trim().split("\\s+");
        if (words.length == 0) return false;
        String lastWord = words[words.length - 1];
        return INCOMPLETE_ENDINGS.contains(lastWord);
    }
}
