package com.opencode.voice;

import android.content.Context;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * On-device locations and availability checks for the downloadable offline
 * models. Heavy model files are no longer bundled in the APK; they live in
 * app-private storage and may be removed by the user at any time.
 */
public final class LocalModels {
    // Extracted Vosk small Russian model (vosk-model-small-ru-0.22).
    static final long VOSK_FINAL_MDL_SIZE = 15_862_383L;
    static final long VOSK_HCLR_SIZE = 32_993_810L;
    static final long VOSK_GR_SIZE = 32_288_259L;
    static final long VOSK_FINAL_IE_SIZE = 9_927_287L;

    private LocalModels() {
    }

    public static File voskDir(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), "vosk/model-ru");
    }

    public static File gigaAmDir(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), "asr/gigaam");
    }

    public static File sileroDir(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), "silero/v5_6");
    }

    public static File piperDir(Context context, String voiceId) {
        return new File(context.getApplicationContext().getFilesDir(),
                "piper/" + voiceId);
    }

    public static File downloadDir(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), "model-downloads");
    }

    public static File targetFile(Context context, String destRel) {
        return new File(context.getApplicationContext().getFilesDir(), destRel);
    }

    public static boolean isVoskInstalled(Context context) {
        return context != null && isVoskDirComplete(voskDir(context));
    }

    static boolean isVoskDirComplete(File dir) {
        if (dir == null || !dir.isDirectory()) return false;
        File mdl = new File(dir, "am/final.mdl");
        File hclr = new File(dir, "graph/HCLr.fst");
        File gr = new File(dir, "graph/Gr.fst");
        File ie = new File(dir, "ivector/final.ie");
        return mdl.isFile() && mdl.length() == VOSK_FINAL_MDL_SIZE
                && hclr.isFile() && hclr.length() == VOSK_HCLR_SIZE
                && gr.isFile() && gr.length() == VOSK_GR_SIZE
                && ie.isFile() && ie.length() == VOSK_FINAL_IE_SIZE;
    }

    public static boolean isGigaAmInstalled(Context context) {
        if (context == null) return false;
        ModelCatalog.FileAsset asset = ModelCatalog.GIGAAM[0];
        File file = targetFile(context, asset.destRel);
        return file.isFile() && file.length() == asset.finalSize;
    }

    public static boolean isSileroInstalled(Context context) {
        if (context == null) return false;
        for (ModelCatalog.FileAsset asset : ModelCatalog.SILERO) {
            File file = targetFile(context, asset.destRel);
            if (!file.isFile() || file.length() != asset.finalSize) return false;
        }
        return true;
    }

    public static boolean isPiperVoiceInstalled(Context context, String voiceId) {
        if (context == null || voiceId == null) return false;
        for (ModelCatalog.FileAsset asset : ModelCatalog.PIPER) {
            if (asset.destRel.equals("piper/" + voiceId + "/model.onnx")) {
                File file = targetFile(context, asset.destRel);
                return file.isFile() && file.length() == asset.finalSize;
            }
        }
        return false;
    }

    public static boolean isPiperInstalled(Context context) {
        if (context == null) return false;
        for (ModelCatalog.FileAsset asset : ModelCatalog.PIPER) {
            File file = targetFile(context, asset.destRel);
            if (!file.isFile() || file.length() != asset.finalSize) return false;
        }
        return true;
    }

    public static boolean isLocalTtsAvailable(Context context) {
        return isSileroInstalled(context) || isPiperInstalled(context);
    }

    public static boolean isLocalVoiceAvailable(Context context, LocalTts.Voice voice) {
        if (voice == null) return false;
        if (LocalTts.ENGINE_SILERO.equals(voice.engine)) {
            return isSileroInstalled(context);
        }
        return isPiperVoiceInstalled(context, voice.id);
    }

    public static boolean isAllInstalled(Context context) {
        return isVoskInstalled(context)
                && isGigaAmInstalled(context)
                && isSileroInstalled(context)
                && isPiperInstalled(context);
    }

    public static boolean hasAnyModelFiles(Context context) {
        if (context == null) return false;
        Context app = context.getApplicationContext();
        File files = app.getFilesDir();
        if (new File(files, "vosk").exists()) return true;
        if (new File(files, "asr").exists()) return true;
        if (new File(files, "silero").exists()) return true;
        if (new File(files, "piper").exists()) return true;
        File downloads = downloadDir(context);
        File[] children = downloads.listFiles();
        return children != null && children.length > 0;
    }

    /**
     * Copies tiny metadata/token files that remain in the APK assets next to
     * the downloaded heavy model files.
     */
    public static void ensureGigaAmAux(Context context) throws IOException {
        File dir = gigaAmDir(context);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("не удалось создать папку GigaAM");
        }
        copyAssetIfMissing(context, "asr/gigaam/tokens.txt",
                new File(dir, "tokens.txt"));
    }

    public static void ensureSileroAux(Context context) throws IOException {
        File dir = sileroDir(context);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("не удалось создать папку Silero");
        }
        for (String name : new String[]{
                "meta.json", "ngrams.bin", "stress_dict.txt", "yo_dict.txt"}) {
            copyAssetIfMissing(context, "silero/" + name, new File(dir, name));
        }
    }

    public static void ensurePiperAux(Context context, String voiceId) throws IOException {
        File dir = piperDir(context, voiceId);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("не удалось создать папку голоса " + voiceId);
        }
        copyAssetIfMissing(context, "piper/" + voiceId + "/tokens.txt",
                new File(dir, "tokens.txt"));
    }

    public static void ensureAllAux(Context context) throws IOException {
        ensureGigaAmAux(context);
        ensureSileroAux(context);
        for (ModelCatalog.FileAsset asset : ModelCatalog.PIPER) {
            String prefix = "piper/";
            String rest = asset.destRel.substring(prefix.length());
            int slash = rest.indexOf('/');
            if (slash > 0) ensurePiperAux(context, rest.substring(0, slash));
        }
    }

    private static void copyAssetIfMissing(Context context, String assetPath,
                                           File target) throws IOException {
        if (target.isFile() && target.length() > 0) return;
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("не удалось создать папку " + parent.getName());
        }
        AssetManager assets = context.getApplicationContext().getAssets();
        try (InputStream in = assets.open(assetPath);
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }
    }

    /**
     * Releases loaded native models and removes every downloaded model file
     * plus resume artifacts. Settings and engines fall back to Android/network
     * options until the user downloads the models again.
     */
    public static void deleteAll(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        LocalAsr.release();
        GigaAsr.release();
        LocalTts.releaseAll();
        File files = app.getFilesDir();
        deleteTree(new File(files, "vosk"));
        deleteTree(new File(files, "asr"));
        deleteTree(new File(files, "silero"));
        deleteTree(new File(files, "piper"));
        deleteTree(new File(files, "model-downloads"));
    }

    static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteTree(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
