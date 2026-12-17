package com.opencode.voice;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

public class ModelCatalogTest {
    @Test
    public void heavyModelsAreDownloadedFromSecureUrls() {
        assertTrue(ModelCatalog.VOSK.size > 40_000_000L);
        assertEquals(128, ModelCatalog.PIPER_ONNX_SUFFIX.length);
        assertEquals(ModelCatalog.PIPER_RAW_SIZE + 128,
                ModelCatalog.PIPER_FINAL_SIZE);
        assertTrue(ModelCatalog.SILERO.length == 5);
        assertTrue(ModelCatalog.PIPER.length == 4);
        assertTrue(ModelCatalog.GIGAAM.length == 1);

        Set<String> ids = new HashSet<>();
        Set<String> destinations = new HashSet<>();
        long expected = ModelCatalog.VOSK.size;
        for (ModelCatalog.FileAsset asset : ModelCatalog.allFiles()) {
            assertTrue(ids.add(asset.id));
            assertTrue(destinations.add(asset.destRel));
            assertTrue(asset.urls.length >= 1);
            for (String url : asset.urls) assertTrue(url, url.startsWith("https://"));
            assertTrue(asset.finalSize > 0);
            assertTrue(asset.rawSize > 0);
            assertEquals(64, asset.sha256.length());
            assertTrue(asset.sha256.matches("[0-9a-f]{64}"));
            expected += asset.rawSize;
        }
        assertEquals(expected, ModelCatalog.totalDownloadBytes());
        assertTrue(destinations.contains("asr/gigaam/model.int8.onnx"));
        assertTrue(destinations.contains("silero/v5_6/vocoder_v5_6_ru.onnx"));
        assertTrue(destinations.contains("piper/irina/model.onnx"));
        assertFalse(ModelCatalog.VOSK.sha256.isEmpty());
        for (String url : ModelCatalog.VOSK.urls) assertTrue(url.startsWith("https://"));
    }
}
