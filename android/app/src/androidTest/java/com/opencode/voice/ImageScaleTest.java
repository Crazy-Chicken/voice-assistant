package com.opencode.voice;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;

@RunWith(AndroidJUnit4.class)
public class ImageScaleTest {
    @Test
    public void readImageDownscalesAndCompressesLargePhoto() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        File file = new File(context.getCacheDir(), "vision-scale-test.jpg");
        Bitmap bitmap = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.rgb(30, 90, 160));
        Paint paint = new Paint();
        paint.setColor(Color.WHITE);
        paint.setTextSize(180);
        canvas.drawText("vision scale test", 200, 1500, paint);
        try (FileOutputStream out = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out);
        }
        bitmap.recycle();
        try {
            VisionAttachment original = FileTools.readImage(context,
                    Uri.fromFile(file).toString());
            assertTrue("default read must not resize", !original.resized);
            assertTrue("default width " + original.width, original.width == 4000);
            assertTrue("default height " + original.height, original.height == 3000);
            assertTrue("default bytes " + original.bytes.length,
                    original.bytes.length == file.length());

            VisionAttachment image = FileTools.readImage(context,
                    Uri.fromFile(file).toString(), true);
            assertTrue("width " + image.width, image.width <= 1568);
            assertTrue("height " + image.height, image.height <= 1568);
            assertTrue("bytes " + image.bytes.length, image.bytes.length <= 1_500_000);
            assertTrue(image.originalBytes > 0);
            assertTrue(image.resized);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
