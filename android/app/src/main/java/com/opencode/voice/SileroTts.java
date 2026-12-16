package com.opencode.voice;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Offline Silero TTS v5.6 Russian engine running on ONNX Runtime. It provides
 * five 48 kHz neural voices with sentence intonation and Russian stress
 * prediction. Models are extracted once from assets to app-private storage;
 * heavy ONNX sessions and iSTFT tables are loaded lazily in the background.
 */
public final class SileroTts {
    private static final String TAG = "VoiceAssistant";
    public static final int SAMPLE_RATE = 48_000;
    public static final String[] VOICE_IDS = {"xenia", "kseniya", "baya", "aidar", "eugene"};

    private static final int NFFT = 2400;
    private static final long UNK_ID = 126521L;
    private static final String ASSET_DIR = "silero";
    private static final String EXTRACT_DIR = "silero/v5_6";
    private static final String TABLES_FILE = "istft_tables.bin";

    private static final Object LOCK = new Object();
    private static final Object WARMUP_LOCK = new Object();
    private static boolean warmupStarted;
    private static boolean sessionsLoaded;
    private static boolean dataLoaded;
    private static File modelsDir;
    private static OrtEnvironment environment;
    private static OrtSession acoustic;
    private static OrtSession durationPredictor;
    private static OrtSession pitchPredictor;
    private static OrtSession vocoder;
    private static OrtSession accentor;
    private static OnnxTensor sinTensor;
    private static OnnxTensor cosTensor;

    private static Map<Character, Integer> symbolToId;
    private static int sosId;
    private static int eosId;
    private static Map<String, int[]> exceptions;
    private static Map<String, Integer> speakers;
    private static Map<String, Integer> typeToId;
    private static Set<String> whForms;
    private static Set<String> leadingFillers;
    private static Map<String, Integer> ngrams;
    private static Map<String, String> stressDict;
    private static Map<String, String> yoDict;

    private SileroTts() {
    }

    public static boolean isVoice(String id) {
        if (id == null) return false;
        for (String voice : VOICE_IDS) if (voice.equals(id)) return true;
        return false;
    }

    public static void warmUp(Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        synchronized (WARMUP_LOCK) {
            if (warmupStarted || sessionsLoaded) return;
            warmupStarted = true;
        }
        Thread thread = new Thread(() -> {
            try {
                synchronized (LOCK) {
                    ensureLoaded(app);
                }
            } catch (Throwable error) {
                Log.w(TAG, "Silero TTS warm-up failed: " + errorText(error));
                synchronized (WARMUP_LOCK) {
                    warmupStarted = false;
                }
            }
        }, "silero-tts-warmup");
        thread.setDaemon(true);
        thread.start();
    }

    /** Frees ONNX sessions and iSTFT tables; dictionaries stay in memory. */
    public static void release() {
        synchronized (LOCK) {
            closeSessions();
            synchronized (WARMUP_LOCK) {
                warmupStarted = false;
            }
        }
    }

    public static LocalTts.Audio synthesize(Context context, String voiceId, String text,
                                            float speed, LocalTts.CancelCheck cancel)
            throws Exception {
        if (context == null) throw new Exception("нет контекста");
        if (text == null || text.trim().isEmpty()) throw new Exception("пустой текст");
        if (!isVoice(voiceId)) throw new Exception("неизвестный голос Silero: " + voiceId);
        final Context app = context.getApplicationContext();
        synchronized (LOCK) {
            ensureLoaded(app);
            checkCancel(cancel);
            String prepared = SileroText.normalize(text);
            if (prepared.isEmpty()) throw new Exception("в тексте нет произносимых слов");
            String accented = SileroText.accent(prepared, exceptions, yoDict, stressDict,
                    SileroTts::predictStress);
            checkCancel(cancel);
            String type = classifySentence(prepared);
            int speakerId = speakers.containsKey(voiceId) ? speakers.get(voiceId) : 0;
            float safeSpeed = Math.max(0.55f, Math.min(1.8f, speed <= 0f ? 1f : speed));
            float[] samples = runModel(accented, type, speakerId, safeSpeed, cancel);
            checkCancel(cancel);
            float[] trimmed = trimSilence(samples);
            if (trimmed.length < SAMPLE_RATE / 8) {
                throw new Exception("Silero вернул пустое аудио");
            }
            fadeEdges(trimmed, SAMPLE_RATE, 6);
            return new LocalTts.Audio(trimmed, SAMPLE_RATE);
        }
    }

    private static void checkCancel(LocalTts.CancelCheck cancel) throws InterruptedException {
        if (cancel != null && cancel.isCancelled()) {
            throw new InterruptedException("cancelled");
        }
    }

    private static void ensureLoaded(Context app) throws Exception {
        try {
            if (!dataLoaded) {
                File dir = ensureExtracted(app);
                modelsDir = dir;
                loadData(dir);
                dataLoaded = true;
            }
            if (!sessionsLoaded) {
                openSessions();
                ensureTables();
                sessionsLoaded = true;
                Log.i(TAG, "Silero TTS loaded: " + VOICE_IDS.length + " voices");
            }
        } catch (Exception e) {
            closeSessions();
            throw new Exception("Не удалось загрузить Silero TTS: " + errorText(e));
        } catch (UnsatisfiedLinkError | NoClassDefFoundError e) {
            closeSessions();
            throw new Exception("Не удалось загрузить ONNX Runtime: " + errorText(e));
        }
    }

    private static void loadData(File dir) throws Exception {
        JSONObject meta = new JSONObject(readText(new File(dir, "meta.json")));
        Map<Character, Integer> symbols = new HashMap<>();
        JSONObject symbolJson = meta.getJSONObject("symbol_to_id");
        for (java.util.Iterator<String> it = symbolJson.keys(); it.hasNext(); ) {
            String key = it.next();
            if (!key.isEmpty()) symbols.put(key.charAt(0), symbolJson.getInt(key));
        }
        symbolToId = symbols;
        sosId = symbols.get(meta.getString("sos").charAt(0));
        eosId = symbols.get(meta.getString("eos").charAt(0));

        Map<String, int[]> exc = new HashMap<>();
        JSONObject excJson = meta.optJSONObject("exceptions");
        if (excJson != null) {
            for (java.util.Iterator<String> it = excJson.keys(); it.hasNext(); ) {
                String key = it.next();
                JSONArray arr = excJson.getJSONArray(key);
                exc.put(key.toLowerCase(Locale.ROOT),
                        new int[]{arr.optInt(0), arr.optInt(1, -1)});
            }
        }
        exceptions = exc;

        Map<String, Integer> spk = new HashMap<>();
        JSONObject spkJson = meta.getJSONObject("speakers");
        for (java.util.Iterator<String> it = spkJson.keys(); it.hasNext(); ) {
            String key = it.next();
            spk.put(key, spkJson.getInt(key));
        }
        speakers = spk;

        Map<String, Integer> types = new HashMap<>();
        JSONObject typeJson = meta.optJSONObject("type2id");
        if (typeJson != null) {
            for (java.util.Iterator<String> it = typeJson.keys(); it.hasNext(); ) {
                String key = it.next();
                types.put(key, typeJson.getInt(key));
            }
        }
        typeToId = types;

        Set<String> wh = new HashSet<>();
        JSONArray whArr = meta.optJSONArray("wh_forms");
        if (whArr != null) for (int i = 0; i < whArr.length(); i++) wh.add(whArr.optString(i));
        whForms = wh;
        Set<String> fillers = new HashSet<>();
        JSONArray fillArr = meta.optJSONArray("leading_fillers");
        if (fillArr != null) for (int i = 0; i < fillArr.length(); i++) fillers.add(fillArr.optString(i));
        leadingFillers = fillers;

        ngrams = loadNgrams(new File(dir, "ngrams.bin"));
        stressDict = loadStressDict(new File(dir, "stress_dict.txt"));
        yoDict = loadYoDict(new File(dir, "yo_dict.txt"));
    }

    private static Map<String, Integer> loadNgrams(File file) throws IOException {
        Map<String, Integer> map = new HashMap<>(1 << 18);
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(file)))) {
            while (true) {
                int length;
                try {
                    length = in.readUnsignedShort();
                } catch (EOFException end) {
                    break;
                }
                byte[] bytes = new byte[length];
                in.readFully(bytes);
                int id = in.readInt();
                map.put(new String(bytes, StandardCharsets.UTF_8), id);
            }
        }
        return map;
    }

    private static Map<String, String> loadStressDict(File file) throws IOException {
        Map<String, String> map = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int hash = line.indexOf('#');
                if (hash >= 0) line = line.substring(0, hash);
                line = line.trim();
                if (line.isEmpty()) continue;
                String[] parts = line.split("\\s+");
                if (parts.length < 2) continue;
                map.put(parts[0].toLowerCase(Locale.ROOT), parts[1].toLowerCase(Locale.ROOT));
            }
        }
        return map;
    }

    private static Map<String, String> loadYoDict(File file) throws IOException {
        Map<String, String> map = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int hash = line.indexOf('#');
                if (hash >= 0) line = line.substring(0, hash);
                line = line.trim();
                if (line.isEmpty()) continue;
                if (line.startsWith("_")) line = line.substring(1);
                int open = line.indexOf('(');
                if (open < 0) {
                    addYo(map, line);
                } else {
                    int close = line.indexOf(')', open);
                    if (close < 0) continue;
                    String base = line.substring(0, open);
                    String forms = line.substring(open + 1, close);
                    for (String ending : forms.split("\\|")) addYo(map, base + ending);
                }
            }
        }
        return map;
    }

    private static void addYo(Map<String, String> map, String rawWord) {
        if (rawWord == null || rawWord.isEmpty()) return;
        String word = rawWord.toLowerCase(Locale.ROOT);
        String key = word.replace('ё', 'е');
        if (!key.equals(word)) map.put(key, word);
    }

    private static void openSessions() throws Exception {
        environment = OrtEnvironment.getEnvironment();
        int threads = fastCores();
        acoustic = openSession("acoustic_v5_6_ru.onnx", threads);
        durationPredictor = openSession("dur_predictor_v5_6_ru.onnx", threads);
        pitchPredictor = openSession("pitch_predictor_v5_6_ru.onnx", threads);
        vocoder = openSession("vocoder_v5_6_ru.onnx", threads);
        accentor = openSession("ngram_core.onnx", 1);
    }

    private static OrtSession openSession(String name, int threads) throws Exception {
        File file = new File(modelsDir, name);
        if (!file.isFile()) throw new Exception("нет файла модели " + name);
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(Math.max(1, threads));
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            return environment.createSession(file.getAbsolutePath(), options);
        }
    }

    private static int fastCores() {
        try {
            File cpuDir = new File("/sys/devices/system/cpu");
            File[] cpus = cpuDir.listFiles(file -> file.getName().matches("cpu\\d+"));
            if (cpus != null && cpus.length > 0) {
                long min = Long.MAX_VALUE;
                long[] freqs = new long[cpus.length];
                int count = 0;
                for (File cpu : cpus) {
                    File freqFile = new File(cpu, "cpufreq/cpuinfo_max_freq");
                    if (!freqFile.isFile()) continue;
                    long freq = Long.parseLong(readText(freqFile).trim());
                    freqs[count++] = freq;
                    if (freq < min) min = freq;
                }
                int fast = 0;
                for (int i = 0; i < count; i++) if (freqs[i] > min) fast++;
                if (fast > 0) return Math.min(4, fast);
            }
        } catch (Exception ignored) {
            // fall back to processor count
        }
        int cores = Runtime.getRuntime().availableProcessors();
        return Math.max(2, Math.min(4, cores - 1));
    }

    private static void closeSessions() {
        closeQuietly(acoustic);
        closeQuietly(durationPredictor);
        closeQuietly(pitchPredictor);
        closeQuietly(vocoder);
        closeQuietly(accentor);
        acoustic = null;
        durationPredictor = null;
        pitchPredictor = null;
        vocoder = null;
        accentor = null;
        closeTensor(sinTensor);
        closeTensor(cosTensor);
        sinTensor = null;
        cosTensor = null;
        sessionsLoaded = false;
    }

    private static void closeQuietly(OrtSession session) {
        if (session == null) return;
        try {
            session.close();
        } catch (Exception ignored) {
            // already closed
        }
    }

    private static void closeTensor(OnnxTensor tensor) {
        if (tensor == null) return;
        try {
            tensor.close();
        } catch (Exception ignored) {
            // already closed
        }
    }

    // ---------------------------------------------------------------- iSTFT tables

    private static void ensureTables() throws Exception {
        if (sinTensor != null && cosTensor != null) return;
        long bytes = (long) NFFT * NFFT * 4L;
        File cache = new File(modelsDir, TABLES_FILE);
        ByteBuffer sinBytes = null;
        ByteBuffer cosBytes = null;
        if (cache.isFile() && cache.length() == 8L + 2L * bytes) {
            try {
                byte[] header = new byte[8];
                try (FileInputStream in = new FileInputStream(cache)) {
                    int read = 0;
                    while (read < 8) {
                        int n = in.read(header, read, 8 - read);
                        if (n <= 0) break;
                        read += n;
                    }
                    if (read == 8 && header[0] == 'S' && header[1] == 'V'
                            && ((header[4] & 0xff) << 24 | (header[5] & 0xff) << 16
                            | (header[6] & 0xff) << 8 | (header[7] & 0xff)) == NFFT) {
                        sinBytes = ByteBuffer.allocateDirect((int) bytes)
                                .order(ByteOrder.LITTLE_ENDIAN);
                        cosBytes = ByteBuffer.allocateDirect((int) bytes)
                                .order(ByteOrder.LITTLE_ENDIAN);
                        readFully(in, sinBytes);
                        readFully(in, cosBytes);
                        sinBytes.rewind();
                        cosBytes.rewind();
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Silero iSTFT cache unreadable, rebuilding: " + errorText(e));
                sinBytes = null;
                cosBytes = null;
            }
        }
        if (sinBytes == null || cosBytes == null) {
            long started = System.currentTimeMillis();
            sinBytes = ByteBuffer.allocateDirect((int) bytes).order(ByteOrder.LITTLE_ENDIAN);
            cosBytes = ByteBuffer.allocateDirect((int) bytes).order(ByteOrder.LITTLE_ENDIAN);
            FloatBuffer sinBuf = sinBytes.asFloatBuffer();
            FloatBuffer cosBuf = cosBytes.asFloatBuffer();
            double step = 2.0 * Math.PI / NFFT;
            for (int i = 0; i < NFFT; i++) {
                double th = step * i;
                double c0 = Math.cos(th);
                double s0 = Math.sin(th);
                double cr = 1.0;
                double ci = 0.0;
                for (int j = 0; j < NFFT; j++) {
                    cosBuf.put((float) cr);
                    sinBuf.put((float) ci);
                    double nr = cr * c0 - ci * s0;
                    ci = cr * s0 + ci * c0;
                    cr = nr;
                    if ((j & 63) == 63) {
                        double m = Math.sqrt(cr * cr + ci * ci);
                        if (m > 0) {
                            cr /= m;
                            ci /= m;
                        }
                    }
                }
            }
            sinBuf.rewind();
            cosBuf.rewind();
            Log.i(TAG, "Silero iSTFT tables computed in "
                    + (System.currentTimeMillis() - started) + " ms");
            saveTables(cache, sinBytes, cosBytes);
        }
        sinTensor = OnnxTensor.createTensor(environment, sinBytes.asFloatBuffer(),
                new long[]{NFFT, NFFT});
        cosTensor = OnnxTensor.createTensor(environment, cosBytes.asFloatBuffer(),
                new long[]{NFFT, NFFT});
    }

    private static void saveTables(File cache, ByteBuffer sinBytes, ByteBuffer cosBytes) {
        try {
            File tmp = new File(cache.getParentFile(), TABLES_FILE + ".tmp");
            ByteBuffer header = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN);
            header.put((byte) 'S').put((byte) 'V').put((byte) 'S').put((byte) 'T')
                    .putInt(NFFT);
            header.flip();
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(header.array());
                ByteBuffer s = sinBytes.duplicate();
                s.rewind();
                byte[] buf = new byte[64 * 1024];
                while (s.hasRemaining()) {
                    int n = Math.min(buf.length, s.remaining());
                    s.get(buf, 0, n);
                    out.write(buf, 0, n);
                }
                ByteBuffer c = cosBytes.duplicate();
                c.rewind();
                while (c.hasRemaining()) {
                    int n = Math.min(buf.length, c.remaining());
                    c.get(buf, 0, n);
                    out.write(buf, 0, n);
                }
            }
            if (!tmp.renameTo(cache)) {
                //noinspection ResultOfMethodCallIgnored
                cache.delete();
                //noinspection ResultOfMethodCallIgnored
                tmp.renameTo(cache);
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not cache Silero iSTFT tables: " + errorText(e));
        }
    }

    private static void readFully(InputStream in, ByteBuffer target) throws IOException {
        byte[] buf = new byte[64 * 1024];
        while (target.hasRemaining()) {
            int n = in.read(buf, 0, Math.min(buf.length, target.remaining()));
            if (n < 0) throw new EOFException("short iSTFT cache");
            target.put(buf, 0, n);
        }
    }

    // ---------------------------------------------------------------- accenting

    private static float[][][] predictStress(List<String> words) throws Exception {
        if (words.isEmpty()) return new float[][][]{new float[0][], new float[0][]};
        List<Long> ids = new ArrayList<>();
        long[] offsets = new long[words.size()];
        for (int w = 0; w < words.size(); w++) {
            String s = "<" + words.get(w) + ">";
            long start = ids.size();
            boolean found = false;
            for (int n = 1; n <= 4; n++) {
                for (int i = 0; i + n <= s.length(); i++) {
                    Integer id = ngrams.get(s.substring(i, i + n));
                    if (id != null) {
                        ids.add(id.longValue());
                        found = true;
                    }
                }
            }
            if (!found) ids.add(UNK_ID);
            offsets[w] = start;
        }
        long[] indArray = new long[ids.size()];
        for (int i = 0; i < ids.size(); i++) indArray[i] = ids.get(i);
        OnnxTensor indTensor = null;
        OnnxTensor offTensor = null;
        try {
            indTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(indArray),
                    new long[]{indArray.length});
            offTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(offsets),
                    new long[]{offsets.length});
            Map<String, OnnxTensor> feed = new HashMap<>();
            feed.put("ind", indTensor);
            feed.put("offsets", offTensor);
            try (OrtSession.Result result = accentor.run(feed)) {
                OnnxTensor stressTensor = (OnnxTensor) result.get(0);
                OnnxTensor yoTensor = (OnnxTensor) result.get(1);
                long[] stressShape = stressTensor.getInfo().getShape();
                long[] yoShape = yoTensor.getInfo().getShape();
                int rows = (int) stressShape[0];
                int stressCols = stressShape.length > 1 ? (int) stressShape[1] : 1;
                int yoCols = yoShape.length > 1 ? (int) yoShape[1] : 1;
                float[] stressFlat = copyF32(stressTensor);
                float[] yoFlat = copyF32(yoTensor);
                return new float[][][]{
                        softmaxRows(stressFlat, rows, stressCols),
                        softmaxRows(yoFlat, rows, yoCols)
                };
            }
        } finally {
            if (indTensor != null) closeTensor(indTensor);
            if (offTensor != null) closeTensor(offTensor);
        }
    }

    private static float[][] softmaxRows(float[] data, int rows, int cols) {
        float[][] out = new float[rows][cols];
        for (int r = 0; r < rows; r++) {
            int base = r * cols;
            float max = -Float.MAX_VALUE;
            for (int c = 0; c < cols; c++) max = Math.max(max, data[base + c]);
            double sum = 0.0;
            for (int c = 0; c < cols; c++) {
                double e = Math.exp(data[base + c] - max);
                out[r][c] = (float) e;
                sum += e;
            }
            if (sum > 0) {
                for (int c = 0; c < cols; c++) out[r][c] /= (float) sum;
            }
        }
        return out;
    }

    private static String classifySentence(String text) {
        String s = text.trim();
        if (s.isEmpty()) return "st";
        while (!s.isEmpty() && "\"«»„“”'".indexOf(s.charAt(0)) >= 0) s = s.substring(1).trim();
        while (!s.isEmpty() && "\"«»„“”'".indexOf(s.charAt(s.length() - 1)) >= 0) {
            s = s.substring(0, s.length() - 1).trim();
        }
        if (s.endsWith("?")) {
            String[] words = s.toLowerCase(Locale.ROOT).replaceAll("[^a-zа-яё ]", " ")
                    .trim().split("\\s+");
            int considered = 0;
            for (String word : words) {
                if (word.isEmpty()) continue;
                if (leadingFillers.contains(word)) continue;
                if (whForms.contains(word)) return "wh_q";
                if (++considered >= 4) break;
            }
            if (s.toLowerCase(Locale.ROOT).contains(" или ")) return "alternative_q";
            return "general_q";
        }
        if (s.endsWith("!")) return "exclam";
        return "st";
    }

    // ---------------------------------------------------------------- synthesis

    private static float[] runModel(String accented, String type, int speakerId,
                                    float speed, LocalTts.CancelCheck cancel) throws Exception {
        long[] sequence = makeSequence(accented);
        int length = sequence.length;
        long typeId = typeToId.containsKey(type) ? typeToId.get(type) : 0;
        long[] typeIds = new long[length];
        for (int i = 0; i < length; i++) typeIds[i] = typeId;
        long[] focus = new long[length];

        ByteBuffer maskBuffer = ByteBuffer.allocateDirect(length);
        for (int i = 0; i < length; i++) maskBuffer.put((byte) (sequence[i] == 0 ? 1 : 0));
        maskBuffer.rewind();

        OnnxTensor seqTensor = null;
        OnnxTensor spkTensor = null;
        OnnxTensor maskTensor = null;
        OnnxTensor typeTensor = null;
        OnnxTensor focusTensor = null;
        OnnxTensor durRateTensor = null;
        OnnxTensor gtDurTensor = null;
        OnnxTensor gtPitchTensor = null;
        OnnxTensor pitchCoefTensor = null;
        OnnxTensor melTensor = null;
        try {
            seqTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(sequence),
                    new long[]{1, length});
            spkTensor = OnnxTensor.createTensor(environment,
                    LongBuffer.wrap(new long[]{speakerId}), new long[]{1});
            maskTensor = OnnxTensor.createTensor(environment, maskBuffer,
                    new long[]{1, length}, OnnxJavaType.BOOL);
            typeTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(typeIds),
                    new long[]{1, length});
            focusTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(focus),
                    new long[]{1, length});

            Map<String, OnnxTensor> predictorFeed = new HashMap<>();
            predictorFeed.put("text", seqTensor);
            predictorFeed.put("speaker_ids", spkTensor);
            predictorFeed.put("mask", maskTensor);
            predictorFeed.put("type_ids", typeTensor);
            predictorFeed.put("focus_mask", focusTensor);

            float[] durRaw;
            try (OrtSession.Result result = durationPredictor.run(predictorFeed)) {
                durRaw = copyF32((OnnxTensor) result.get(0));
            }
            checkCancel(cancel);
            if (durRaw.length < length) throw new Exception("dur predictor вернул мало данных");
            float[] gtDur = new float[length];
            for (int i = 0; i < length; i++) {
                gtDur[i] = (float) (Math.exp(durRaw[i]) - 1.0);
            }
            float[] pitch;
            try (OrtSession.Result result = pitchPredictor.run(predictorFeed)) {
                pitch = copyF32((OnnxTensor) result.get(0));
            }
            checkCancel(cancel);
            if (pitch.length < length) throw new Exception("pitch predictor вернул мало данных");

            float[] rates = new float[length];
            float[] pitches = new float[length];
            for (int i = 0; i < length; i++) {
                rates[i] = speed;
                pitches[i] = 1.0f;
            }
            durRateTensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(rates),
                    new long[]{1, length});
            gtDurTensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(gtDur),
                    new long[]{1, length});
            gtPitchTensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(pitch),
                    new long[]{1, 1, length});
            pitchCoefTensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(pitches),
                    new long[]{1, length});

            Map<String, OnnxTensor> acousticFeed = new HashMap<>();
            acousticFeed.put("sequence", seqTensor);
            acousticFeed.put("speaker_ids", spkTensor);
            acousticFeed.put("durs_rate", durRateTensor);
            acousticFeed.put("gt_durs", gtDurTensor);
            acousticFeed.put("gt_pitch", gtPitchTensor);
            acousticFeed.put("pitch_coefs", pitchCoefTensor);
            acousticFeed.put("type_ids", typeTensor);
            acousticFeed.put("focus_mask", focusTensor);

            float[] mel;
            int melLength;
            try (OrtSession.Result result = acoustic.run(acousticFeed)) {
                OnnxTensor melOutput = (OnnxTensor) result.get(0);
                long[] shape = melOutput.getInfo().getShape();
                melLength = (int) shape[2];
                mel = copyF32(melOutput);
            }
            checkCancel(cancel);

            melTensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(mel),
                    new long[]{1, 192, melLength});
            Map<String, OnnxTensor> vocoderFeed = new HashMap<>();
            vocoderFeed.put("mel", melTensor);
            vocoderFeed.put("istft.sin_b", sinTensor);
            vocoderFeed.put("istft.cos_b", cosTensor);
            float[] audio;
            try (OrtSession.Result result = vocoder.run(vocoderFeed)) {
                audio = copyF32((OnnxTensor) result.get(0));
            }
            return audio;
        } finally {
            closeTensor(seqTensor);
            closeTensor(spkTensor);
            closeTensor(maskTensor);
            closeTensor(typeTensor);
            closeTensor(focusTensor);
            closeTensor(durRateTensor);
            closeTensor(gtDurTensor);
            closeTensor(gtPitchTensor);
            closeTensor(pitchCoefTensor);
            closeTensor(melTensor);
        }
    }

    private static long[] makeSequence(String accented) {
        long[] data = new long[accented.length() + 2];
        int n = 0;
        data[n++] = sosId;
        for (int i = 0; i < accented.length(); i++) {
            Integer id = symbolToId.get(accented.charAt(i));
            if (id != null) data[n++] = id;
        }
        data[n++] = eosId;
        if (n == data.length) return data;
        long[] trimmed = new long[n];
        System.arraycopy(data, 0, trimmed, 0, n);
        return trimmed;
    }

    private static float[] copyF32(OnnxTensor tensor) throws Exception {
        FloatBuffer buffer = tensor.getFloatBuffer();
        float[] out = new float[buffer.remaining()];
        buffer.get(out);
        return out;
    }

    private static float[] trimSilence(float[] samples) {
        int start = 0;
        while (start < samples.length && Math.abs(samples[start]) < 0.0025f) start++;
        int end = samples.length - 1;
        while (end > start && Math.abs(samples[end]) < 0.0025f) end--;
        if (start >= end) return new float[0];
        int pad = SAMPLE_RATE / 50; // 20 ms
        start = Math.max(0, start - pad);
        end = Math.min(samples.length - 1, end + pad);
        float[] out = new float[end - start + 1];
        System.arraycopy(samples, start, out, 0, out.length);
        return out;
    }

    private static void fadeEdges(float[] samples, int sampleRate, int ms) {
        int fade = Math.min(samples.length / 2, Math.max(1, sampleRate * ms / 1000));
        for (int i = 0; i < fade; i++) {
            float gain = i / (float) fade;
            samples[i] *= gain;
            samples[samples.length - 1 - i] *= gain;
        }
    }

    // ---------------------------------------------------------------- assets

    private static File ensureExtracted(Context app) throws IOException {
        AssetManager assets = app.getAssets();
        File root = new File(app.getFilesDir(), "silero");
        if (!root.exists() && !root.mkdirs()) {
            throw new IOException("не удалось создать папку Silero");
        }
        File target = new File(root, "v5_6");
        String expected = readAssetText(assets, ASSET_DIR + "/uuid").trim();
        if (expected.isEmpty()) expected = "1";
        if (isComplete(target, expected)) return target;
        File temp = new File(root, "v5_6.tmp." + System.nanoTime());
        deleteTree(temp);
        try {
            copyAssetTree(assets, ASSET_DIR, temp);
            if (!isComplete(temp, expected)) {
                throw new IOException("в APK отсутствуют файлы Silero");
            }
            deleteTree(target);
            if (!temp.renameTo(target)) {
                throw new IOException("не удалось заменить папку Silero");
            }
            return target;
        } catch (IOException e) {
            deleteTree(temp);
            throw e;
        } catch (Exception e) {
            deleteTree(temp);
            throw new IOException(errorText(e));
        }
    }

    private static boolean isComplete(File dir, String expectedVersion) {
        if (dir == null || !dir.isDirectory()) return false;
        try {
            String version = readText(new File(dir, "uuid")).trim();
            return expectedVersion.equals(version)
                    && new File(dir, "meta.json").isFile()
                    && new File(dir, "acoustic_v5_6_ru.onnx").isFile()
                    && new File(dir, "vocoder_v5_6_ru.onnx").isFile()
                    && new File(dir, "ngrams.bin").isFile();
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void copyAssetTree(AssetManager assets, String assetPath,
                                      File target) throws IOException {
        String[] children = assets.list(assetPath);
        if (children == null || children.length == 0) {
            File parent = target.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("не удалось создать папку " + parent.getName());
            }
            try (InputStream in = assets.open(assetPath);
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            }
            return;
        }
        if (!target.exists() && !target.mkdirs()) {
            throw new IOException("не удалось создать папку " + target.getName());
        }
        for (String child : children) {
            if (child == null || child.isEmpty()) continue;
            copyAssetTree(assets, assetPath + "/" + child, new File(target, child));
        }
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static String readAssetText(AssetManager assets, String path) throws IOException {
        try (InputStream in = assets.open(path)) {
            return readText(in);
        }
    }

    private static String readText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return readText(in);
        }
    }

    private static String readText(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String errorText(Throwable error) {
        if (error == null) return "неизвестная ошибка";
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) return error.toString();
        return message;
    }
}
