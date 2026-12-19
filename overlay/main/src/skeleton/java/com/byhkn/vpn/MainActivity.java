package com.byhkn.vpn;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import de.blinkt.openvpn.BuildConfig;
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

    public static final String EXTRA_AUTOCONNECT = "com.byhkn.vpn.AUTOCONNECT";
    private static final int REQ_VPN = 70;
    private static final int MAX_TRIES = 6;
    private static final long TRY_TIMEOUT_MS = 25000;
    private static final String AUTO = "__auto__";
    private static final List<String> TOP = Arrays.asList("TR", "US", "DE", "GB", "NL", "FR", "JP", "KR", "CA", "RU");

    private static final int BG = Color.parseColor("#020B22");
    private static final int CARD = Color.parseColor("#0B1733");
    private static final int STROKE = Color.parseColor("#1E3A6E");
    private static final int TEXT = Color.parseColor("#EAF0FF");
    private static final int MUTED = Color.parseColor("#8A94B8");

    private final Handler ui = new Handler(Looper.getMainLooper());

    // home
    private HknViews.PowerButton power;
    private LinearLayout pill, countryList;
    private TextView pillTitle, pillSub, selLabel, listHint;
    private ImageView pillIcon;
    // pages
    private FrameLayout content;
    private View pageHome, pageSpeed, pageHistory, pageAbout;
    private final List<LinearLayout> tabs = new ArrayList<>();
    private LinearLayout historyList;
    private TextView spPing, spDown, spIp;
    private Button spStart;

    private Map<String, List<Server>> servers;
    private final List<String> order = new ArrayList<>();
    private String selected = AUTO;
    private final List<Server> candidates = new ArrayList<>();
    private int tryIndex = 0;
    private boolean connecting = false, userStopped = false, wantAutoConnect = false;
    private ConnectionStatus level = ConnectionStatus.LEVEL_NOTCONNECTED;
    private Server current;
    private long connectedAt = 0;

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
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (level == ConnectionStatus.LEVEL_CONNECTED && connectedAt > 0) {
                long s = (System.currentTimeMillis() - connectedAt) / 1000;
                pillSub.setText(String.format(Locale.US, "%s  •  %02d:%02d:%02d",
                        current != null ? current.country + " " + current.ip : "Güvenli bağlantı",
                        s / 3600, (s / 60) % 60, s % 60));
                ui.postDelayed(this, 1000);
            }
        }
    };

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        selected = prefs().getString("country", AUTO);
        wantAutoConnect = getIntent().getBooleanExtra(EXTRA_AUTOCONNECT, false);
        buildUi();
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        render();
        loadServers(false);
        Updater.check(this, false);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.getBooleanExtra(EXTRA_AUTOCONNECT, false)) {
            wantAutoConnect = true;
            maybeAutoConnect();
        }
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

    // ---------------------------------------------------------------- UI building

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private ImageView icon(int res, int color, int sizeDp) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(res);
        iv.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return iv;
    }

    private GradientDrawable box(int fill, int stroke, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (stroke != 0) d.setStroke(dp(1.5f), stroke);
        return d;
    }

    private void buildUi() {
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(buildNav(), new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);

        pageHome = buildHome();
        pageSpeed = buildSpeed();
        pageHistory = buildHistory();
        pageAbout = buildAbout();
        for (View v : new View[]{pageHome, pageSpeed, pageHistory, pageAbout})
            content.addView(v, new FrameLayout.LayoutParams(-1, -1));
        showPage(0);
    }

    private View header() {
        FrameLayout h = new FrameLayout(this);
        h.setPadding(dp(14), dp(8), dp(14), dp(4));
        ImageView menu = icon(R.drawable.hkn_ic_menu, Color.WHITE, 30);
        menu.setOnClickListener(v -> showPage(3));
        h.addView(menu, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.START | Gravity.CENTER_VERTICAL));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.hkn_logo);
        logo.setAdjustViewBounds(true);
        h.addView(logo, new FrameLayout.LayoutParams(-2, dp(74), Gravity.CENTER));
        ImageView gear = icon(R.drawable.hkn_ic_gear, Color.WHITE, 30);
        gear.setOnClickListener(v -> settingsDialog());
        h.addView(gear, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.END | Gravity.CENTER_VERTICAL));
        return h;
    }

    private View buildHome() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);
        col.addView(header());

        FrameLayout map = new FrameLayout(this);
        map.addView(new HknViews.NetworkBackground(this), new FrameLayout.LayoutParams(-1, -1));
        power = new HknViews.PowerButton(this);
        power.setOnClickListener(v -> onPowerClicked());
        map.addView(power, new FrameLayout.LayoutParams(dp(250), dp(250), Gravity.CENTER));
        col.addView(map, new LinearLayout.LayoutParams(-1, dp(290)));

        // status pill
        pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER);
        pillIcon = icon(R.drawable.hkn_ic_shield, HknViews.GREEN, 24);
        top.addView(pillIcon);
        pillTitle = text("Bağlantı hazır", 20, HknViews.GREEN, true);
        pillTitle.setPadding(dp(8), 0, 0, 0);
        top.addView(pillTitle);
        pill.addView(top);
        pillSub = text("VPN'e bağlanmak için butona tıklayın", 13.5f, TEXT, false);
        pillSub.setGravity(Gravity.CENTER);
        pill.addView(pillSub);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.setMargins(dp(46), dp(-18), dp(46), 0);
        col.addView(pill, plp);

        // server card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(CARD, STROKE, 22));
        card.setPadding(dp(16), dp(14), dp(16), dp(10));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.setMargins(dp(12), dp(18), dp(12), dp(16));
        col.addView(card, clp);

        LinearLayout ch = new LinearLayout(this);
        ch.setGravity(Gravity.CENTER_VERTICAL);
        ch.addView(icon(R.drawable.hkn_ic_globe, Color.WHITE, 26));
        TextView t = text("Sunucu Seçin", 18, TEXT, true);
        t.setPadding(dp(10), 0, 0, 0);
        ch.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        selLabel = text("⚡ En Hızlı  ⌄", 16, TEXT, false);
        selLabel.setPadding(dp(8), dp(6), dp(4), dp(6));
        selLabel.setOnClickListener(v -> select(AUTO));
        ch.addView(selLabel);
        card.addView(ch);

        View div = new View(this);
        div.setBackgroundColor(STROKE);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, dp(1));
        dlp.setMargins(0, dp(12), 0, dp(4));
        card.addView(div, dlp);

        countryList = new LinearLayout(this);
        countryList.setOrientation(LinearLayout.VERTICAL);
        card.addView(countryList);
        listHint = text("Sunucular yükleniyor…", 13, MUTED, false);
        listHint.setGravity(Gravity.CENTER);
        listHint.setPadding(0, dp(10), 0, dp(4));
        listHint.setOnClickListener(v -> loadServers(true));
        card.addView(listHint);
        return sv;
    }

    private View buildNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setBackground(box(Color.parseColor("#081430"), STROKE, 26));
        nav.setPadding(dp(4), dp(6), dp(4), dp(6));
        String[] names = {"Ana Sayfa", "Hız Testi", "Bağlantı Geçmişi", "Hakkında"};
        int[] icons = {R.drawable.hkn_ic_home, R.drawable.hkn_ic_bars, R.drawable.hkn_ic_history, R.drawable.hkn_ic_info};
        for (int i = 0; i < 4; i++) {
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, dp(6), 0, dp(6));
            tab.addView(icon(icons[i], Color.WHITE, 28));
            TextView tl = text(names[i], 12, Color.WHITE, false);
            tl.setGravity(Gravity.CENTER);
            tl.setSingleLine(true);
            tab.addView(tl);
            final int idx = i;
            tab.setOnClickListener(v -> showPage(idx));
            nav.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
            tabs.add(tab);
        }
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(10), dp(4), dp(10), dp(10));
        wrap.addView(nav);
        return wrap;
    }

    private void showPage(int idx) {
        View[] pages = {pageHome, pageSpeed, pageHistory, pageAbout};
        for (int i = 0; i < pages.length; i++)
            pages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
        for (int i = 0; i < tabs.size(); i++) {
            LinearLayout tab = tabs.get(i);
            boolean on = i == idx;
            int c = on ? HknViews.BLUE : Color.WHITE;
            ((ImageView) tab.getChildAt(0)).setColorFilter(c, PorterDuff.Mode.SRC_IN);
            TextView tl = (TextView) tab.getChildAt(1);
            tl.setTextColor(c);
            tl.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tab.setBackground(on ? box(Color.parseColor("#0E2350"), HknViews.BLUE, 22) : null);
        }
        if (idx == 2) renderHistory();
    }

    private LinearLayout pageColumn(String title) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(header());
        TextView t = text(title, 22, TEXT, true);
        t.setPadding(dp(20), dp(10), dp(20), dp(10));
        col.addView(t);
        return col;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(box(CARD, STROKE, 20));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(14), dp(6), dp(14), dp(10));
        parent.addView(c, lp);
        return c;
    }

    private Button bigButton(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(box(Color.parseColor("#1565E0"), HknViews.BLUE, 16));
        return b;
    }

    private TextView statRow(LinearLayout card, String label) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(0, dp(8), 0, dp(8));
        r.addView(text(label, 16, MUTED, false), new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = text("—", 20, TEXT, true);
        r.addView(v);
        card.addView(r);
        return v;
    }

    private View buildSpeed() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = pageColumn("Hız Testi");
        sv.addView(col);
        LinearLayout c = card(col);
        spPing = statRow(c, "Ping");
        spDown = statRow(c, "İndirme hızı");
        spIp = statRow(c, "Görünen IP / Konum");
        spIp.setTextSize(15);
        spStart = bigButton("Testi Başlat");
        spStart.setOnClickListener(v -> runSpeedTest());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(54));
        lp.setMargins(dp(14), dp(10), dp(14), dp(10));
        col.addView(spStart, lp);
        TextView n = text("VPN açıkken test, VPN üzerinden yapılır. Görünen konum, bağlandığın ülkeyi gösterir.", 13, MUTED, false);
        n.setPadding(dp(20), dp(4), dp(20), dp(20));
        col.addView(n);
        return sv;
    }

    private View buildHistory() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = pageColumn("Bağlantı Geçmişi");
        sv.addView(col);
        historyList = new LinearLayout(this);
        historyList.setOrientation(LinearLayout.VERTICAL);
        col.addView(historyList);
        TextView clear = text("Geçmişi temizle", 15, HknViews.BLUE, false);
        clear.setPadding(dp(20), dp(12), dp(20), dp(24));
        clear.setOnClickListener(v -> {
            prefs().edit().remove("history").apply();
            renderHistory();
        });
        col.addView(clear);
        return sv;
    }

    private View buildAbout() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = pageColumn("Hakkında");
        sv.addView(col);
        LinearLayout c = card(col);
        ImageView ic = new ImageView(this);
        ic.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(110), dp(110));
        ilp.gravity = Gravity.CENTER_HORIZONTAL;
        c.addView(ic, ilp);
        TextView v = text("HKN VPN  •  Sürüm " + BuildConfig.VERSION_NAME, 17, TEXT, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0, dp(10), 0, dp(6));
        c.addView(v);
        TextView d = text("Tamamen ücretsiz ve reklamsız bir By-Hkn projesi.\n\n"
                + "Sunucular: VPN Gate gönüllü ağı (Tsukuba Üniversitesi). Gönüllü sunucular olduğu için hız değişebilir; "
                + "bağlanmazsa başka ülke seç.\n\nVPN motoru: OpenVPN for Android (GPLv2).", 14, MUTED, false);
        c.addView(d);
        Button up = bigButton("Güncellemeleri kontrol et");
        up.setOnClickListener(x -> Updater.check(this, true));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
        lp.setMargins(dp(14), dp(10), dp(14), dp(6));
        col.addView(up, lp);
        Button gh = bigButton("GitHub sayfası");
        gh.setBackground(box(CARD, STROKE, 16));
        gh.setOnClickListener(x -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://github.com/hknkaradogan-cpu/By-Hkn-VPN-"))));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-1, dp(52));
        lp2.setMargins(dp(14), dp(6), dp(14), dp(24));
        col.addView(gh, lp2);
        return sv;
    }

    private void settingsDialog() {
        String[] items = {"Sunucu listesini yenile", "Güncellemeleri kontrol et", "Bildirim ayarları", "Hakkında"};
        new AlertDialog.Builder(this).setTitle("Ayarlar").setItems(items, (d, w) -> {
            if (w == 0) loadServers(true);
            else if (w == 1) Updater.check(this, true);
            else if (w == 2) {
                Intent i = new Intent("android.settings.APP_NOTIFICATION_SETTINGS");
                i.putExtra("android.provider.extra.APP_PACKAGE", getPackageName());
                startActivity(i);
            } else showPage(3);
        }).show();
    }

    // ---------------------------------------------------------------- servers

    private void loadServers(boolean force) {
        listHint.setText("Sunucular yükleniyor…");
        new Thread(() -> {
            try {
                Map<String, List<Server>> m = ServerRepository.load(this, force);
                ui.post(() -> onServers(m));
            } catch (Exception e) {
                ui.post(() -> listHint.setText("Sunucu listesi alınamadı. Yenilemek için dokun."));
            }
        }).start();
    }

    private void onServers(Map<String, List<Server>> m) {
        servers = m;
        order.clear();
        order.addAll(m.keySet());
        Collections.sort(order, (a, b) -> {
            int ia = TOP.indexOf(m.get(a).get(0).countryCode), ib = TOP.indexOf(m.get(b).get(0).countryCode);
            if (ia < 0) ia = 99;
            if (ib < 0) ib = 99;
            return ia != ib ? ia - ib : a.compareTo(b);
        });
        if (!AUTO.equals(selected) && !m.containsKey(selected)) selected = AUTO;
        int total = 0;
        for (List<Server> l : m.values()) total += l.size();
        listHint.setText(m.size() + " ülke • " + total + " ücretsiz sunucu  •  ⟳ yenile");
        renderList();
        maybeAutoConnect();
    }

    private void renderList() {
        countryList.removeAllViews();
        if (servers == null) return;
        for (String key : order) {
            List<Server> l = servers.get(key);
            Server best = l.get(0);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(10), dp(4), dp(10));
            TextView flag = text(ServerRepository.flag(best.countryCode), 26, Color.WHITE, false);
            row.addView(flag, new LinearLayout.LayoutParams(dp(52), -2));
            TextView name = text(key, 17, TEXT, false);
            name.setSingleLine(true);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            TextView cnt = text(l.size() + "", 12, MUTED, false);
            cnt.setPadding(0, 0, dp(10), 0);
            row.addView(cnt);
            HknViews.SignalBars bars = new HknViews.SignalBars(this);
            bars.setLevel(ServerRepository.signal(best));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(30), dp(22));
            blp.setMargins(0, 0, dp(20), 0);
            row.addView(bars, blp);
            HknViews.Radio radio = new HknViews.Radio(this);
            radio.setOn(key.equals(selected));
            row.addView(radio, new LinearLayout.LayoutParams(dp(30), dp(30)));
            row.setOnClickListener(v -> select(key));
            countryList.addView(row);
            View div = new View(this);
            div.setBackgroundColor(Color.argb(60, 30, 58, 110));
            countryList.addView(div, new LinearLayout.LayoutParams(-1, dp(1)));
        }
        selLabel.setText(AUTO.equals(selected) ? "⚡ En Hızlı  ✓" : "⚡ En Hızlı  ⌄");
        selLabel.setTextColor(AUTO.equals(selected) ? HknViews.BLUE : TEXT);
    }

    private void select(String key) {
        if (isActive()) {
            Toast.makeText(this, "Ülke değiştirmek için önce bağlantıyı kes", Toast.LENGTH_SHORT).show();
            return;
        }
        selected = key;
        prefs().edit().putString("country", key).apply();
        renderList();
    }

    private List<Server> candidatesFor(String key) {
        List<Server> out = new ArrayList<>();
        if (servers == null) return out;
        if (AUTO.equals(key)) {
            for (List<Server> l : servers.values()) out.addAll(l);
            Collections.sort(out, (a, b) -> a.tcp != b.tcp ? (a.tcp ? -1 : 1) : Long.compare(b.score, a.score));
        } else if (servers.containsKey(key)) {
            out.addAll(servers.get(key));
        }
        return out;
    }

    // ---------------------------------------------------------------- connect

    private boolean isActive() {
        return connecting || level == ConnectionStatus.LEVEL_CONNECTED
                || level == ConnectionStatus.LEVEL_CONNECTING_SERVER_REPLIED
                || level == ConnectionStatus.LEVEL_CONNECTING_NO_SERVER_REPLY_YET
                || level == ConnectionStatus.LEVEL_WAITING_FOR_USER_INPUT
                || level == ConnectionStatus.LEVEL_START;
    }

    private void maybeAutoConnect() {
        if (wantAutoConnect && servers != null && !isActive()) {
            wantAutoConnect = false;
            onPowerClicked();
        }
    }

    private void onPowerClicked() {
        if (isActive()) {
            disconnect();
            return;
        }
        if (servers == null || servers.isEmpty()) {
            Toast.makeText(this, "Sunucu listesi yükleniyor, biraz bekle", Toast.LENGTH_SHORT).show();
            loadServers(true);
            return;
        }
        Intent prep = VpnService.prepare(this);
        if (prep != null) startActivityForResult(prep, REQ_VPN);
        else onActivityResult(REQ_VPN, RESULT_OK, null);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_VPN) return;
        if (res != RESULT_OK) {
            Toast.makeText(this, "VPN izni verilmedi", Toast.LENGTH_SHORT).show();
            return;
        }
        candidates.clear();
        List<Server> l = candidatesFor(selected);
        candidates.addAll(l.subList(0, Math.min(MAX_TRIES, l.size())));
        tryIndex = -1;
        userStopped = false;
        connecting = true;
        tryNext(null);
    }

    private void tryNext(String reason) {
        ui.removeCallbacks(tryTimeout);
        if (userStopped) return;
        tryIndex++;
        if (tryIndex >= candidates.size()) {
            connecting = false;
            stopService();
            render();
            pillTitle.setText("Bağlanılamadı");
            pillSub.setText("Başka bir ülke seç veya listeyi yenile");
            return;
        }
        current = candidates.get(tryIndex);
        render();
        pillSub.setText(current.country + " • " + current.ip + "  (" + (tryIndex + 1) + "/" + candidates.size() + ")"
                + (reason != null ? "\n" + reason + ", sıradaki deneniyor" : ""));
        try {
            VpnProfile p = buildProfile(current);
            ProfileManager pm = ProfileManager.getInstance(this);
            pm.addProfile(p);
            ProfileManager.saveProfile(this, p);
            pm.saveProfileList(this);
            VPNLaunchHelper.startOpenVpn(p, getBaseContext(), "HKN", true);
            ui.postDelayed(tryTimeout, TRY_TIMEOUT_MS);
        } catch (Exception e) {
            ui.post(() -> tryNext("Sunucu ayarı okunamadı"));
        }
    }

    private VpnProfile buildProfile(Server s) throws Exception {
        String cfg = new String(Base64.decode(s.configBase64, Base64.DEFAULT), StandardCharsets.UTF_8);
        cfg = cfg + "\ndata-ciphers AES-256-GCM:AES-128-GCM:CHACHA20-POLY1305:AES-128-CBC:AES-256-CBC\n"
                + "data-ciphers-fallback AES-128-CBC\n";
        ConfigParser cp = new ConfigParser();
        cp.parseConfig(new StringReader(cfg));
        VpnProfile p = cp.convertProfile();
        p.mName = s.country + " (" + s.ip + ")";
        p.mTlSCertProfile = "legacy";
        p.mUseLegacyProvider = true;
        return p;
    }

    private void disconnect() {
        userStopped = true;
        connecting = false;
        ui.removeCallbacks(tryTimeout);
        addHistory();
        stopService();
        pillTitle.setText("Bağlantı kesiliyor…");
    }

    private void stopService() {
        ProfileManager.setConnectedVpnProfileDisconnected(this);
        try {
            if (service != null) service.stopVPN(false);
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------- status

    @Override
    public void updateState(String state, String msg, int resId, ConnectionStatus lvl, Intent intent) {
        ui.post(() -> {
            ConnectionStatus prev = level;
            level = lvl;
            if (lvl == ConnectionStatus.LEVEL_CONNECTED && prev != ConnectionStatus.LEVEL_CONNECTED) {
                ui.removeCallbacks(tryTimeout);
                connecting = false;
                connectedAt = System.currentTimeMillis();
                ui.removeCallbacks(ticker);
                ui.post(ticker);
            } else if (lvl == ConnectionStatus.LEVEL_AUTH_FAILED && connecting) {
                tryNext("Sunucu reddetti");
                return;
            } else if (lvl == ConnectionStatus.LEVEL_NOTCONNECTED && prev == ConnectionStatus.LEVEL_CONNECTED) {
                addHistory();
            }
            render();
        });
    }

    @Override
    public void setConnectedVPN(String uuid) {
    }

    private void render() {
        if (power == null) return;
        boolean connected = level == ConnectionStatus.LEVEL_CONNECTED;
        boolean busy = !connected && isActive();
        if (connected) {
            power.setState(HknViews.GREEN, "Bağlantıyı Kes", false);
            pillTitle.setText("Bağlandı • Güvendesin");
            styledPill(HknViews.GREEN);
        } else if (busy) {
            power.setState(HknViews.ORANGE, "Bağlanıyor…", true);
            pillTitle.setText("Bağlanıyor…");
            styledPill(HknViews.ORANGE);
        } else {
            power.setState(HknViews.GREEN, "Bağlan", false);
            pillTitle.setText(level == ConnectionStatus.LEVEL_NONETWORK ? "İnternet yok" : "Bağlantı hazır");
            pillSub.setText("VPN'e bağlanmak için butona tıklayın");
            styledPill(HknViews.GREEN);
            connectedAt = 0;
        }
    }

    private void styledPill(int c) {
        pill.setBackground(box(Color.argb(150, 4, 30, 20), c, 26));
        pillTitle.setTextColor(c);
        pillIcon.setColorFilter(c, PorterDuff.Mode.SRC_IN);
    }

    // ---------------------------------------------------------------- history

    private void addHistory() {
        if (connectedAt == 0 || current == null) return;
        try {
            JSONArray a = new JSONArray(prefs().getString("history", "[]"));
            JSONObject o = new JSONObject();
            o.put("t", connectedAt);
            o.put("d", (System.currentTimeMillis() - connectedAt) / 1000);
            o.put("c", current.country);
            o.put("cc", current.countryCode);
            o.put("ip", current.ip);
            JSONArray n = new JSONArray();
            n.put(o);
            for (int i = 0; i < a.length() && i < 49; i++) n.put(a.get(i));
            prefs().edit().putString("history", n.toString()).apply();
        } catch (Exception ignored) {
        }
        connectedAt = 0;
    }

    private void renderHistory() {
        historyList.removeAllViews();
        try {
            JSONArray a = new JSONArray(prefs().getString("history", "[]"));
            if (a.length() == 0) {
                TextView t = text("Henüz bağlantı yok.", 15, MUTED, false);
                t.setPadding(dp(20), dp(10), dp(20), dp(10));
                historyList.addView(t);
            }
            SimpleDateFormat f = new SimpleDateFormat("d MMM yyyy  HH:mm", new Locale("tr"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                LinearLayout c = card(historyList);
                long d = o.optLong("d");
                c.addView(text(ServerRepository.flag(o.optString("cc")) + "  " + o.optString("c"), 17, TEXT, true));
                c.addView(text(f.format(new Date(o.optLong("t"))) + "  •  " + String.format(Locale.US, "%02d:%02d:%02d",
                        d / 3600, (d / 60) % 60, d % 60) + "  •  " + o.optString("ip"), 13, MUTED, false));
            }
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------- speed test

    private void runSpeedTest() {
        spStart.setEnabled(false);
        spStart.setText("Test ediliyor…");
        spPing.setText("…");
        spDown.setText("…");
        spIp.setText("…");
        new Thread(() -> {
            String ip = "—", ping = "—", down = "—";
            try {
                long best = Long.MAX_VALUE;
                String trace = "";
                for (int i = 0; i < 3; i++) {
                    long t0 = System.nanoTime();
                    trace = new String(fetch("https://www.cloudflare.com/cdn-cgi/trace", 0), "UTF-8");
                    best = Math.min(best, (System.nanoTime() - t0) / 1_000_000);
                }
                ping = best + " ms";
                String ipv = "", loc = "";
                for (String l : trace.split("\n")) {
                    if (l.startsWith("ip=")) ipv = l.substring(3);
                    if (l.startsWith("loc=")) loc = l.substring(4);
                }
                ip = ipv + "  " + ServerRepository.flag(loc) + " " + ServerRepository.turkishName(loc, loc);
                final String fp = ping, fi = ip;
                ui.post(() -> {
                    spPing.setText(fp);
                    spIp.setText(fi);
                });
                long t0 = System.nanoTime();
                long bytes = lastCount; fetch("https://speed.cloudflare.com/__down?bytes=30000000", 10_000); bytes = lastCount;
                double sec = (System.nanoTime() - t0) / 1e9;
                down = String.format(Locale.US, "%.1f Mbps", bytes * 8 / sec / 1e6);
            } catch (Exception e) {
                if (down.equals("—")) down = "Hata";
            }
            final String fp = ping, fd = down, fi = ip;
            ui.post(() -> {
                spPing.setText(fp);
                spDown.setText(fd);
                spIp.setText(fi);
                spStart.setEnabled(true);
                spStart.setText("Tekrar Test Et");
            });
        }).start();
    }

    private static volatile long lastCount;

    /** Downloads a URL; if maxMs > 0 stops after that long and returns what arrived. */
    private static byte[] fetch(String u, long maxMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        long start = System.currentTimeMillis();
        try (InputStream in = c.getInputStream()) {
            byte[] buf = new byte[65536];
            int n, total = 0;
            java.io.ByteArrayOutputStream bo = maxMs > 0 ? null : new java.io.ByteArrayOutputStream();
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (bo != null) bo.write(buf, 0, n);
                if (maxMs > 0 && System.currentTimeMillis() - start > maxMs) break;
            }
            lastCount = total;
            return bo != null ? bo.toByteArray() : new byte[0];
        } finally {
            c.disconnect();
        }
    }
}
