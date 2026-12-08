package com.opencode.voice;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class OpenCodeTileService extends TileService {
    @Override
    public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile != null) {
            tile.setState(Tile.STATE_INACTIVE);
            tile.updateTile();
        }
    }

    @Override
    public void onClick() {
        super.onClick();
        VoiceLauncher.launch(this);
    }
}
