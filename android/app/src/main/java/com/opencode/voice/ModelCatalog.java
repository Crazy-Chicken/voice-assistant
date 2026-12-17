package com.opencode.voice;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * Catalog of heavy offline model files that are downloaded on demand instead
 * of being packaged into the APK. Every entry has a fixed size and SHA-256 so
 * interrupted downloads can be verified and resumed safely.
 */
public final class ModelCatalog {
    public static final long PIPER_RAW_SIZE = 63_221_984L;
    public static final long PIPER_FINAL_SIZE = 63_222_112L;

    // ONNX metadata block (field 14 metadata_props) appended to upstream
    // Piper 1.5 models so sherpa-onnx sees sample rate and espeak settings.
    static final byte[] PIPER_ONNX_SUFFIX = Base64.getDecoder().decode(
            "chIKCm1vZGVsX3R5cGUSBHZpdHNyEAoHY29tbWVudBIFcGlwZXJyEwoIbGFuZ3VhZ2USB1J1c3NpYW5y"
                    + "CwoFdm9pY2USAnJ1cg8KCmhhc19lc3BlYWsSATFyDwoKbl9zcGVha2VycxIBMXIUCgtzYW1wbGVfcmF0"
                    + "ZRIFMjIwNTA=");

    public static final ZipAsset VOSK = new ZipAsset(
            "vosk-model-small-ru-0.22.zip",
            new String[]{
                    "https://raw.githubusercontent.com/m89wppy/BlueOS/main/prebuilts/offline-speech/assets/blueos-speech/vosk-model-small-ru-0.22.zip",
                    "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip",
                    "https://web.archive.org/web/20241229154737id_/https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip"
            },
            46_236_750L,
            "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4",
            "vosk-model-small-ru-0.22/");

    public static final FileAsset[] GIGAAM = {
            new FileAsset(
                    "gigaam-model.int8.onnx",
                    "asr/gigaam/model.int8.onnx",
                    new String[]{
                            "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-ctc-punct-giga-am-v3-russian-2025-12-16/resolve/main/model.int8.onnx",
                            "https://hf-mirror.com/csukuangfj/sherpa-onnx-nemo-ctc-punct-giga-am-v3-russian-2025-12-16/resolve/main/model.int8.onnx"
                    },
                    224_893_661L,
                    224_893_661L,
                    "d5fea8df94263c285e54b21e5774b707c707192d3bdbeffd7b1eb07fb6743b35",
                    false)
    };

    private static final String RUONIX_BASE =
            "https://github.com/kobrarus-ops/ruonix/releases/download/v1.1.4-ruonix.1/";

    public static final FileAsset[] SILERO = {
            silero("acoustic_v5_6_ru.onnx", 26_440_521L,
                    "da129dfadbd10741d836b9401508a257e24615d9d60af03811549a8f14bf6a57"),
            silero("dur_predictor_v5_6_ru.onnx", 2_529_033L,
                    "0c2b7aa3ecf4b7288ea158228ada75eb966b8a10b5bf38bb1445498247d95c0c"),
            silero("pitch_predictor_v5_6_ru.onnx", 2_528_662L,
                    "b280b2bd65a0f36f750fe9de80a37c605c2af29b97a4d2cd90308c88a920346c"),
            silero("vocoder_v5_6_ru.onnx", 58_621_936L,
                    "d3428c7307f7c92238ebdab55f984fe984da8c88de4a03df1c191008c79681f0"),
            silero("ngram_core.onnx", 8_248_515L,
                    "ba02557b9e135b39dc25626c352c36af633fc94f97aba28949b52bf4dcb190d6")
    };

    public static final FileAsset[] PIPER = {
            piper("irina", "0506cdd6422a47409de4b550a5d9d23b526838cc070185db3369c84b29217d9c"),
            piper("denis", "7470ae163dcbf15d7d02c13b616fc43eef784d44b8e270476938a1dc1a5ff60f"),
            piper("dmitri", "40c2f0549abcd44bd565d24b8bb35ac279787f623716e9747184bbdd7e63ea1f"),
            piper("ruslan", "f9e3ef0c948c66dc0efda2c3f48b30f88bb50972b56004ba2037131233ee191f")
    };

    private ModelCatalog() {
    }

    private static FileAsset silero(String name, long size, String sha256) {
        return new FileAsset(
                "silero-" + name,
                "silero/v5_6/" + name,
                new String[]{RUONIX_BASE + name},
                size,
                size,
                sha256,
                false);
    }

    private static FileAsset piper(String voiceId, String sha256) {
        String name = "ru_RU-" + voiceId + "-medium.onnx";
        return new FileAsset(
                "piper-" + voiceId + ".onnx",
                "piper/" + voiceId + "/model.onnx",
                new String[]{
                        "https://huggingface.co/rhasspy/piper-voices/resolve/main/ru/ru_RU/"
                                + voiceId + "/medium/" + name,
                        "https://hf-mirror.com/rhasspy/piper-voices/resolve/main/ru/ru_RU/"
                                + voiceId + "/medium/" + name
                },
                PIPER_RAW_SIZE,
                PIPER_FINAL_SIZE,
                sha256,
                true);
    }

    public static List<FileAsset> allFiles() {
        List<FileAsset> files = new ArrayList<>();
        Collections.addAll(files, GIGAAM);
        Collections.addAll(files, SILERO);
        Collections.addAll(files, PIPER);
        return files;
    }

    public static long totalDownloadBytes() {
        long total = VOSK.size;
        for (FileAsset file : allFiles()) total += file.rawSize;
        return total;
    }

    public static final class ZipAsset {
        public final String id;
        public final String[] urls;
        public final long size;
        public final String sha256;
        public final String extractPrefix;

        ZipAsset(String id, String[] urls, long size, String sha256, String extractPrefix) {
            this.id = id;
            this.urls = urls;
            this.size = size;
            this.sha256 = sha256;
            this.extractPrefix = extractPrefix;
        }
    }

    public static final class FileAsset {
        public final String id;
        public final String destRel;
        public final String[] urls;
        public final long rawSize;
        public final long finalSize;
        public final String sha256;
        public final boolean piperPatch;

        FileAsset(String id, String destRel, String[] urls, long rawSize, long finalSize,
                  String sha256, boolean piperPatch) {
            this.id = id;
            this.destRel = destRel;
            this.urls = urls;
            this.rawSize = rawSize;
            this.finalSize = finalSize;
            this.sha256 = sha256;
            this.piperPatch = piperPatch;
        }
    }
}
