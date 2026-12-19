package com.byhkn.vpn;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

import de.blinkt.openvpn.BuildConfig;

/** Checks GitHub Releases for a newer APK and installs it over the current one. */
public class Updater {
    static final String API = "https://api.github.com/repos/hknkaradogan-cpu/By-Hkn-VPN-/releases/latest";

    public static void check(Activity a, boolean manual) {
        Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(API).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                String body;
                try (InputStream in = c.getInputStream()) {
                    body = new String(readAll(in), "UTF-8");
                }
                JSONObject j = new JSONObject(body);
                String tag = j.optString("tag_name", "");
                int code = codeFromTag(tag);
                String url = null;
                JSONArray as = j.optJSONArray("assets");
                for (int i = 0; as != null && i < as.length(); i++) {
                    String n = as.getJSONObject(i).optString("name");
                    if (n.endsWith(".apk")) url = as.getJSONObject(i).optString("browser_download_url");
                }
                final String fUrl = url;
                if (code > BuildConfig.VERSION_CODE && fUrl != null) {
                    ui.post(() -> {
                        if (a.isFinishing()) return;
                        new AlertDialog.Builder(a)
                                .setTitle("Güncelleme var")
                                .setMessage("AKREX VPN " + tag + " hazır. Şimdi güncellensin mi?\n(Uygulamayı silmene gerek yok.)")
                                .setPositiveButton("Güncelle", (d, w) -> download(a, fUrl))
                                .setNegativeButton("Sonra", null)
                                .show();
                    });
                } else if (manual) {
                    ui.post(() -> Toast.makeText(a, "En güncel sürümü kullanıyorsun", Toast.LENGTH_SHORT).show());
                }
            } catch (Exception e) {
                if (manual)
                    ui.post(() -> Toast.makeText(a, "Güncelleme kontrol edilemedi", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    static int codeFromTag(String tag) {
        try {
            String[] p = tag.replace("v", "").split("\\.");
            return Integer.parseInt(p[p.length - 1]);
        } catch (Exception e) {
            return 0;
        }
    }

    @SuppressWarnings("deprecation")
    static void download(Activity a, String url) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(a, "AKREX VPN'e 'uygulama yükleme' izni ver, sonra tekrar Güncelle'ye bas", Toast.LENGTH_LONG).show();
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + a.getPackageName())));
            return;
        }
        ProgressDialog pd = new ProgressDialog(a);
        pd.setMessage("Güncelleme indiriliyor…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();
        Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                File dir = new File(a.getCacheDir(), "updates");
                dir.mkdirs();
                File out = new File(dir, "AKREX-VPN.apk");
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                int total = c.getContentLength();
                try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536];
                    int n;
                    long done = 0;
                    while ((n = in.read(buf)) > 0) {
                        fo.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int pct = (int) (done * 100 / total);
                            ui.post(() -> pd.setProgress(pct));
                        }
                    }
                }
                ui.post(() -> {
                    pd.dismiss();
                    Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".updates", out);
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(uri, "application/vnd.android.package-archive");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    a.startActivity(i);
                });
            } catch (Exception e) {
                ui.post(() -> {
                    pd.dismiss();
                    Toast.makeText(a, "İndirme başarısız: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    static byte[] readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        return bo.toByteArray();
    }
}
