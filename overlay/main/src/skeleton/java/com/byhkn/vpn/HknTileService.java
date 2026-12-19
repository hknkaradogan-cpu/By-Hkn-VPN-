package com.byhkn.vpn;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.IBinder;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import de.blinkt.openvpn.core.ConnectionStatus;
import de.blinkt.openvpn.core.IOpenVPNServiceInternal;
import de.blinkt.openvpn.core.OpenVPNService;
import de.blinkt.openvpn.core.VpnStatus;

/** Quick Settings tile: shows whether AKREX VPN is on, tap to turn on/off. */
public class HknTileService extends TileService implements VpnStatus.StateListener {

    private volatile ConnectionStatus level = ConnectionStatus.LEVEL_NOTCONNECTED;

    @Override
    public void onStartListening() {
        VpnStatus.addStateListener(this);
        render();
    }

    @Override
    public void onStopListening() {
        VpnStatus.removeStateListener(this);
    }

    @Override
    public void onClick() {
        if (level == ConnectionStatus.LEVEL_CONNECTED || isConnecting()) {
            Intent i = new Intent(this, OpenVPNService.class);
            i.setAction(OpenVPNService.START_SERVICE);
            bindService(i, new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName n, IBinder b) {
                    try {
                        IOpenVPNServiceInternal.Stub.asInterface(b).stopVPN(false);
                    } catch (Exception ignored) {
                    }
                    unbindService(this);
                }

                @Override
                public void onServiceDisconnected(ComponentName n) {
                }
            }, BIND_AUTO_CREATE);
        } else {
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra(MainActivity.EXTRA_AUTOCONNECT, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 5, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else {
                startActivityAndCollapse(i);
            }
        }
    }

    private boolean isConnecting() {
        return level == ConnectionStatus.LEVEL_CONNECTING_NO_SERVER_REPLY_YET
                || level == ConnectionStatus.LEVEL_CONNECTING_SERVER_REPLIED
                || level == ConnectionStatus.LEVEL_START;
    }

    private void render() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = level == ConnectionStatus.LEVEL_CONNECTED;
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel("AKREX VPN");
        if (Build.VERSION.SDK_INT >= 29)
            t.setSubtitle(on ? "Bağlı" : isConnecting() ? "Bağlanıyor" : "Kapalı");
        t.updateTile();
    }

    @Override
    public void updateState(String state, String msg, int resId, ConnectionStatus lvl, Intent intent) {
        level = lvl;
        render();
    }

    @Override
    public void setConnectedVPN(String uuid) {
    }
}
