package com.opencode.voice;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assume.assumeTrue;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;

@RunWith(AndroidJUnit4.class)
public class LocalAsrModelTest {
    @Test
    public void bundledVoskModelExtractsAndCreatesRecognizer() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        assumeTrue("Vosk model must be downloaded", LocalModels.isVoskInstalled(context));
        File dir = LocalAsr.ensureModelExtracted(context);
        assertTrue(new File(dir, "am/final.mdl").isFile());
        assertTrue(new File(dir, "graph/HCLr.fst").isFile());
        assertTrue(new File(dir, "ivector/final.ie").isFile());
        Model model = LocalAsr.getModel(context);
        assertNotNull(model);
        Recognizer recognizer = new Recognizer(model, LocalAsr.SAMPLE_RATE);
        assertNotNull(recognizer);
        recognizer.close();
    }
}
