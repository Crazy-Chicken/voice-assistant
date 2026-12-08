package com.opencode.voice;

import android.app.Activity;
import android.os.Bundle;

/**
 * Handles android.intent.action.VOICE_COMMAND, which the Bluetooth stack
 * sends for a long press of the headset hook / touch sensor.
 */
public class VoiceCommandActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        VoiceLauncher.launch(this);
        finish();
    }
}
