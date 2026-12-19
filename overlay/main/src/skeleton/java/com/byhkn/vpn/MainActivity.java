package com.byhkn.vpn;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import de.blinkt.openvpn.R;
import de.blinkt.openvpn.VpnProfile;
import de.blinkt.openvpn.core.ConfigParser;
import de.blinkt.openvpn.core.ConnectionStatus;
import de.blinkt.openvpn.core.IOpenVPNServiceInternal;
import de.blinkt.openvpn.core.OpenVPNService;
import de.blinkt.openvpn.core.ProfileManager;
import de.blinkt.openvpn.core.VPNLaunchHelper;
import de.blinkt.openvpn.core.VpnStatus;

public class MainActivity extends Activity implements VpnStatus.StateListener {

    private static final int REQ_VPN = 70;
    private static final int MAX_TRIES = 6;
    private static final long TRY_TIMEOUT_MS = 25000;
    private static final String AUTO = "⚡ En hızlı (otomatik)";

    private FrameLayout btnConnect;
    private TextView btnText, txtStatus, txtDetail, txtServer, btnRefresh;
    private Spinner spCountry;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Map<String, List<Server>> servers;
    private final List<String> countryKeys = new ArrayList<>();
    private final List<Server> candidates = new ArrayList<>();
    private int tryIndex = 0;
    private boolean connecting = false;
    private boolean userStopped = false;
    private ConnectionStatus level = ConnectionStatus.LEVEL_NOTCONNECTED;
    private Server current;

    private IOpenVPNServiceInternal service;
    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
            service = IOpenVPNServiceInternal.Stub.asInterface(b);
        }

        @Override
        public void onServiceDisconnected(ComponentName n) {
            service = null;
        }
    };

    private final Runnable tryTimeout = () -> {
        if (connecting && level != ConnectionStatus.LEVEL_CONNECTED)
            tryNext("Sunucu yanıt vermedi");
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.byhkn_main);
        btnConnect = findViewById(R.id.btnConnect);
        btnText = findViewById(R.id.btnText);
        txtStatus = findViewById(R.id.txtStatus);
        txtDetail = findViewById(R.id.txtDetail);
        txtServer = findViewById(R.id.txtServer);
        btnRefresh = findViewById(R.id.btnRefresh);
        spCountry = findViewById(R.id.spCountry);

        btnConnect.setOnClickListener(v -> onConnectClicked());
        btnRefresh.setOnClickListener(v -> loadServers(true));
        spCountry.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (pos >= 0 && pos < countryKeys.size())
                    prefs().edit().putString("country", countryKeys.get(pos)).apply();
                showServerHint();
            }

            @Override
            public void onNothingSelected(AdapterView<?> p) {
            }
        });

        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);

        renderButton();
        loadServers(false);
    }

    @Override
    protected void onStart() {
        super.onStart();
        Intent i = new Intent(this, OpenVPNService.class);
        i.setAction(OpenVPNService.START_SERVICE);
        bindService(i, conn, Context.BIND_AUTO_CREATE);
        VpnStatus.addStateListener(this);
    }

    @Override
    protected void onStop() {
        VpnStatus.removeStateListener(this);
        try {
            unbindService(conn);
        } catch (Exception ignored) {
        }
        super.onStop();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("byhkn", MODE_PRIVATE);
    }

    // ---------------- Server list ----------------

    private void loadServers(boolean force) {
        txtServer.setText("Sunucular yükleniyor…");
        btnRefresh.setEnabled(false);
        new Thread(() -> {
            try {
                Map<String, List<Server>> m = ServerRepository.load(this, force);
                ui.post(() -> onServers(m));
            } catch (Exception e) {
                ui.post(() -> {
                    btnRefresh.setEnabled(true);
                    txtServer.setText("Sunucu listesi alınamadı. İnternetini kontrol edip yenile.");
                });
            }
        }).start();
    }

    private void onServers(Map<String, List<Server>> m) {
        btnRefresh.setEnabled(true);
        servers = m;
        countryKeys.clear();
        List<String> labels = new ArrayList<>();
        countryKeys.add(AUTO);
        labels.add(AUTO);
        for (Map.Entry<String, List<Server>> e : m.entrySet()) {
            countryKeys.add(e.getKey());
            labels.add(ServerRepository.flag(e.getValue().get(0).countryCode) + "  " + e.getKey()
                    + "  (" + e.getValue().size() + ")");
        }
        ArrayAdapter<String> ad = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, labels) {
            @Override
            public View getView(int pos, View cv, ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, cv, parent);
                t.setTextColor(getColor(R.color.hkn_text));
                t.setTextSize(17);
                return t;
            }

            @Override
            public View getDropDownView(int pos, View cv, ViewGroup parent) {
                TextView t = (TextView) super.getDropDownView(pos, cv, parent);
                t.setTextColor(getColor(R.color.hkn_text));
                t.setBackgroundColor(getColor(R.color.hkn_card));
                t.setPadding(32, 28, 32, 28);
                return t;
            }
        };
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spCountry.setAdapter(ad);
        int sel = countryKeys.indexOf(prefs().getString("country", AUTO));
        spCountry.setSelection(Math.max(sel, 0));
        showServerHint();
    }

    private void showServerHint() {
        if (servers == null)
            return;
        int total = 0;
        for (List<Server> l : servers.values())
            total += l.size();
        List<Server> l = candidatesFor(selectedKey());
        if (l.isEmpty())
            txtServer.setText(total + " ücretsiz sunucu, " + servers.size() + " ülke");
        else
            txtServer.setText(servers.size() + " ülke • " + total + " sunucu • En iyi: " + l.get(0).label());
    }

    private String selectedKey() {
        int p = spCountry.getSelectedItemPosition();
        return p >= 0 && p < countryKeys.size() ? countryKeys.get(p) : AUTO;
    }

    private List<Server> candidatesFor(String key) {
        List<Server> out = new ArrayList<>();
        if (servers == null)
            return out;
        if (AUTO.equals(key)) {
            for (List<Server> l : servers.values())
                out.addAll(l);
            Collections.sort(out, (a, b) -> Long.compare(b.score, a.score));
        } else if (servers.containsKey(key)) {
            out.addAll(servers.get(key));
        }
        return out;
    }

    // ---------------- Connect / disconnect ----------------

    private boolean isActive() {
        return connecting || level == ConnectionStatus.LEVEL_CONNECTED
                || level == ConnectionStatus.LEVEL_CONNECTING_SERVER_REPLIED
                || level == ConnectionStatus.LEVEL_CONNECTING_NO_SERVER_REPLY_YET
                || level == ConnectionStatus.LEVEL_WAITING_FOR_USER_INPUT
                || level == ConnectionStatus.LEVEL_START;
    }

    private void onConnectClicked() {
        if (isActive()) {
            disconnect();
            return;
        }
        if (servers == null || servers.isEmpty()) {
            Toast.makeText(this, "Önce sunucu listesi yüklenmeli", Toast.LENGTH_SHORT).show();
            loadServers(true);
            return;
        }
        Intent prep = VpnService.prepare(this);
        if (prep != null)
            startActivityForResult(prep, REQ_VPN);
        else
            onActivityResult(REQ_VPN, RESULT_OK, null);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_VPN)
            return;
        if (res != RESULT_OK) {
            Toast.makeText(this, "VPN izni verilmedi", Toast.LENGTH_SHORT).show();
            return;
        }
        candidates.clear();
        List<Server> l = candidatesFor(selectedKey());
        candidates.addAll(l.subList(0, Math.min(MAX_TRIES, l.size())));
        tryIndex = -1;
        userStopped = false;
        connecting = true;
        tryNext(null);
    }

    private void tryNext(String reason) {
        ui.removeCallbacks(tryTimeout);
        if (userStopped)
            return;
        tryIndex++;
        if (tryIndex >= candidates.size()) {
            connecting = false;
            stopService();
            txtStatus.setText("Bağlanılamadı");
            txtDetail.setText("Başka bir ülke seç veya listeyi yenile");
            renderButton();
            return;
        }
        current = candidates.get(tryIndex);
        txtStatus.setText("Bağlanıyor…");
        txtDetail.setText(ServerRepository.flag(current.countryCode) + " " + current.country + " • "
                + current.ip + "  (" + (tryIndex + 1) + "/" + candidates.size() + ")"
                + (reason != null ? "\n" + reason + ", sıradaki deneniyor" : ""));
        renderButton();
        try {
            VpnProfile p = buildProfile(current);
            ProfileManager pm = ProfileManager.getInstance(this);
            pm.addProfile(p);
            ProfileManager.saveProfile(this, p);
            pm.saveProfileList(this);
            VPNLaunchHelper.startOpenVpn(p, getBaseContext(), "By-Hkn", true);
            ui.postDelayed(tryTimeout, TRY_TIMEOUT_MS);
        } catch (Exception e) {
            ui.post(() -> tryNext("Sunucu ayarı okunamadı"));
        }
    }

    private VpnProfile buildProfile(Server s) throws Exception {
        String cfg = new String(Base64.decode(s.configBase64, Base64.DEFAULT), StandardCharsets.UTF_8);
        // VPN Gate servers often use older ciphers; allow them as fallback.
        cfg = cfg + "\ndata-ciphers AES-256-GCM:AES-128-GCM:CHACHA20-POLY1305:AES-128-CBC:AES-256-CBC\n"
                + "data-ciphers-fallback AES-128-CBC\n";
        ConfigParser cp = new ConfigParser();
        cp.parseConfig(new StringReader(cfg));
        VpnProfile p = cp.convertProfile();
        p.mName = "By-Hkn " + s.country + " " + s.ip;
        p.mTlSCertProfile = "legacy";
        p.mUseLegacyProvider = true;
        return p;
    }

    private void disconnect() {
        userStopped = true;
        connecting = false;
        ui.removeCallbacks(tryTimeout);
        stopService();
        txtStatus.setText("Bağlantı kesiliyor…");
    }

    private void stopService() {
        ProfileManager.setConnectedVpnProfileDisconnected(this);
        try {
            if (service != null)
                service.stopVPN(false);
        } catch (Exception ignored) {
        }
    }

    // ---------------- Status ----------------

    @Override
    public void updateState(String state, String logmessage, int resId, ConnectionStatus lvl, Intent intent) {
        ui.post(() -> {
            level = lvl;
            switch (lvl) {
                case LEVEL_CONNECTED:
                    ui.removeCallbacks(tryTimeout);
                    connecting = false;
                    txtStatus.setText("Bağlandı ✓");
                    if (current != null)
                        txtDetail.setText(ServerRepository.flag(current.countryCode) + " " + current.country
                                + " • " + current.ip);
                    else
                        txtDetail.setText("");
                    break;
                case LEVEL_AUTH_FAILED:
                    if (connecting) tryNext("Sunucu reddetti");
                    break;
                case LEVEL_NOTCONNECTED:
                    if (!connecting) {
                        txtStatus.setText("Bağlı değil");
                        txtDetail.setText("");
                    }
                    break;
                case LEVEL_NONETWORK:
                    txtStatus.setText("İnternet yok");
                    break;
                default:
                    if (connecting || userStopped == false && lvl != ConnectionStatus.UNKNOWN_LEVEL)
                        txtStatus.setText("Bağlanıyor…");
            }
            renderButton();
        });
    }

    @Override
    public void setConnectedVPN(String uuid) {
    }

    private void renderButton() {
        boolean connected = level == ConnectionStatus.LEVEL_CONNECTED;
        boolean active = isActive();
        int color = connected ? getColor(R.color.hkn_accent)
                : active ? Color.parseColor("#F5A524") : Color.parseColor("#2A3560");
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        d.setStroke(10, connected ? Color.parseColor("#7CF5CB") : Color.parseColor("#3B4A82"));
        btnConnect.setBackground(d);
        btnText.setText(connected ? "BAĞLANTIYI\nKES" : active ? "İPTAL" : "BAĞLAN");
        btnText.setTextSize(connected ? 20 : 24);
        spCountry.setEnabled(!active);
    }
}
