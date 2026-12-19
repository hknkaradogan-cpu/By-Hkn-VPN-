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

public class MainActivity extends Activity implements VpnStatus.StateListener, VpnStatus.ByteCountListener {

    public static final String EXTRA_AUTOCONNECT = "com.byhkn.vpn.AUTOCONNECT";
    private static final int REQ_VPN = 70;
    private static final int MAX_TRIES = 6;
    private static final long TRY_TIMEOUT_MS = 25000;
    private static final String AUTO = "__auto__";
    private static final List<String> TOP = Arrays.asList("TR", "US", "DE", "GB", "NL", "FR", "JP", "KR", "CA", "RU");

    private static final int BG = Color.parseColor("#000000");
    private static final int GOLD = Color.parseColor("#FFC21A");
    private static final int GOLD_DIM = Color.parseColor("#9C7414");
    private static final int TEXT = Color.parseColor("#F5F0E6");
    private static final int MUTED = Color.parseColor("#A89A7C");

    private final Handler ui = new Handler(Looper.getMainLooper());

    // home
    private HknViews.PowerButton power;
    private LinearLayout countryList, autoBtn;
    private TextView pillTitle, pillSub, selName, listHint, autoRow, tvTime, tvDown, tvUp;
    private long lastBytesAt = 0;
    // pages
    private FrameLayout content;
    private View pageHome, pageServers, pageStats, pageSettings;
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
                tvTime.setText(String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60));
                pillSub.setText(current != null ? ServerRepository.flag(current.countryCode) + " " + current.country + " • " + current.ip : "Güvenli bağlantı");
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
        VpnStatus.addByteCountListener(this);
    }

    @Override
    protected void onStop() {
        VpnStatus.removeStateListener(this);
        VpnStatus.removeByteCountListener(this);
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
        if (stroke != 0) d.setStroke(dp(1.6f), stroke);
        return d;
    }

    private GradientDrawable goldBox(float radiusDp) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#1A1408"), Color.parseColor("#050505")});
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1.8f), GOLD_DIM);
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
        pageServers = buildServers();
        pageStats = buildStats();
        pageSettings = buildSettings();
        for (View v : new View[]{pageHome, pageServers, pageStats, pageSettings})
            content.addView(v, new FrameLayout.LayoutParams(-1, -1));
        showPage(0);
    }

    /** Hero art (from the AKREX design) with our live power button placed over its button. */
    private View hero() {
        FrameLayout f = new FrameLayout(this) {
            @Override
            protected void onMeasure(int w, int h) {
                int width = MeasureSpec.getSize(w);
                int height = width * 940 / 941;
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }

            @Override
            protected void onLayout(boolean c, int l, int t, int r, int b) {
                int w = r - l;
                int size = (int) (w * 0.47f);
                int cx = w / 2, cy = (int) (w * 735f / 941f);
                power.layout(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2);
                getChildAt(0).layout(0, 0, w, b - t);
                View menu = getChildAt(2), shield = getChildAt(3);
                menu.layout((int) (w * .03f), (int) (w * .02f), (int) (w * .15f), (int) (w * .12f));
                shield.layout((int) (w * .85f), (int) (w * .01f), (int) (w * .98f), (int) (w * .14f));
            }
        };
        ImageView art = new ImageView(this);
        art.setImageResource(R.drawable.akrex_hero);
        art.setScaleType(ImageView.ScaleType.FIT_XY);
        f.addView(art);
        power = new HknViews.PowerButton(this);
        power.setOnClickListener(v -> onPowerClicked());
        int s = (int) (getResources().getDisplayMetrics().widthPixels * 0.47f);
        f.addView(power, new FrameLayout.LayoutParams(s, s));
        View menu = new View(this);
        menu.setOnClickListener(v -> showPage(3));
        f.addView(menu);
        View shield = new View(this);
        shield.setOnClickListener(v -> showPage(2));
        f.addView(shield);
        return f;
    }

    private View buildHome() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);
        col.addView(hero());

        pillTitle = text("Bağlantı hazır", 17, GOLD, true);
        pillTitle.setGravity(Gravity.CENTER);
        col.addView(pillTitle, new LinearLayout.LayoutParams(-1, -2));
        pillSub = text("Bağlanmak için butona dokun", 13, MUTED, false);
        pillSub.setGravity(Gravity.CENTER);
        pillSub.setPadding(dp(16), 0, dp(16), dp(8));
        col.addView(pillSub, new LinearLayout.LayoutParams(-1, -2));

        // server selector + fastest button
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(12), dp(4), dp(12), dp(4));
        LinearLayout sel = new LinearLayout(this);
        sel.setGravity(Gravity.CENTER_VERTICAL);
        sel.setBackground(goldBox(20));
        sel.setPadding(dp(12), dp(10), dp(10), dp(10));
        sel.addView(icon(R.drawable.hkn_ic_globe, GOLD, 34));
        LinearLayout selCol = new LinearLayout(this);
        selCol.setOrientation(LinearLayout.VERTICAL);
        selCol.setPadding(dp(10), 0, 0, 0);
        selCol.addView(text("Sunucu Seçin", 13, TEXT, false));
        selName = text("⚡ En Hızlı", 17, TEXT, true);
        selName.setSingleLine(true);
        selCol.addView(selName);
        sel.addView(selCol, new LinearLayout.LayoutParams(0, -2, 1));
        sel.addView(text("⌄", 20, TEXT, true));
        sel.setOnClickListener(v -> showPage(1));
        row.addView(sel, new LinearLayout.LayoutParams(0, dp(76), 1.7f));

        autoBtn = new LinearLayout(this);
        autoBtn.setGravity(Gravity.CENTER);
        autoBtn.setPadding(dp(8), 0, dp(8), 0);
        autoBtn.addView(text("⚡", 26, GOLD, true));
        TextView at = text("En Hızlı\nSunucu", 14, TEXT, true);
        at.setPadding(dp(6), 0, 0, 0);
        autoBtn.addView(at);
        autoBtn.setOnClickListener(v -> select(AUTO));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, dp(76), 1f);
        alp.setMargins(dp(10), 0, 0, 0);
        row.addView(autoBtn, alp);
        col.addView(row);

        // live stats
        LinearLayout stats = new LinearLayout(this);
        stats.setBackground(goldBox(22));
        stats.setPadding(dp(6), dp(12), dp(6), dp(12));
        tvTime = statCol(stats, R.drawable.hkn_ic_history, "Bağlantı Süresi", "00:00:00", GOLD, GOLD);
        tvDown = statCol(stats, R.drawable.hkn_ic_down, "İndirme Hızı", "0.00", Color.parseColor("#6EC8FF"), GOLD);
        tvUp = statCol(stats, R.drawable.hkn_ic_up, "Yükleme Hızı", "0.00", HknViews.GREEN, HknViews.GREEN);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.setMargins(dp(12), dp(10), dp(12), dp(10));
        col.addView(stats, slp);

        ImageView footer = new ImageView(this);
        footer.setImageResource(R.drawable.akrex_footer);
        footer.setAdjustViewBounds(true);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
        flp.setMargins(dp(30), dp(4), dp(30), dp(10));
        col.addView(footer, flp);
        return sv;
    }

    private TextView statCol(LinearLayout parent, int ic, String label, String value, int valueColor, int iconColor) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        c.addView(icon(ic, iconColor, 26));
        TextView l = text(label, 12.5f, TEXT, false);
        l.setGravity(Gravity.CENTER);
        l.setPadding(0, dp(4), 0, dp(2));
        c.addView(l);
        TextView v = text(value, 19, valueColor, true);
        v.setGravity(Gravity.CENTER);
        c.addView(v);
        if (parent.getChildCount() > 0) {
            View d = new View(this);
            d.setBackgroundColor(GOLD_DIM);
            parent.addView(d, new LinearLayout.LayoutParams(dp(1), -1));
        }
        parent.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
        return v;
    }

    private View buildNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setPadding(dp(8), dp(6), dp(8), dp(10));
        String[] names = {"Ana Sayfa", "Sunucular", "İstatistikler", "Ayarlar"};
        int[] icons = {R.drawable.hkn_ic_home, R.drawable.hkn_ic_servers, R.drawable.hkn_ic_bars, R.drawable.hkn_ic_gear};
        for (int i = 0; i < 4; i++) {
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, dp(8), 0, dp(8));
            tab.addView(icon(icons[i], Color.WHITE, 28));
            TextView tl = text(names[i], 12, Color.WHITE, false);
            tl.setGravity(Gravity.CENTER);
            tl.setSingleLine(true);
            tab.addView(tl);
            final int idx = i;
            tab.setOnClickListener(v -> showPage(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            lp.setMargins(dp(3), 0, dp(3), 0);
            nav.addView(tab, lp);
            tabs.add(tab);
        }
        return nav;
    }

    private void showPage(int idx) {
        View[] pages = {pageHome, pageServers, pageStats, pageSettings};
        for (int i = 0; i < pages.length; i++)
            pages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
        for (int i = 0; i < tabs.size(); i++) {
            LinearLayout tab = tabs.get(i);
            boolean on = i == idx;
            int c = on ? GOLD : Color.WHITE;
            ((ImageView) tab.getChildAt(0)).setColorFilter(c, PorterDuff.Mode.SRC_IN);
            TextView tl = (TextView) tab.getChildAt(1);
            tl.setTextColor(c);
            tl.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            GradientDrawable d = goldBox(16);
            if (on) d.setStroke(dp(2.2f), GOLD);
            tab.setBackground(d);
        }
        if (idx == 2) renderHistory();
    }

    private LinearLayout pageColumn(String title) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.akrex_hero);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        col.addView(logo, new LinearLayout.LayoutParams(-1, dp(120)));
        TextView t = text(title, 22, GOLD, true);
        t.setPadding(dp(20), dp(12), dp(20), dp(8));
        col.addView(t);
        return col;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(goldBox(20));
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
        b.setTextColor(Color.BLACK);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#FFD54A"), Color.parseColor("#C98A00")});
        d.setCornerRadius(dp(16));
        b.setBackground(d);
        return b;
    }

    private Button darkButton(String s) {
        Button b = bigButton(s);
        b.setTextColor(GOLD);
        b.setBackground(goldBox(16));
        return b;
    }

    private void addButton(LinearLayout col, Button b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
        lp.setMargins(dp(14), dp(6), dp(14), dp(6));
        col.addView(b, lp);
    }

    private TextView statRow(LinearLayout card, String label) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(0, dp(8), 0, dp(8));
        r.addView(text(label, 16, MUTED, false), new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = text("—", 20, GOLD, true);
        r.addView(v);
        card.addView(r);
        return v;
    }

    private View buildServers() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = pageColumn("Sunucular");
        sv.addView(col);
        LinearLayout c = card(col);
        TextView auto = text("⚡  En Hızlı Sunucu (otomatik)", 17, TEXT, true);
        auto.setPadding(dp(4), dp(8), dp(4), dp(12));
        auto.setOnClickListener(v -> select(AUTO));
        autoRow = auto;
        c.addView(auto);
        countryList = new LinearLayout(this);
        countryList.setOrientation(LinearLayout.VERTICAL);
        c.addView(countryList);
        listHint = text("Sunucular yükleniyor…", 13, MUTED, false);
        listHint.setGravity(Gravity.CENTER);
        listHint.setPadding(0, dp(10), 0, dp(4));
        listHint.setOnClickListener(v -> loadServers(true));
        c.addView(listHint);
        return sv;
    }

    private View buildStats() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = pageColumn("İstatistikler");
        sv.addView(col);
        LinearLayout c = card(col);
        c.addView(text("Hız Testi", 18, TEXT, true));
        spPing = statRow(c, "Ping");
        spDown = statRow(c, "İndirme hızı");
        spIp = statRow(c, "Görünen IP / Konum");
        spIp.setTextSize(15);
        spStart = bigButton("Testi Başlat");
        spStart.setOnClickListener(v -> runSpeedTest());
        addButton(col, spStart);
        TextView h = text("Bağlantı Geçmişi", 18, GOLD, true);
        h.setPadding(dp(20), dp(16), dp(20), dp(4));
        col.addView(h);
        historyList = new LinearLayout(this);
        historyList.setOrientation(LinearLayout.VERTICAL);
        col.addView(historyList);
        TextView clear = text("Geçmişi temizle", 15, GOLD, false);
        clear.setPadding(dp(20), dp(12), dp(20), dp(24));
        clear.setOnClickListener(v -> {
            prefs().edit().remove("history").apply();
            renderHistory();
        });
        col.addView(clear);
        return sv;
    }

    private View buildSettings() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = pageColumn("Ayarlar");
        sv.addView(col);
        Button up = bigButton("Güncellemeleri kontrol et");
        up.setOnClickListener(x -> Updater.check(this, true));
        addButton(col, up);
        Button rf = darkButton("Sunucu listesini yenile");
        rf.setOnClickListener(x -> {
            loadServers(true);
            showPage(1);
        });
        addButton(col, rf);
        Button nt = darkButton("Bildirim ayarları");
        nt.setOnClickListener(x -> {
            Intent i = new Intent("android.settings.APP_NOTIFICATION_SETTINGS");
            i.putExtra("android.provider.extra.APP_PACKAGE", getPackageName());
            startActivity(i);
        });
        addButton(col, nt);
        Button gh = darkButton("GitHub sayfası");
        gh.setOnClickListener(x -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://github.com/hknkaradogan-cpu/By-Hkn-VPN-"))));
        addButton(col, gh);

        LinearLayout c = card(col);
        ImageView ic = new ImageView(this);
        ic.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(96), dp(96));
        ilp.gravity = Gravity.CENTER_HORIZONTAL;
        c.addView(ic, ilp);
        TextView v = text("AKREX VPN  •  Sürüm " + BuildConfig.VERSION_NAME, 17, GOLD, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(0, dp(10), 0, dp(6));
        c.addView(v);
        c.addView(text("Güvenli • Özgür • Hızlı. Tamamen ücretsiz ve reklamsız.\n\n"
                + "İpucu: Bildirim panelini aşağı çekip kalem simgesine dokun, \"AKREX VPN\" düğmesini "
                + "Hızlı Ayarlar'a ekle; VPN'i oradan açıp kapatabilirsin.\n\n"
                + "Sunucular: VPN Gate gönüllü ağı (Tsukuba Üniversitesi). Hız sunucuya göre değişir; "
                + "bağlanmazsa başka ülke seç.\nVPN motoru: OpenVPN for Android (GPLv2).", 14, MUTED, false));
        ImageView footer = new ImageView(this);
        footer.setImageResource(R.drawable.akrex_footer);
        footer.setAdjustViewBounds(true);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
        flp.setMargins(dp(30), dp(6), dp(30), dp(20));
        col.addView(footer, flp);
        return sv;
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
            div.setBackgroundColor(Color.argb(70, 156, 116, 20));
            countryList.addView(div, new LinearLayout.LayoutParams(-1, dp(1)));
        }
        boolean auto = AUTO.equals(selected);
        autoRow.setTextColor(auto ? GOLD : TEXT);
        autoRow.setText(auto ? "⚡  En Hızlı Sunucu (otomatik)  ✓" : "⚡  En Hızlı Sunucu (otomatik)");
        if (auto) selName.setText("⚡ En Hızlı");
        else selName.setText(ServerRepository.flag(servers.get(selected).get(0).countryCode) + "  " + selected);
        GradientDrawable d = goldBox(20);
        if (auto) d.setStroke(dp(2.4f), GOLD);
        autoBtn.setBackground(d);
    }

    private void select(String key) {
        if (isActive()) {
            Toast.makeText(this, "Ülke değiştirmek için önce bağlantıyı kes", Toast.LENGTH_SHORT).show();
            return;
        }
        selected = key;
        prefs().edit().putString("country", key).apply();
        renderList();
        if (pageServers.getVisibility() == View.VISIBLE) showPage(0);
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
            VPNLaunchHelper.startOpenVpn(p, getBaseContext(), "AKREX", true);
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
            pillTitle.setTextColor(HknViews.GREEN);
        } else if (busy) {
            power.setState(HknViews.ORANGE, "Bağlanıyor…", true);
            pillTitle.setText("Bağlanıyor…");
            pillTitle.setTextColor(HknViews.ORANGE);
        } else {
            power.setState(GOLD, "Bağlan", false);
            pillTitle.setText(level == ConnectionStatus.LEVEL_NONETWORK ? "İnternet yok" : "Bağlantı hazır");
            pillTitle.setTextColor(GOLD);
            pillSub.setText("Bağlanmak için butona dokun");
            connectedAt = 0;
            tvTime.setText("00:00:00");
            tvDown.setText("0.00");
            tvUp.setText("0.00");
        }
    }

    @Override
    public void updateByteCount(long in, long out, long diffIn, long diffOut) {
        long now = System.currentTimeMillis();
        double sec = lastBytesAt == 0 ? 2 : Math.max(0.5, (now - lastBytesAt) / 1000.0);
        lastBytesAt = now;
        final String d = String.format(Locale.US, "%.2f", diffIn * 8 / sec / 1e6);
        final String u = String.format(Locale.US, "%.2f", diffOut * 8 / sec / 1e6);
        ui.post(() -> {
            if (level != ConnectionStatus.LEVEL_CONNECTED) return;
            tvDown.setText(d);
            tvUp.setText(u);
        });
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
